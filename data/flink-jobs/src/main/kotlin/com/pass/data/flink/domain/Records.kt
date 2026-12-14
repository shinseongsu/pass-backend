package com.pass.data.flink.domain

import java.math.BigDecimal

/**
 * What the jobs read from the events (08 7.2). Field names follow libs/contracts (MarketQuotePayload, TradeOrderPayload,
 * BrokerExecutionPayload); the tests check them against those classes. Times are epoch milliseconds (UTC), so the
 * records move between Flink operators without any date class.
 */
data class Quote(
    val market: String,
    val symbol: String,
    val broker: String,
    val source: String,
    val visibility: String,
    val price: BigDecimal,
    val tradeVolume: BigDecimal,
    val tradedAt: Long,
    val receivedAt: Long,
)

/** One `trade.order-event` (05 7-1). [lastFillNo] is set on fill steps. */
data class OrderEvent(
    val orderId: String,
    val version: Long,
    val broker: String,
    val market: String,
    val source: String,
    val status: String,
    val fromStatus: String?,
    val rejectKind: String?,
    val lastFillNo: String?,
    val occurredAt: Long,
)

/** A `broker.execution` FILL with its order (06 7-2). Fills without an order ID (KIS outside orders) are not read. */
data class Fill(
    val orderId: String,
    val executionNo: String,
    val version: Long,
    val accountId: String,
    val broker: String,
    val market: String,
    val exchange: String,
    val symbol: String,
    val side: String,
    val currency: String,
    val quantity: BigDecimal,
    val price: BigDecimal,
    val fee: BigDecimal,
    val tax: BigDecimal,
    val filledAt: Long,
    val eventId: String,
)

/** Delivery delay of one record (job pipeline-latency): Kafka write time minus the time the change happened. */
data class Delay(val pipeline: String, val source: String, val at: Long, val millis: Long)
