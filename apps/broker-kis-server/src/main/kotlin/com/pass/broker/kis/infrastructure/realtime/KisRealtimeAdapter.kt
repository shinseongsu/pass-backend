package com.pass.broker.kis.infrastructure.realtime

import com.pass.broker.kis.application.RealtimeConnection
import com.pass.broker.kis.application.RealtimeSink
import com.pass.broker.kis.domain.RealtimeChannel
import com.pass.client.kis.KisLog
import com.pass.client.kis.KisRealtimeListener
import com.pass.client.kis.KisRealtimeRecords
import com.pass.client.kis.KisRealtimeSession
import com.pass.client.kis.KisRealtimeTr
import com.pass.client.kis.KisWsFrame
import com.pass.contracts.event.BrokerQuotePayload
import com.pass.contracts.event.PriceLevel
import com.pass.core.InvestEnvironment
import java.time.Clock
import java.time.Instant

/**
 * KIS WebSocket (kr-demo) as the application's [RealtimeConnection]. The only place realtime KIS field names become the
 * shared `broker.quote` shape (06 3장 "변환 위치 규칙"). Dropped frames are logged at most once a minute per reason.
 */
class KisRealtimeAdapter(
    sessionFactory: (KisRealtimeListener) -> KisRealtimeSession,
    override val upstream: String,
    private val log: KisLog,
    private val clock: Clock,
) : RealtimeConnection, KisRealtimeListener, AutoCloseable {
    private val session = sessionFactory(this)
    @Volatile private var sink: RealtimeSink? = null
    private val droppedLogged = java.util.concurrent.ConcurrentHashMap<String, Long>()

    override val connected: Boolean get() = session.connected
    override val lastFrameAt: Instant? get() = session.lastFrameAt
    override val generation: Long get() = session.generation

    override fun attach(sink: RealtimeSink) {
        this.sink = sink
    }

    override fun send(channel: RealtimeChannel, symbol: String, register: Boolean): Boolean {
        if (session.send(tr(channel), symbol, register)) return true
        if (register) session.ensureConnected()
        return false
    }

    override fun connected() {
        sink?.connected()
    }

    override fun disconnected(reason: String) {
        sink?.disconnected(reason)
    }

    override fun frame(frame: KisWsFrame) {
        val target = sink ?: return
        when (frame) {
            is KisWsFrame.Control -> {
                val tr = KisRealtimeTr.of(frame.trId) ?: return
                val symbol = frame.trKey ?: return
                if (!frame.ok) log.realtime(InvestEnvironment.KR_DEMO, "ws.subscribe.refused", "failed", tr.trId, symbol, brokerCode = frame.msgCode)
                target.answered(channel(tr), symbol, frame.ok, frame.unsubscribed, frame.msgCode)
            }
            is KisWsFrame.Data -> frame.records.forEach { record -> payload(frame.tr, record)?.let(target::received) ?: dropped("RECORD_INVALID", frame.tr.trId, null) }
            is KisWsFrame.Invalid -> dropped(frame.reason, frame.trId, frame.fieldCount)
            is KisWsFrame.PingPong -> Unit
        }
    }

    private fun payload(tr: KisRealtimeTr, record: Map<String, String>): BrokerQuotePayload? {
        val now = clock.instant()
        return when (tr) {
            KisRealtimeTr.DOMESTIC_TRADE -> KisRealtimeRecords.trade(record)?.let {
                BrokerQuotePayload("KIS", "DOMESTIC", "KRX", it.symbol, "STREAM", "PAPER", it.price, it.change, it.changeRate,
                    it.tradeVolume, it.accumulatedVolume, null, null, it.tradedAt, now, false, 0, it.open, it.high, it.low, it.tradeAmount)
            }
            KisRealtimeTr.DOMESTIC_ORDERBOOK -> KisRealtimeRecords.orderBook(record, KisRealtimeRecords.koreanToday(now))?.let { book ->
                BrokerQuotePayload("KIS", "DOMESTIC", "KRX", book.symbol, "STREAM", "PAPER", null, null, null, null, null,
                    book.asks.map { PriceLevel(it.price, it.quantity) }, book.bids.map { PriceLevel(it.price, it.quantity) },
                    book.bookedAt, now, false, 0)
            }
        }
    }

    private fun dropped(reason: String, trId: String?, count: Int?) {
        val now = clock.millis()
        if ((droppedLogged[reason] ?: 0) + 60_000 > now) return
        droppedLogged[reason] = now
        log.realtime(InvestEnvironment.KR_DEMO, "ws.frame_invalid", "dropped", trId, reason = reason, count = count)
    }

    override fun close() = session.close()

    private fun tr(channel: RealtimeChannel) = if (channel == RealtimeChannel.QUOTE) KisRealtimeTr.DOMESTIC_TRADE else KisRealtimeTr.DOMESTIC_ORDERBOOK

    private fun channel(tr: KisRealtimeTr) = if (tr == KisRealtimeTr.DOMESTIC_TRADE) RealtimeChannel.QUOTE else RealtimeChannel.ORDERBOOK
}
