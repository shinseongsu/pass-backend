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
    /** A dividend or split reached one account (아키텍처 F-11, 09 4.2-2). */
    const val CORPORATE_ACTION = "broker.account.corporate-action"
}

/**
 * One account's share of one corporate action (09 4.2-2), sent by broker-virtual through its outbox. Key and aggregate =
 * [accountId] (ordered with the account's other life events); `aggregateVersion` is the entry's own step (1 entitled or
 * adjusted, 2 paid), so receivers filter by `eventId` only. [kind]: `DIVIDEND_ENTITLED` (the holding on the ex-date is
 * fixed, money comes on [payDate]), `DIVIDEND_PAID` ([grossAmount] in, [taxAmount] withheld), `SPLIT_ADJUSTED`
 * ([quantityBefore] → [quantityAfter], [fractionCash] for the part under one share). Amounts are strings.
 */
data class AccountCorporateActionPayload(
    val userId: String,
    val accountId: String,
    val market: String,
    val environment: String,
    val currency: String,
    val actionId: String,
    val actionType: String,
    val kind: String,
    val symbol: String,
    val exchange: String?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantityBefore: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantityAfter: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val cashPerShare: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val grossAmount: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val taxAmount: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val netAmount: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val fractionCash: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val averagePriceAfter: BigDecimal?,
    val payDate: java.time.LocalDate?,
    val occurredAt: Instant,
)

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
