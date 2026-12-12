package com.pass.auth.application

import com.pass.auth.domain.TermsDocument
import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

/** `pass.auth.*`. Lifetimes follow the user decisions in 02-입구-인증-관리.md 14장. */
@ConfigurationProperties("pass.auth")
data class AuthSettings(
    val token: Token = Token(),
    val session: Session = Session(),
    val cookie: Cookie = Cookie(),
    val signup: Signup = Signup(),
    val mail: Mail = Mail(),
    val terms: List<TermsDocument> = emptyList(),
    /** The dashboard (`PASS_WEB_BASE_URL`, e.g. `http://localhost:3000`): mail links and social login callbacks go through it. */
    val webBaseUrl: String = "",
    /** `PASS_AUTH_TOTP_KEY`: base64 of 32 bytes, encrypts the operators' OTP secrets (09 16장). */
    val totpKey: String = "",
) {
    data class Token(
        /** `PASS_AUTH_TOKEN_SIGNING_KEY`: Ed25519 private key, PKCS#8 PEM in base64 on one line. */
        val signingKey: String = "",
        /** `PASS_AUTH_TOKEN_KEY_ID`. */
        val keyId: String = "",
        /** `PASS_AUTH_TOKEN_PREVIOUS_PUBLIC_KEY`: also published while keys are being rotated. */
        val previousPublicKey: String = "",
        val previousKeyId: String = "",
        val accessTtl: Duration = Duration.ofMinutes(10),
    )

    data class Session(
        val refreshTtl: Duration = Duration.ofDays(14),
        val absoluteTtl: Duration = Duration.ofDays(30),
        /** Two tabs refreshing at the same moment: the second one within this window is not treated as theft. */
        val reuseGrace: Duration = Duration.ofSeconds(5),
    )

    /** `Secure` is off for local HTTP and on in deployments with HTTPS (02 14장 6). */
    data class Cookie(val secure: Boolean = true)

    /**
     * [allowedEmails]: 초대 목록 (결정 B1). `PASS_AUTH_SIGNUP_ALLOWED_EMAILS`, comma-separated addresses or `@domain`.
     * Empty = nobody may sign up ([com.pass.auth.domain.SignupInvitations]).
     */
    data class Signup(val perIpPerHour: Int = 10, val allowedEmails: List<String> = emptyList())

    data class Mail(
        val from: String = "",
        val perUserPerHour: Int = 5,
    )
}
