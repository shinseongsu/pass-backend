package com.pass.insight.infrastructure.clients

import com.pass.contracts.event.InstrumentPayload
import com.pass.insight.application.port.Instruments
import com.pass.insight.application.port.ListedStock
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.get
import org.springframework.stereotype.Component

/** instrument's `GET /internal/v1/instruments/listed?market=` (17단계, allow list: insight-server only). */
@Component
class InstrumentClient(private val clients: InternalClients) : Instruments {
    data class Listed(val instruments: List<InstrumentPayload> = emptyList())

    override fun listed(market: String): List<ListedStock> =
        clients.forTarget("instrument-server").get<Listed>("/internal/v1/instruments/listed", mapOf("market" to market)).instruments
            .filter { it.listed }.map { ListedStock(it.market, it.exchange, it.symbol, it.nameKo, it.nameEn) }
}
