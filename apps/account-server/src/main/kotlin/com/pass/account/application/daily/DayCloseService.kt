package com.pass.account.application.daily

import com.pass.account.application.copy.CopyLog
import com.pass.account.application.copy.CopySync
import com.pass.account.application.port.CopyStore
import com.pass.account.application.port.DailyStore
import com.pass.account.application.port.EodRuns
import com.pass.account.application.port.FxRates
import com.pass.account.application.port.LedgerPages
import com.pass.account.application.port.TradingDays
import com.pass.account.domain.copy.LedgerCopy
import com.pass.account.domain.daily.DailyRules
import com.pass.account.domain.daily.MarketDays
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.springframework.stereotype.Service

/**
 * 장 마감 (03 9.2 "장 마감 30분 뒤 1회", 9.3 장 마감 확정 사본) as an in-process job, like the 2-minute reconcile (9-e):
 * after [closeAfter] local time on a trading day, every account of the market is reconciled with broker-virtual once
 * (reason `EOD`), then its close is written to `daily_account_snapshot` (revision 1, never changed). `eod_run` in the
 * unsharded keyspace keeps it to once per market and day across restarts and instances. A failed pull skips that account
 * (logged `account.eod.failed`; the notification comes with 10단계).
 */
@Service
class DayCloseService(
    private val store: CopyStore,
    private val sync: CopySync,
    private val pages: LedgerPages,
    private val days: DailyStore,
    private val runs: EodRuns,
    private val tradingDays: TradingDays,
    private val fx: FxRates,
    private val log: CopyLog,
    private val clock: Clock,
    private val alarms: com.pass.account.application.AccountAlarms,
) {
    /** Returns what happened: NOT_YET, DONE (already), UNKNOWN (instrument silent), HOLIDAY, TAKEN (another run) or RAN. */
    fun runIfDue(market: String, closeAfter: LocalTime, batch: Int): String = runAt(market, closeAfter, batch, clock.instant())

    /** [runIfDue] as if it were [now] (tests pick the day; the job always passes the clock). */
    fun runAt(market: String, closeAfter: LocalTime, batch: Int, now: Instant): String {
        val local = now.atZone(MarketDays.zone(market))
        val date = local.toLocalDate()
        val continuous = MarketDays.continuous(market)
        if (local.toLocalTime() < closeAfter || (!continuous && local.dayOfWeek in WEEKEND)) return "NOT_YET"
        if (runs.status(market, date) in FINISHED) return "DONE"
        // Coins have no holidays (C-3): every day closes. Stocks ask instrument's calendar.
        val trading = if (continuous) true
            else tradingDays.isTradingDay(market) ?: return "UNKNOWN".also { log.warn("account.eod.calendar-unknown", "market" to market) }
        if (!runs.claim(market, date, now, now.minus(ABANDONED))) return "TAKEN"
        if (!trading) {
            runs.finish(market, date, "HOLIDAY", 0, 0, clock.instant())
            return "HOLIDAY"
        }
        var after: LedgerCopy? = null
        var accounts = 0
        var failed = 0
        while (true) {
            val page = pages.page(market, after?.userId, after?.accountId, batch)
            page.forEach { ledger -> accounts++; if (!close(ledger, date)) failed++ }
            if (page.size < batch) break
            after = page.last()
        }
        runs.finish(market, date, "DONE", accounts, failed, clock.instant())
        log.info("account.eod.done", "market" to market, "tradeDate" to date.toString(), "accounts" to accounts, "failed" to failed)
        return "RAN"
    }

    private fun close(ledger: LedgerCopy, date: LocalDate): Boolean {
        if (sync.reconcileOne(ledger, "EOD") == "FAILED") {
            alarms.eodFailedAccounts.incrementAndGet()
            log.warn("account.eod.failed", "accountId" to ledger.accountId, "market" to ledger.market, "tradeDate" to date.toString())
            return false
        }
        val fresh = store.ledger(ledger.userId, ledger.accountId) ?: return false
        val balance = store.balance(ledger.userId, fresh) ?: return false
        val previous = days.previousClose(ledger.userId, ledger.accountId, date)
        val rate = if (ledger.currency == "KRW") null else fx.krwPer(ledger.currency)
        val added = days.addClose(DailyRules.close(fresh, date, balance, previous, rate))
        log.info("account.eod.closed", "accountId" to ledger.accountId, "tradeDate" to date.toString(), "added" to added)
        return true
    }

    private companion object {
        val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val FINISHED = setOf("DONE", "HOLIDAY")
        /** A RUNNING day untouched this long is taken over (the instance that held it died). */
        val ABANDONED: Duration = Duration.ofMinutes(30)
    }
}
