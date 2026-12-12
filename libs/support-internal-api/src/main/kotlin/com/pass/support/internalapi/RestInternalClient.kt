package com.pass.support.internalapi

import com.pass.support.logging.field
import com.pass.contracts.internal.InternalProblem
import java.io.IOException
import java.net.ConnectException
import java.net.http.HttpConnectTimeoutException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatusCode
import org.springframework.http.client.ClientHttpResponse
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

internal class RestInternalClient(
    override val target: String,
    private val rest: RestClient,
    private val getRetries: Int,
    private val mapper: JsonMapper,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) : InternalClient {
    private val log = LoggerFactory.getLogger("internal.client")
    private val retryDelaysMs = listOf(100L, 300L)

    override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T {
        var attempt = 0
        while (true) {
            try {
                return call("GET", path) {
                    rest.get().uri { builder ->
                        builder.path(path).also { b -> query.forEach { (k, v) -> if (v != null) b.queryParam(k, v) } }.build()
                    }.retrieve().onStatus(HttpStatusCode::isError) { _, response -> throw failure(response) }.body(type)
                }
            } catch (failure: InternalCallFailure) {
                val retryable = failure.kind == InternalFailureKind.NOT_SENT || failure.kind == InternalFailureKind.UNKNOWN
                if (!retryable || attempt >= getRetries) throw failure
                sleep(retryDelaysMs[minOf(attempt, retryDelaysMs.lastIndex)])
                attempt++
                log.atInfo().field("event", "internal.call.retry").field("target", target)
                    .field("attempt", attempt).log("internal.call.retry")
            }
        }
    }

    override fun <T : Any> post(path: String, body: Any, type: Class<T>): T = call("POST", path) {
        rest.post().uri(path).body(body).retrieve()
            .onStatus(HttpStatusCode::isError) { _, response -> throw failure(response) }.body(type)
    }

    override fun <T : Any> put(path: String, body: Any, type: Class<T>): T = call("PUT", path) {
        rest.put().uri(path).body(body).retrieve()
            .onStatus(HttpStatusCode::isError) { _, response -> throw failure(response) }.body(type)
    }

    private fun <T : Any> call(method: String, path: String, block: () -> T?): T {
        val started = System.nanoTime()
        fun done(event: String, result: String, kind: InternalFailureKind? = null, status: Int? = null) {
            val builder = if (kind == null) log.atInfo() else log.atWarn()
            builder.field("event", event).field("result", result).field("target", target)
                .field("method", method).field("uri", path).field("durationMs", (System.nanoTime() - started) / 1_000_000)
            if (kind != null) builder.field("errorClass", kind.name)
            if (status != null) builder.field("httpStatus", status)
            builder.log(event)
        }
        try {
            val value = block() ?: throw InternalCallFailure(InternalFailureKind.UNKNOWN, target)
            done("internal.call.completed", "ok")
            return value
        } catch (failure: InternalCallFailure) {
            done("internal.call.failed", "failed", failure.kind, failure.status)
            throw failure
        } catch (exception: ResourceAccessException) {
            val kind = classify(exception)
            done("internal.call.failed", "failed", kind)
            throw InternalCallFailure(kind, target)
        }
    }

    private fun classify(exception: Throwable): InternalFailureKind {
        val causes = generateSequence(exception) { it.cause }.toList()
        return if (causes.any { it is ConnectException || it is HttpConnectTimeoutException }) InternalFailureKind.NOT_SENT
        else InternalFailureKind.UNKNOWN
    }

    private fun failure(response: ClientHttpResponse): InternalCallFailure {
        val status = response.statusCode.value()
        val problem = try {
            response.body.readAllBytes().takeIf { it.isNotEmpty() }?.let { mapper.readValue(it, InternalProblem::class.java) }
        } catch (_: IOException) { null } catch (_: RuntimeException) { null }
        val kind = when {
            status == 429 -> InternalFailureKind.RATE_LIMITED
            status in 400..499 -> InternalFailureKind.REJECTED
            else -> InternalFailureKind.FAILED
        }
        return InternalCallFailure(kind, target, status, problem)
    }
}
