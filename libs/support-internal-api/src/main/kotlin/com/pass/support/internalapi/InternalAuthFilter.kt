package com.pass.support.internalapi

import com.pass.support.logging.field
import io.micrometer.core.instrument.MeterRegistry
import jakarta.servlet.FilterChain
import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import java.io.ByteArrayInputStream
import java.time.Clock
import kotlin.math.abs
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.http.server.PathContainer
import org.springframework.http.server.RequestPath
import org.springframework.util.AntPathMatcher
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.json.JsonMapper

/**
 * Guards every `/internal/...` path: clock skew, signature, then the caller allow-list (01-공통-인프라.md 6.2).
 * Fails with 401 (who are you?) or 403 (not allowed here). Signatures and keys are never logged.
 */
class InternalAuthFilter(
    private val secret: InternalSecret,
    private val properties: InternalApiProperties,
    private val mapper: JsonMapper,
    private val meters: MeterRegistry?,
    private val clock: Clock = Clock.systemUTC(),
) : OncePerRequestFilter() {
    private val log = LoggerFactory.getLogger("internal.auth")
    private val paths = AntPathMatcher()

    // Decided on the path Spring MVC will match (decoded, no `;params`, no `//`), never the raw URI,
    // so `/%61pi/...` or `/api;x/...` cannot reach a controller unchecked (보안 점검 2026-12-09).
    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        properties.protectedPathPrefixes.none { guardedPath(request).startsWith(it) }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val cached = CachedBodyRequest(request)
        val caller = request.getHeader(InternalHeaders.CALLER).orEmpty()
        val reason = rejection(cached, caller)
        if (reason != null) {
            val notAllowed = reason == "not_allowed"
            meters?.counter("pass_internal_auth_rejected_total", "caller", caller.ifBlank { "unknown" }, "reason", reason)?.increment()
            log.atWarn().field("event", "internal.auth.rejected").field("result", "rejected")
                .field("caller", caller.ifBlank { null }).field("reason", reason)
                .field("target", request.requestURI).log("internal.auth.rejected")
            val status = if (notAllowed) 403 else 401
            val code = if (notAllowed) "INTERNAL_CALLER_NOT_ALLOWED" else "INTERNAL_AUTH_REJECTED"
            response.status = status
            response.contentType = InternalProblems.MEDIA_TYPE.toString()
            response.writer.write(mapper.writeValueAsString(InternalProblems.of(status, code)))
            return
        }
        cached.setAttribute(CALLER_ATTRIBUTE, caller)
        // The user header is covered by the signature, so from here on it can be trusted.
        val userId = request.getHeader(InternalHeaders.USER_ID)?.takeIf { it.isNotBlank() }
        if (userId == null) return chain.doFilter(cached, response)
        cached.setAttribute(USER_ATTRIBUTE, userId)
        MDC.putCloseable(USER_MDC_KEY, userId).use { chain.doFilter(cached, response) }
    }

    private fun rejection(request: CachedBodyRequest, caller: String): String? {
        val timestamp = request.getHeader(InternalHeaders.TIMESTAMP)?.toLongOrNull()
        val signature = request.getHeader(InternalHeaders.SIGNATURE)
        if (caller.isBlank() || timestamp == null || signature.isNullOrBlank()) return "missing"
        if (abs(clock.instant().epochSecond - timestamp) > properties.clockSkew.seconds) return "clock_skew"
        val pathAndQuery = request.requestURI + (request.queryString?.let { "?$it" } ?: "")
        val expected = InternalSignature.sign(secret.key, caller, timestamp, request.method, pathAndQuery, request.body,
            request.getHeader(InternalHeaders.USER_ID))
        if (!InternalSignature.matches(expected, signature)) return "signature"
        val rule = properties.allowedCallers.firstOrNull { paths.match(it.pattern, guardedPath(request)) }
        return if (rule != null && (caller in rule.callers || "*" in rule.callers)) null else "not_allowed"
    }

    private fun guardedPath(request: HttpServletRequest): String =
        RequestPath.parse(request.requestURI, request.contextPath).pathWithinApplication().elements()
            .joinToString("") { if (it is PathContainer.PathSegment) it.valueToMatch() else it.value() }
            .replace(Regex("/{2,}"), "/")

    companion object {
        const val CALLER_ATTRIBUTE = "pass.internal.caller"
        /** The signed `X-Pass-User-Id`, when the caller sent one. */
        const val USER_ATTRIBUTE = "pass.internal.userId"
        /** Same MDC key that [InternalClients] forwards, so a user's requests can be followed across servers. */
        const val USER_MDC_KEY = "userId"
    }
}

// Internal request bodies are small; read once so the signature check and the controller both see it.
internal class CachedBodyRequest(request: HttpServletRequest) : HttpServletRequestWrapper(request) {
    val body: ByteArray = request.inputStream.readAllBytes()

    override fun getInputStream(): ServletInputStream {
        val source = ByteArrayInputStream(body)
        return object : ServletInputStream() {
            override fun read(): Int = source.read()
            override fun isFinished(): Boolean = source.available() == 0
            override fun isReady(): Boolean = true
            override fun setReadListener(listener: ReadListener?) = throw UnsupportedOperationException()
        }
    }

    override fun getReader() = inputStream.bufferedReader(characterEncoding?.let { charset(it) } ?: Charsets.UTF_8)
}
