package com.pass.support.logging

import io.github.cdimascio.dotenv.Dotenv
import java.nio.file.Files
import java.nio.file.Path
import org.springframework.boot.EnvironmentPostProcessor
import org.springframework.boot.SpringApplication
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.logging.DeferredLogFactory
import org.springframework.core.Ordered
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.StandardEnvironment

/**
 * Loads backend/.env for every server, but passes on only the names listed in `pass.env.allowed`
 * (01-공통-인프라.md 부록 C). Also sets the shared logging and tracing defaults.
 * Values are never logged; only the loaded names are.
 */
class PassEnvironmentPostProcessor(logFactory: DeferredLogFactory) : EnvironmentPostProcessor, Ordered {
    private val log = logFactory.getLog(javaClass)

    // Runs after application.yaml is read, so `pass.env.allowed` is visible.
    override fun getOrder(): Int = ConfigDataEnvironmentPostProcessor.ORDER + 1

    override fun postProcessEnvironment(environment: ConfigurableEnvironment, application: SpringApplication) {
        val sources = environment.propertySources
        if (!sources.contains(DEFAULTS)) sources.addLast(MapPropertySource(DEFAULTS, DEFAULT_PROPERTIES))
        try {
            loadEnvFile(environment)
        } finally {
            if (!sources.contains(TRACING)) sources.addLast(MapPropertySource(TRACING, tracingExport(environment.getProperty(OTLP_ENDPOINT))))
        }
    }

    private fun loadEnvFile(environment: ConfigurableEnvironment) {
        val sources = environment.propertySources
        if (!environment.getProperty("pass.env.enabled", Boolean::class.java, true)) return
        val allowed = Binder.get(environment).bind("pass.env.allowed", Bindable.listOf(String::class.java))
            .orElse(emptyList()).orEmpty().toSet() + COMMON_ALLOWED
        val file = EnvFileLocator.locate(environment.getProperty("pass.env-file"), Path.of(System.getProperty("user.dir")))
        if (file == null || !Files.isRegularFile(file)) {
            log.warn("event=env.missing result=skipped reason=${if (file == null) "backend_root_not_found" else "file_not_found"}")
            return
        }
        val values = read(file).filterKeys { it in allowed }
        val source = MapPropertySource(DOTENV, values)
        // Real environment variables still win over .env, as before.
        if (sources.contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
            sources.addAfter(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, source)
        } else {
            sources.addBefore(DEFAULTS, source)
        }
        log.info("event=env.loaded result=ok names=${values.keys.sorted()} absent=${(allowed - values.keys).sorted()}")
    }

    private fun read(file: Path): Map<String, Any> = Dotenv.configure()
        .directory(file.parent.toString()).filename(file.fileName.toString()).ignoreIfMalformed().load()
        .entries(Dotenv.Filter.DECLARED_IN_ENV_FILE).associate { it.key to it.value }

    companion object {
        const val DOTENV = "passDotenv"
        const val DEFAULTS = "passDefaults"
        const val TRACING = "passTracingDefaults"
        const val OTLP_ENDPOINT = "PASS_OTLP_ENDPOINT"

        /**
         * Spans (and, from 15단계, logs) go over OTLP only when [OTLP_ENDPOINT] is set (01 11.2, e.g. `http://127.0.0.1:4318/v1/traces`;
         * `pnpm dev` sets it when the observe profile's Jaeger is listening). Without it the exporter is off, so a server
         * never retries a missing collector. Trace IDs in logs and `traceparent` headers work either way.
         */
        fun tracingExport(endpoint: String?): Map<String, Any> =
            if (endpoint.isNullOrBlank()) {
                mapOf("management.tracing.export.otlp.enabled" to "false", "management.logging.export.otlp.enabled" to "false")
            } else {
                mapOf("management.tracing.export.otlp.enabled" to "true", "management.opentelemetry.tracing.export.otlp.endpoint" to endpoint,
                    "management.logging.export.otlp.enabled" to "true", "management.opentelemetry.logging.export.otlp.endpoint" to logsEndpoint(endpoint))
            }

        /**
         * 15단계: logs go to the same OTLP receiver as spans (the ClickStack collector on 4318, 08 11.6), at its logs path.
         * PASS_OTLP_ENDPOINT keeps its spans form `http://127.0.0.1:4318/v1/traces`.
         */
        fun logsEndpoint(tracesEndpoint: String): String =
            if (tracesEndpoint.endsWith("/v1/traces")) tracesEndpoint.removeSuffix("/v1/traces") + "/v1/logs"
            else tracesEndpoint.trimEnd('/') + "/v1/logs"
        /** Names every server may read (01-공통-인프라.md 부록 C, "모든 서버" rows). */
        val COMMON_ALLOWED = setOf("PASS_INTERNAL_API_SECRET", "PASS_OTLP_ENDPOINT")

        val DEFAULT_PROPERTIES: Map<String, Any> = mapOf(
            "pass.internal-api.secret" to "\${PASS_INTERNAL_API_SECRET:}",
            "logging.structured.format.console" to "ecs",
            "logging.structured.json.customizer" to SensitiveValueMasking::class.java.name,
            "management.endpoints.web.exposure.include" to "health,info,prometheus",
            "management.tracing.sampling.probability" to "1.0",
            // 19-d: coin amounts such as 0.00000001 must leave every server as plain text, never "1E-8" (C-6).
            "spring.jackson.write.write-bigdecimal-as-plain" to "true",
        )
    }
}
