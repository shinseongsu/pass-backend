package com.pass.core

/**
 * Investment environments. `*-live`: real money, never used for orders. `*-demo`: a broker's paper trading (KIS),
 * read for quotes and the operator's paper balance. `*-virtual`: this service's own virtual accounts (09 6.2), the only
 * place user orders go (가상계좌 결정 2026-12-08). `crypto-virtual` (19-d, C-1): the coin account, KRW, Upbit KRW market.
 */
enum class InvestEnvironment(val id: String, val live: Boolean, val market: Market, val virtual: Boolean = false) {
    KR_LIVE("kr-live", true, Market.DOMESTIC), US_LIVE("us-live", true, Market.OVERSEAS),
    KR_DEMO("kr-demo", false, Market.DOMESTIC), US_DEMO("us-demo", false, Market.OVERSEAS),
    KR_VIRTUAL("kr-virtual", false, Market.DOMESTIC, virtual = true), US_VIRTUAL("us-virtual", false, Market.OVERSEAS, virtual = true),
    CRYPTO_VIRTUAL("crypto-virtual", false, Market.CRYPTO, virtual = true);

    /** US stocks. KIS paths branch on this; crypto is never a KIS environment. */
    val us: Boolean get() = market == Market.OVERSEAS

    val currency: String get() = market.currency.name

    /** A broker's paper environment (KIS paper). Broker clients accept only these; never live, never virtual. */
    val brokerPaper: Boolean get() = !live && !virtual

    // User orders are allowed only in virtual accounts. Every order gate (trade, risk, broker-virtual) reads this one value.
    val orderAllowed: Boolean get() = virtual

    companion object {
        fun fromId(value: String?): InvestEnvironment? = entries.find { it.id == value }

        fun virtualFor(market: Market): InvestEnvironment = entries.first { it.virtual && it.market == market }
    }
}
