package com.pass.market.application

import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SourcePlan
import com.pass.market.domain.SymbolKey

/** One Upbit KRW pair instrument-server lists (19-d): name, 유의 ([warning]) and 주의 kinds ([cautions]). */
data class CryptoPairInfo(val symbol: String, val nameKo: String, val nameEn: String?, val warning: Boolean, val cautions: List<String>)

/** instrument-server's coin instruments. Null when they could not be read (never a guess). */
fun interface CryptoPairs {
    fun listed(): List<CryptoPairInfo>?
}

/**
 * Coin names and the coin check (19-d, 04 13-2 "19-d에서 바꿀 것" 2, C-13). The pair list is Upbit data like its prices
 * (업비트 약관 제5조), so it goes only to users who may see the `UPBIT` source (`share-with-other-users` or `owner-user-ids`);
 * everyone else gets `NO_SHAREABLE_SOURCE`. A coin key must be a pair instrument lists; while instrument cannot be read the
 * shape check alone decides, so a slow instrument never stops quotes.
 */
class CryptoPairService(private val pairs: CryptoPairs, private val settings: SourceSettings) {
    fun list(userId: String?): List<CryptoPairInfo> {
        if (SourcePlan.forUser(settings.all(), userId, QuoteMarket.CRYPTO).none { it.id == UPBIT }) {
            throw QuoteUnavailable("NO_SHAREABLE_SOURCE", 503, "지금 보여 드릴 수 있는 시세 출처가 없습니다.")
        }
        return pairs.listed() ?: throw QuoteUnavailable("PAIRS_UNAVAILABLE", 503, "코인 목록을 지금 불러오지 못했습니다.")
    }

    /** False only when instrument's list is known and does not hold this pair (or holds it as delisted). */
    fun known(key: SymbolKey): Boolean = key.market != QuoteMarket.CRYPTO || pairs.listed()?.any { it.symbol == key.symbol } ?: true

    private companion object {
        const val UPBIT = "UPBIT"
    }
}
