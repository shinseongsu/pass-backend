package com.pass.trade.infrastructure.instrument

import com.pass.contracts.internal.instrument.InstrumentOrderRules
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import com.pass.trade.application.port.InstrumentTypes

/**
 * The instrument's type from instrument-server's order rules (`/internal/v1/instruments/{exchange}/{symbol}/order-rules`,
 * 03 6.5; instrument already lets trade-server read it). B5: broker-virtual picks its rates by this type. Any failure is
 * null, never an error: the order goes on with the market's default rates, and risk refuses unknown instruments anyway.
 */
class InstrumentTypeClient(private val instrument: InternalClient) : InstrumentTypes {
    override fun typeOf(exchange: String, symbol: String): String? = try {
        instrument.get<InstrumentOrderRules>("/internal/v1/instruments/$exchange/$symbol/order-rules").type.takeIf { TYPE.matches(it) }
    } catch (_: RuntimeException) {
        null
    }

    private companion object {
        /** The shape broker-virtual accepts; anything else is left out rather than refused there. */
        val TYPE = Regex("[A-Z]{1,16}")
    }
}
