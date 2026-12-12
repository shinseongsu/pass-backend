package com.pass.client.kis

import com.pass.core.InvestEnvironment
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.random.Random
import tools.jackson.databind.json.JsonMapper

/** Called from the socket's receive thread; implementations must return quickly (06 6-10-4 "수신 스레드는 나눠 넣기만"). */
interface KisRealtimeListener {
    /** A new session is up (first connect or reconnect). Register every wanted subscription again. */
    fun connected()

    fun disconnected(reason: String)

    fun frame(frame: KisWsFrame)
}

/**
 * One KIS WebSocket session for the paper domain (06-증권사-연결.md 6-10-4, 6-10-5). The JDK WebSocket client is used
 * because Spring RestClient has no WebSocket; the approval key itself is fetched over RestClient.
 * PINGPONG: KIS's spec workbook does not describe it; the official sample answers with a pong frame carrying the
 * same text (open-trading-api `kis_auth.py`, `await ws.pong(raw)`, checked 2026-12-09), so this does the same.
 */
class KisRealtimeSession(
    private val environment: InvestEnvironment,
    private val credentials: () -> KisCredentials,
    private val approvalKeys: KisApprovalKeyProvider,
    private val urls: KisWebSocketUrls,
    private val mapper: JsonMapper,
    private val log: KisLog,
    private val listener: KisRealtimeListener,
    private val clock: Clock = Clock.systemUTC(),
) : AutoCloseable {
    private val lock = ReentrantLock()
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("kis-ws-retry").factory())
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
        .executor(Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("kis-ws-", 0).factory())).build()
    private var socket: WebSocket? = null
    private var approvalKey: String? = null
    private var failures = 0
    private var reconnectPlanned = false
    @Volatile private var closed = false
    @Volatile var lastFrameAt: Instant? = null
        private set
    val connected: Boolean get() = lock.withLock { socket != null }

    /** Grows by one with every new session, so a caller can tell which session a registration was sent on. */
    @Volatile var generation = 0L
        private set

    /** Sends a register / unregister request on the open session. False when none is open (nothing was sent). */
    fun send(tr: KisRealtimeTr, trKey: String, register: Boolean): Boolean = lock.withLock {
        if (closed) return false
        val ws = socket ?: return false
        val key = approvalKey ?: return false
        return try {
            ws.sendText(KisRealtimeProtocol.request(mapper, key, tr, trKey, register), true).get(5, TimeUnit.SECONDS)
            log.realtime(environment, if (register) "ws.subscribe.sent" else "ws.unsubscribe.sent", "started", tr.trId, trKey)
            true
        } catch (exception: Exception) {
            if (exception is InterruptedException) Thread.currentThread().interrupt()
            dropLocked(ws, "SEND_FAILED")
            false
        }
    }

    /**
     * Connects now when there is something to receive. Safe to call repeatedly: while a retry is planned this waits for it,
     * so callers cannot skip the backoff (security review 3, S-10).
     */
    fun ensureConnected(): Boolean = lock.withLock { !closed && (socket ?: if (reconnectPlanned) null else connectLocked()) != null }

    private fun connectLocked(): WebSocket? {
        val target = urls.forEnvironment(environment)
        return try {
            approvalKey = approvalKeys.approvalKey(environment, credentials())
            log.realtime(environment, "ws.connect", "started", target = target)
            val ws = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5)).buildAsync(URI.create(target), Receiver()).get(10, TimeUnit.SECONDS)
            socket = ws
            generation++
            failures = 0
            lastFrameAt = clock.instant()
            log.realtime(environment, "ws.connect", "success", target = target)
            // Listener calls run on the single retry thread, never under this lock (the listener takes its own lock).
            scheduler.execute { listener.connected() }
            ws
        } catch (exception: Exception) {
            if (exception is InterruptedException) Thread.currentThread().interrupt()
            val reason = (exception as? KisFailure)?.kind?.name ?: "CONNECT_FAILED"
            log.realtime(environment, "ws.connect", "failed", target = target, reason = reason)
            planReconnectLocked()
            null
        }
    }

    private fun dropLocked(ws: WebSocket, reason: String) {
        if (socket !== ws) return
        socket = null
        ws.abort()
        log.realtime(environment, "ws.disconnected", "dropped", reason = reason)
        scheduler.execute { listener.disconnected(reason) }
        planReconnectLocked()
    }

    /** 1s, 2s, 4s … at most 60s, ±20% (06 6-10-5). */
    private fun planReconnectLocked() {
        if (closed || reconnectPlanned) return
        reconnectPlanned = true
        val base = minOf(60_000L, 1_000L shl minOf(failures, 6))
        failures++
        // A key the server keeps refusing is not reused forever: after three failed tries the next connect asks for a new one.
        if (failures % 3 == 0) approvalKeys.forget()
        val delay = (base * Random.nextDouble(0.8, 1.2)).toLong()
        log.realtime(environment, "ws.reconnect.planned", "retry", reason = "DELAY_MS_$delay", count = failures)
        scheduler.schedule({
            lock.withLock { reconnectPlanned = false; if (!closed && socket == null) connectLocked() }
        }, delay, TimeUnit.MILLISECONDS)
    }

    override fun close() {
        closed = true
        lock.withLock { socket?.sendClose(WebSocket.NORMAL_CLOSURE, "bye"); socket = null }
        scheduler.shutdownNow()
        http.close()
    }

    private inner class Receiver : WebSocket.Listener {
        private val buffer = StringBuilder()

        override fun onOpen(webSocket: WebSocket) = webSocket.request(1)

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            buffer.append(data)
            if (last) {
                val text = buffer.toString()
                buffer.setLength(0)
                lastFrameAt = clock.instant()
                when (val frame = KisRealtimeProtocol.parse(mapper, text)) {
                    is KisWsFrame.PingPong -> webSocket.sendPong(ByteBuffer.wrap(frame.raw.toByteArray()))
                    else -> listener.frame(frame)
                }
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String?): CompletionStage<*>? {
            lock.withLock { dropLocked(webSocket, "CLOSED_$statusCode") }
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            lock.withLock { dropLocked(webSocket, error.javaClass.simpleName) }
        }
    }
}
