package com.pass.contracts.internal.market

import com.pass.contracts.internal.broker.PriceBar

/**
 * `GET /internal/v1/market/bars/{market}/{symbol}?interval=&from=&to=` (04 6.3 과거 봉, strategy-server only, signed with
 * the user). Bars from a source allowed for the user's own calculations (`OwnAccountQuoteUse`). [visibility]: `SHARED`
 * when the source may be shown to anyone, otherwise `OWNER_ONLY` — the result is shown to that user only (07 A15-2).
 */
data class MarketBars(
    val market: String,
    val symbol: String,
    val interval: String,
    val source: String,
    val attribution: String,
    val visibility: String,
    val currency: String,
    val bars: List<PriceBar>,
)
