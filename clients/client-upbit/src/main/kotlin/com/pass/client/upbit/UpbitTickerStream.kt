package com.pass.client.upbit

import com.pass.support.logging.field
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.random.Random
import org.slf4j.LoggerFactory
import tools.jackson.databind.json.JsonMapper

/** Called on the socket's receive thread; return quickly (hand over and leave). */
fun interface UpbitTickerListener {
    fun ticker(frame: UpbitTickerFrame)
}

/**
 * One public WebSocket to `wss://api.upbit.com/websocket/v1` for `ticker` (upbit-docs websocket-guide, websocket-ticker;
 * 19-d). No key, no `Origin` header (rate-limits 17줄). Rules kept here:
 * - one connection, kept open; a new code list reconnects (requests: 5 per second, 100 per minute per connection);
 * - a PING frame every [pingEvery] (120 s idle closes the connection, websocket-guide 260줄);
 * - reconnect 1 s, 2 s, 4 s … at most 60 s, ±20% (connection requests: 5 per second per IP);
 * - text and binary frames are both read as UTF-8 JSON.
 */
class UpbitTickerStream(
    private val mapper: JsonMapper,
    private val listener: UpbitTickerListener,
    private val url: String = URL,
    private val clock: Clock = Clock.systemUTC(),
    private val pingEvery: Duration = Duration.ofSeconds(60),
) : AutoCloseable {
    private val log = LoggerFactory.getLogger("client.upbit.ws")
    private val lock = ReentrantLock()
    private val scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("upbit-ws-timer").factory())
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
        .executor(Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("upbit-ws-", 0).factory())).build()
    private var socket: WebSocket? = null
    private var codes: List<String> = emptyList()
    private var failures = 0
    private var reconnectPlanned = false
    @Volatile private var closed = false
    @Volatile var lastFrameAt: Instant? = null
        private set
    val connected: Boolean get() = lock.withLock { socket != null }

    init {
        scheduler.scheduleWithFixedDelay({ ping() }, pingEvery.toMillis(), pingEvery.toMillis(), TimeUnit.MILLISECONDS)
    }

    /** The codes to receive. A changed list opens a fresh connection with it; an empty list closes the connection. */
    fun subscribe(wanted: List<String>) = lock.withLock {
        val sorted = wanted.distinct().sorted()
        if (sorted == codes && (socket != null || reconnectPlanned)) return
        codes = sorted
        socket?.let { dropLocked(it, "CODES_CHANGED", reconnect = false) }
        if (codes.isNotEmpty() && !reconnectPlanned) connectLocked()
    }

    private fun connectLocked() {
        if (closed || codes.isEmpty()) return
        try {
            log.atInfo().field("event", "upbit.ws.connect").field("result", "started").field("codes", codes.size).log("upbit.ws.connect")
            val ws = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5)).buildAsync(URI.create(url), Receiver()).get(10, TimeUnit.SECONDS)
            ws.sendText(UpbitTickerProtocol.request(mapper, "pass-" + UUID.randomUUID(), codes), true).get(5, TimeUnit.SECONDS)
            socket = ws
            failures = 0
            lastFrameAt = clock.instant()
            log.atInfo().field("event", "upbit.ws.connect").field("result", "success").field("codes", codes.size).log("upbit.ws.connect")
        } catch (exception: Exception) {
            if (exception is InterruptedException) Thread.currentThread().interrupt()
            log.atWarn().field("event", "upbit.ws.connect").field("result", "failed").field("errorClass", exception.javaClass.simpleName)
                .log("upbit.ws.connect")
            planReconnectLocked()
        }
    }

    private fun dropLocked(ws: WebSocket, reason: String, reconnect: Boolean = true) {
        if (socket !== ws) return
        socket = null
        ws.abort()
        log.atWarn().field("event", "upbit.ws.disconnected").field("result", "dropped").field("reason", reason).log("upbit.ws.disconnected")
        if (reconnect) planReconnectLocked()
    }

    private fun planReconnectLocked() {
        if (closed || reconnectPlanned) return
        reconnectPlanned = true
        val delay = (minOf(60_000L, 1_000L shl minOf(failures, 6)) * Random.nextDouble(0.8, 1.2)).toLong()
        failures++
        log.atInfo().field("event", "upbit.ws.reconnect.planned").field("result", "retry").field("delayMs", delay).field("count", failures)
            .log("upbit.ws.reconnect.planned")
        scheduler.schedule({ lock.withLock { reconnectPlanned = false; if (socket == null) connectLocked() } }, delay, TimeUnit.MILLISECONDS)
    }

    private fun ping() = lock.withLock {
        val ws = socket ?: return@withLock
        runCatching { ws.sendPing(ByteBuffer.allocate(0)).get(5, TimeUnit.SECONDS) }.onFailure { dropLocked(ws, "PING_FAILED") }
    }

    override fun close() {
        closed = true
        lock.withLock { socket?.sendClose(WebSocket.NORMAL_CLOSURE, "bye"); socket = null }
        scheduler.shutdownNow()
        http.close()
    }

    private inner class Receiver : WebSocket.Listener {
        private val text = StringBuilder()
        private val bytes = java.io.ByteArrayOutputStream()

        override fun onOpen(webSocket: WebSocket) = webSocket.request(1)

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            text.append(data)
            if (last) { handle(webSocket, text.toString()); text.setLength(0) }
            webSocket.request(1)
            return null
        }

        override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? {
            val chunk = ByteArray(data.remaining()).also { data.get(it) }
            bytes.write(chunk)
            if (last) { handle(webSocket, bytes.toString(StandardCharsets.UTF_8)); bytes.reset() }
            webSocket.request(1)
            return null
        }

        private fun handle(webSocket: WebSocket, message: String) {
            lastFrameAt = clock.instant()
            when (val parsed = UpbitTickerProtocol.parse(mapper, message)) {
                is UpbitWsMessage.Ticker -> listener.ticker(parsed.frame)
                is UpbitWsMessage.Error -> lock.withLock { dropLocked(webSocket, "ERROR_${parsed.name}") }
                UpbitWsMessage.Other -> Unit
            }
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String?): CompletionStage<*>? {
            lock.withLock { dropLocked(webSocket, "CLOSED_$statusCode") }
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            lock.withLock { dropLocked(webSocket, error.javaClass.simpleName) }
        }
    }

    companion object {
        const val URL = "wss://api.upbit.com/websocket/v1"
    }
}
