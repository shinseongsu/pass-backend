package com.pass.contracts.internal.market

/**
 * `PUT /internal/v1/market/subscriptions/{holderType}/{holderId}` (04 6.3): the holder's whole symbol list with a lease.
 * The holder sends it again every third of [leaseSeconds]; market drops the list itself when the lease ends.
 * [market]: DOMESTIC, OVERSEAS, CRYPTO; [symbol] as in market's URLs (`005930`, `NAS.AAPL`, `KRW-BTC`).
 */
data class SubscriptionLeaseRequest(val symbols: List<LeaseSymbol>, val leaseSeconds: Long)

data class LeaseSymbol(val market: String, val symbol: String, val channels: List<String> = listOf("QUOTE"))

/** Per symbol: `REALTIME`, `POLLING`, `REJECTED` or `PENDING` (04 6.2). */
data class SubscriptionLeaseResponse(val symbols: List<LeaseMode>)

data class LeaseMode(val market: String, val symbol: String, val channel: String, val mode: String)
