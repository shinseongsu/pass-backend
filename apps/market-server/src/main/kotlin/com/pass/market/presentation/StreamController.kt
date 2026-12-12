package com.pass.market.presentation

import com.pass.market.application.QuoteUnavailable
import com.pass.market.application.StreamChannel
import com.pass.market.application.StreamHub
import com.pass.market.application.StreamNotFound
import com.pass.market.domain.Channel
import com.pass.market.domain.Feed
import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SymbolKey
import com.pass.support.internalapi.InternalAuthFilter
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

/** Dashboard SSE (04 6.5) and the stream's symbol list (04 6.2). The user comes from the signed gateway call. */
@RestController
@RequestMapping("/api/v1/market")
class StreamController(private val hub: StreamHub) {
    data class SymbolRequest(val market: String = "", val symbol: String = "", val channels: List<String> = listOf("QUOTE"))
    data class SymbolsRequest(val symbols: List<SymbolRequest> = emptyList())

    @GetMapping("/stream", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun stream(@RequestHeader("Last-Event-ID", required = false) lastEventId: String?, request: HttpServletRequest,
               response: HttpServletResponse): SseEmitter {
        val user = user(request)
        // No proxy may hold the stream back (04 6.5 headers). `no-transform`: the Next.js server gzips proxied responses
        // when the browser accepts gzip, which held every event back (checked 2026-12-09); compressors skip no-transform.
        response.setHeader("Cache-Control", "no-store, no-transform")
        response.setHeader("X-Accel-Buffering", "no")
        val emitter = SseEmitter(0L)
        val channel = EmitterChannel(emitter)
        val streamId = hub.open(user, lastEventId?.take(80), channel)
        emitter.onCompletion { hub.disconnected(streamId, channel) }
        emitter.onTimeout { hub.disconnected(streamId, channel) }
        emitter.onError { hub.disconnected(streamId, channel) }
        return emitter
    }

    @PutMapping("/streams/{streamId}/symbols")
    fun symbols(@PathVariable streamId: String, @RequestBody body: SymbolsRequest, request: HttpServletRequest): Map<String, Any?> {
        if (body.symbols.size > MAX_SYMBOLS) throw QuoteUnavailable("TOO_MANY_SYMBOLS", 400, "한 연결에서는 종목을 ${MAX_SYMBOLS}개까지 볼 수 있습니다.")
        val feeds = body.symbols.flatMap { item ->
            val key = SymbolKey.of(item.market, item.symbol) ?: throw QuoteUnavailable("INVALID_SYMBOL", 400, "종목 코드를 확인해 주세요.")
            // 19-d: coins stream their trade price from broker-upbit (every KRW pair, never through broker-kis); order books stay REST.
            if (key.market == QuoteMarket.CRYPTO && item.channels.any { it != Channel.QUOTE.name }) {
                throw QuoteUnavailable("REALTIME_NOT_SUPPORTED", 400, "가상자산 호가는 실시간으로 받지 않습니다. 현재가(QUOTE)만 됩니다.")
            }
            item.channels.map { name -> Feed(key, Channel.entries.find { it.name == name } ?: throw QuoteUnavailable("INVALID_CHANNEL", 400, "채널은 QUOTE, ORDERBOOK입니다.")) }
        }
        val modes = try {
            hub.replace(user(request), streamId.take(64), feeds, MAX_SYMBOLS)
        } catch (_: StreamNotFound) {
            throw QuoteUnavailable("STREAM_NOT_FOUND", 404, "연결이 끊겼습니다. 다시 연결해 주세요.")
        }
        return mapOf("symbols" to modes.map { (feed, mode) ->
            mapOf("market" to feed.key.market.name, "symbol" to feed.key.id.substringAfter(':'), "channel" to feed.channel.name, "mode" to mode)
        })
    }

    // The gateway only lets logged-in users through; a call without a user is refused rather than treated as anonymous.
    private fun user(request: HttpServletRequest): String = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?
        ?: throw QuoteUnavailable("LOGIN_REQUIRED", 401, "로그인이 필요합니다.")

    private class EmitterChannel(private val emitter: SseEmitter) : StreamChannel {
        override fun send(id: String?, event: String?, data: Map<String, Any?>?, comment: String?): Boolean = try {
            val builder = SseEmitter.event()
            if (comment != null) builder.comment(comment)
            if (id != null) builder.id(id)
            if (event != null) builder.name(event)
            if (data != null) builder.data(data, MediaType.APPLICATION_JSON)
            emitter.send(builder)
            true
        } catch (_: Exception) {
            false
        }

        override fun retry(millis: Long): Boolean = try { emitter.send(SseEmitter.event().reconnectTime(millis)); true } catch (_: Exception) { false }

        override fun close() = runCatching { emitter.complete() }.let { }
    }

    private companion object {
        // 04 6.2 사용자 결정 3: at most 100 symbols per SSE connection.
        const val MAX_SYMBOLS = 100
    }
}
