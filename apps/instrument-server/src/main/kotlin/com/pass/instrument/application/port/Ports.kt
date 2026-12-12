package com.pass.instrument.application.port

import com.pass.contracts.event.CalendarPayload
import com.pass.contracts.event.FxPayload
import com.pass.contracts.event.InstrumentPayload
import com.pass.instrument.domain.FxRate
import com.pass.instrument.domain.Instrument
import com.pass.instrument.domain.PriceLimitRule
import com.pass.instrument.domain.SessionTemplate
import com.pass.instrument.domain.TickSizeRule
import com.pass.instrument.domain.TradingDay
import com.pass.instrument.domain.TradingSession
import java.time.LocalDate

/** MySQL `instrument` schema: the right answer for every piece of reference data. */
interface InstrumentStore {
    fun find(exchange: String, symbol: String): Instrument?
    fun save(instrument: Instrument): Instrument
    fun nextIds(count: Int): LongRange

    /** MySQL prefix search, used when Elasticsearch is down (03 6.4). */
    fun prefixSearch(query: String, market: String?, limit: Int): List<Instrument>

    /** Keyset pages by ID for snapshots and re-indexing. */
    fun page(afterId: Long, limit: Int): List<Instrument>

    /** Listed instruments of one exchange (19-d: the Upbit pairs to compare with Upbit's list). */
    fun listed(exchange: String): List<Instrument>
}

/** One KRW pair as Upbit lists it now (19-d, broker-upbit `GET /internal/v1/broker/markets/CRYPTO`). */
data class CryptoPair(val symbol: String, val nameKo: String, val nameEn: String?, val warning: Boolean, val cautions: List<String>)

/** Upbit's current pair list. Throws when it could not be read: a failed read must never delist anything. */
fun interface CryptoPairSource {
    fun pairs(): List<CryptoPair>
}

interface CalendarStore {
    fun day(market: String, date: LocalDate): TradingDay?
    fun days(market: String, from: LocalDate, to: LocalDate): List<TradingDay>
    fun save(day: TradingDay): TradingDay
    fun templates(market: String): List<SessionTemplate>
    fun sessions(market: String, from: LocalDate, to: LocalDate): List<TradingSession>
    fun replaceSessions(market: String, date: LocalDate, sessions: List<TradingSession>)
}

interface RuleStore {
    fun tickRules(exchange: String, instrumentType: String): List<TickSizeRule>
    fun priceLimitRules(exchange: String): List<PriceLimitRule>
}

interface FxStore {
    fun find(pair: String, date: LocalDate, kind: String): FxRate?
    fun latest(pair: String): FxRate?
    fun save(rate: FxRate): FxRate
}

/** One search hit, already in the screen's shape. */
data class SearchHit(val instrumentId: Long, val market: String, val exchange: String, val symbol: String, val nameKo: String,
                     val nameEn: String?, val type: String, val listed: Boolean)

/** Elasticsearch: a copy for searching only. Failures never break a write; the reindex command repairs it. */
interface SearchIndex {
    fun search(query: String, market: String?, limit: Int): List<SearchHit>
    fun index(instruments: List<Instrument>)
}

/** Redis copies (03 5장 instrument). Lost keys are simply read again from MySQL. */
interface ReferenceCache {
    fun instrument(exchange: String, symbol: String): InstrumentPayload?
    fun putInstrument(payload: InstrumentPayload)
    fun fx(pair: String): FxPayload?
    fun putFx(payload: FxPayload)
    fun evictInstrument(exchange: String, symbol: String)
    fun evictFx(pair: String)
}

/** `instrument.updated` rows in the outbox, in the caller's transaction (03 7.3, 8장). */
interface ReferenceEvents {
    fun instrument(payload: InstrumentPayload, version: Long)
    fun calendar(payload: CalendarPayload, version: Long)
    fun fx(payload: FxPayload, version: Long)
}

/** Runs [action] once the current transaction has committed (or now, without one). */
interface AfterCommit {
    fun run(action: () -> Unit)
}

/** "Make sure the search index exists"; failing to is not fatal (search falls back to MySQL). */
fun interface SearchSetup {
    fun ensure()
}
