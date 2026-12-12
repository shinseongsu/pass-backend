package com.pass.account.infrastructure.instrument

import com.pass.account.application.port.FxRates
import com.pass.account.application.port.TradingDays
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import java.math.BigDecimal

/**
 * instrument-server for the end-of-day run (03 9.3): today's trading-day flag (`/internal/v1/calendar/now`) and the latest
 * rate (`/internal/v1/fx/latest`). Asked once per run, not cached; any failure is "could not ask" (null) and the run waits
 * for the next minute instead of guessing a holiday.
 */
class InstrumentReference(private val instrument: InternalClient) : TradingDays, FxRates {
    data class Now(val market: String = "", val tradingDay: Boolean = false, val session: String? = null)
    data class Fx(val pair: String = "", val rate: BigDecimal? = null)

    override fun isTradingDay(market: String): Boolean? = runCatching {
        instrument.get<Now>("/internal/v1/calendar/now", mapOf("market" to if (market == "OVERSEAS") "US" else market)).tradingDay
    }.getOrNull()

    override fun krwPer(currency: String): BigDecimal? = runCatching {
        instrument.get<Fx>("/internal/v1/fx/latest", mapOf("pair" to "${currency}KRW")).rate?.takeIf { it.signum() > 0 }
    }.getOrNull()
}
