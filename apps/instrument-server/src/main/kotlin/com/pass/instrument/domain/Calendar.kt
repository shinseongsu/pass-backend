package com.pass.instrument.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.io.Serializable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

/** Calendar markets (03 4.2 trading_day): the local date and time zone of each. */
enum class CalendarMarket(val zone: ZoneId) {
    DOMESTIC(ZoneId.of("Asia/Seoul")), US(ZoneId.of("America/New_York"));

    companion object {
        fun of(value: String): CalendarMarket? = entries.firstOrNull { it.name == value.trim().uppercase() }
    }
}

@Embeddable
data class MarketDate(@Column(name = "market") val market: String, @Column(name = "trade_date") val tradeDate: LocalDate) : Serializable

/** One local day of one market. WEEKDAY rows are generated (weekends closed); holidays are typed in as MANUAL. */
@Entity
@Table(name = "trading_day")
class TradingDay(@EmbeddedId val id: MarketDate) : AuditedEntity() {
    @Column(name = "business_day") var businessDay: Boolean = false; protected set
    @Column(name = "trading_day") var tradingDay: Boolean = false; protected set
    @Column(name = "open_day") var openDay: Boolean = false; protected set
    @Column(name = "settlement_day") var settlementDay: Boolean = false; protected set
    @Column(name = "early_close") var earlyClose: Boolean = false; protected set
    var source: String = ""; protected set
    var version: Long = 0; protected set

    fun set(flags: DayFlags, source: String, isNew: Boolean): Boolean {
        val same = businessDay == flags.businessDay && tradingDay == flags.tradingDay && openDay == flags.openDay &&
            settlementDay == flags.settlementDay && earlyClose == flags.earlyClose && this.source == source
        if (!isNew && same) return false
        businessDay = flags.businessDay
        tradingDay = flags.tradingDay
        openDay = flags.openDay
        settlementDay = flags.settlementDay
        earlyClose = flags.earlyClose
        this.source = source
        if (!isNew) version += 1
        return true
    }
}

data class DayFlags(val businessDay: Boolean, val tradingDay: Boolean, val openDay: Boolean, val settlementDay: Boolean, val earlyClose: Boolean) {
    companion object {
        /** The generated guess: weekdays open, weekends closed. Holidays must be entered (14장). */
        fun weekday(date: LocalDate): DayFlags {
            val open = date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY
            return DayFlags(open, open, open, open, false)
        }

        val CLOSED = DayFlags(businessDay = false, tradingDay = false, openDay = false, settlementDay = false, earlyClose = false)
    }
}
