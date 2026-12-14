package com.pass.corporateaction.infrastructure.clients

import com.pass.contracts.internal.broker.CorporateActionApplyRequest
import com.pass.contracts.internal.broker.CorporateActionApplyResult
import com.pass.contracts.internal.broker.HeldSymbolsResponse
import com.pass.core.Market
import com.pass.corporateaction.application.port.TradingCalendar
import com.pass.corporateaction.application.port.VirtualLedger
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.get
import com.pass.support.internalapi.post
import java.time.LocalDate
import org.springframework.stereotype.Component

/** broker-virtual's 권리 API (09 6.2, allow list: corporate-action-server only). Signed without a user: it is about every account. */
@Component
class BrokerVirtualLedger(private val clients: InternalClients) : VirtualLedger {
    private val broker get() = clients.forTarget("broker-virtual-server")

    override fun heldSymbols(market: Market): List<String> =
        broker.get<HeldSymbolsResponse>("/internal/v1/broker/corporate-actions/held-symbols", mapOf("market" to market.name)).symbols

    override fun apply(request: CorporateActionApplyRequest): CorporateActionApplyResult =
        broker.post<CorporateActionApplyResult>("/internal/v1/broker/corporate-actions/apply", request)
}

/** instrument's `/internal/v1/calendar/days` (07 D4 배당락일). Markets: DOMESTIC, US (instrument's name for OVERSEAS). */
@Component
class InstrumentTradingCalendar(private val clients: InternalClients) : TradingCalendar {
    data class Day(val tradeDate: LocalDate, val tradingDay: Boolean)
    data class Days(val days: List<Day> = emptyList())

    override fun days(market: Market, from: LocalDate, to: LocalDate): Map<LocalDate, Boolean> {
        val name = if (market == Market.DOMESTIC) "DOMESTIC" else "US"
        return clients.forTarget("instrument-server").get<Days>("/internal/v1/calendar/days",
            mapOf("market" to name, "from" to from.toString(), "to" to to.toString())).days.associate { it.tradeDate to it.tradingDay }
    }
}
