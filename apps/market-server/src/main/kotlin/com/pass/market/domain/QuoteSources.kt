package com.pass.market.domain

/**
 * One quote source's settings (04-시세.md 2-1, 03 13-2). Lower [priority] goes first.
 * [shareWithOtherUsers] false: values may be shown only to [ownerUserIds] (the people whose keys these are).
 */
data class SourceSetting(
    val id: String,
    val priority: Int,
    val enabled: Boolean,
    val shareWithOtherUsers: Boolean,
    val ownerUserIds: Set<String>,
    val attribution: String,
    /** Read in the background only to compare prices with the source on screen (04 2-1 대조). Never shown by this. */
    val compare: Boolean = false,
    /** Markets this source answers (04 2-1): stocks for KIS and Toss, crypto for Upbit and Bithumb. Others are never asked. */
    val markets: Set<QuoteMarket> = QuoteMarket.STOCKS,
) {
    fun visibleTo(userId: String?): Boolean = shareWithOtherUsers || (userId != null && userId in ownerUserIds)
}

/** The order in which sources are asked for one user. Pure, so the rules are tested without any server. */
object SourcePlan {
    /** [market] null: every market (the screen's source list, stream visibility by source name). */
    fun forUser(settings: Collection<SourceSetting>, userId: String?, market: QuoteMarket? = null): List<SourceSetting> =
        settings.filter { it.enabled && it.visibleTo(userId) && (market == null || market in it.markets) }
            .sortedWith(compareBy({ it.priority }, { it.id }))
}
