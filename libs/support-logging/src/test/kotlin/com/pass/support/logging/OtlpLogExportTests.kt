package com.pass.support.logging

import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.sdk.common.CompletableResultCode
import io.opentelemetry.sdk.logs.SdkLoggerProvider
import io.opentelemetry.sdk.logs.data.LogRecordData
import io.opentelemetry.sdk.logs.export.LogRecordExporter
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** 15단계 (08 11.6·4.2-2): what leaves a server over OTLP is masked like the console log. */
class OtlpLogExportTests {
    private class Capture : LogRecordExporter {
        val records = mutableListOf<LogRecordData>()
        override fun export(logs: Collection<LogRecordData>): CompletableResultCode = CompletableResultCode.ofSuccess().also { records += logs }
        override fun flush(): CompletableResultCode = CompletableResultCode.ofSuccess()
        override fun shutdown(): CompletableResultCode = CompletableResultCode.ofSuccess()
    }

    @Test
    fun `body and attributes are masked, trace ids and ordinary fields are kept`() {
        val capture = Capture()
        val provider = SdkLoggerProvider.builder().addLogRecordProcessor(SimpleLogRecordProcessor.create(MaskingLogRecordExporter(capture))).build()
        val traceId = TraceIds.newId()
        provider.get("test").logRecordBuilder()
            .setBody("login failed for someone@example.com with Bearer abc.def")
            .setAttribute(stringKey("email"), "someone@example.com")
            .setAttribute(stringKey("authorization"), "Bearer abc.def")
            .setAttribute(stringKey("traceId"), traceId)
            .setAttribute(stringKey("event"), "auth.login")
            .emit()
        val record = capture.records.single()
        val body = record.bodyValue!!.asString()
        assertFalse(body.contains("someone@example.com") || body.contains("abc.def"), body)
        assertEquals(LogMasking.MASK, record.attributes.get(stringKey("email")))
        assertEquals(LogMasking.MASK, record.attributes.get(stringKey("authorization")))
        assertEquals(traceId, record.attributes.get(stringKey("traceId")))
        assertEquals("auth.login", record.attributes.get(stringKey("event")))
        provider.close()
    }

    @Test
    fun `the logs address is the spans address with the logs path`() {
        assertEquals("http://127.0.0.1:4318/v1/logs", PassEnvironmentPostProcessor.logsEndpoint("http://127.0.0.1:4318/v1/traces"))
        assertEquals("http://collector:4318/v1/logs", PassEnvironmentPostProcessor.logsEndpoint("http://collector:4318/"))
    }
}
