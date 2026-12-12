package com.pass.broker.fake.presentation

import com.pass.broker.fake.application.FakeBrokerState
import com.pass.broker.fake.application.FakeRealtimeFrames
import com.pass.support.logging.field
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.PongMessage
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.config.annotation.EnableWebSocket
import org.springframework.web.socket.config.annotation.WebSocketConfigurer
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry
import org.springframework.web.socket.handler.TextWebSocketHandler
import tools.jackson.databind.json.JsonMapper

/**
 * KIS realtime imitation at `/tryitout` (06-증권사-연결.md 12-1): approval key check, register / unregister answers in the
 * B73 shape, one trade and one order book per second per subscription, and a PINGPONG every 10 seconds.
 */
@Configuration
@EnableWebSocket
@EnableScheduling
class FakeKisWebSocket(private val state: FakeBrokerState, private val mapper: JsonMapper) : TextWebSocketHandler(), WebSocketConfigurer {
    private val log = LoggerFactory.getLogger("fake.ws")
    private val sessions = ConcurrentHashMap<String, Pair<WebSocketSession, MutableSet<Pair<String, String>>>>()
    private val tick = AtomicLong()
    val pongs = AtomicLong()

    override fun registerWebSocketHandlers(registry: WebSocketHandlerRegistry) {
        registry.addHandler(this, "/tryitout")
    }

    override fun afterConnectionEstablished(session: WebSocketSession) {
        state.record("/tryitout")
        sessions[session.id] = session to ConcurrentHashMap.newKeySet()
    }

    override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
        sessions.remove(session.id)
    }

    override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
        val json = runCatching { mapper.readTree(message.payload) }.getOrNull() ?: return
        val header = json["header"]
        val input = json["body"]?.get("input")
        val trId = input?.get("tr_id")?.asString().orEmpty()
        val trKey = input?.get("tr_key")?.asString().orEmpty()
        val register = header?.get("tr_type")?.asString() == "1"
        val ok = state.isValidApproval(header?.get("approval_key")?.asString().orEmpty()) && trId in setOf(FakeRealtimeFrames.TRADE, FakeRealtimeFrames.ORDERBOOK)
        val subs = sessions[session.id]?.second ?: return
        if (ok) { if (register) subs.add(trId to trKey) else subs.remove(trId to trKey) }
        val msg = when { !ok -> "가짜 증권사: 구독 요청 오류"; register -> "SUBSCRIBE SUCCESS"; else -> "UNSUBSCRIBE SUCCESS" }
        send(session, mapper.writeValueAsString(mapOf(
            "header" to mapOf("tr_id" to trId, "tr_key" to trKey, "encrypt" to "N"),
            "body" to mapOf("rt_cd" to if (ok) "0" else "1", "msg_cd" to if (ok) "OPSP0000" else "FAKE0403", "msg1" to msg),
        )))
    }

    override fun handlePongMessage(session: WebSocketSession, message: PongMessage) {
        pongs.incrementAndGet()
    }

    @Scheduled(fixedRate = 1000)
    fun push() {
        val n = tick.incrementAndGet()
        val now = Instant.now()
        sessions.values.forEach { (session, subs) ->
            subs.forEach { (trId, symbol) ->
                send(session, if (trId == FakeRealtimeFrames.TRADE) FakeRealtimeFrames.trade(symbol, now, n) else FakeRealtimeFrames.orderBook(symbol, now, n))
            }
            if (n % 10 == 0L) send(session, """{"header":{"tr_id":"PINGPONG","datetime":"${now.epochSecond}"}}""")
        }
    }

    /** Closes every socket (control API), so broker-kis's reconnect can be watched. */
    fun disconnectAll(): Int = sessions.values.count { (session, _) -> runCatching { session.close(CloseStatus.SERVICE_RESTARTED) }.isSuccess }

    private fun send(session: WebSocketSession, text: String) {
        try {
            synchronized(session) { if (session.isOpen) session.sendMessage(TextMessage(text)) }
        } catch (exception: Exception) {
            log.atWarn().field("event", "fake.ws.send-failed").field("errorClass", exception.javaClass.simpleName).log("fake.ws.send-failed")
        }
    }
}
