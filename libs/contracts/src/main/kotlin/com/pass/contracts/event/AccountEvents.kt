package com.pass.contracts.event

import com.fasterxml.jackson.annotation.JsonFormat
import java.math.BigDecimal
import java.time.Instant

/**
 * `broker.account` (결정 B4, 09 4.2-1): virtual account life events that are not about one order. broker-virtual sends
 * them through its outbox; key = aggregate = the account that ended (each account resets at most once).
 */
object AccountTopics {
    const val ACCOUNT = "broker.account"
}

object AccountEventTypes {
    const val RESET = "broker.account.reset"
}

/**
 * The user reset one market's account: [previousAccountId] is CLOSED (`RESET`) and [accountId] opened as round
 * [generation] with [openingCash]. `aggregateVersion` = [generation]. account-server moves its copy to the new account.
 */
data class AccountResetPayload(
    val userId: String,
    val market: String,
    val environment: String,
    val currency: String,
    val previousAccountId: String,
    val accountId: String,
    val generation: Int,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val openingCash: BigDecimal,
    val canceledOrders: Int,
    val resetAt: Instant,
)
