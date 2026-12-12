package com.pass.client.upbit

import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Upbit's REST limits on this side (reference/rate-limits, docs/rest-api-best-practice 41·311-319줄): at most
 * [perSecond] calls per group in each clock second; `Remaining-Req: ...; sec=0` closes the rest of that second; 429
 * stops the group until the next second; 418 stops every call for a pause that doubles with each 418 in a row
 * ([firstBlock] .. [maxBlock]) and resets after a normal answer. Refusing at once (instead of sleeping) keeps request
 * threads free and lets market-server ask the next source.
 */
class UpbitRateGuard(
    private val clock: Clock,
    private val perSecond: Int = 10,
    private val firstBlock: Duration = Duration.ofSeconds(30),
    private val maxBlock: Duration = Duration.ofMinutes(30),
) {
    private val used = HashMap<String, Pair<Long, Int>>()
    private val pausedUntil = HashMap<String, Instant>()
    private var blockedUntil: Instant = Instant.EPOCH
    private var blocks = 0

    @Synchronized
    fun acquire(group: String) {
        val now = clock.instant()
        if (now.isBefore(blockedUntil)) throw UpbitFailure(UpbitErrorKind.BLOCKED, 418, seconds(now, blockedUntil))
        pausedUntil[group]?.takeIf { now.isBefore(it) }?.let { throw UpbitFailure(UpbitErrorKind.RATE_LIMITED, 429, seconds(now, it)) }
        val second = now.epochSecond
        val count = used[group]?.takeIf { it.first == second }?.second ?: 0
        if (count >= perSecond) throw UpbitFailure(UpbitErrorKind.RATE_LIMITED, null, 1)
        used[group] = second to count + 1
    }

    /** After each answer: the status and the `Remaining-Req` header of [group]. */
    @Synchronized
    fun observe(group: String, status: Int, remainingReq: String?) {
        val now = clock.instant()
        when (status) {
            418 -> {
                blocks += 1
                val pause = firstBlock.multipliedBy(1L shl (blocks - 1).coerceAtMost(16)).coerceAtMost(maxBlock)
                blockedUntil = now.plus(pause)
            }
            429 -> pausedUntil[group] = Instant.ofEpochSecond(now.epochSecond + 1)
            else -> if (status in 200..299) blocks = 0
        }
        val header = parse(remainingReq)
        if (header["group"] == group && header["sec"]?.toIntOrNull() == 0) used[group] = now.epochSecond to perSecond
    }

    /** The current 418 pause, for logs; null when not blocked. */
    @Synchronized
    fun blockedFor(): Duration? = clock.instant().let { now -> if (now.isBefore(blockedUntil)) Duration.between(now, blockedUntil) else null }

    private fun seconds(now: Instant, until: Instant) = Duration.between(now, until).toMillis().let { (it + 999) / 1000 }.coerceAtLeast(1)

    private fun parse(header: String?): Map<String, String> = header.orEmpty().split(';').mapNotNull { part ->
        part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() }
    }.toMap()
}
