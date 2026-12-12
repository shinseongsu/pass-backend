package com.pass.instrument.infrastructure.persistence

import com.pass.instrument.domain.FxRate
import com.pass.instrument.domain.FxRateId
import com.pass.instrument.domain.Instrument
import com.pass.instrument.domain.MarketDate
import com.pass.instrument.domain.PriceLimitRule
import com.pass.instrument.domain.TickSizeRule
import com.pass.instrument.domain.TradingDay
import com.pass.instrument.domain.TradingSession
import com.pass.instrument.domain.TradingSessionId
import java.time.LocalDate
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface InstrumentRepository : JpaRepository<Instrument, Long> {
    fun findByExchangeAndSymbol(exchange: String, symbol: String): Instrument?

    fun findByExchangeAndListedTrueOrderBySymbol(exchange: String): List<Instrument>
}

interface TradingDayRepository : JpaRepository<TradingDay, MarketDate> {
    fun findByIdMarketAndIdTradeDateBetweenOrderByIdTradeDate(market: String, from: LocalDate, to: LocalDate): List<TradingDay>
}

interface TradingSessionRepository : JpaRepository<TradingSession, TradingSessionId> {
    fun findByIdMarketAndIdTradeDateBetween(market: String, from: LocalDate, to: LocalDate): List<TradingSession>

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM TradingSession s WHERE s.id.market = :market AND s.id.tradeDate = :date")
    fun deleteDay(market: String, date: LocalDate): Int
}

interface TickSizeRuleRepository : JpaRepository<TickSizeRule, Long> {
    fun findByExchangeAndInstrumentType(exchange: String, instrumentType: String): List<TickSizeRule>
}

interface PriceLimitRuleRepository : JpaRepository<PriceLimitRule, Long> {
    fun findByExchange(exchange: String): List<PriceLimitRule>
}

interface FxRateRepository : JpaRepository<FxRate, FxRateId> {
    fun findFirstByIdPairOrderByIdRateDateDescObservedAtDesc(pair: String): FxRate?
}
