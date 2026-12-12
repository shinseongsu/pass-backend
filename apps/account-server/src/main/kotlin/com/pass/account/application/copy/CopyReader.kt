package com.pass.account.application.copy

import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.account.application.port.CopyStore
import com.pass.account.application.port.LivePrices
import com.pass.account.application.port.SummaryCache
import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.copy.CopyRules
import com.pass.account.domain.copy.LedgerCopy
import com.pass.account.domain.copy.OrderLine
import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.core.Market
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service

/**
 * Screen reads from the copy (03 6.1). Only the signed user's rows are read (the user is the shard key, so another
 * user's account simply is not there → 404). Holdings are revalued with live prices the owner may see (04 2-1 뜻 ③).
 * A user seen for the first time is pulled from broker-virtual once (bootstrap), so the first screen never waits for an event.
 */
@Service
class CopyReader(
    private val store: CopyStore,
    private val sync: CopySync,
    private val prices: LivePrices,
    private val cache: SummaryCache,
    private val log: CopyLog,
) {
    fun accounts(userId: String): List<BrokerAccountView> = ledgers(userId).map {
        BrokerAccountView(it.accountId, Broker.VIRTUAL, it.environment, Market.valueOf(it.market), Currency.valueOf(it.currency), true,
            it.generation, it.openedAt)
    }

    /**
     * The screen's balance. When Vitess cannot be read, the last cached summary is answered (03 10장 "Vitess 장애: Redis 요약")
     * — prices still come live from Redis; with no cache the failure stands.
     */
    fun balance(userId: String, accountId: String): AccountSnapshot = try {
        copied(userId, accountId).second
    } catch (failure: DataAccessException) {
        val cached = cache.any(userId, accountId) ?: throw failure
        log.warn("account.query.cache-fallback", "accountId" to accountId, "errorClass" to failure.javaClass.simpleName)
        cached
    }

    /** The ledger and its balance revalued with live prices the owner may see. */
    fun copied(userId: String, accountId: String): Pair<LedgerCopy, AccountSnapshot> {
        val ledger = ledger(userId, accountId)
        val snapshot = cache.get(userId, ledger)
            ?: store.balance(userId, ledger)?.also { cache.put(userId, ledger, it) }
            ?: throw AccountFailure(AccountError.ACCOUNT_NOT_READY)
        return ledger to CopyRules.revalue(snapshot, prices.forOwnAccount(ledger.market, snapshot.holdings))
    }

    fun orders(userId: String, accountId: String, limit: Int): List<OrderLine> {
        ledger(userId, accountId)
        return store.orders(userId, accountId, limit.coerceIn(1, 100))
    }

    private fun ledgers(userId: String): List<LedgerCopy> =
        store.ledgers(userId).ifEmpty { sync.bootstrap(userId); store.ledgers(userId) }

    fun ledger(userId: String, accountId: String): LedgerCopy =
        ledgers(userId).firstOrNull { it.accountId == accountId } ?: throw AccountFailure(AccountError.ACCOUNT_NOT_FOUND)
}
