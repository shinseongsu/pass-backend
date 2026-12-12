package com.pass.auth.application

import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.SignupInvitations
import com.pass.auth.domain.SocialProvider
import com.pass.auth.application.port.SocialProfile
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** 결정 B1: only invited addresses (or `@domain`) may create an account; nothing is stored or mailed otherwise. */
class SignupInvitationTest {
    private val client = ClientNetwork("203.0.113.7", "Chrome/140")

    @Test
    fun `addresses and whole domains match lower-cased, an empty list invites nobody`() {
        val list = SignupInvitations(listOf(" Kim@Pass.Example ", "@friends.example", "@", "not-an-address"))
        assertThat(list.invited("kim@pass.example")).isTrue()
        assertThat(list.invited("lee@friends.example")).isTrue()
        assertThat(list.invited("lee@sub.friends.example")).isFalse()
        assertThat(list.invited("lee@pass.example")).isFalse()
        assertThat(list.invited(null)).isFalse()
        assertThat(list.size).isEqualTo(2)
        assertThat(SignupInvitations(emptyList()).invited("kim@pass.example")).isFalse()
    }

    @Test
    fun `an address that is not invited gets 403 and nothing is stored or mailed`() {
        val f = Fixture()
        assertThatThrownBy { f.signUp.signUp(SignUpCommand("stranger@elsewhere.example", "correct horse battery", "나", f.requiredTerms), client) }
            .hasFieldOrPropertyWithValue("status", 403).hasFieldOrPropertyWithValue("code", "SIGNUP_NOT_INVITED")
        assertThat(f.users).isEmpty()
        assertThat(f.mails).isEmpty()
    }

    @Test
    fun `a first social login needs an invited address the provider has checked`() {
        val s = SocialFixture()
        s.profile = SocialProfile(SocialProvider.KAKAO, "kakao-2", "stranger@elsewhere.example", true, "카카오")
        val pending = s.roundTrip() as SocialOutcome.NeedsSignUp
        assertThatThrownBy { s.social.completeSignUp(pending.pendingKey, "나", s.f.requiredTerms, null, client) }
            .hasFieldOrPropertyWithValue("code", "SIGNUP_NOT_INVITED")
        val unchecked = SocialFixture()
        unchecked.profile = SocialProfile(SocialProvider.KAKAO, "kakao-3", "me@example.com", false, "카카오")
        val again = unchecked.roundTrip() as SocialOutcome.NeedsSignUp
        assertThatThrownBy { unchecked.social.completeSignUp(again.pendingKey, "나", unchecked.f.requiredTerms, null, client) }
            .hasFieldOrPropertyWithValue("code", "SIGNUP_NOT_INVITED")
        assertThat(s.f.users).isEmpty()
        assertThat(unchecked.f.users).isEmpty()
    }
}
