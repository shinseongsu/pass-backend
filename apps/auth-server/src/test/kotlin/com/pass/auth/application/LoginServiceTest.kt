package com.pass.auth.application

import com.pass.auth.domain.ClientNetwork
import com.pass.contracts.event.SecurityEventType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class LoginServiceTest {
    private val f = Fixture()
    private val client = ClientNetwork("203.0.113.7", "Mozilla/5.0 (Windows NT 10.0) Chrome/140")
    private val password = "correct horse battery"

    private fun registered(verify: Boolean = true) {
        f.signUp.signUp(SignUpCommand("me@example.com", password, "나", f.requiredTerms), client)
        if (verify) f.signUp.confirmEmail(f.lastLinkToken())
    }

    private fun attempt(pass: String = password, email: String = "me@example.com", device: String? = null, from: ClientNetwork = client) =
        f.login.login(LoginCommand(email, pass, device), from)

    @Test
    fun `a good login opens a session on a new device`() {
        registered()

        val result = attempt()

        assertThat(f.sessions).containsKey(result.opened.session.sessionId)
        assertThat(result.opened.refreshToken).isNotBlank()
        assertThat(result.device.isNew).isTrue()
        assertThat(f.security.map { it.type }).containsExactly(SecurityEventType.NEW_DEVICE_LOGIN, SecurityEventType.LOGIN_SUCCEEDED)

        val again = attempt(device = result.device.deviceKey, from = ClientNetwork("198.51.100.9", client.userAgent))
        assertThat(again.device.isNew).isFalse()
        assertThat(f.security.map { it.type }).contains(SecurityEventType.NEW_NETWORK_LOGIN)
    }

    @Test
    fun `unknown email and wrong password look the same, and the unknown one still costs a hash`() {
        registered()

        assertThatThrownBy { attempt(email = "nobody@example.com") }.hasFieldOrPropertyWithValue("code", "INVALID_CREDENTIALS")
        assertThatThrownBy { attempt(pass = "wrong password!!") }.hasFieldOrPropertyWithValue("code", "INVALID_CREDENTIALS")
        assertThat(f.burned).isEqualTo(1)
    }

    @Test
    fun `five wrong passwords lock the account, even against the right password`() {
        registered()
        repeat(4) { assertThatThrownBy { attempt(pass = "wrong password!!") }.hasFieldOrPropertyWithValue("status", 401) }

        assertThatThrownBy { attempt(pass = "wrong password!!") }.hasFieldOrPropertyWithValue("code", "ACCOUNT_LOCKED")
        assertThatThrownBy { attempt() }.hasFieldOrPropertyWithValue("code", "ACCOUNT_LOCKED")
        assertThat(f.security.count { it.type == SecurityEventType.LOGIN_FAILED }).isEqualTo(3)
        assertThat(f.security.last().type).isEqualTo(SecurityEventType.ACCOUNT_LOCKED)

        f.now = f.now.plusSeconds(15 * 60 + 1)
        assertThat(attempt().user.lockLevel).isEqualTo(1)
    }

    @Test
    fun `an address that was never confirmed cannot log in, but only the owner of the password learns that`() {
        registered(verify = false)

        assertThatThrownBy { attempt(pass = "wrong password!!") }.hasFieldOrPropertyWithValue("code", "INVALID_CREDENTIALS")
        assertThatThrownBy { attempt() }.hasFieldOrPropertyWithValue("code", "EMAIL_NOT_VERIFIED")
    }

    @Test
    fun `twenty failures from one network block that network`() {
        registered()
        repeat(20) { i -> runCatching { attempt(email = "u$i@example.com") } }

        assertThatThrownBy { attempt() }.hasFieldOrPropertyWithValue("code", "RATE_LIMITED")
    }

    @Test
    fun `a password reset logs out every session and the old password stops working`() {
        registered()
        attempt()
        f.passwords.requestReset("ME@example.com")

        f.passwords.reset(f.lastLinkToken(), "a brand new password")

        assertThat(f.sessions).isEmpty()
        assertThat(f.revoked.values).containsOnly(com.pass.auth.application.port.RevokeReason.PASSWORD_CHANGED)
        assertThatThrownBy { attempt() }.hasFieldOrPropertyWithValue("code", "INVALID_CREDENTIALS")
        assertThat(attempt(pass = "a brand new password").opened.refreshToken).isNotNull()
    }
}
