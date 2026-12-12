package com.pass.account.application.stream

import java.math.BigDecimal
import java.time.Instant

/** One open SSE response. [send] returns false when the client is gone. Implemented in presentation. */
interface AccountStreamChannel {
    fun send(event: String, data: Any): Boolean

    fun close()
}

/**
 * The copy changed (03 6.2 "사본 트랜잭션이 끝난 뒤 보낸다"): published by the copy services after their transaction, as
 * a Spring application event so the stream hub and the copy do not depend on each other.
 */
data class CopyChanged(val userId: String, val accountId: String, val kind: Kind, val orderId: String? = null, val status: String? = null) {
    enum class Kind { BALANCE, ORDER, STALE }
}

/** A `market.quote` value the owner may see on their own account (already filtered by `OwnAccountQuoteUse`, LIVE only). */
data class StreamQuote(
    val market: String,
    val symbol: String,
    val price: BigDecimal,
    val changeRate: BigDecimal?,
    val shared: Boolean,
    val tradedAt: Instant,
)
