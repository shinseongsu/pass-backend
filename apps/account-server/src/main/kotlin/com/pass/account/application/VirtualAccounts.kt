package com.pass.account.application

import com.pass.account.application.copy.CopyLog
import com.pass.account.application.copy.CopyReader
import com.pass.account.application.copy.CopySync
import com.pass.contracts.internal.broker.AccountResetResult
import com.pass.core.Broker
import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.copy.CopyRules
import com.pass.account.domain.copy.OrderLine
import com.pass.account.domain.copy.ReadMode
import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.contracts.internal.broker.VirtualAccountTerms
import com.pass.contracts.internal.broker.VirtualOrderView

/**
 * The signed-in user's virtual accounts straight from broker-virtual (09 6.2), with the user's signed ID;
 * broker-virtual answers 404 for anyone else's account.
 */
interface VirtualAccountSource {
    fun accounts(): List<BrokerAccountView>
    fun terms(): VirtualAccountTerms
    fun balance(accountId: String): AccountSnapshot
    fun orders(accountId: String): List<VirtualOrderView>
    /** 결정 B4: broker-virtual closes this account and opens the next round (09 4.2-1). Refusals are [AccountFailure]s. */
    fun reset(accountId: String): AccountResetResult
    /** 권리 (09 4.2-2): the account's dividends and splits, newest first. Always from broker-virtual (no copy of them). */
    fun corporateActions(accountId: String): List<com.pass.contracts.internal.broker.AccountCorporateActionView>
}

/**
 * What the screen asks for. The user is the one in the signed request (MDC `userId`), never a parameter.
 * [mode] (설정 `pass.account.read-mode`, 03 13장 9단계): DIRECT reads broker-virtual, COPY reads the Vitess copy, COMPARE
 * answers from broker-virtual and logs where the copy differs (`account.compare`, field names only) — the
 * 이중 조회 비교 기간. `terms` (임시값 settings) always come from broker-virtual: they are its settings, not account data.
 */
class VirtualAccountService(
    private val source: VirtualAccountSource,
    private val copy: CopyReader,
    private val mode: ReadMode,
    private val log: CopyLog,
    private val sync: CopySync,
) {
    /**
     * 계좌 초기화 (결정 B4). The copy follows at once (COPY reads must not show the closed round), and once more when
     * `broker.account.reset` arrives; a failing copy update never fails the reset, the event and the reconcile catch up.
     */
    fun reset(userId: String?, accountId: String): AccountResetResult {
        val user = userId ?: throw AccountFailure(AccountError.LOGIN_REQUIRED)
        val result = source.reset(accountId)
        val account = BrokerAccountView(result.accountId, Broker.VIRTUAL, result.environment, result.market, result.market.currency, true,
            result.generation, result.openedAt)
        try {
            sync.newRound(user, result.previousAccountId, account)
        } catch (failure: RuntimeException) {
            log.warn("account.copy.new-round-failed", "accountId" to result.accountId, "errorClass" to failure.javaClass.simpleName)
        }
        log.info("account.reset", "accountId" to accountId, "newAccountId" to result.accountId, "generation" to result.generation,
            "canceledOrders" to result.canceledOrders)
        return result
    }

    fun overview(userId: String?): Map<String, Any?> {
        val user = userId ?: throw AccountFailure(AccountError.LOGIN_REQUIRED)
        val accounts = when (mode) {
            ReadMode.COPY -> copy.accounts(user)
            ReadMode.DIRECT -> source.accounts()
            ReadMode.COMPARE -> source.accounts().also { direct ->
                compare("accounts") { if (copy.accounts(user).map { it.accountId }.toSet() == direct.map { it.accountId }.toSet()) emptyList() else listOf("accounts") }
            }
        }
        return mapOf("accounts" to accounts, "terms" to source.terms())
    }

    fun balance(userId: String?, accountId: String): AccountSnapshot {
        val user = userId ?: throw AccountFailure(AccountError.LOGIN_REQUIRED)
        return when (mode) {
            ReadMode.COPY -> copy.balance(user, accountId)
            ReadMode.DIRECT -> source.balance(accountId)
            ReadMode.COMPARE -> source.balance(accountId).also { direct ->
                compare("balance") { CopyRules.differences(direct, copy.balance(user, accountId)) }
            }
        }
    }

    fun corporateActions(userId: String?, accountId: String): List<com.pass.contracts.internal.broker.AccountCorporateActionView> {
        if (userId == null) throw AccountFailure(AccountError.LOGIN_REQUIRED)
        return source.corporateActions(accountId)
    }

    fun orders(userId: String?, accountId: String): List<VirtualOrderView> {
        val user = userId ?: throw AccountFailure(AccountError.LOGIN_REQUIRED)
        return when (mode) {
            ReadMode.COPY -> copy.orders(user, accountId, LIMIT).map(::view)
            ReadMode.DIRECT -> source.orders(accountId)
            ReadMode.COMPARE -> source.orders(accountId).also { direct ->
                compare("orders") {
                    val copied = copy.orders(user, accountId, LIMIT).map { it.orderId }.toSet()
                    direct.map { it.orderId }.filterNot(copied::contains).map { "order.$it" }
                }
            }
        }
    }

    /** A failing copy never fails the screen during COMPARE; it is logged as a difference. */
    private fun compare(what: String, differences: () -> List<String>) {
        val found = try { differences() } catch (failure: AccountFailure) { listOf("copy:${failure.code}") }
        if (found.isEmpty()) log.info("account.compare", "target" to what, "result" to "same")
        else log.warn("account.compare", "target" to what, "result" to "different", "diffCount" to found.size,
            "fields" to found.take(10).joinToString(","))
    }

    /** The copy's line in the shared screen shape (contracts `VirtualOrderView`, 아키텍처 D-7 ④). */
    private fun view(line: OrderLine) = VirtualOrderView(line.orderId, line.clientOrderId, line.symbol, line.exchange, line.side,
        line.orderType, line.quantity.stripTrailingZeros(), line.limitPrice?.stripTrailingZeros(), line.status, line.rejectCode,
        line.filledQuantity.stripTrailingZeros(), line.averageFillPrice?.stripTrailingZeros(), line.acceptedAt, line.updatedAt)

    private companion object {
        const val LIMIT = 50
    }
}
