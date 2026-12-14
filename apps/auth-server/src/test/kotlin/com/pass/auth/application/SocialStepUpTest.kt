package com.pass.auth.application

import com.pass.auth.application.port.OAuthMode
import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.SocialProvider
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** 아키텍처 T-6 (사용자 결정 2026-12-13): a social account without a password confirms turning a strategy on by logging in again. */
class SocialStepUpTest {
    private val s = SocialFixture()
    private val f = s.f
    private val client = ClientNetwork("203.0.113.7", "Chrome/140")
    private val strategy = "0193a1f2-7c00-7000-8000-000000000011"

    private fun member(): Principal {
        val pending = s.roundTrip() as SocialOutcome.NeedsSignUp
        val result = s.social.completeSignUp(pending.pendingKey, "소셜 사용자", f.requiredTerms, null, client)
        return Principal(result.user.id, result.opened.session.sessionId)
    }

    private fun back(url: String) = s.social.callback(SocialProvider.KAKAO, "code-2", url.substringAfter("state="), null, null, null, client)

    @Test
    fun `no password asks for a social login, which gives the same one-time token for that strategy`() {
        val me = member()
        assertThatThrownBy { s.stepUps.issue(me, "anything", "STRATEGY_ENABLE", strategy) }
            .isInstanceOfSatisfying(AuthFailure::class.java) { assertThat(it.code).isEqualTo("SOCIAL_REAUTH_REQUIRED") }
        val outcome = back(s.social.startStepUp(SocialProvider.KAKAO, me, "STRATEGY_ENABLE", strategy, "/strategies")) as SocialOutcome.SteppedUp
        assertThat(outcome.target to outcome.next).isEqualTo(strategy to "/strategies")
        assertThat(s.stepUps.consume(me.userId, outcome.stepUp.stepUpToken, "STRATEGY_ENABLE", "0193a1f2-7c00-7000-8000-000000000012")).isFalse()
        val again = back(s.social.startStepUp(SocialProvider.KAKAO, me, "STRATEGY_ENABLE", strategy, "/strategies")) as SocialOutcome.SteppedUp
        assertThat(s.stepUps.consume(me.userId, again.stepUp.stepUpToken, "STRATEGY_ENABLE", strategy)).isTrue()
        assertThat(s.stepUps.consume(me.userId, again.stepUp.stepUpToken, "STRATEGY_ENABLE", strategy)).isFalse()
    }

    @Test
    fun `another social account, an unlinked provider or a bad target gets no token`() {
        val me = member()
        val url = s.social.startStepUp(SocialProvider.KAKAO, me, "STRATEGY_ENABLE", strategy, "/strategies")
        s.profile = s.profile.copy(subject = "kakao-someone-else")
        assertThat(back(url)).isEqualTo(SocialOutcome.Failed("other-account", OAuthMode.STEP_UP))
        assertThatThrownBy { s.social.startStepUp(SocialProvider.GOOGLE, me, "STRATEGY_ENABLE", strategy, null) }
            .isInstanceOfSatisfying(AuthFailure::class.java) { assertThat(it.code).isEqualTo("PROVIDER_NOT_LINKED") }
        assertThatThrownBy { s.social.startStepUp(SocialProvider.KAKAO, me, "ORDER", strategy, null) }
            .isInstanceOfSatisfying(AuthFailure::class.java) { assertThat(it.code).isEqualTo("STEP_UP_INVALID_REQUEST") }
        assertThat(s.grants).isEmpty()
    }
}
