package com.pass.market.infrastructure.instrument

import com.pass.contracts.event.InstrumentPayload
import com.pass.market.application.CryptoPairInfo
import com.pass.market.application.CryptoPairs
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * instrument `GET /internal/v1/instruments/crypto-pairs` (19-d), cached for [ttl]. When instrument fails, the last list is
 * used for up to [staleLimit]; after that the answer is "unknown" (null).
 */
class InstrumentCryptoPairs(
    private val instrument: InternalClient,
    private val clock: Clock,
    private val ttl: Duration = Duration.ofSeconds(60),
    private val staleLimit: Duration = Duration.ofMinutes(30),
) : CryptoPairs {
    data class Answer(val pairs: List<InstrumentPayload> = emptyList())

    @Volatile private var cached: Pair<Instant, List<CryptoPairInfo>>? = null

    override fun listed(): List<CryptoPairInfo>? {
        val now = clock.instant()
        val old = cached
        if (old != null && Duration.between(old.first, now) < ttl) return old.second
        val fresh = runCatching { instrument.get<Answer>("/internal/v1/instruments/crypto-pairs").pairs }.getOrElse {
            return old?.takeIf { Duration.between(it.first, now) <= staleLimit }?.second
        }.filter { it.listed }.map { CryptoPairInfo(it.symbol, it.nameKo, it.nameEn, it.warning, it.cautions) }
        cached = now to fresh
        return fresh
    }
}
