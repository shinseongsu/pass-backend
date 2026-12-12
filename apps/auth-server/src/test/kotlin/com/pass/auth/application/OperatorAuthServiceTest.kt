package com.pass.auth.application

import com.pass.auth.application.port.OperatorSession
import com.pass.auth.application.port.OperatorSessions
import com.pass.auth.application.port.Operators
import com.pass.auth.application.port.SecretBox
import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.OperatorAccount
import com.pass.auth.domain.OperatorStatus
import com.pass.auth.domain.Totp
import com.pass.contracts.event.SecurityEventType
import java.time.Duration
import java.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class OperatorAuthServiceTest {
    private val f = Fixture()
    private val operators = mutableMapOf<String, OperatorAccount>()
    private val sessions = mutableMapOf<String, Pair<OperatorSession, Instant>>()
    private val store = object : Operators {
        override fun byLoginId(loginId: String) = operators.values.firstOrNull { it.loginId == loginId }
        override fun byId(id: String) = operators[id]
        override fun save(operator: OperatorAccount) = operator.also { operators[it.id] = it }
    }
    private val sessionStore = object : OperatorSessions {
        override fun create(session: OperatorSession, idle: Duration) { sessions[session.sessionId] = session to f.now.plus(idle) }
        override fun find(sessionId: String) = sessions[sessionId]?.takeIf { it.second.isAfter(f.now) }?.first
        override fun touch(sessionId: String, idle: Duration, now: Instant): Boolean {
            val session = find(sessionId) ?: return false
            if (!session.absoluteExpiresAt.isAfter(now)) return false
            sessions[sessionId] = session to minOf(now.plus(idle), session.absoluteExpiresAt)
            return true
        }
        override fun revoke(sessionId: String) { sessions.remove(sessionId) }
    }
    private val box = object : SecretBox {
        override fun seal(plain: ByteArray) = plain.reversedArray()
        override fun open(sealed: ByteArray) = sealed.reversedArray()
    }
    private val service = OperatorAuthService(store, sessionStore, f.hasher, box, f.counterStore, f.issuer, f.events, f.clock)
    private val admin = OperatorAdminService(store, f.accounts, f.hasher, box)
    private val client = ClientNetwork("10.0.0.5", "Chrome/140")
    private val created = admin.create("ops", "운영자", "operator password 1")
    private val secret = operators.values.single().totpSecretEnc.let(box::open)

    private fun code(at: Instant = f.now) = Totp.code(secret, at.epochSecond / Totp.STEP_SECONDS)

    @Test
    fun `password and OTP are both required, and the answer never says which was wrong`() {
        assertThatThrownBy { service.login("ops", "operator password 1", "000000", client) }.hasFieldOrPropertyWithValue("code", "INVALID_CREDENTIALS")
        assertThatThrownBy { service.login("ops", "wrong password!!", code(), client) }.hasFieldOrPropertyWithValue("code", "INVALID_CREDENTIALS")
        assertThatThrownBy { service.login("nobody", "operator password 1", code(), client) }.hasFieldOrPropertyWithValue("code", "INVALID_CREDENTIALS")

        val login = service.login("ops", "operator password 1", code(), client)

        assertThat(login.access.value).startsWith("at:pass-admin:")
        assertThat(operators.values.single().failedCount).isZero()
        assertThat(created.otpUri).startsWith("otpauth://totp/")
    }

    @Test
    fun `an OTP code works only once`() {
        val first = code()
        service.login("ops", "operator password 1", first, client)
        assertThatThrownBy { service.login("ops", "operator password 1", first, client) }.hasFieldOrPropertyWithValue("code", "INVALID_CREDENTIALS")
    }

    @Test
    fun `five failures lock until a local command unlocks`() {
        repeat(4) { runCatching { service.login("ops", "wrong password!!", code(), client) } }
        assertThatThrownBy { service.login("ops", "wrong password!!", code(), client) }.hasFieldOrPropertyWithValue("code", "ACCOUNT_LOCKED")
        f.now = f.now.plusSeconds(3600)
        assertThatThrownBy { service.login("ops", "operator password 1", code(), client) }.hasFieldOrPropertyWithValue("code", "ACCOUNT_LOCKED")
        assertThat(f.security.map { it.type }).contains(SecurityEventType.OPERATOR_LOCKED)

        admin.unlockOperator("ops")

        assertThat(operators.values.single().status).isEqualTo(OperatorStatus.ACTIVE)
        assertThat(service.login("ops", "operator password 1", code(), client).operator.loginId).isEqualTo("ops")
    }

    @Test
    fun `thirty idle minutes or eight hours end the session, and refresh cannot stretch it`() {
        val login = service.login("ops", "operator password 1", code(), client)
        val token = login.access.value
        f.now = f.now.plus(Duration.ofMinutes(29))
        assertThat(service.refresh(token).access.value).isNotBlank()
        f.now = f.now.plus(Duration.ofMinutes(31))
        assertThatThrownBy { service.refresh(token) }.hasFieldOrPropertyWithValue("code", "SESSION_EXPIRED")

        val second = service.login("ops", "operator password 1", code(), client).access.value
        repeat(16) { f.now = f.now.plus(Duration.ofMinutes(29)); service.refresh(second) }
        f.now = f.now.plus(Duration.ofMinutes(29))
        assertThatThrownBy { service.refresh(second) }.hasFieldOrPropertyWithValue("code", "SESSION_EXPIRED")
    }

    @Test
    fun `a customer token is not an operator token`() {
        val customer = f.issuer.issue("user-1", "sid-1", listOf("USER"), f.now)
        assertThatThrownBy { service.current(customer.value) }.hasFieldOrPropertyWithValue("code", "UNAUTHENTICATED")
    }
}
