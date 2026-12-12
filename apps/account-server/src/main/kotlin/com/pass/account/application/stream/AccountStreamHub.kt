package com.pass.account.application.stream

import com.pass.account.application.VirtualAccountService
import com.pass.account.application.copy.CopyLog
import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.Holding
import com.pass.support.internalapi.InternalClients
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import org.slf4j.MDC
import org.springframework.context.event.EventListener

/**
 * Account SSE (03 6.2). One stream = one user's one account. On open and after every balance change it sends `snapshot`
 * (the balance answer, read the same way as the screen: `read-mode`), `order` after an order event, `valuation` from
 * `market.quote` (the latest value per symbol, at most once a second), `status` (LIVE / STALE) and `heartbeat` every 15 s.
 * No `Last-Event-ID` resume: a reconnect starts again with `snapshot`. Streams are in memory (one account-server now).
 * 02 5.1: at most [maxPerUser] streams per user; the oldest is closed for a new one.
 */
class AccountStreamHub(
    private val accounts: VirtualAccountService,
    private val clock: Clock,
    private val log: CopyLog,
    private val maxPerUser: Int = 6,
) {
    private class Stream(val userId: String, val accountId: String, val order: Long, val channel: AccountStreamChannel) {
        @Volatile var market: String? = null
        @Volatile var holdings: Map<String, Holding> = emptyMap()
        val pending = LinkedHashMap<String, Map<String, Any?>>()
    }

    private val streams = ConcurrentHashMap.newKeySet<Stream>()
    private val opened = AtomicLong()

    /** Checks the account is the user's (404 otherwise, thrown before anything is sent), then registers and sends `snapshot`. */
    fun open(userId: String, accountId: String, channel: AccountStreamChannel) {
        val balance = accounts.balance(userId, accountId)
        val stream = Stream(userId, accountId, opened.incrementAndGet(), channel)
        synchronized(streams) {
            val mine = streams.filter { it.userId == userId }.sortedBy { it.order }
            mine.take((mine.size - maxPerUser + 1).coerceAtLeast(0)).forEach { close(it, "evicted") }
            streams += stream
        }
        log.info("account.sse.open", "accountId" to accountId, "subscribers" to streams.size)
        synchronized(stream) { snapshot(stream, balance) }
    }

    fun count(): Int = streams.size

    /** True when some open stream holds [symbol] of [market]: lets the quote listener skip the rest cheaply. */
    fun watching(market: String, symbol: String): Boolean = streams.any { it.market == market && symbol in it.holdings }

    @EventListener
    fun changed(change: CopyChanged) = streams.filter { it.userId == change.userId && it.accountId == change.accountId }.forEach { stream ->
        synchronized(stream) {
            when (change.kind) {
                CopyChanged.Kind.ORDER -> send(stream, "order", mapOf("orderId" to change.orderId, "status" to change.status))
                CopyChanged.Kind.STALE -> send(stream, "status", mapOf("status" to "STALE"))
                // Off a request thread (Kafka, jobs): the owner goes in MDC so a DIRECT/COMPARE read is signed as that user.
                CopyChanged.Kind.BALANCE -> runCatching { MDC.putCloseable(USER_MDC, stream.userId).use { accounts.balance(stream.userId, stream.accountId) } }
                    .onSuccess { snapshot(stream, it) }
                    .onFailure { log.warn("account.sse.snapshot-failed", "accountId" to stream.accountId, "errorClass" to it.javaClass.simpleName) }
            }
        }
    }

    fun quote(quote: StreamQuote) = streams.filter { it.market == quote.market }.forEach { stream ->
        val holding = stream.holdings[quote.symbol] ?: return@forEach
        val valuation = quote.price * holding.quantity
        val profit = holding.purchaseAmount?.let { valuation - it }
        val rate = profit?.let { p -> holding.purchaseAmount?.takeIf { it.signum() != 0 }?.let { p.multiply(HUNDRED).divide(it, 2, RoundingMode.HALF_UP) } }
        synchronized(stream) {
            stream.pending[quote.symbol] = mapOf("symbol" to quote.symbol, "currentPrice" to quote.price.plain(), "valuation" to valuation.plain(),
                "profit" to profit?.plain(), "profitRate" to rate?.plain(), "priceChangeRate" to quote.changeRate?.plain(),
                "priceStatus" to if (quote.shared) null else "OWNER_ONLY", "tradedAt" to quote.tradedAt.toString())
        }
    }

    /** Every second: the latest valuation per symbol (03 6.2 "종목당 1초에 최대 1번"). */
    fun flush() = streams.forEach { stream ->
        synchronized(stream) {
            val batch = stream.pending.values.toList()
            stream.pending.clear()
            batch.forEach { send(stream, "valuation", it) }
        }
    }

    /** Every 15 s; also finds streams whose client went away. */
    fun heartbeat() = streams.forEach { stream -> synchronized(stream) { send(stream, "heartbeat", mapOf("at" to clock.instant().toString())) } }

    /** Called by presentation when the response completes, times out or fails. */
    fun disconnected(channel: AccountStreamChannel) = streams.filter { it.channel === channel }.forEach { close(it, "closed") }

    private fun snapshot(stream: Stream, balance: AccountSnapshot) {
        stream.market = balance.environment.market.name
        stream.holdings = balance.holdings.associateBy { it.symbol }
        stream.pending.clear()
        if (send(stream, "snapshot", balance)) send(stream, "status", mapOf("status" to "LIVE"))
    }

    private fun send(stream: Stream, event: String, data: Any): Boolean {
        if (stream.channel.send(event, data)) return true
        close(stream, "lost")
        return false
    }

    private fun close(stream: Stream, why: String) {
        if (!streams.remove(stream)) return
        stream.channel.close()
        log.info("account.sse.close", "accountId" to stream.accountId, "reason" to why, "subscribers" to streams.size)
    }

    private fun BigDecimal.plain(): String = stripTrailingZeros().toPlainString()

    private companion object {
        val HUNDRED = BigDecimal(100)
        const val USER_MDC = InternalClients.USER_ID_MDC_KEY
    }
}
