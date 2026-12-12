package com.pass.auth.application

import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.UserStatus
import com.pass.contracts.event.UserEventType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class SignUpServiceTest {
    private val f = Fixture()
    private val client = ClientNetwork("203.0.113.7", "Mozilla/5.0 (Macintosh; Mac OS X) Chrome/140 Safari/537")
    private fun command(email: String = "Me@Example.com", password: String = "correct horse battery", name: String = "나") =
        SignUpCommand(email, password, name, f.requiredTerms)

    @Test
    fun `sign-up stores a pending user and mails a link that activates it once`() {
        f.signUp.signUp(command(), client)

        val user = f.users.values.single()
        assertThat(user.status).isEqualTo(UserStatus.PENDING_EMAIL)
        assertThat(f.credentials.values.single().loginEmail).isEqualTo("me@example.com")
        assertThat(f.terms.map { it.id.termsCode }).containsExactly("SERVICE", "PRIVACY")
        assertThat(f.mails.single().to).isEqualTo("me@example.com")
        val token = f.lastLinkToken()

        f.signUp.confirmEmail(token)

        assertThat(user.status).isEqualTo(UserStatus.ACTIVE)
        assertThat(user.contactEmail).isEqualTo("me@example.com")
        assertThat(f.userEvents.single().type).isEqualTo(UserEventType.ACTIVATED)
        assertThatThrownBy { f.signUp.confirmEmail(token) }.hasFieldOrPropertyWithValue("code", "TOKEN_INVALID")
    }

    @Test
    fun `a registered address gets the same answer and only a notice by mail`() {
        f.signUp.signUp(command(), client)
        f.signUp.confirmEmail(f.lastLinkToken())

        f.signUp.signUp(command(password = "another long password"), client)

        assertThat(f.users).hasSize(1)
        assertThat(f.credentials.values.single().passwordHash).isEqualTo("hash:correct horse battery")
        assertThat(f.mails.last().subject).contains("이미 가입된")
        assertThat(f.mails.last().body).doesNotContain("token=")
    }

    @Test
    fun `an unconfirmed sign-up is replaced by a newer one and the old link stops working`() {
        f.signUp.signUp(command(), client)
        val first = f.lastLinkToken()

        f.signUp.signUp(command(password = "the newer password", name = "새 이름"), client)

        assertThat(f.users.values.single().displayName).isEqualTo("새 이름")
        assertThatThrownBy { f.signUp.confirmEmail(first) }.hasFieldOrPropertyWithValue("code", "TOKEN_INVALID")
        f.signUp.confirmEmail(f.lastLinkToken())
        assertThat(f.credentials.values.single().passwordHash).isEqualTo("hash:the newer password")
    }

    @Test
    fun `input rules are checked before anything is stored`() {
        assertThatThrownBy { f.signUp.signUp(command(email = "not-an-email"), client) }.hasFieldOrPropertyWithValue("code", "INVALID_EMAIL")
        assertThatThrownBy { f.signUp.signUp(command(password = "short"), client) }.hasFieldOrPropertyWithValue("code", "PASSWORD_POLICY")
        assertThatThrownBy { f.signUp.signUp(command(name = " "), client) }.hasFieldOrPropertyWithValue("code", "INVALID_NAME")
        assertThatThrownBy { f.signUp.signUp(command().copy(agreements = f.requiredTerms.take(1)), client) }
            .hasFieldOrPropertyWithValue("code", "TERMS_REQUIRED")
        assertThatThrownBy { f.signUp.signUp(command().copy(agreements = listOf(AgreementInput("SERVICE", "v0", true))), client) }
            .hasFieldOrPropertyWithValue("code", "TERMS_OUTDATED")
        assertThat(f.users).isEmpty()
        assertThat(f.mails).isEmpty()
    }

    @Test
    fun `sign-ups from one network are limited per hour`() {
        repeat(f.settings.signup.perIpPerHour) { f.signUp.signUp(command(email = "u$it@example.com"), client) }

        assertThatThrownBy { f.signUp.signUp(command(email = "late@example.com"), client) }.hasFieldOrPropertyWithValue("status", 429)
    }

    @Test
    fun `asking for the link again mails only unconfirmed addresses and stops at the hourly limit`() {
        f.signUp.signUp(command(), client)
        f.signUp.resendConfirmation("me@example.com")
        f.signUp.resendConfirmation("nobody@example.com")
        assertThat(f.mails).hasSize(2)

        repeat(10) { f.signUp.resendConfirmation("me@example.com") }

        assertThat(f.mails).hasSize(f.settings.mail.perUserPerHour)
    }
}
