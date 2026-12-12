package com.pass.instrument.infrastructure.persistence

import com.pass.instrument.application.port.CalendarStore
import com.pass.instrument.application.port.FxStore
import com.pass.instrument.application.port.InstrumentStore
import com.pass.instrument.application.port.RuleStore
import com.pass.instrument.domain.FxRate
import com.pass.instrument.domain.FxRateId
import com.pass.instrument.domain.Instrument
import com.pass.instrument.domain.MarketDate
import com.pass.instrument.domain.QInstrument
import com.pass.instrument.domain.SessionTemplate
import com.pass.instrument.domain.TradingDay
import com.pass.instrument.domain.TradingSession
import com.querydsl.jpa.impl.JPAQueryFactory
import java.time.LocalDate
import java.time.LocalTime
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

@Repository
class JpaInstrumentStore(
    private val instruments: InstrumentRepository,
    private val queries: JPAQueryFactory,
    private val jdbc: JdbcClient,
) : InstrumentStore {
    override fun find(exchange: String, symbol: String) = instruments.findByExchangeAndSymbol(exchange, symbol)

    override fun save(instrument: Instrument): Instrument = instruments.save(instrument)

    override fun listed(exchange: String): List<Instrument> = instruments.findByExchangeAndListedTrueOrderBySymbol(exchange)

    /**
     * Reserves [count] IDs in one statement. `LAST_INSERT_ID(expr)` makes MySQL remember the new value for this
     * connection only, so two servers loading at once never get the same block.
     */
    override fun nextIds(count: Int): LongRange {
        if (count == 0) return LongRange.EMPTY
        jdbc.sql("UPDATE id_block SET next_value = LAST_INSERT_ID(next_value + :n), updated_at = UTC_TIMESTAMP(6) WHERE name = 'instrument'")
            .param("n", count).update()
        val end = jdbc.sql("SELECT LAST_INSERT_ID()").query(Long::class.java).single()
        return (end - count) until end
    }

    // Database fallback for search (03 6.4): prefix match on code and names, listed instruments only.
    override fun prefixSearch(query: String, market: String?, limit: Int): List<Instrument> {
        val i = QInstrument.instrument
        // QueryDSL escapes % and _ in startsWith itself, so the query is passed as typed.
        val match = i.symbol.startsWith(query.uppercase()).or(i.nameKo.startsWith(query)).or(i.nameEn.startsWithIgnoreCase(query))
        return queries.selectFrom(i)
            // 19-d C-13: coin names are Upbit data; the public search never lists them (market-server gates the coin list).
            .where(match, i.listed.isTrue, i.market.ne(CRYPTO), market?.let { i.market.eq(it) })
            .orderBy(i.symbol.length().asc(), i.symbol.asc())
            .limit(limit.toLong())
            .fetch()
    }

    override fun page(afterId: Long, limit: Int): List<Instrument> {
        val i = QInstrument.instrument
        return queries.selectFrom(i).where(i.instrumentId.gt(afterId)).orderBy(i.instrumentId.asc()).limit(limit.toLong()).fetch()
    }
}

@Repository
class JpaCalendarStore(
    private val days: TradingDayRepository,
    private val sessions: TradingSessionRepository,
    private val jdbc: JdbcClient,
) : CalendarStore {
    override fun day(market: String, date: LocalDate): TradingDay? = days.findById(MarketDate(market, date)).orElse(null)

    override fun days(market: String, from: LocalDate, to: LocalDate) = days.findByIdMarketAndIdTradeDateBetweenOrderByIdTradeDate(market, from, to)

    override fun save(day: TradingDay): TradingDay = days.save(day)

    // TIME_FORMAT returns the wall-clock text as stored; no time-zone conversion can touch it.
    override fun templates(market: String): List<SessionTemplate> = jdbc.sql(
        """
        SELECT market, session, effective_from, effective_to, time_zone, TIME_FORMAT(local_start, '%H:%i:%s') AS local_start,
               TIME_FORMAT(local_end, '%H:%i:%s') AS local_end, TIME_FORMAT(early_close_end, '%H:%i:%s') AS early_close_end
        FROM session_template WHERE market = :market
        """.trimIndent(),
    ).param("market", market).query { rs, _ ->
        SessionTemplate(rs.getString("market"), rs.getString("session"), LocalDate.parse(rs.getString("effective_from")), rs.getString("time_zone"),
            LocalTime.parse(rs.getString("local_start")), LocalTime.parse(rs.getString("local_end")),
            rs.getString("early_close_end")?.let(LocalTime::parse), rs.getString("effective_to")?.let(LocalDate::parse))
    }.list()

    override fun sessions(market: String, from: LocalDate, to: LocalDate) = sessions.findByIdMarketAndIdTradeDateBetween(market, from, to)

    override fun replaceSessions(market: String, date: LocalDate, sessions: List<TradingSession>) {
        this.sessions.deleteDay(market, date)
        this.sessions.saveAll(sessions)
    }
}

@Repository
class JpaRuleStore(private val ticks: TickSizeRuleRepository, private val limits: PriceLimitRuleRepository) : RuleStore {
    override fun tickRules(exchange: String, instrumentType: String) = ticks.findByExchangeAndInstrumentType(exchange, instrumentType)

    override fun priceLimitRules(exchange: String) = limits.findByExchange(exchange)
}

@Repository
class JpaFxStore(private val rates: FxRateRepository) : FxStore {
    override fun find(pair: String, date: LocalDate, kind: String): FxRate? = rates.findById(FxRateId(pair, date, kind)).orElse(null)

    override fun latest(pair: String): FxRate? = rates.findFirstByIdPairOrderByIdRateDateDescObservedAtDesc(pair)

    override fun save(rate: FxRate): FxRate = rates.save(rate)
}

private const val CRYPTO = "CRYPTO"
