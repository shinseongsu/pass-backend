package com.pass.auth.domain

import java.time.Duration
import java.time.Instant

/**
 * Login failure lock (02-입구-인증-관리.md 6.2 흐름 규칙, 사용자 결정 14장 3).
 * 5 failures within 15 minutes lock the account: 15 minutes, then 1 hour, 6 hours, 24 hours (maximum).
 * The level falls back to 0 when the last lock ended more than 24 hours ago.
 */
object LockPolicy {
    const val MAX_FAILURES = 5
    val FAILURE_WINDOW: Duration = Duration.ofMinutes(15)
    /** Failures from one IP (any account) that block that IP for [FAILURE_WINDOW]. */
    const val MAX_IP_FAILURES = 20
    /** Failures from which every further failure is reported as `LOGIN_FAILED` (02 7.1). */
    const val REPORT_FROM_FAILURE = 3
    private val durations = listOf(Duration.ofMinutes(15), Duration.ofHours(1), Duration.ofHours(6), Duration.ofHours(24))
    private val levelReset: Duration = Duration.ofHours(24)

    data class Lock(val level: Int, val until: Instant)

    fun next(currentLevel: Int, lastLockedUntil: Instant?, now: Instant): Lock {
        val quiet = lastLockedUntil == null || lastLockedUntil.plus(levelReset).isBefore(now)
        val level = if (quiet) 0 else currentLevel.coerceIn(0, durations.size)
        return Lock(level = (level + 1).coerceAtMost(durations.size), until = now.plus(durations[level.coerceAtMost(durations.size - 1)]))
    }
}
