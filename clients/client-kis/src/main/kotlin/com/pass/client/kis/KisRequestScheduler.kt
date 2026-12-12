package com.pass.client.kis

// The official example uses 0.5s; the paper account returned EGW00201 at that pace.
// Keep a conservative gap after each response (default 1s), not a claimed broker quota.
// One instance per app key coordinates domestic, overseas and concurrent requests.
// Later (stage 7) this grows an order-first queue (06-증권사-연결.md 3장).
class KisRequestScheduler(
    private val intervalNanos: Long = 1_000_000_000L,
    private val nanoTime: () -> Long = System::nanoTime,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    private var completedAt: Long? = null

    @Synchronized
    fun <T> execute(request: () -> T): T {
        completedAt?.let {
            val remaining = intervalNanos - (nanoTime() - it)
            if (remaining > 0) sleep((remaining + 999_999) / 1_000_000)
        }
        return try {
            request()
        } finally {
            completedAt = nanoTime()
        }
    }
}
