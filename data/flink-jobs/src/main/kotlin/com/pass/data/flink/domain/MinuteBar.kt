package com.pass.data.flink.domain

import java.math.BigDecimal

/**
 * One minute of one symbol (08 7.3 market-bar-1m), built from quotes by their trade time. A plain class with a
 * no-argument constructor so Flink keeps it as a POJO in keyed state. Prices are text to keep every digit.
 */
class MinuteBar {
    var market: String = ""
    var symbol: String = ""
    var start: Long = 0
    var open: String = "0"
    var high: String = "0"
    var low: String = "0"
    var close: String = "0"
    var volume: String = "0"
    var ticks: Int = 0
    var source: String = ""
    var visibility: String = ""
    var changed: Boolean = false

    fun add(quote: Quote) {
        val price = quote.price
        if (ticks == 0) {
            open = price.toPlainString(); high = open; low = open
        } else {
            if (price > BigDecimal(high)) high = price.toPlainString()
            if (price < BigDecimal(low)) low = price.toPlainString()
        }
        close = price.toPlainString()
        volume = (BigDecimal(volume) + quote.tradeVolume).toPlainString()
        ticks += 1
        source = quote.source
        // A bar with any quote that may not be shared is not shared (08 4.2-1).
        visibility = if (ticks == 1 || visibility == SHARED) quote.visibility else visibility
        changed = true
    }

    companion object {
        const val MINUTE = 60_000L
        const val SHARED = "SHARED"

        fun startOf(at: Long): Long = Math.floorDiv(at, MINUTE) * MINUTE

        fun of(quote: Quote): MinuteBar = MinuteBar().also {
            it.market = quote.market; it.symbol = quote.symbol; it.start = startOf(quote.tradedAt)
        }
    }
}

/**
 * Where a quote goes (08 7.3): into the current minute, the minute just before (a late quote, accepted up to
 * [LATE] after that minute ended), or nowhere (too late, dropped). A quote of a later minute closes the current one.
 */
object BarRules {
    const val LATE = 10_000L

    enum class Slot { CURRENT, PREVIOUS, NEXT, TOO_LATE }

    fun slot(current: MinuteBar?, quote: Quote, now: Long): Slot {
        val start = MinuteBar.startOf(quote.tradedAt)
        return when {
            current == null || start > current.start -> Slot.NEXT
            start == current.start -> Slot.CURRENT
            start == current.start - MinuteBar.MINUTE && now <= current.start + LATE -> Slot.PREVIOUS
            else -> Slot.TOO_LATE
        }
    }
}
