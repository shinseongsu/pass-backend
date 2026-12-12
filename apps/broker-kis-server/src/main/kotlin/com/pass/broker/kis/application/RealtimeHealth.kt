package com.pass.broker.kis.application

import com.pass.contracts.event.BrokerHealthPayload
import java.time.Clock
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/**
 * `broker.health` for the quote WebSocket (06 7-4, component WS_QUOTE): sent when it goes up or down and once a minute.
 * `aggregateVersion` starts at the start-up time in microseconds and only grows, so it never goes back after a restart.
 */
class RealtimeHealth(private val events: BrokerEvents, private val upstream: () -> String, private val clock: Clock) {
    private val version = AtomicLong(clock.millis() * 1000)
    @Volatile private var up = false
    @Volatile private var reason: String? = "NOT_CONNECTED"
    @Volatile private var since: Instant = clock.instant()

    fun changed(up: Boolean, reason: String?) {
        if (this.up != up) since = clock.instant()
        this.up = up
        this.reason = reason
        publish()
    }

    /** Called every minute by the scheduler. */
    fun publish() {
        val payload = BrokerHealthPayload("KIS", ENVIRONMENT, "WS_QUOTE", if (up) "UP" else "DOWN", null, 0, reason, since, null, upstream())
        events.health(ENVIRONMENT, version.incrementAndGet(), payload)
    }

    private companion object {
        const val ENVIRONMENT = "kr-demo"
    }
}
