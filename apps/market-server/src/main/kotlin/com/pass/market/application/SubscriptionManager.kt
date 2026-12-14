package com.pass.market.application

import com.pass.contracts.internal.broker.BrokerSubscriptionLimits
import com.pass.market.application.port.BrokerFeedStatus
import com.pass.market.application.port.BrokerSubscriptions
import com.pass.market.application.port.MarketHours
import com.pass.market.domain.Feed
import com.pass.market.domain.Holder
import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SubscriptionBook
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Keeps broker-kis's realtime list equal to what holders want (04 6.3·6.4): every change is sent as the whole list, and
 * the list is sent again every [reconcileEvery] so a restarted broker catches up. Closed markets are left out when
 * [onlyInSession] is on (04 6.4 "장이 닫힌 시장의 종목은 broker에 구독하지 않는다").
 */
class SubscriptionManager(
    private val book: SubscriptionBook,
    private val broker: BrokerSubscriptions,
    private val hours: MarketHours,
    private val onlyInSession: Boolean,
    private val reconcileEvery: Duration,
    private val clock: Clock,
    private val log: MarketLog,
) {
    private var sent: List<Feed>? = null
    /** Holders that keep their list by lease (04 6.3, strategy-server): dropped by [tick] when the lease ends. */
    private val leases = HashMap<Holder, Instant>()
    private var sentAt: Instant = Instant.EPOCH
    @Volatile private var statusAt: Instant = Instant.EPOCH
    private val statusEvery: Duration = Duration.ofSeconds(4)
    @Volatile var brokerStatus: BrokerFeedStatus? = null
        private set

    @Synchronized
    fun replace(holder: Holder, feeds: Collection<Feed>) {
        book.replace(holder, feeds, clock.instant())
        sync(force = false)
    }

    /** `PUT /internal/v1/market/subscriptions/...` (04 6.3): the whole list for [holder] until now + [lease]. */
    @Synchronized
    fun lease(holder: Holder, feeds: Collection<Feed>, lease: Duration): List<Pair<Feed, String>> {
        if (feeds.isEmpty()) leases.remove(holder) else leases[holder] = clock.instant().plus(lease)
        replace(holder, feeds)
        return feeds.map { it to mode(it) }
    }

    /** The holder's leased feeds right now (empty after its lease ended). */
    @Synchronized
    fun leased(holder: Holder): List<Feed> = book.wanted(clock.instant()).filter { holder in book.holdersOf(it) }

    /** Called every few seconds: ends leases that ran out, drops feeds whose grace ended and re-sends the list when due. */
    @Synchronized
    fun tick() {
        val now = clock.instant()
        leases.filterValues { !it.isAfter(now) }.keys.forEach { holder ->
            leases.remove(holder)
            book.replace(holder, emptyList(), now)
            log.leaseExpired(holder.type.name, holder.id)
        }
        book.expire(clock.instant())
        sync(force = Duration.between(sentAt, clock.instant()) >= reconcileEvery)
    }

    /**
     * The broker's own view (GET), at most every [statusEvery]; the freshness check asks every 2 s. A failure keeps the
     * last answer, so a dead broker shows as an old `lastFrameAt` and symbols go STALE.
     */
    fun refreshStatus(): BrokerFeedStatus? {
        val now = clock.instant()
        if (Duration.between(statusAt, now) < statusEvery) return brokerStatus
        statusAt = now
        runCatching { broker.status() }.onSuccess { brokerStatus = it }.onFailure { log.brokerCallFailed("status", it) }
        return brokerStatus
    }

    @Synchronized
    fun wanted(): List<Feed> = book.wanted(clock.instant())

    /**
     * REALTIME, POLLING, REJECTED or PENDING (not confirmed / broker unreachable / market closed) for the screen (04 6.2).
     * Coins are always REALTIME: broker-upbit streams every KRW pair on its own (06 6-14, 19-d), without this list.
     */
    fun mode(feed: Feed): String = if (feed.key.market == QuoteMarket.CRYPTO) "REALTIME" else when (brokerStatus?.items?.get(feed)) {
        "ACTIVE" -> "REALTIME"
        "POLLING" -> "POLLING"
        "REJECTED_LIMIT", "FAILED" -> "REJECTED"
        else -> "PENDING"
    }

    private fun sync(force: Boolean) {
        val now = clock.instant()
        // The broker refuses a longer list whole, which would stop every change for everyone; the tail is beyond its
        // 40 registrations anyway and shows as PENDING (security review 3, S-12).
        // Coins never go to broker-kis (06 6-14): broker-upbit already streams every KRW pair.
        val wanted = book.wanted(now).filter { it.key.market != QuoteMarket.CRYPTO }
            .filter { !onlyInSession || hours.open(it.key.market) != false }.take(BrokerSubscriptionLimits.MAX_ITEMS)
        if (!force && wanted == sent) return
        try {
            brokerStatus = broker.replace(wanted)
            if (wanted != sent) log.subscriptions(wanted.size, brokerStatus?.used, brokerStatus?.limit)
            sent = wanted
        } catch (exception: RuntimeException) {
            // Not sent: the next tick tries again (sent stays the old list).
            log.brokerCallFailed("replace", exception)
            sent = null
        }
        sentAt = now
    }
}
