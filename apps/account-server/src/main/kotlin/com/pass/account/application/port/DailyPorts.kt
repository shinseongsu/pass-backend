package com.pass.account.application.port

import com.pass.account.domain.copy.LedgerCopy
import com.pass.account.domain.daily.DailySnapshot
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** `daily_account_snapshot` and the balance history the day's profit is measured from (03 4.1, 9.3). Every call names the user. */
interface DailyStore {
    /** The newest revision of the last close before [date]. */
    fun previousClose(userId: String, accountId: String, before: LocalDate): DailySnapshot?

    /** Total assets of the last balance copied before [before] (null when none or unknown). */
    fun lastTotalBefore(userId: String, accountId: String, before: Instant): BigDecimal?

    /** Total assets of the account's first copied balance (an account opened today). */
    fun firstTotal(userId: String, accountId: String): BigDecimal?

    /** Adds revision 1 unless the date already has one (멱등). Returns false when it was already there. */
    fun addClose(snapshot: DailySnapshot): Boolean

    /** Newest revision per trade date in `[from, to]`, oldest first. */
    fun closes(userId: String, accountId: String, from: LocalDate, to: LocalDate): List<DailySnapshot>
}

/** A scatter read over every user's ledgers of one market, in key order (03 9.3 step 1). Pages by the last key seen. */
fun interface LedgerPages {
    fun page(market: String, afterUser: String?, afterAccount: String?, limit: Int): List<LedgerCopy>
}

/**
 * Global job state in the unsharded keyspace `account_meta` (`eod_run`): one row per market and trade date, so a restart
 * or a second instance never repeats the day. [claim] takes the day (or an abandoned RUNNING one) for this run.
 */
interface EodRuns {
    fun status(market: String, date: LocalDate): String?
    fun claim(market: String, date: LocalDate, now: Instant, abandonedBefore: Instant): Boolean
    fun finish(market: String, date: LocalDate, status: String, accounts: Int, failed: Int, now: Instant)
}

/** `processed_event` older than 35 days goes (01 4.4). Deletes at most [batch] rows; returns how many. */
fun interface ProcessedEventCleanup {
    fun deleteBefore(cut: Instant, batch: Int): Int
}

/** USD/KRW etc. from instrument for the close of a non-KRW account (03 9.3 step 4). Null when instrument has none. */
fun interface FxRates {
    fun krwPer(currency: String): BigDecimal?
}

/** instrument's "is today a trading day" for the market (03 9.3: a holiday ends the run). Null = could not ask. */
fun interface TradingDays {
    fun isTradingDay(market: String): Boolean?
}
