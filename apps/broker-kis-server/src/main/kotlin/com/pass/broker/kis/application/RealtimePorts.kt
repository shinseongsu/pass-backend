package com.pass.broker.kis.application

import com.pass.broker.kis.domain.RealtimeChannel
import com.pass.contracts.event.BrokerHealthPayload
import com.pass.contracts.event.BrokerQuotePayload
import java.time.Instant

/** What the realtime connection tells the application. Called on the socket thread: return quickly. */
interface RealtimeSink {
    fun connected()

    fun disconnected(reason: String)

    /** The broker's answer to one register / unregister request. [code] is the broker message code when present. */
    fun answered(channel: RealtimeChannel, symbol: String, ok: Boolean, unsubscribed: Boolean, code: String?)

    /** One trade or order book already in the shared `broker.quote` shape (delivery STREAM). */
    fun received(payload: BrokerQuotePayload)
}

/** The broker's realtime connection (KIS WebSocket for kr-demo). */
interface RealtimeConnection {
    val connected: Boolean
    val lastFrameAt: Instant?

    /** Grows with every new session; a registration sent on an older one must be sent again. */
    val generation: Long

    /** "KIS" for the real paper server, "FAKE" when the paper address points at broker-fake-server. */
    val upstream: String

    fun attach(sink: RealtimeSink)

    /**
     * False when nothing was sent because no session is open; a connect is then started and [RealtimeSink.connected]
     * follows, where everything not sent on the new session is sent.
     */
    fun send(channel: RealtimeChannel, symbol: String, register: Boolean): Boolean
}

/** `broker.quote` and `broker.health` (06 7-1, 7-4). Fire and forget: a lost quote is replaced by the next one. */
interface BrokerEvents {
    fun quote(environment: String, payload: BrokerQuotePayload)

    fun health(environment: String, version: Long, payload: BrokerHealthPayload)
}
