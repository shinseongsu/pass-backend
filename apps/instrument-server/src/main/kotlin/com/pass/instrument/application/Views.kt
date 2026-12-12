package com.pass.instrument.application

import com.pass.contracts.event.CalendarPayload
import com.pass.contracts.event.FxPayload
import com.pass.contracts.event.InstrumentPayload
import com.pass.contracts.event.SessionPayload
import com.pass.instrument.domain.FxRate
import com.pass.instrument.domain.Instrument
import com.pass.instrument.domain.TradingDay
import com.pass.instrument.domain.TradingSession

/** An expected refusal with its HTTP status and code; the message is for people. */
class ReferenceFailure(val status: Int, val code: String, override val message: String) : RuntimeException(message, null, false, false)

internal fun Instrument.payload() = InstrumentPayload(instrumentId, market, exchange, symbol, stdCode, nameKo, nameEn, instrumentType,
    currency, buyUnitQty?.stripTrailingZeros()?.let { if (it.scale() < 0) it.setScale(0) else it },
    sellUnitQty?.stripTrailingZeros()?.let { if (it.scale() < 0) it.setScale(0) else it }, listed, tradingHalted, delistedOn, warning,
    cautions?.split(',')?.filter { it.isNotBlank() } ?: emptyList())

internal fun FxRate.payload() = FxPayload(id.pair, id.rateDate, id.kind, rate, source, observedAt)

internal fun TradingDay.payload(sessions: List<TradingSession>) = CalendarPayload(
    id.market, id.tradeDate, tradingDay, openDay, settlementDay, earlyClose,
    sessions.sortedBy { it.opensAt }.map { SessionPayload(it.id.session, it.opensAt, it.closesAt) },
    sessions.any { it.dst },
)
