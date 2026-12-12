package com.pass.auth.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class TotpTest {
    // RFC 6238 appendix B, SHA-1 secret "12345678901234567890". The RFC lists 8 digits; apps show the last 6.
    private val secret = "12345678901234567890".toByteArray()

    @Test
    fun `codes match the RFC 6238 test vectors`() {
        assertThat(Totp.code(secret, 59L / 30)).isEqualTo("287082")
        assertThat(Totp.code(secret, 1111111109L / 30)).isEqualTo("081804")
        assertThat(Totp.code(secret, 1234567890L / 30)).isEqualTo("005924")
        assertThat(Totp.code(secret, 20000000000L / 30)).isEqualTo("353130")
    }

    @Test
    fun `one step of clock drift is accepted, more is not`() {
        val now = 1111111109L
        assertThat(Totp.matchingStep(secret, Totp.code(secret, now / 30 - 1), now)).isEqualTo(now / 30 - 1)
        assertThat(Totp.matchingStep(secret, Totp.code(secret, now / 30 + 1), now)).isEqualTo(now / 30 + 1)
        assertThat(Totp.matchingStep(secret, Totp.code(secret, now / 30 - 2), now)).isNull()
        assertThat(Totp.matchingStep(secret, "12345", now)).isNull()
        assertThat(Totp.matchingStep(secret, "abcdef", now)).isNull()
    }

    @Test
    fun `secrets are shown in base32 inside an otpauth link`() {
        assertThat(Totp.base32("12345678901234567890".toByteArray())).isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")
        assertThat(Totp.uri("pass 관리자", "ops", secret))
            .startsWith("otpauth://totp/pass%20%EA%B4%80%EB%A6%AC%EC%9E%90%3Aops?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=pass%20%EA%B4%80%EB%A6%AC%EC%9E%90&")
    }
}
