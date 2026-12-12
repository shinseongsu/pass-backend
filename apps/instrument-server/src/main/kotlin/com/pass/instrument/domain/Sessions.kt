package com.pass.instrument.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * A session in local wall-clock time (03 4.2). Code holds no clock times; they live in `session_template`.
 * Read with plain SQL as text: the JPA "times are UTC" setting would shift a wall-clock TIME by the JVM's zone.
 */
data class SessionTemplate(
    val market: String,
    val session: String,
    val effectiveFrom: LocalDate,
    val timeZone: String,
    val localStart: LocalTime,
    val localEnd: LocalTime,
    val earlyCloseEnd: LocalTime?,
    /** First day the session no longer runs (exclusive); null = still running. E.g. KRX single-price until 2026-09-14. */
    val effectiveTo: LocalDate? = null,
)

data class SessionTime(val session: String, val opensAt: Instant, val closesAt: Instant, val dst: Boolean)

/**
 * Turns local session times into UTC for one date with the JDK time zone rules, so the US daylight-saving switch
 * (March, November) needs no special code: each date is converted on its own (03 4.2).
 */
object SessionSchedule {
    fun of(templates: List<SessionTemplate>, market: CalendarMarket, date: LocalDate, earlyClose: Boolean): List<SessionTime> =
        templates.filter { it.market == market.name && !it.effectiveFrom.isAfter(date) && (it.effectiveTo == null || date.isBefore(it.effectiveTo)) }
            .groupBy { it.session }
            .map { (_, versions) -> versions.maxBy { it.effectiveFrom } }
            .map { template ->
                val zone = ZoneId.of(template.timeZone)
                val end = if (earlyClose && template.earlyCloseEnd != null) template.earlyCloseEnd else template.localEnd
                val opens = ZonedDateTime.of(date, template.localStart, zone)
                SessionTime(template.session, opens.toInstant(), ZonedDateTime.of(date, end, zone).toInstant(),
                    zone.rules.isDaylightSavings(opens.toInstant()))
            }
            .sortedBy { it.opensAt }
}

@Embeddable
data class TradingSessionId(
    @Column(name = "market") val market: String,
    @Column(name = "trade_date") val tradeDate: LocalDate,
    @Column(name = "session") val session: String,
) : Serializable

/** The UTC sessions of one day, written whenever the day changes. Other servers read only this (4.2). */
@Entity
@Table(name = "trading_session")
class TradingSession(
    @EmbeddedId val id: TradingSessionId,
    @Column(name = "opens_at") var opensAt: Instant,
    @Column(name = "closes_at") var closesAt: Instant,
    var dst: Boolean,
) : AuditedEntity() {
    var version: Long = 0
        protected set
}
