package com.pass.client.bithumb

import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Bithumb's REST limits on this side (docs/api-요청-수-제한-안내): at most [perSecond] calls per category in each clock
 * second. After a 429 the category waits ("제한이 해제될 때까지 잠시 기다린 후", 65줄) for a pause that doubles with each
 * 429 in a row ([firstPause] .. [maxPause]) and resets after a normal answer. Bithumb documents no remaining-count
 * header, so none is read. Refusing at once keeps request threads free and lets market-server ask the next source.
 */
class BithumbRateGuard(
    private val clock: Clock,
    private val perSecond: Int = 150,
    private val firstPause: Duration = Duration.ofSeconds(1),
    private val maxPause: Duration = Duration.ofMinutes(1),
) {
    private val used = HashMap<String, Pair<Long, Int>>()
    private val pausedUntil = HashMap<String, Instant>()
    private val limited = HashMap<String, Int>()

    @Synchronized
    fun acquire(category: String) {
        val now = clock.instant()
        pausedUntil[category]?.takeIf { now.isBefore(it) }?.let {
            throw BithumbFailure(BithumbErrorKind.RATE_LIMITED, 429, Duration.between(now, it).toMillis().let { ms -> (ms + 999) / 1000 })
        }
        val second = now.epochSecond
        val count = used[category]?.takeIf { it.first == second }?.second ?: 0
        if (count >= perSecond) throw BithumbFailure(BithumbErrorKind.RATE_LIMITED, null, 1)
        used[category] = second to count + 1
    }

    @Synchronized
    fun observe(category: String, status: Int) {
        if (status == 429) {
            val times = (limited[category] ?: 0) + 1
            limited[category] = times
            pausedUntil[category] = clock.instant().plus(firstPause.multipliedBy(1L shl (times - 1).coerceAtMost(16)).coerceAtMost(maxPause))
        } else if (status in 200..299) {
            limited.remove(category)
        }
    }
}
