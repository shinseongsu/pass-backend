package com.pass.instrument.infrastructure.temporal

import com.pass.instrument.application.PremarketPreparation
import com.pass.instrument.application.PremarketRuns
import com.pass.support.logging.TraceIds
import com.pass.support.logging.field
import io.temporal.api.enums.v1.WorkflowIdReusePolicy
import io.temporal.client.WorkflowClient
import io.temporal.client.WorkflowClientOptions
import io.temporal.client.WorkflowExecutionAlreadyStarted
import io.temporal.client.WorkflowOptions
import io.temporal.serviceclient.WorkflowServiceStubs
import io.temporal.serviceclient.WorkflowServiceStubsOptions
import io.temporal.worker.WorkerFactory
import io.temporal.worker.WorkerOptions
import java.time.Clock
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener

/** `pass.instrument.temporal` (01 부록 C: PASS_TEMPORAL_ADDRESS, PASS_TEMPORAL_NAMESPACE). */
@ConfigurationProperties("pass.instrument.temporal")
data class TemporalProperties(
    val enabled: Boolean = true,
    val address: String = "127.0.0.1:7233",
    val namespace: String = "pass",
    val taskQueue: String = "instrument-premarket",
    val schedules: Boolean = true,
)

/**
 * The instrument Temporal worker (03 9.1). Connecting is lazy: when the Temporal server is down the instrument server
 * still starts and serves; the worker keeps polling and logs once. Worker threads are virtual (01 3.6).
 */
@Configuration
@ConditionalOnProperty("pass.instrument.temporal.enabled", havingValue = "true", matchIfMissing = true)
class TemporalConfiguration {
    private val log = LoggerFactory.getLogger("instrument.premarket")

    @Bean(destroyMethod = "shutdown")
    fun workflowServiceStubs(properties: TemporalProperties): WorkflowServiceStubs =
        WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder().setTarget(properties.address).build())

    @Bean
    fun workflowClient(stubs: WorkflowServiceStubs, properties: TemporalProperties): WorkflowClient =
        WorkflowClient.newInstance(stubs, WorkflowClientOptions.newBuilder().setNamespace(properties.namespace).build())

    @Bean(destroyMethod = "shutdown")
    fun premarketWorkerFactory(client: WorkflowClient, properties: TemporalProperties, preparation: PremarketPreparation, clock: Clock): WorkerFactory {
        val factory = WorkerFactory.newInstance(client)
        val worker = factory.newWorker(properties.taskQueue, WorkerOptions.newBuilder().setUsingVirtualThreads(true).build())
        worker.registerWorkflowImplementationTypes(PremarketWorkflowImpl::class.java)
        worker.registerActivitiesImplementations(PremarketActivitiesImpl(preparation, clock))
        return factory
    }

    @Bean
    fun premarketRuns(client: WorkflowClient, properties: TemporalProperties): PremarketRuns = PremarketRuns { market, date ->
        val id = "premarket-${market.name}-$date"
        val options = WorkflowOptions.newBuilder().setWorkflowId(id).setTaskQueue(properties.taskQueue)
            .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE).build()
        try {
            WorkflowClient.start(client.newWorkflowStub(PremarketWorkflow::class.java, options)::prepare,
                PremarketInput(market.name, date.toString(), TraceIds.current()))
        } catch (_: WorkflowExecutionAlreadyStarted) {
            // Same market and day already ran or runs: one run per day (03 9.1).
        }
        id
    }

    @EventListener(ApplicationReadyEvent::class)
    fun start(event: ApplicationReadyEvent) {
        val context = event.applicationContext
        val properties = context.getBean(TemporalProperties::class.java)
        // Off the start-up thread and retried: an unreachable Temporal server must not stop the instrument server
        // (03 9.1). Found in a real run on 2026-12-09: WorkerFactory.start() threw on the main thread and the server quit.
        Thread.ofVirtual().name("premarket-worker").start {
            WorkerStarter.untilStarted({ context.getBean(WorkerFactory::class.java).start() }, RETRY) { failure, attempt ->
                log.atWarn().field("event", "premarket.worker.unavailable").field("result", "retry").field("target", properties.address)
                    .field("attempt", attempt).field("errorClass", failure.javaClass.simpleName).log("premarket.worker.unavailable")
            }
            log.atInfo().field("event", "premarket.worker.started").field("result", "ok").field("target", properties.address)
                .field("taskQueue", properties.taskQueue).log("premarket.worker.started")
            if (properties.schedules) PremarketSchedules(context.getBean(WorkflowClient::class.java), properties).ensure()
        }
    }

    private companion object {
        val RETRY: java.time.Duration = java.time.Duration.ofSeconds(30)
    }
}

/** Calls [start] until it succeeds, waiting [every] between tries and reporting each failure. */
object WorkerStarter {
    fun untilStarted(start: () -> Unit, every: java.time.Duration, sleep: (java.time.Duration) -> Unit = { Thread.sleep(it) },
                     failed: (RuntimeException, Int) -> Unit) {
        var attempt = 0
        while (true) {
            attempt++
            try {
                start()
                return
            } catch (failure: RuntimeException) {
                failed(failure, attempt)
                sleep(every)
            }
        }
    }
}
