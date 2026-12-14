package com.pass.insight.application

import com.pass.insight.application.port.Instruments
import com.pass.insight.application.port.ListedStock
import com.pass.insight.domain.StockRef
import java.time.Clock
import java.time.Instant
import org.springframework.stereotype.Component

/** A stock as the screens show it: name and exchange from instrument (null when instrument does not list it now). */
data class StockLabel(val market: String, val symbol: String, val exchange: String?, val name: String?)

/** instrument's listed stocks of both markets, kept 10 minutes in memory, for names and exchanges in answers. */
@Component
class StockDirectory(private val instruments: Instruments, private val clock: Clock) {
    @Volatile private var cached: Pair<Instant, Map<String, ListedStock>> = Instant.EPOCH to emptyMap()

    fun label(stock: StockRef): StockLabel = all()[stock.key()].let { StockLabel(stock.market, stock.symbol, it?.exchange, it?.nameKo) }

    fun name(market: String, symbol: String): String? = all()["$market:$symbol"]?.nameKo

    private fun all(): Map<String, ListedStock> {
        val (at, stocks) = cached
        if (stocks.isNotEmpty() && at.isAfter(clock.instant().minusSeconds(600))) return stocks
        val fresh = runCatching { (instruments.listed("DOMESTIC") + instruments.listed("OVERSEAS")).associateBy { "${it.market}:${it.symbol}" } }
            .getOrElse { return stocks }
        cached = clock.instant() to fresh
        return fresh
    }
}
