package com.pass.auth.infrastructure.oauth

import com.pass.auth.application.port.AuthorizationRequest
import com.pass.auth.application.port.SocialProfile
import com.pass.auth.application.port.SocialSignIn
import com.pass.auth.domain.SocialProvider
import java.net.http.HttpClient
import java.time.Clock
import java.time.Duration
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.util.UriComponentsBuilder
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * Authorization Code flow against the four providers' OpenID Connect endpoints, with Spring RestClient.
 * Only the ID token is used; the provider's access and refresh tokens are dropped right away (09 6.1 rule 4).
 */
@Component
class OidcSocialSignIn(
    private val settings: OidcSettings,
    builder: RestClient.Builder,
    private val mapper: JsonMapper,
    private val clock: Clock,
) : SocialSignIn {
    private val http: RestClient = builder.clone()
        .requestFactory(JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build()).apply { setReadTimeout(TIMEOUT) })
        .build()
    private val keys = RsaKeys(http, mapper, clock)

    override fun enabled(): List<SocialProvider> = SocialProvider.entries.filter { provider ->
        val p = settings.providers[provider.key]
        p != null && p.enabled && (provider != SocialProvider.APPLE || p.appleKeyReady)
    }

    override fun usesPkce(provider: SocialProvider): Boolean = config(provider).pkce

    override fun authorizationUrl(provider: SocialProvider, request: AuthorizationRequest): String {
        val p = config(provider)
        val url = UriComponentsBuilder.fromUri(p.authorizationUri!!)
            .queryParam("response_type", "code").queryParam("client_id", p.clientId)
            .queryParam("redirect_uri", request.redirectUri).queryParam("scope", p.scope)
            .queryParam("state", request.state).queryParam("nonce", request.nonce)
        request.codeChallenge?.let { url.queryParam("code_challenge", it).queryParam("code_challenge_method", "S256") }
        if (p.responseMode.isNotBlank()) url.queryParam("response_mode", p.responseMode)
        return url.encode().build().toUriString()
    }

    override fun signIn(provider: SocialProvider, code: String, codeVerifier: String?, nonce: String, redirectUri: String, appleUser: String?): SocialProfile {
        val p = config(provider)
        val form = LinkedMultiValueMap<String, String>().apply {
            add("grant_type", "authorization_code"); add("code", code); add("redirect_uri", redirectUri); add("client_id", p.clientId)
            secret(provider, p)?.let { add("client_secret", it) }
            codeVerifier?.let { add("code_verifier", it) }
        }
        val response = http.post().uri(p.tokenUri!!).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
            .retrieve().body(String::class.java) ?: throw IdTokenRejected("empty_token_response")
        val idToken = mapper.readTree(response).path("id_token").asString("").ifBlank { throw IdTokenRejected("no_id_token") }
        val claims = IdTokens.verify(idToken, mapper, { kid -> keys.find(p.jwksUri!!, kid) }, p.issuers, p.clientId, nonce, clock.instant().epochSecond)
        return SocialProfile(
            provider = provider,
            subject = claims.path("sub").asString(),
            email = claims.path("email").asString("").ifBlank { null },
            // Apple sends "true" as a string, the others as a boolean.
            emailVerified = claims.path("email_verified").let { it.asBoolean(false) || it.asString("") == "true" },
            name = name(claims) ?: appleName(appleUser),
        )
    }

    private fun name(claims: JsonNode): String? =
        listOf("name", "nickname").map { claims.path(it).asString("") }.firstOrNull { it.isNotBlank() }?.take(40)

    // Apple sends the name once, on the first login, in the `user` form field: {"name":{"firstName","lastName"}}.
    private fun appleName(user: String?): String? = user?.let { runCatching { mapper.readTree(it).path("name") }.getOrNull() }
        ?.let { listOf(it.path("lastName").asString(""), it.path("firstName").asString("")).joinToString("").trim() }
        ?.ifBlank { null }?.take(40)

    private fun secret(provider: SocialProvider, p: OidcSettings.Provider): String? = when {
        provider == SocialProvider.APPLE -> AppleClientSecret(p, mapper).create(clock.instant())
        p.clientSecret.isNotBlank() -> p.clientSecret
        else -> null
    }

    private fun config(provider: SocialProvider): OidcSettings.Provider =
        settings.providers[provider.key]?.takeIf { provider in enabled() } ?: error("${provider.key} is not configured")

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(5)
    }
}
