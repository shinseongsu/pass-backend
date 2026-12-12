package com.pass.account.application.daily

import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.account.application.copy.CopyReader
import com.pass.account.application.port.DailyStore
import com.pass.account.domain.daily.MarketDays
import com.pass.account.domain.daily.PnlBase
import com.pass.account.domain.daily.RiskSnapshotRules
import com.pass.contracts.internal.account.AccountRiskSnapshot
import com.pass.contracts.internal.account.DailyPnlBasis
import java.time.Clock
import org.springframework.stereotype.Service

/**
 * `GET /internal/v1/accounts/{accountId}/risk-snapshot` (03 6.3) for risk's checks 11·12 (05 6-7). Always the copy, whatever
 * `read-mode` the screens use: this is what the copy is for, and it keeps risk off broker-virtual. The owner is the signed
 * user; another user's account is 404 like on the screens.
 */
@Service
class RiskSnapshotService(private val reader: CopyReader, private val days: DailyStore, private val clock: Clock) {
    fun snapshot(userId: String?, accountId: String): AccountRiskSnapshot {
        val user = userId ?: throw AccountFailure(AccountError.LOGIN_REQUIRED)
        val (ledger, balance) = reader.copied(user, accountId)
        val now = clock.instant()
        val today = MarketDays.today(ledger.market, now)
        val base = days.previousClose(user, accountId, today)?.totalAssets?.let { PnlBase(it, DailyPnlBasis.PREVIOUS_CLOSE) }
            ?: days.lastTotalBefore(user, accountId, MarketDays.startOf(ledger.market, today))?.let { PnlBase(it, DailyPnlBasis.LAST_BEFORE_TODAY) }
            ?: days.firstTotal(user, accountId)?.let { PnlBase(it, DailyPnlBasis.FIRST_SNAPSHOT) }
        return RiskSnapshotRules.of(ledger, balance, base, now)
    }
}
