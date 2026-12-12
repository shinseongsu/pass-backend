package com.pass.contracts.event

import com.fasterxml.jackson.annotation.JsonFormat
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * `instrument.updated` (03-조회-계좌-종목.md 7.3): compacted, key `{kind}:{natural key}`, latest value per key.
 * Reference data has no investment environment, so envelopes carry `environment = null`.
 */
object InstrumentTopics {
    const val UPDATED = "instrument.updated"

    fun instrumentKey(exchange: String, symbol: String) = "INSTRUMENT:$exchange:$symbol"
    fun tickRuleKey(exchange: String, instrumentType: String) = "TICK_RULE:$exchange:$instrumentType"
    fun calendarKey(market: String, date: LocalDate) = "CALENDAR:$market:$date"
    fun fxKey(pair: String) = "FX:$pair"
}

object InstrumentEventTypes {
    const val INSTRUMENT_UPSERTED = "instrument.instrument.upserted"
    const val TICK_RULE_REPLACED = "instrument.tick-rule.replaced"
    const val CALENDAR_UPSERTED = "instrument.calendar.upserted"
    const val FX_UPDATED = "instrument.fx.updated"
}

/** Delisting is `listed = false`, never a tombstone. */
data class InstrumentPayload(
    val instrumentId: Long,
    val market: String,
    val exchange: String,
    val symbol: String,
    val stdCode: String?,
    val nameKo: String,
    val nameEn: String?,
    val type: String,
    val currency: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val buyUnitQty: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val sellUnitQty: BigDecimal?,
    val listed: Boolean,
    val tradingHalted: Boolean,
    val delistedOn: LocalDate?,
    /** 19-d C-9: Upbit 유의 종목 (`market_event.warning`). Orders still go through; the screen warns. */
    val warning: Boolean = false,
    /** 19-d C-9: Upbit 주의 종목 kinds that are on (`market_event.caution`, e.g. `PRICE_FLUCTUATIONS`). */
    val cautions: List<String> = emptyList(),
)

/** The whole tick table of one exchange and instrument type in one message. `to = null` means "and above". */
data class TickRulePayload(val exchange: String, val instrumentType: String, val effectiveFrom: LocalDate, val bands: List<TickBand>)

data class TickBand(
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val from: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val to: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val tick: BigDecimal,
)

/** One market day. Session times are UTC. */
data class CalendarPayload(
    val market: String,
    val tradeDate: LocalDate,
    val tradingDay: Boolean,
    val openDay: Boolean,
    val settlementDay: Boolean,
    val earlyClose: Boolean,
    val sessions: List<SessionPayload>,
    val dst: Boolean,
)

data class SessionPayload(val session: String, val opensAt: Instant, val closesAt: Instant)

data class FxPayload(
    val pair: String,
    val rateDate: LocalDate,
    val kind: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val rate: BigDecimal,
    val source: String,
    val observedAt: Instant,
)
