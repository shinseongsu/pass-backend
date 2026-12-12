package com.pass.auth.application

import com.pass.auth.application.port.OAuthMode
import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.SocialProvider
import com.pass.auth.domain.UserStatus
import com.pass.contracts.event.UserEventType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class SocialLoginServiceTest {
    private val s = SocialFixture()
    private val f = s.f
    private val client = ClientNetwork("203.0.113.7", "Chrome/140")

    private fun signUpFirst(): LoginResult {
        val pending = s.roundTrip() as SocialOutcome.NeedsSignUp
        return s.social.completeSignUp(pending.pendingKey, "  새 사용자 ", f.requiredTerms, null, client)
    }

    @Test
    fun `the state is used once, PKCE travels with it, and a forged state is refused`() {
        val url = s.social.start(SocialProvider.KAKAO, OAuthMode.LOGIN, null, "https://evil.example")
        val state = url.substringAfter("state=")
        assertThat(s.lastAuthorization!!.codeChallenge).isEqualTo(SocialLoginService.challenge(s.states.values.single().codeVerifier!!))
        assertThat(s.states.values.single().next).isEqualTo("/")

        assertThat(s.social.callback(SocialProvider.KAKAO, "c", "forged", null, null, null, client)).isEqualTo(SocialOutcome.Failed("state", OAuthMode.LOGIN))
        assertThat(s.social.callback(SocialProvider.GOOGLE, "c", state, null, null, null, client)).isEqualTo(SocialOutcome.Failed("state", OAuthMode.LOGIN))
        assertThat(s.sentCodes).isEmpty()
    }

    @Test
    fun `cancelled and rejected logins become short reasons`() {
        val url = s.social.start(SocialProvider.KAKAO, OAuthMode.LOGIN, null, null)
        assertThat(s.social.callback(SocialProvider.KAKAO, null, url.substringAfter("state="), "access_denied", null, null, client))
            .isEqualTo(SocialOutcome.Failed("cancelled", OAuthMode.LOGIN))
        assertThat(s.roundTrip(code = "bad")).isEqualTo(SocialOutcome.Failed("provider", OAuthMode.LOGIN))
    }

    @Test
    fun `a first login waits for the terms, then the account is active and the next login goes straight in`() {
        val result = signUpFirst()

        assertThat(result.user.status).isEqualTo(UserStatus.ACTIVE)
        assertThat(result.user.displayName).isEqualTo("새 사용자")
        assertThat(result.user.contactEmail).isEqualTo("me@example.com")
        assertThat(f.userEvents.single().type).isEqualTo(UserEventType.ACTIVATED)
        assertThat(s.pendings).isEmpty()
        val again = s.roundTrip() as SocialOutcome.LoggedIn
        assertThat(again.result.user.id).isEqualTo(result.user.id)
        assertThat(again.next).isEqualTo("/holdings")
        assertThat(s.identities.single().lastLoginAt).isNotNull()
    }

    @Test
    fun `the same email as a password account does not take that account over`() {
        f.signUp.signUp(SignUpCommand("me@example.com", "correct horse battery", "원래 주인", f.requiredTerms), client)
        f.signUp.confirmEmail(f.lastLinkToken())

        val social = signUpFirst()

        assertThat(f.users).hasSize(2)
        assertThat(social.user.displayName).isEqualTo("새 사용자")
        assertThat(s.identities.single().userId).isEqualTo(social.user.id)
    }

    @Test
    fun `an unverified provider email is neither the contact address nor an invitation (결정 B1)`() {
        s.profile = s.profile.copy(emailVerified = false)
        assertThatThrownBy { signUpFirst() }.hasFieldOrPropertyWithValue("code", "SIGNUP_NOT_INVITED")
        assertThat(f.users).isEmpty()
    }

    @Test
    fun `linking adds a method to the logged-in user, never one that belongs to someone else`() {
        val owner = signUpFirst().user.id
        f.signUp.signUp(SignUpCommand("other@example.com", "correct horse battery", "다른 사람", f.requiredTerms), client)
        f.signUp.confirmEmail(f.lastLinkToken())
        val other = f.credentials.values.single { it.loginEmail == "other@example.com" }.userId

        assertThat(s.roundTrip(OAuthMode.LINK, other)).isEqualTo(SocialOutcome.Failed("already-linked", OAuthMode.LINK))
        s.profile = s.profile.copy(subject = "kakao-2")
        assertThat(s.roundTrip(OAuthMode.LINK, other)).isEqualTo(SocialOutcome.Linked(SocialProvider.KAKAO))
        assertThat(s.identities.map { it.userId }).containsExactlyInAnyOrder(owner, other)
    }

    @Test
    fun `the last login method cannot be removed`() {
        val user = signUpFirst().user.id
        assertThatThrownBy { s.membership.unlink(user, SocialProvider.KAKAO) }.hasFieldOrPropertyWithValue("code", "LAST_LOGIN_METHOD")
        s.profile = s.profile.copy(subject = "google-1")
        val url = s.social.start(SocialProvider.GOOGLE, OAuthMode.LINK, user, null)
        s.social.callback(SocialProvider.GOOGLE, "c", url.substringAfter("state="), null, null, null, client)

        s.membership.unlink(user, SocialProvider.KAKAO)

        assertThat(s.membership.methods(user).identities.map { it.provider }).containsExactly(SocialProvider.GOOGLE)
    }
}
