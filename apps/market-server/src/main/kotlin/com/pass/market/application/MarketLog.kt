package com.pass.market.application

import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.domain.SymbolKey
import com.pass.support.logging.field
import org.slf4j.LoggerFactory

/** Allow-listed market log (04 11장). State changes and failures only; never one line per quote. */
class MarketLog {
    private val logger = LoggerFactory.getLogger("market")

    fun sourceFailed(key: SymbolKey, failure: QuoteFeedFailure) = logger.atWarn().field("event", "quote.source.failed")
        .field("result", "failed").field("market", key.market.name).field("symbol", key.id).field("source", failure.sourceId)
        .field("errorClass", failure.kind.name).field("reason", failure.reason).log("quote.source.failed")

    fun fallback(key: SymbolKey, failed: List<String>, used: String) = logger.atWarn().field("event", "quote.source.fallback")
        .field("result", "ok").field("symbol", key.id).field("failedSources", failed.joinToString(",")).field("source", used)
        .log("quote.source.fallback")

    fun storeFailed(op: String, error: Throwable) = logger.atWarn().field("event", "quote.redis.$op-failed").field("result", "failed")
        .field("errorClass", error.javaClass.simpleName).log("quote.redis.$op-failed")

    fun brokerCallFailed(op: String, error: Throwable) = logger.atWarn().field("event", "quote.subscription.reconcile-failed")
        .field("result", "failed").field("op", op).field("errorClass", error.javaClass.simpleName).log("quote.subscription.reconcile-failed")

    fun subscriptions(wanted: Int, used: Int?, limit: Int?) {
        val builder = logger.atInfo().field("event", "quote.subscription.changed").field("result", "ok").field("count", wanted)
        if (used != null) builder.field("used", used)
        if (limit != null) builder.field("limit", limit)
        builder.log("quote.subscription.changed")
    }

    /** 04 6.3 구독 임대: a holder's list replaced, or dropped because it was not renewed in time. */
    fun lease(holderType: String, holderId: String, count: Int) = logger.atInfo().field("event", "quote.subscription.lease")
        .field("result", "ok").field("holderType", holderType).field("holderId", holderId).field("count", count).log("quote.subscription.lease")

    fun leaseExpired(holderType: String, holderId: String) = logger.atWarn().field("event", "quote.subscription.lease-expired")
        .field("result", "expired").field("holderType", holderType).field("holderId", holderId).log("quote.subscription.lease-expired")

    fun stream(event: String, streamId: String) = logger.atInfo().field("event", event).field("result", "ok").field("streamId", streamId).log(event)

    fun freshness(key: SymbolKey, from: String, to: String) = logger.atInfo().field("event", "quote.freshness.changed").field("result", "ok")
        .field("market", key.market.name).field("symbol", key.id).field("from", from).field("to", to).log("quote.freshness.changed")

    fun consumed(count: Int, dropped: Long) = logger.atDebug().field("event", "quote.ingest.batch").field("result", "ok")
        .field("count", count).field("dropped", dropped).log("quote.ingest.batch")

    /** Prices are public market data; both are logged so the gap can be checked later. */
    fun mismatch(key: SymbolKey, shown: String, shownPrice: java.math.BigDecimal, other: String, otherPrice: java.math.BigDecimal, ratio: java.math.BigDecimal) =
        logger.atWarn().field("event", "quote.source.mismatch").field("result", "mismatch").field("market", key.market.name)
            .field("symbol", key.id).field("source", shown).field("price", shownPrice.toPlainString()).field("otherSource", other)
            .field("otherPrice", otherPrice.toPlainString()).field("gapRatio", ratio.setScale(6, java.math.RoundingMode.HALF_UP).toPlainString())
            .log("quote.source.mismatch")
}
