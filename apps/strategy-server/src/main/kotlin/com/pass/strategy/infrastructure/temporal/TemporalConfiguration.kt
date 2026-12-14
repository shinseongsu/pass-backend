package com.pass.strategy.infrastructure.temporal

import com.pass.strategy.application.RegularBuyRunner
import com.pass.strategy.application.StrategyLog
import com.pass.strategy.infrastructure.StrategyProperties
import io.temporal.client.WorkflowClient
import io.temporal.client.WorkflowClientOptions
import io.temporal.serviceclient.WorkflowServiceStubs
import io.temporal.serviceclient.WorkflowServiceStubsOptions
import io.temporal.worker.WorkerFactory
import io.temporal.worker.WorkerOptions
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener

/**
 * The 정기 매수 worker (07 A9), wired like instrument-server's: connecting is lazy and retried off the start-up thread, so a
 * missing Temporal server only delays regular buys — the strategy server and the other kinds keep working.
 */
@Configuration
@ConditionalOnProperty("pass.strategy.temporal.enabled", havingValue = "true", matchIfMissing = true)
class TemporalConfiguration {
    @Bean(destroyMethod = "shutdown")
    fun workflowServiceStubs(p: StrategyProperties): WorkflowServiceStubs =
        WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder().setTarget(p.temporal.address).build())

    @Bean
    fun workflowClient(stubs: WorkflowServiceStubs, p: StrategyProperties): WorkflowClient =
        WorkflowClient.newInstance(stubs, WorkflowClientOptions.newBuilder().setNamespace(p.temporal.namespace).build())

    @Bean(destroyMethod = "shutdown")
    fun regularBuyWorkerFactory(client: WorkflowClient, p: StrategyProperties, runner: RegularBuyRunner): WorkerFactory {
        val factory = WorkerFactory.newInstance(client)
        val worker = factory.newWorker(p.temporal.taskQueue, WorkerOptions.newBuilder().setUsingVirtualThreads(true).build())
        worker.registerWorkflowImplementationTypes(RegularBuyWorkflowImpl::class.java)
        worker.registerActivitiesImplementations(RegularBuyActivitiesImpl(runner))
        return factory
    }

    @EventListener(ApplicationReadyEvent::class)
    fun start(event: ApplicationReadyEvent) {
        val context = event.applicationContext
        val p = context.getBean(StrategyProperties::class.java)
        val log = context.getBean(StrategyLog::class.java)
        Thread.ofVirtual().name("regular-buy-worker").start {
            var attempt = 0
            while (true) {
                try { context.getBean(WorkerFactory::class.java).start(); break } catch (failure: RuntimeException) {
                    attempt++
                    log.warn("strategy.worker.unavailable", "result" to "retry", "target" to p.temporal.address, "attempt" to attempt,
                        "errorClass" to failure.javaClass.simpleName)
                    Thread.sleep(30_000)
                }
            }
            log.info("strategy.worker.started", "target" to p.temporal.address, "taskQueue" to p.temporal.taskQueue)
            if (p.temporal.schedules) {
                RegularBuySchedules(context.getBean(WorkflowClient::class.java), p.temporal.namespace, p.temporal.taskQueue).ensure()
            }
        }
    }
}
