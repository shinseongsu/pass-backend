package com.pass.auth.infrastructure.redis

import com.pass.auth.application.port.StepUpGrant
import com.pass.auth.application.port.StepUpTokens
import java.time.Duration
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/** `auth:stepup:{tokenHash}` (02 5장): JSON grant, 120 s, GETDEL so a token works once. The raw token is never stored. */
@Component
class RedisStepUpTokens(private val redis: StringRedisTemplate, private val mapper: JsonMapper) : StepUpTokens {
    override fun save(tokenHash: String, grant: StepUpGrant, ttl: Duration) =
        redis.opsForValue().set(KEY + tokenHash, mapper.writeValueAsString(grant), ttl)

    override fun take(tokenHash: String): StepUpGrant? =
        redis.opsForValue().getAndDelete(KEY + tokenHash)?.let { mapper.readValue(it, StepUpGrant::class.java) }

    private companion object {
        const val KEY = "auth:stepup:"
    }
}
