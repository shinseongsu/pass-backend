package com.pass.data.flink.presentation

import com.pass.data.flink.application.AnomalyJob
import com.pass.data.flink.application.BrokerQualityJob
import com.pass.data.flink.application.MarketBarJob
import com.pass.data.flink.application.PipelineLatencyJob
import com.pass.data.flink.application.TodayPnlJob
import com.pass.data.flink.infrastructure.JobSettings
import kotlin.system.exitProcess
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment

/** The five jobs of 08 7.3, by the name given to `flink run … <job>` (infra/rt/flink-submit.sh). */
val JOBS: Map<String, (StreamExecutionEnvironment, JobSettings) -> Unit> = mapOf(
    MarketBarJob.NAME to MarketBarJob::build,
    TodayPnlJob.NAME to TodayPnlJob::build,
    BrokerQualityJob.NAME to BrokerQualityJob::build,
    PipelineLatencyJob.NAME to PipelineLatencyJob::build,
    AnomalyJob.NAME to AnomalyJob::build,
)

/**
 * Entry point: builds one job and submits it to the session cluster as `pass-<job>`. Checkpointing and restarts come
 * from the cluster configuration (infra/rt/compose.yml, 08 7.3 공통 설정).
 */
fun main(args: Array<String>) {
    val name = args.firstOrNull()
    val build = JOBS[name] ?: run {
        System.err.println("job name expected: ${JOBS.keys.joinToString()}")
        exitProcess(2)
    }
    val env = StreamExecutionEnvironment.getExecutionEnvironment()
    build(env, JobSettings.fromEnvironment())
    env.execute("pass-$name")
}
