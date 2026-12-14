package com.pass.data.flink.domain

/**
 * The state of one alert key, kept in Flink keyed state (a plain class with a no-argument constructor, so Flink
 * stores it as a POJO). [version] 0 = never fired.
 */
class AlertState {
    var firing: Boolean = false
    var version: Long = 0
    var firstSeenAt: Long = 0
    /** Bad windows in a row, for rules that need several (CDC_LATENCY_HIGH: 3 minutes). */
    var streak: Int = 0
}

/**
 * Turns "the condition holds / no longer holds" into `data.alert` events (08 7.1): only a change of state makes an
 * event, so a condition that stays true sends one FIRING and nothing more until it RESOLVES.
 *
 * The version is the time of the change in milliseconds, raised to previous + 1 when two changes share a millisecond.
 * It always grows, also after a restart from an empty state (08 7.1 바꾼 점: "1씩 증가" would restart at 1 and the
 * receivers would drop the new alert as an old version). Replaying from a checkpoint gives the same times, so the same
 * versions: a re-sent alert is dropped as a duplicate.
 */
class AlertBook(private val type: AlertType, private val producer: String) : java.io.Serializable {
    fun fire(state: AlertState, key: String, subject: AlertSubject, observed: Observed, message: String, now: Long): DataAlert? {
        if (state.firing) return null
        state.firing = true
        state.firstSeenAt = now
        state.version = maxOf(state.version + 1, now)
        return alert(DataAlert.FIRING, state, key, subject, observed, message, now)
    }

    fun resolve(state: AlertState, key: String, subject: AlertSubject, observed: Observed, message: String, now: Long): DataAlert? {
        if (!state.firing) return null
        state.firing = false
        state.version = maxOf(state.version + 1, now)
        return alert(DataAlert.RESOLVED, state, key, subject, observed, message, now)
    }

    fun key(vararg parts: String?): String = (listOf(type.name) + parts.map { it ?: "-" }).joinToString(":").take(160)

    private fun alert(state: String, s: AlertState, key: String, subject: AlertSubject, observed: Observed, message: String, now: Long) =
        DataAlert(type, state, key, s.version, subject, observed, message, s.firstSeenAt, now, producer)
}
