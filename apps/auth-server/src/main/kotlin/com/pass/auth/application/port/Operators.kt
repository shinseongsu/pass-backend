package com.pass.auth.application.port

import com.pass.auth.domain.OperatorAccount
import java.time.Duration
import java.time.Instant

interface Operators {
    fun byLoginId(loginId: String): OperatorAccount?
    fun byId(id: String): OperatorAccount?
    fun save(operator: OperatorAccount): OperatorAccount
}

/** An operator session (Redis `auth:op-session:{sid}`): ends after 30 idle minutes or 8 hours at most (09 16장). */
data class OperatorSession(val sessionId: String, val operatorId: String, val createdAt: Instant, val absoluteExpiresAt: Instant)

interface OperatorSessions {
    fun create(session: OperatorSession, idle: Duration)
    fun find(sessionId: String): OperatorSession?

    /** Extends the idle time, never past the absolute end. False when the session is gone or over. */
    fun touch(sessionId: String, idle: Duration, now: Instant): Boolean
    fun revoke(sessionId: String)
}
