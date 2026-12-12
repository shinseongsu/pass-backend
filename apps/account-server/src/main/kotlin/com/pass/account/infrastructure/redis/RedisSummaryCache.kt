package com.pass.account.infrastructure.redis

import com.pass.account.application.copy.CopyLog
import com.pass.account.application.port.SummaryCache
import com.pass.account.application.stream.CopyChanged
import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.copy.LedgerCopy
import java.time.Duration
import org.springframework.context.event.EventListener
import org.springframework.data.redis.core.StringRedisTemplate
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

/**
 * `account:summary:{accountId}:{market}` (03 5장), 10 minutes, ACL `~account:*`. The value names its owner and the
 * `ledgerVersion` it was read at; another user's or an older version's value is ignored. A copy change deletes the key
 * (never rewrites it, so an old value cannot land over a new one).
 */
class RedisSummaryCache(private val redis: StringRedisTemplate, private val json: JsonMapper, private val log: CopyLog) : SummaryCache {
    data class Entry(val userId: String, val ledgerVersion: Long, val snapshot: AccountSnapshot)

    override fun get(userId: String, ledger: LedgerCopy): AccountSnapshot? =
        read(key(ledger.accountId, ledger.market))?.takeIf { it.userId == userId && it.ledgerVersion >= ledger.version }?.snapshot

    override fun put(userId: String, ledger: LedgerCopy, snapshot: AccountSnapshot) = soft("put") {
        redis.opsForValue().set(key(ledger.accountId, ledger.market), json.writeValueAsString(Entry(userId, ledger.version, snapshot)), TTL)
    }

    override fun any(userId: String, accountId: String): AccountSnapshot? =
        MARKETS.firstNotNullOfOrNull { market -> read(key(accountId, market))?.takeIf { it.userId == userId }?.snapshot }

    @EventListener
    fun changed(change: CopyChanged) {
        if (change.kind == CopyChanged.Kind.ORDER) return
        soft("evict") { redis.delete(MARKETS.map { key(change.accountId, it) }) }
    }

    private fun read(key: String): Entry? = try {
        redis.opsForValue().get(key)?.let { json.readValue<Entry>(it) }
    } catch (failure: RuntimeException) {
        log.warn("account.cache.read-failed", "errorClass" to failure.javaClass.simpleName)
        null
    }

    private fun soft(what: String, block: () -> Unit) = try {
        block()
    } catch (failure: RuntimeException) {
        log.warn("account.cache.$what-failed", "errorClass" to failure.javaClass.simpleName)
    }

    private fun key(accountId: String, market: String) = "account:summary:$accountId:$market"

    private companion object {
        val TTL: Duration = Duration.ofMinutes(10)
        val MARKETS = listOf("DOMESTIC", "OVERSEAS", "CRYPTO")
    }
}
