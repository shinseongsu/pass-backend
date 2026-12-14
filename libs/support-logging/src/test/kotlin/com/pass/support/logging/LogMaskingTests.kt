package com.pass.support.logging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogMaskingTests {
    @Test
    fun `sensitive names are masked whatever the value`() {
        for (name in listOf("authorization", "appKey", "APPSECRET", "CANO", "password", "accountNo")) {
            assertEquals(LogMasking.MASK, LogMasking.mask(name, "anything"))
        }
    }

    @Test
    fun `token and account shaped values are masked inside free text`() {
        val text = LogMasking.mask("message", "auth Bearer test.token.value acct 12345678-01 raw 1234567890 " +
            "key ${"A".repeat(40)}") as String
        for (secret in listOf("test.token.value", "12345678-01", "1234567890", "A".repeat(40))) assertFalse(text.contains(secret))
        assertTrue(text.startsWith("auth ***"))
    }

    @Test
    fun `e-mail addresses and personal field names are masked (08 4_2-2)`() {
        val text = LogMasking.mask("message", "signup refused for user.name+x@example.co.kr from client") as String
        assertFalse(text.contains("example.co.kr"))
        assertTrue(text.startsWith("signup refused for ***"))
        for (name in listOf("email", "phone", "ipAddress", "userAgent")) assertEquals(LogMasking.MASK, LogMasking.mask(name, "v"))
    }

    @Test
    fun `request paths with ids are kept, sensitive names are still masked`() {
        val path = "/internal/v1/broker/accounts/01936f5e-0000-7000-8000-00000000a001/balance"
        assertEquals(path, LogMasking.mask("uri", path))
        assertEquals(LogMasking.MASK, LogMasking.mask("authorization", path))
    }

    @Test
    fun `a field already in MDC is not added twice, so the log line is not dropped`() {
        val logger = org.slf4j.LoggerFactory.getLogger("field-test") as ch.qos.logback.classic.Logger
        val appender = ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        org.slf4j.MDC.put("traceId", "from-mdc")
        try {
            logger.atInfo().field("traceId", "explicit").field("event", "x").field("empty", null).log("x")
            assertEquals(listOf("event"), appender.list.single().keyValuePairs.map { it.key })
        } finally {
            org.slf4j.MDC.remove("traceId")
            logger.detachAppender(appender)
        }
    }

    @Test
    fun `trace ids and ordinary values are kept`() {
        val traceId = TraceIds.newId()
        assertEquals(traceId, LogMasking.mask("traceId", traceId))
        assertEquals("balance.response", LogMasking.mask("event", "balance.response"))
        assertEquals(42, LogMasking.mask("page", 42))
        assertTrue(Regex("[0-9a-f]{32}").matches(TraceIds.current()))
    }
}
