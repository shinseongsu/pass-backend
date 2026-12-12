package com.pass.account.application.daily

import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.account.application.copy.CopyReader
import com.pass.account.application.port.DailyStore
import com.pass.account.application.port.ProcessedEventCleanup
import com.pass.account.application.copy.CopyLog
import com.pass.account.domain.daily.DailySnapshot
import com.pass.account.domain.daily.MarketDays
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import org.springframework.stereotype.Service

/**
 * `GET /api/v1/accounts/daily` (03 6.1): the signed user's closes of one account, newest revision per day, at most 366
 * days. Default: the last 30 days up to today (market date). Another user's account is 404 like the other screens.
 */
@Service
class DailyQueryService(private val reader: CopyReader, private val days: DailyStore, private val clock: Clock) {
    fun closes(userId: String?, accountId: String, from: LocalDate?, to: LocalDate?): List<DailySnapshot> {
        val user = userId ?: throw AccountFailure(AccountError.LOGIN_REQUIRED)
        val ledger = reader.ledger(user, accountId)
        val end = to ?: MarketDays.today(ledger.market, clock.instant())
        val start = from ?: end.minusDays(DEFAULT_DAYS)
        if (start.isAfter(end) || ChronoUnit.DAYS.between(start, end) > MAX_DAYS) throw AccountFailure(AccountError.INVALID_RANGE)
        return days.closes(user, accountId, start, end)
    }

    private companion object {
        const val DEFAULT_DAYS = 30L
        const val MAX_DAYS = 366L
    }
}

/**
 * `processed_event` 35일 정리 (01 4.4, 03 9.2 사본 정리). One multi-shard `DELETE ... LIMIT` at a time through vtgate
 * (checked on vttestserver 24.0.6: allowed and spread over both shards), until a batch comes back short.
 */
@Service
class ProcessedEventCleaner(private val cleanup: ProcessedEventCleanup, private val log: CopyLog, private val clock: Clock) {
    fun run(keep: Duration, batch: Int): Int {
        val cut = clock.instant().minus(keep)
        var total = 0
        while (true) {
            val deleted = cleanup.deleteBefore(cut, batch)
            total += deleted
            if (deleted < batch) break
        }
        log.info("account.cleanup.processed-event", "deleted" to total, "cut" to cut.toString())
        return total
    }
}
