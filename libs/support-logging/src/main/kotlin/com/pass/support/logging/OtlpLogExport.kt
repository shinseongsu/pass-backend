package com.pass.support.logging

import ch.qos.logback.classic.LoggerContext
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.common.Value
import io.opentelemetry.api.common.ValueType
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender
import io.opentelemetry.sdk.common.CompletableResultCode
import io.opentelemetry.sdk.logs.data.Body
import io.opentelemetry.sdk.logs.data.LogRecordData
import io.opentelemetry.sdk.logs.export.LogRecordExporter
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean

/**
 * Server logs over OTLP to the ClickStack collector (15단계, 08 11.6), on only when an OTLP logs endpoint is set
 * (`pnpm dev` sets PASS_OTLP_ENDPOINT, PassEnvironmentPostProcessor derives the logs address). Every log line keeps the
 * trace and span of the request it was written in, so one trace ID finds a request's lines across all servers.
 * The same [LogMasking] as the console JSON runs on every exported line before it leaves the server; the collector
 * masks again (second line, infra/observe/otel-collector.yaml).
 */
@AutoConfiguration(afterName = ["org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration"])
@ConditionalOnClass(OpenTelemetryAppender::class, LoggerContext::class)
@ConditionalOnProperty("management.opentelemetry.logging.export.otlp.endpoint")
class OtlpLogExportAutoConfiguration {
    @Bean
    @ConditionalOnBean(OpenTelemetry::class)
    fun passOtlpLogAppender(openTelemetry: OpenTelemetry) = SmartInitializingSingleton {
        val context = LoggerFactory.getILoggerFactory() as? LoggerContext ?: return@SmartInitializingSingleton
        val root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
        if (root.getAppender(APPENDER) != null) return@SmartInitializingSingleton
        val appender = OpenTelemetryAppender().apply {
            this.context = context
            name = APPENDER
            setCaptureMdcAttributes("*")
            setCaptureKeyValuePairAttributes(true)
            setCaptureExperimentalAttributes(false)
            setCaptureCodeAttributes(false)
            setOpenTelemetry(openTelemetry)
            start()
        }
        root.addAppender(appender)
    }

    companion object {
        const val APPENDER = "PASS_OTLP"

        @Bean
        @JvmStatic
        fun passMaskingLogExporter(): BeanPostProcessor = object : BeanPostProcessor {
            override fun postProcessAfterInitialization(bean: Any, beanName: String): Any =
                if (bean is LogRecordExporter && bean !is MaskingLogRecordExporter) MaskingLogRecordExporter(bean) else bean
        }
    }
}

/** Masks body and attributes of every log record with [LogMasking] before the real exporter sends them. */
class MaskingLogRecordExporter(private val delegate: LogRecordExporter) : LogRecordExporter {
    override fun export(logs: Collection<LogRecordData>): CompletableResultCode = delegate.export(logs.map(::MaskedLogRecord))
    override fun flush(): CompletableResultCode = delegate.flush()
    override fun shutdown(): CompletableResultCode = delegate.shutdown()
}

private class MaskedLogRecord(private val record: LogRecordData) : LogRecordData by record {
    private val text: String? = record.bodyValue?.takeIf { it.type == ValueType.STRING }?.asString()?.let { LogMasking.mask(null, it) as String }

    override fun getBodyValue(): Value<*>? = if (text != null) Value.of(text) else record.bodyValue

    @Deprecated("Deprecated in OpenTelemetry")
    @Suppress("DEPRECATION")
    override fun getBody(): Body = text?.let(Body::string) ?: record.body

    override fun getAttributes(): Attributes = Attributes.builder().apply {
        record.attributes.forEach { key, value ->
            @Suppress("UNCHECKED_CAST")
            if (value is String) put(key as AttributeKey<String>, LogMasking.mask(key.key, value) as String)
            else @Suppress("UNCHECKED_CAST") put(key as AttributeKey<Any>, value)
        }
    }.build()
}
