package com.pass.auth

import java.net.URI
import java.net.URLDecoder
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.util.Base64
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

/** Social sign-up, login, login methods and withdrawal against a fake OpenID provider, real MySQL and Redis. */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["pass.env.enabled=false", "pass.auth.signup.allowed-emails=@example.com"])
class SocialFlowIntegrationTest {
    companion object {
        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("auth").withCopyFileToContainer(
            MountableFile.forHostPath(Path.of(System.getProperty("pass.root-dir"), "infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @Container @ServiceConnection(name = "redis") @JvmStatic
        val redis: GenericContainer<*> = GenericContainer("redis:8.12.1").withExposedPorts(6379)

        val secret: ByteArray = ByteArray(32) { (it * 7).toByte() }
        val provider = FakeOidcProvider("kakao-client")

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            val key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().private
            val pem = "-----BEGIN PRIVATE KEY-----\n${Base64.getEncoder().encodeToString(key.encoded)}\n-----END PRIVATE KEY-----"
            registry.add("pass.auth.token.signing-key") { Base64.getEncoder().encodeToString(pem.toByteArray()) }
            registry.add("pass.auth.token.key-id") { "it-2" }
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
            registry.add("pass.auth.web-base-url") { "http://localhost:3000" }
            registry.add("pass.auth.mail.from") { "pass <no-reply@pass.local>" }
            registry.add("spring.mail.host") { "127.0.0.1" }
            val kakao = "pass.auth.oauth.providers.kakao"
            registry.add("$kakao.client-id") { "kakao-client" }
            registry.add("$kakao.issuers[0]") { provider.baseUrl }
            registry.add("$kakao.authorization-uri") { "${provider.baseUrl}/authorize" }
            registry.add("$kakao.token-uri") { "${provider.baseUrl}/token" }
            registry.add("$kakao.jwks-uri") { "${provider.baseUrl}/jwks" }
        }
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    private val agreements = """[{"code":"SERVICE","version":"2026-12-08","agreed":true},{"code":"PRIVACY","version":"2026-12-08","agreed":true}]"""

    /** Browser goes to the provider, the provider approves [subject] and sends the browser back. Returns the final Location. */
    private fun roundTrip(client: SignedClient, subject: String, nonceOverride: String? = null): String {
        val start = client.get("/api/v1/auth/oauth/kakao/authorize?next=%2Fholdings")
        assertThat(start.statusCode()).isEqualTo(302)
        val query = URI(start.headers().firstValue("location").get()).rawQuery.split('&')
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
        assertThat(query["redirect_uri"]).isEqualTo("http://localhost:3000/api/v1/auth/oauth/kakao/callback")
        assertThat(query["code_challenge_method"]).isEqualTo("S256")
        val code = "code-${System.nanoTime()}"
        provider.grants[code] = FakeOidcProvider.Grant(subject, nonceOverride ?: query.getValue("nonce"), query["code_challenge"])
        val back = client.get("/api/v1/auth/oauth/kakao/callback?code=$code&state=${query["state"]}")
        assertThat(back.statusCode()).isEqualTo(302)
        return back.headers().firstValue("location").get()
    }

    @Test
    fun `first login asks for the terms, then logs in directly, and the user can withdraw`() {
        assertThat(SignedClient(port, secret).get("/api/v1/auth/oauth/providers").body()).isEqualTo("""[{"provider":"kakao"}]""")
        val browser = SignedClient(port, secret)

        assertThat(roundTrip(browser, "kakao-42")).isEqualTo("/signup/social?provider=kakao&next=%2Fholdings")
        assertThat(browser.get("/api/v1/auth/oauth/pending").body()).contains("\"provider\":\"kakao\"", "social@example.com", "소셜사용자")
        assertThat(browser.post("/api/v1/auth/oauth/complete", """{"displayName":"소셜사용자","agreements":$agreements}""").statusCode()).isEqualTo(200)
        assertThat(browser.cookies.keys).contains("pass_at", "pass_rt", "pass_did").doesNotContain("pass_signup")
        val userId = jdbc.queryForObject("SELECT user_id FROM social_identity WHERE provider = 'KAKAO' AND provider_subject = 'kakao-42'", String::class.java)
        assertThat(jdbc.queryForObject("SELECT status FROM app_user WHERE id = ?", String::class.java, userId)).isEqualTo("ACTIVE")
        assertThat(provider.pkceChecked).containsOnly(true)

        val again = SignedClient(port, secret)
        assertThat(roundTrip(again, "kakao-42")).isEqualTo("/holdings")
        assertThat(again.get("/api/v1/me/login-methods").body()).contains("\"hasPassword\":false", "\"provider\":\"kakao\"")
        assertThat(again.delete("/api/v1/me/identities/kakao").statusCode()).isEqualTo(409)

        assertThat(again.delete("/api/v1/me", "{}").statusCode()).isEqualTo(204)
        assertThat(jdbc.queryForObject("SELECT status FROM app_user WHERE id = ?", String::class.java, userId)).isEqualTo("WITHDRAWN")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM social_identity WHERE user_id = ?", Int::class.java, userId)).isZero()
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE aggregate_id = ? AND type = 'auth.user.withdrawn'", Int::class.java, userId)).isEqualTo(1)
        assertThat(again.get("/api/v1/auth/session").statusCode()).isEqualTo(401)
    }

    @Test
    fun `a token for another nonce or a replayed state is refused`() {
        val browser = SignedClient(port, secret)
        assertThat(roundTrip(browser, "kakao-7", nonceOverride = "someone-elses-nonce")).isEqualTo("/login?notice=social-provider")
        val replay = browser.get("/api/v1/auth/oauth/kakao/callback?code=x&state=never-issued")
        assertThat(replay.headers().firstValue("location").get()).isEqualTo("/login?notice=social-state")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM social_identity WHERE provider_subject = 'kakao-7'", Int::class.java)).isZero()
    }
}
