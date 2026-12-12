package com.pass.instrument.infrastructure.redis

import com.pass.contracts.event.FxPayload
import com.pass.contracts.event.InstrumentPayload
import com.pass.instrument.application.port.ReferenceCache
import com.pass.support.logging.field
import java.time.Duration
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/**
 * `instrument:{exchange}:{symbol}` and `instrument:fx:{pair}:latest` (03 5장), one day each.
 * The cache is optional: when Redis fails, reads go to MySQL and nothing breaks.
 */
@Component
class RedisReferenceCache(private val redis: StringRedisTemplate, private val mapper: JsonMapper) : ReferenceCache {
    private val log = LoggerFactory.getLogger("instrument.cache")

    override fun instrument(exchange: String, symbol: String) = read(instrumentKey(exchange, symbol), InstrumentPayload::class.java)

    override fun putInstrument(payload: InstrumentPayload) = write(instrumentKey(payload.exchange, payload.symbol), payload)

    override fun fx(pair: String) = read(fxKey(pair), FxPayload::class.java)

    override fun putFx(payload: FxPayload) = write(fxKey(payload.pair), payload)

    override fun evictInstrument(exchange: String, symbol: String) = quietly { redis.delete(instrumentKey(exchange, symbol)) }

    override fun evictFx(pair: String) = quietly { redis.delete(fxKey(pair)) }

    private fun <T> read(key: String, type: Class<T>): T? =
        runCatching { redis.opsForValue().get(key)?.let { mapper.readValue(it, type) } }.onFailure(::warn).getOrNull()

    private fun write(key: String, value: Any) = quietly { redis.opsForValue().set(key, mapper.writeValueAsString(value), TTL) }

    private fun quietly(action: () -> Unit) {
        runCatching(action).onFailure(::warn)
    }

    private fun warn(failure: Throwable) {
        log.atWarn().field("event", "instrument.cache.failed").field("result", "skipped").field("errorClass", failure.javaClass.simpleName)
            .log("instrument.cache.failed")
    }

    private companion object {
        val TTL: Duration = Duration.ofDays(1)
        fun instrumentKey(exchange: String, symbol: String) = "instrument:$exchange:$symbol"
        fun fxKey(pair: String) = "instrument:fx:$pair:latest"
    }
}
