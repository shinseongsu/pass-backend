package com.pass.support.logging

import java.security.SecureRandom
import org.slf4j.MDC

// The trace ID that ties one request's logs together. Micrometer Tracing fills MDC "traceId" per request.
object TraceIds {
    private val random = SecureRandom()
    private val traceIdShape = Regex("[0-9a-f]{32}")

    fun current(): String = MDC.get(MDC_KEY)?.takeIf { traceIdShape.matches(it) && it != INVALID } ?: newId()

    fun newId(): String = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    const val MDC_KEY = "traceId"
    private const val INVALID = "00000000000000000000000000000000"
}
