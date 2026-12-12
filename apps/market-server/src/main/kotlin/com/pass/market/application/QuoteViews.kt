package com.pass.market.application

import com.pass.market.domain.OrderBook
import com.pass.market.domain.Quote

/** The quote fields the screen gets, over REST and SSE alike (04 6.2, 6.5). */
object QuoteViews {
    fun of(q: Quote, state: String? = null): Map<String, Any?> = linkedMapOf(
        "key" to q.key.id, "market" to q.key.market.name, "exchange" to q.key.exchange, "symbol" to q.key.symbol,
        "currency" to q.currency, "price" to q.price.toPlainString(), "prevClose" to q.prevClose?.toPlainString(),
        "change" to q.change?.toPlainString(), "changeRate" to q.changeRate?.toPlainString(), "open" to q.open?.toPlainString(),
        "high" to q.high?.toPlainString(), "low" to q.low?.toPlainString(), "volume" to q.volume?.toPlainString(),
        "tradedAt" to q.tradedAt?.toString(), "fetchedAt" to q.fetchedAt.toString(), "source" to q.source, "sourceId" to q.sourceId,
        "state" to (state ?: q.state ?: "LIVE"),
    )

    /** Order book fields, over REST and SSE alike (04 6.2, 6.5). Levels are `[price, quantity]` plain decimal strings. */
    fun of(book: OrderBook): Map<String, Any?> = linkedMapOf(
        // R-8: every event carries the same `key` (`OVERSEAS:NAS.AAPL`); `symbol` is the URL form (`NAS.AAPL`).
        "key" to book.key.id, "market" to book.key.market.name, "symbol" to book.key.id.substringAfter(':'), "source" to book.source,
        "sourceId" to book.sourceId, "tradedAt" to book.bookedAt.toString(),
        "asks" to book.asks.map { listOf(it.price.toPlainString(), it.quantity.toPlainString()) },
        "bids" to book.bids.map { listOf(it.price.toPlainString(), it.quantity.toPlainString()) },
    )
}
