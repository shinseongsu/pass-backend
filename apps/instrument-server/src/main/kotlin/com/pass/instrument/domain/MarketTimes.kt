package com.pass.instrument.domain

import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime

/**
 * The times a "장 시간 한 줄" needs (결정 A8, 2026-12-10), in the market's local offset. No new session kind: risk and
 * broker-virtual treat only `REGULAR` as open, so the closing auction is a time inside REGULAR, not a session.
 *
 * - [closesAt]: end of the regular session we are in now (early closes included), else null.
 * - [nextOpenAt]: start of the next regular session strictly after now (holidays have no sessions, so they are
 *   skipped), else null when the calendar has none in the looked-ahead days.
 * - [closingAuctionStartsAt]: [closesAt] minus the market's closing auction length (KRX 10 minutes: 15:20 for a
 *   15:30 close), only while in the regular session and only for markets with one configured.
 */
data class MarketTimes(val closesAt: OffsetDateTime?, val nextOpenAt: OffsetDateTime?, val closingAuctionStartsAt: OffsetDateTime?) {
    companion object {
        const val REGULAR = "REGULAR"

        fun of(market: CalendarMarket, at: Instant, sessions: List<TradingSession>, closingAuction: Duration?): MarketTimes {
            val regular = sessions.filter { it.id.session == REGULAR }
            val current = regular.firstOrNull { !at.isBefore(it.opensAt) && at.isBefore(it.closesAt) }
            val next = regular.filter { it.opensAt.isAfter(at) }.minByOrNull { it.opensAt }
            val auction = if (current != null && closingAuction != null && !closingAuction.isZero) {
                current.closesAt.minus(closingAuction).takeIf { it.isAfter(current.opensAt) }
            } else null
            return MarketTimes(current?.closesAt?.local(market), next?.opensAt?.local(market), auction?.local(market))
        }

        private fun Instant.local(market: CalendarMarket): OffsetDateTime = atZone(market.zone).toOffsetDateTime()
    }
}
