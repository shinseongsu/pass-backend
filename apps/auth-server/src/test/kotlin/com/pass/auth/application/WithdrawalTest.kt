package com.pass.auth.application

import com.pass.auth.domain.AppUser
import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.UserStatus
import com.pass.contracts.event.UserEventType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class WithdrawalTest {
    private val s = SocialFixture()
    private val f = s.f
    private val client = ClientNetwork("203.0.113.7", "Chrome/140")

    @Test
    fun `a password user confirms with the password, and personal data is gone afterwards`() {
        f.signUp.signUp(SignUpCommand("me@example.com", "correct horse battery", "나", f.requiredTerms), client)
        f.signUp.confirmEmail(f.lastLinkToken())
        val login = f.login.login(LoginCommand("me@example.com", "correct horse battery", null), client)
        val principal = Principal(login.user.id, login.opened.session.sessionId)

        assertThatThrownBy { s.membership.withdraw(principal, "wrong password!!") }.hasFieldOrPropertyWithValue("code", "INVALID_CREDENTIALS")
        s.membership.withdraw(principal, "correct horse battery")

        val user = f.users.getValue(login.user.id)
        assertThat(user.status).isEqualTo(UserStatus.WITHDRAWN)
        assertThat(user.displayName).isEqualTo(AppUser.WITHDRAWN_NAME)
        assertThat(user.contactEmail).isNull()
        assertThat(f.credentials).isEmpty()
        assertThat(f.devices).isEmpty()
        assertThat(f.sessions).isEmpty()
        assertThat(f.terms).isNotEmpty()
        assertThat(f.userEvents.last().type).isEqualTo(UserEventType.WITHDRAWN)
        assertThatThrownBy { f.login.login(LoginCommand("me@example.com", "correct horse battery", null), client) }
            .hasFieldOrPropertyWithValue("code", "INVALID_CREDENTIALS")
    }

    @Test
    fun `a social-only user must have logged in within ten minutes`() {
        val pending = s.roundTrip() as SocialOutcome.NeedsSignUp
        val login = s.social.completeSignUp(pending.pendingKey, "소셜", f.requiredTerms, null, client)
        val principal = Principal(login.user.id, login.opened.session.sessionId)
        f.now = f.now.plusSeconds(11 * 60)

        assertThatThrownBy { s.membership.withdraw(principal, null) }.hasFieldOrPropertyWithValue("code", "REAUTH_REQUIRED")
        val fresh = s.roundTrip() as SocialOutcome.LoggedIn
        s.membership.withdraw(Principal(login.user.id, fresh.result.opened.session.sessionId), null)

        assertThat(s.identities).isEmpty()
        // The provider account is free again: the next login starts a new sign-up.
        assertThat(s.roundTrip()).isInstanceOf(SocialOutcome.NeedsSignUp::class.java)
    }
}
