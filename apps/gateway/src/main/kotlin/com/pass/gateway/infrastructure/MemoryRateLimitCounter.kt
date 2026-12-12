package com.pass.gateway.infrastructure

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** In-memory counters, used only while Redis cannot be reached (02 10장). Lost on restart, which is safe. */
class MemoryRateLimitCounter(private val nowMillis: () -> Long = System::currentTimeMillis) {
    private class Entry(val count: AtomicLong, val expiresAt: Long)
    private val entries = ConcurrentHashMap<String, Entry>()

    fun incrementAndGet(key: String, ttlSeconds: Long): Long {
        val now = nowMillis()
        if (entries.size > MAX_KEYS) entries.entries.removeIf { it.value.expiresAt <= now }
        val entry = entries.compute(key) { _, old -> old?.takeIf { it.expiresAt > now } ?: Entry(AtomicLong(), now + ttlSeconds * 1000) }!!
        return entry.count.incrementAndGet()
    }

    private companion object {
        const val MAX_KEYS = 10_000
    }
}
