package com.pass.notification.infrastructure.instrument

import com.pass.notification.application.port.InstrumentNames
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * instrument-server `GET /internal/v1/instruments/{exchange}/{symbol}` (signed, allow list: notification-server on that one
 * path, 03 6.5). Names are kept 6 hours, an unknown instrument (404) 10 minutes. When instrument fails, the last name is
 * used however old, and with none the message keeps the code (결정 A4). Only safe-looking codes are sent in the path.
 */
class InstrumentNameClient(private val instrument: InternalClient, private val clock: Clock) : InstrumentNames {
    data class Detail(val nameKo: String = "", val nameEn: String? = null)

    private class Entry(val at: Instant, val name: String?)

    private val cache = ConcurrentHashMap<String, Entry>()

    override fun name(exchange: String, symbol: String): String? {
        if (!EXCHANGE.matches(exchange) || !SYMBOL.matches(symbol)) return null
        val key = "$exchange:$symbol"
        val now = clock.instant()
        val old = cache[key]
        if (old != null && Duration.between(old.at, now) < (if (old.name != null) KEEP else KEEP_MISSING)) return old.name
        val name = try {
            instrument.get<Detail>("/internal/v1/instruments/$exchange/$symbol").let { d -> d.nameKo.ifBlank { d.nameEn.orEmpty() } }
                .trim().take(MAX_NAME).ifBlank { null }
        } catch (failure: InternalCallFailure) {
            if (failure.status != 404) return old?.name
            null
        } catch (_: RuntimeException) {
            return old?.name
        }
        if (cache.size >= MAX_ENTRIES) cache.clear()
        cache[key] = Entry(now, name)
        return name
    }

    private companion object {
        val EXCHANGE = Regex("[A-Z]{2,5}")
        val SYMBOL = Regex("[A-Z0-9.]{1,12}")
        val KEEP: Duration = Duration.ofHours(6)
        val KEEP_MISSING: Duration = Duration.ofMinutes(10)
        const val MAX_ENTRIES = 10_000
        const val MAX_NAME = 40
    }
}
