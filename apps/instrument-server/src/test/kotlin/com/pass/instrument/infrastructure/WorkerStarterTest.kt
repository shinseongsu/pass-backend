package com.pass.instrument.infrastructure

import com.pass.instrument.infrastructure.temporal.WorkerStarter
import java.time.Duration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Found in a real run (2026-12-09): Temporal down made the instrument server quit at start-up. Now it keeps trying. */
class WorkerStarterTest {
    @Test
    fun `an unreachable Temporal server is retried until the worker starts`() {
        var calls = 0
        val waits = mutableListOf<Duration>()
        val failures = mutableListOf<Int>()
        WorkerStarter.untilStarted({ if (++calls < 3) throw IllegalStateException("UNAVAILABLE") }, Duration.ofSeconds(30), { waits += it }) { _, attempt ->
            failures += attempt
        }
        assertThat(calls).isEqualTo(3)
        assertThat(failures).containsExactly(1, 2)
        assertThat(waits).containsExactly(Duration.ofSeconds(30), Duration.ofSeconds(30))
    }
}
