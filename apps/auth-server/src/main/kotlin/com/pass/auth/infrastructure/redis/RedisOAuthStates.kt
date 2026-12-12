package com.pass.auth.infrastructure.redis

import com.pass.auth.application.port.OAuthState
import com.pass.auth.application.port.OAuthStates
import com.pass.auth.application.port.PendingSignUp
import java.time.Duration
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/** `auth:oauth:state:{hash}` (used once, GETDEL) and `auth:oauth:pending:{hash}` (09-회원-가상계좌.md 5장). */
@Component
class RedisOAuthStates(private val redis: StringRedisTemplate, private val mapper: JsonMapper) : OAuthStates {
    override fun saveState(key: String, state: OAuthState, ttl: Duration) =
        redis.opsForValue().set(STATE + key, mapper.writeValueAsString(state), ttl)

    override fun takeState(key: String): OAuthState? =
        redis.opsForValue().getAndDelete(STATE + key)?.let { mapper.readValue(it, OAuthState::class.java) }

    override fun savePending(key: String, pending: PendingSignUp, ttl: Duration) =
        redis.opsForValue().set(PENDING + key, mapper.writeValueAsString(pending), ttl)

    override fun pending(key: String): PendingSignUp? =
        redis.opsForValue().get(PENDING + key)?.let { mapper.readValue(it, PendingSignUp::class.java) }

    override fun deletePending(key: String) {
        redis.delete(PENDING + key)
    }

    private companion object {
        const val STATE = "auth:oauth:state:"
        const val PENDING = "auth:oauth:pending:"
    }
}
