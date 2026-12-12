package com.pass.auth.infrastructure.oauth

import java.net.URI
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * `pass.auth.oauth.providers.<kakao|google|naver|apple>`. Endpoints come from each provider's published
 * OpenID Connect discovery document (read 2026-12-08, see 09-회원-가상계좌.md 14장). A provider without a
 * client ID is simply switched off; the server still starts (09 14장 설정과 비밀값).
 */
@ConfigurationProperties("pass.auth.oauth")
data class OidcSettings(val providers: Map<String, Provider> = emptyMap()) {
    data class Provider(
        val clientId: String = "",
        val clientSecret: String = "",
        /** Accepted `iss` values of the ID token (Google sends two spellings). */
        val issuers: List<String> = emptyList(),
        val authorizationUri: URI? = null,
        val tokenUri: URI? = null,
        val jwksUri: URI? = null,
        val scope: String = "openid",
        val pkce: Boolean = true,
        /** `form_post` for Apple, which sends the browser back with a POST. */
        val responseMode: String = "",
        val apple: Apple = Apple(),
    ) {
        val enabled: Boolean get() = clientId.isNotBlank() && authorizationUri != null && tokenUri != null && jwksUri != null

        val appleKeyReady: Boolean get() = apple.teamId.isNotBlank() && apple.keyId.isNotBlank() && apple.privateKey.isNotBlank()
    }

    /** Apple signs no static secret: the server makes a short ES256 JWT from the .p8 key instead. */
    data class Apple(val teamId: String = "", val keyId: String = "", val privateKey: String = "")
}
