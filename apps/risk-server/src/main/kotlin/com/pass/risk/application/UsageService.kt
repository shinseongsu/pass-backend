package com.pass.risk.application

import com.pass.core.Market
import com.pass.risk.application.port.UsageStore
import java.time.Clock
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Today's use of one of the user's own accounts (another user's account reads as empty, never as an error). */
@Service
class UsageService(private val usage: UsageStore, private val clock: Clock) {
    @Transactional(readOnly = true)
    fun today(userId: String, accountId: String, market: Market): Map<String, Any> {
        val date = market.dateOf(clock.instant())
        val row = usage.ofUser(userId, accountId, date)
        return linkedMapOf("tradeDate" to date.toString(), "orderCount" to (row?.orderCount ?: 0),
            "buyAmountKrw" to (row?.buyAmountKrw?.toPlainString() ?: "0"))
    }
}
