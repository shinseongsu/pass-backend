package com.pass.instrument.application

import com.pass.contracts.event.TickBand
import com.pass.instrument.application.port.RuleStore
import com.pass.instrument.domain.Exchange
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class TickAnswer(val exchange: String, val instrumentType: String, val price: BigDecimal, val tick: BigDecimal, val source: String)

data class PriceLimitView(val kind: String, val rate: BigDecimal?)

/**
 * Tick size and price limit rules (03 4.2). risk keeps its own copy; this answers when it has none (6.5).
 * No default arguments on these methods: Kotlin runs them through a static helper that bypasses the
 * transaction proxy (and its fields), so "today" is passed in by the one-argument-shorter overloads instead.
 */
@Service
class TickService(private val rules: RuleStore, private val clock: Clock) {
    @Transactional(readOnly = true)
    fun tick(exchange: String, instrumentType: String, price: BigDecimal): TickAnswer = tick(exchange, instrumentType, price, today(exchange))

    @Transactional(readOnly = true)
    fun tick(exchange: String, instrumentType: String, price: BigDecimal, date: LocalDate): TickAnswer {
        val ex = Exchange.of(exchange) ?: throw ReferenceFailure(404, "EXCHANGE_UNKNOWN", "알 수 없는 거래소입니다.")
        if (price.signum() <= 0) throw ReferenceFailure(400, "PRICE_INVALID", "가격은 0보다 커야 합니다.")
        val rule = rules.tickRules(ex.name, instrumentType).filter { it.covers(date) }.firstOrNull { it.contains(price) }
            ?: throw ReferenceFailure(404, "TICK_RULE_MISSING", "이 종목 유형의 호가 단위 규칙이 없습니다.")
        return TickAnswer(ex.name, instrumentType, price, rule.tick.plain(), rule.source)
    }

    @Transactional(readOnly = true)
    fun bands(exchange: String, instrumentType: String): List<TickBand> = bands(exchange, instrumentType, today(exchange))

    @Transactional(readOnly = true)
    fun bands(exchange: String, instrumentType: String, date: LocalDate): List<TickBand> =
        rules.tickRules(exchange, instrumentType).filter { it.covers(date) }.sortedBy { it.priceFrom }
            .map { TickBand(it.priceFrom.plain(), it.priceTo?.plain(), it.tick.plain()) }

    /** The columns keep 8 decimals since 19-d; answer "1000" and "0.00000001", never "1000.00000000" or "1E+3". */
    private fun BigDecimal.plain(): BigDecimal = stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }

    /** The exchange's local date (C-11). Unknown exchanges fall through to the dated overload, which rejects them. */
    private fun today(exchange: String): LocalDate = Exchange.of(exchange)?.today(clock) ?: LocalDate.now(clock)

    @Transactional(readOnly = true)
    fun priceLimit(exchange: String): PriceLimitView? = priceLimit(exchange, today(exchange))

    @Transactional(readOnly = true)
    fun priceLimit(exchange: String, date: LocalDate): PriceLimitView? =
        rules.priceLimitRules(exchange).filter { it.covers(date) }.maxByOrNull { it.effectiveFrom }?.let { PriceLimitView(it.kind, it.rate) }
}
