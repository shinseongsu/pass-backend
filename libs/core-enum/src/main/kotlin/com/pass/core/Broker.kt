package com.pass.core

import java.time.ZoneId

// TOSS: read-only quotes (06 6-13), never orders. VIRTUAL: this service's virtual accounts (09, broker-virtual-server).
// UPBIT, BITHUMB: crypto exchanges, public quotes only without any key (06 6-14), never orders or withdrawals.
enum class Broker { KIS, KIWOOM, FAKE, TOSS, VIRTUAL, UPBIT, BITHUMB }

/**
 * Markets of orders and accounts. Read the market's own facts here instead of "DOMESTIC or else OVERSEAS" (19-d):
 * - [zone]: the market's "today" (trade date, daily limits, day-end work). CRYPTO counts days in Korea (C-7: KST 0시).
 * - [currency]: the account currency. CRYPTO is the Upbit KRW market only (C-11).
 * - [continuous]: trades around the clock (CRYPTO). No sessions, holidays or day-end cancel (C-3); the session check is skipped.
 */
enum class Market(val zone: ZoneId, val currency: Currency, val continuous: Boolean) {
    DOMESTIC(ZoneId.of("Asia/Seoul"), Currency.KRW, false),
    OVERSEAS(ZoneId.of("America/New_York"), Currency.USD, false),
    CRYPTO(ZoneId.of("Asia/Seoul"), Currency.KRW, true);

    /** The market's local date at [at]. */
    fun dateOf(at: java.time.Instant): java.time.LocalDate = at.atZone(zone).toLocalDate()

    /** The value `GET /internal/v1/calendar/now?market=` takes (instrument names the US calendar `US`). */
    val calendarName: String get() = if (this == OVERSEAS) "US" else name
}

enum class Currency { KRW, USD }

enum class Side { BUY, SELL }

enum class OrderType { LIMIT, MARKET }

enum class OrderStatus { CREATED, SENDING, ACCEPTED, PARTIALLY_FILLED, FILLED, CANCELED, REJECTED, UNKNOWN }
