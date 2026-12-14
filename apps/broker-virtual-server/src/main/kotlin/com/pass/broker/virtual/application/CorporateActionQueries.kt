package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.CorporateActionStore
import com.pass.broker.virtual.domain.CorporateActionEntry
import com.pass.core.Market
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Reads of 권리 (09 6.2): an account's own entries (owner only, 404 otherwise) and the symbols worth collecting filings for. */
@Service
class CorporateActionQueries(private val accounts: AccountStore, private val store: CorporateActionStore) {
    @Transactional(readOnly = true)
    fun ofAccount(userId: String?, accountId: String): List<CorporateActionEntry> {
        val account = accounts.find(accountId)?.takeIf { it.ownedBy(userId) } ?: throw VirtualRequestRefused(404, "ACCOUNT_NOT_FOUND")
        return store.ofAccount(account.accountId, LIMIT)
    }

    @Transactional(readOnly = true)
    fun heldSymbols(market: Market): List<String> =
        if (market in CorporateActionSettings.MARKETS) store.heldSymbols(market) else throw VirtualRequestRefused(400, "MARKET_NOT_SUPPORTED")

    private companion object {
        const val LIMIT = 100
    }
}
