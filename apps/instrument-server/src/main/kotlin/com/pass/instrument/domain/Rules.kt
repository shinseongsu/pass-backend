package com.pass.instrument.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.io.Serializable
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** One price band of a tick table: `priceFrom` inclusive, `priceTo` exclusive (null = no upper end). */
@Entity
@Table(name = "tick_size_rule")
class TickSizeRule(
    @Id @Column(name = "rule_id") val ruleId: Long,
    val exchange: String,
    @Column(name = "instrument_type") val instrumentType: String,
    @Column(name = "price_from", precision = 30, scale = 8) val priceFrom: BigDecimal,
    @Column(name = "price_to", precision = 30, scale = 8) val priceTo: BigDecimal?,
    @Column(precision = 30, scale = 8) val tick: BigDecimal,
    @Column(name = "effective_from") val effectiveFrom: LocalDate,
    @Column(name = "effective_to") val effectiveTo: LocalDate?,
    val source: String,
    val version: Long,
) : AuditedEntity() {
    fun covers(date: LocalDate) = !effectiveFrom.isAfter(date) && effectiveTo.let { it == null || it.isAfter(date) }

    fun contains(price: BigDecimal) = price >= priceFrom && priceTo.let { it == null || price < it }
}

@Entity
@Table(name = "price_limit_rule")
class PriceLimitRule(
    @Id @Column(name = "rule_id") val ruleId: Long,
    val exchange: String,
    val kind: String,
    @Column(precision = 20, scale = 4) val rate: BigDecimal?,
    @Column(name = "effective_from") val effectiveFrom: LocalDate,
    @Column(name = "effective_to") val effectiveTo: LocalDate?,
    val version: Long,
) : AuditedEntity() {
    fun covers(date: LocalDate) = !effectiveFrom.isAfter(date) && effectiveTo.let { it == null || it.isAfter(date) }
}

@Embeddable
data class FxRateId(
    @Column(name = "pair", columnDefinition = "char(6)") val pair: String,
    @Column(name = "rate_date") val rateDate: LocalDate,
    @Column(name = "kind") val kind: String,
) : Serializable

/** An exchange rate (03 4.2 fx_rate). Typed in by hand until a confirmed KIS TR is enabled (14장). */
@Entity
@Table(name = "fx_rate")
class FxRate(@EmbeddedId val id: FxRateId) : AuditedEntity() {
    @Column(precision = 20, scale = 4) var rate: BigDecimal = BigDecimal.ZERO; protected set
    var source: String = ""; protected set
    @Column(name = "observed_at") var observedAt: Instant = Instant.EPOCH; protected set
    var version: Long = 0; protected set

    fun set(rate: BigDecimal, source: String, observedAt: Instant, isNew: Boolean): Boolean {
        if (!isNew && this.rate.compareTo(rate) == 0 && this.source == source) return false
        this.rate = rate
        this.source = source
        this.observedAt = observedAt
        if (!isNew) version += 1
        return true
    }
}
