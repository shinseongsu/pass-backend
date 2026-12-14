package com.pass.data.flink.infrastructure

import java.io.Serializable

/**
 * Where the jobs connect (infra/rt/compose.yml sets these on the Flink containers). The ClickHouse password is not
 * here: the sink reads `PASS_CLICKHOUSE_WRITER_PASSWORD` on the TaskManager when it opens, so it never becomes part of
 * the job graph that the JobManager stores and shows.
 */
data class JobSettings(
    val kafkaBootstrap: String,
    val clickHouseUrl: String,
    val clickHouseUser: String,
) : Serializable {
    companion object {
        private const val serialVersionUID = 1L
        const val PASSWORD_ENV = "PASS_CLICKHOUSE_WRITER_PASSWORD"

        fun fromEnvironment(env: Map<String, String> = System.getenv()) = JobSettings(
            env["PASS_KAFKA_BOOTSTRAP"] ?: "kafka:29092",
            env["PASS_CLICKHOUSE_URL"] ?: "http://clickhouse:8123",
            env["PASS_CLICKHOUSE_WRITER_USER"] ?: "rt_writer",
        )
    }
}
