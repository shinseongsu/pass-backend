package com.pass.auth

import com.pass.support.authtoken.AccessTokens
import com.pass.support.authtoken.Ed25519
import com.pass.support.authtoken.TokenAudience
import com.pass.support.authtoken.TokenCheck
import com.pass.contracts.internal.auth.Jwk
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile
import tools.jackson.databind.json.JsonMapper

/** Real MySQL + Redis: the whole customer login story through signed HTTP calls, as the gateway sends them. */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["pass.env.enabled=false", "pass.auth.signup.allowed-emails=@example.com"])
class AuthFlowIntegrationTest {
    companion object {
        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("auth").withCopyFileToContainer(
            MountableFile.forHostPath(Path.of(System.getProperty("pass.root-dir"), "infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @Container @ServiceConnection(name = "redis") @JvmStatic
        val redis: GenericContainer<*> = GenericContainer("redis:8.12.1").withExposedPorts(6379)

        val secret: ByteArray = ByteArray(32) { it.toByte() }
        val mails = CopyOnWriteArrayList<SimpleMailMessage>()

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            val key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().private
            val pem = "-----BEGIN PRIVATE KEY-----\n${Base64.getEncoder().encodeToString(key.encoded)}\n-----END PRIVATE KEY-----"
            registry.add("pass.auth.token.signing-key") { Base64.getEncoder().encodeToString(pem.toByteArray()) }
            registry.add("pass.auth.token.key-id") { "it-1" }
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
            registry.add("pass.auth.session.reuse-grace") { "0s" }
            registry.add("pass.auth.cookie.secure") { "false" }
            registry.add("pass.auth.mail.from") { "pass <no-reply@pass.local>" }
            registry.add("pass.auth.web-base-url") { "http://localhost:3000" }
        }
    }

    @TestConfiguration
    class CapturedMail {
        @Bean @Primary
        fun mailSender() = object : JavaMailSenderImpl() {
            override fun send(vararg simpleMessages: SimpleMailMessage) { mails += simpleMessages }
        }
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var redisTemplate: StringRedisTemplate
    private val json = JsonMapper()

    private fun linkToken(): String {
        val deadline = System.currentTimeMillis() + 5_000
        while (mails.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return Regex("token=([A-Za-z0-9_-]+)").find(mails.last().text!!)!!.groupValues[1]
    }

    @Test
    fun `sign up, confirm, log in, refresh, detect reuse, log out`() {
        val client = SignedClient(port, secret)
        val signUp = """{"email":"Flow@Example.com","password":"correct horse battery","displayName":"나",
            "agreements":[{"code":"SERVICE","version":"2026-12-08","agreed":true},{"code":"PRIVACY","version":"2026-12-08","agreed":true}]}"""
        // 결정 B1: an address outside the invitation list is refused with 403 and nothing is mailed.
        val mailed = mails.size
        val stranger = client.post("/api/v1/auth/signup", signUp.replace("Flow@Example.com", "flow@elsewhere.example"))
        assertThat(stranger.statusCode() to stranger.body().contains("SIGNUP_NOT_INVITED")).isEqualTo(403 to true)
        assertThat(mails.size).isEqualTo(mailed)
        assertThat(client.post("/api/v1/auth/signup", signUp).statusCode()).isEqualTo(202)
        assertThat(client.post("/api/v1/auth/login", """{"email":"flow@example.com","password":"correct horse battery"}""").statusCode()).isEqualTo(403)

        assertThat(client.post("/api/v1/auth/email/verify", """{"token":"${linkToken()}"}""").statusCode()).isEqualTo(200)
        val login = client.post("/api/v1/auth/login", """{"email":"flow@example.com","password":"correct horse battery"}""")
        assertThat(login.statusCode()).isEqualTo(200)
        assertThat(login.headers().allValues("set-cookie")).anySatisfy { assertThat(it).startsWith("pass_at=").contains("HttpOnly", "SameSite=Strict", "Path=/") }
        assertThat(client.cookies.keys).containsExactlyInAnyOrder("pass_at", "pass_rt", "pass_did")
        val userId = json.readTree(login.body()).path("user").path("id").asString()

        // The gateway's view: the token verifies with the published key and the session key exists in Redis.
        val jwks = json.readTree(client.get("/internal/v1/auth/jwks").body()).path("keys")
        val key = Ed25519.fromJwk(Jwk(kid = jwks.get(0).path("kid").asString(), x = jwks.get(0).path("x").asString()))!!
        val check = AccessTokens.check(client.cookies["pass_at"]!!, TokenAudience.USER, { key }, System.currentTimeMillis() / 1000)
        val sessionId = (check as TokenCheck.Valid).claims.sessionId
        assertThat(check.claims.subject).isEqualTo(userId)
        assertThat(redisTemplate.hasKey("auth:session:$sessionId")).isTrue()
        assertThat(client.get("/api/v1/auth/session").statusCode()).isEqualTo(200)

        val oldRefresh = client.cookies["pass_rt"]!!
        assertThat(client.post("/api/v1/auth/refresh").statusCode()).isEqualTo(200)
        assertThat(client.cookies["pass_rt"]).isNotEqualTo(oldRefresh)
        val thief = SignedClient(port, secret).apply { cookies["pass_rt"] = oldRefresh }
        val reuse = thief.post("/api/v1/auth/refresh")
        assertThat(json.readTree(reuse.body()).path("code").asString()).isEqualTo("SESSION_REVOKED")
        assertThat(redisTemplate.hasKey("auth:session:$sessionId")).isFalse()
        assertThat(redisTemplate.opsForValue().get("auth:revoked:$sessionId")).isEqualTo("REUSE")
        assertThat(client.post("/api/v1/auth/refresh").statusCode()).isEqualTo(401)

        val events = jdbc.queryForList("SELECT type FROM security_event WHERE user_id = ? ORDER BY occurred_at, id", String::class.java, userId)
        assertThat(events).contains("NEW_DEVICE_LOGIN", "LOGIN_SUCCEEDED", "REFRESH_TOKEN_REUSED")
        val outbox = jdbc.queryForList("SELECT topic, JSON_UNQUOTE(JSON_EXTRACT(payload, '$.eventType')) FROM outbox WHERE aggregate_id = ?", userId)
        assertThat(outbox.map { it.values.toList() }).contains(listOf("auth.user", "auth.user.activated"), listOf("auth.security", "auth.security.login-succeeded"))
    }

    @Test
    fun `turning a strategy on takes the password again, a one-time token for that one strategy, used once`() {
        val client = SignedClient(port, secret)
        client.post("/api/v1/auth/signup", """{"email":"stepup@example.com","password":"correct horse battery","displayName":"재확인",
            "agreements":[{"code":"SERVICE","version":"2026-12-08","agreed":true},{"code":"PRIVACY","version":"2026-12-08","agreed":true}]}""")
        client.post("/api/v1/auth/email/verify", """{"token":"${linkToken()}"}""")
        val userId = json.readTree(client.post("/api/v1/auth/login", """{"email":"stepup@example.com","password":"correct horse battery"}""")
            .body()).path("user").path("id").asString()
        val strategy = "0193a1f2-7c00-7000-8000-000000000011"
        val wrong = client.post("/api/v1/auth/step-up", """{"password":"wrong password!!","purpose":"STRATEGY_ENABLE","target":"$strategy"}""")
        assertThat(wrong.statusCode() to json.readTree(wrong.body()).path("code").asString()).isEqualTo(401 to "STEP_UP_FAILED")
        assertThat(client.post("/api/v1/auth/step-up", """{"password":"correct horse battery","purpose":"ORDER","target":"$strategy"}""").statusCode())
            .isEqualTo(400)
        val issued = client.post("/api/v1/auth/step-up", """{"password":"correct horse battery","purpose":"STRATEGY_ENABLE","target":"$strategy"}""")
        assertThat(issued.statusCode()).isEqualTo(200)
        val token = json.readTree(issued.body()).path("stepUpToken").asString()
        assertThat(redisTemplate.keys("auth:stepup:*").none { it.endsWith(token) }).isTrue()
        val strategyServer = SignedClient(port, secret, caller = "strategy-server").apply { user = userId }
        fun consume(target: String) = strategyServer.post("/internal/v1/auth/step-up/consume",
            """{"token":"$token","purpose":"STRATEGY_ENABLE","target":"$target"}""").statusCode()
        // Only strategy-server may use it, and once.
        assertThat(SignedClient(port, secret, caller = "trade-server").apply { user = userId }
            .post("/internal/v1/auth/step-up/consume", """{"token":"$token","purpose":"STRATEGY_ENABLE","target":"$strategy"}""").statusCode())
            .isEqualTo(403)
        assertThat(consume(strategy)).isEqualTo(200)
        assertThat(consume(strategy)).isEqualTo(409)
        // A token for one strategy does not turn on another one (and is spent by trying).
        val second = json.readTree(client.post("/api/v1/auth/step-up",
            """{"password":"correct horse battery","purpose":"STRATEGY_ENABLE","target":"$strategy"}""").body()).path("stepUpToken").asString()
        assertThat(strategyServer.post("/internal/v1/auth/step-up/consume",
            """{"token":"$second","purpose":"STRATEGY_ENABLE","target":"0193a1f2-7c00-7000-8000-000000000012"}""").statusCode()).isEqualTo(409)
    }

    @Test
    fun `five wrong passwords lock the account in MySQL even though the request failed`() {
        val client = SignedClient(port, secret)
        client.post("/api/v1/auth/signup", """{"email":"lock@example.com","password":"correct horse battery","displayName":"잠금",
            "agreements":[{"code":"SERVICE","version":"2026-12-08","agreed":true},{"code":"PRIVACY","version":"2026-12-08","agreed":true}]}""")
        client.post("/api/v1/auth/email/verify", """{"token":"${linkToken()}"}""")

        val codes = (1..5).map { json.readTree(client.post("/api/v1/auth/login", """{"email":"lock@example.com","password":"wrong password!!"}""").body()).path("code").asString() }

        assertThat(codes).containsExactly("INVALID_CREDENTIALS", "INVALID_CREDENTIALS", "INVALID_CREDENTIALS", "INVALID_CREDENTIALS", "ACCOUNT_LOCKED")
        assertThat(jdbc.queryForObject("SELECT lock_level FROM app_user u JOIN local_credential c ON c.user_id = u.id WHERE c.login_email = 'lock@example.com'", Int::class.java)).isEqualTo(1)
        assertThat(client.post("/api/v1/auth/login", """{"email":"lock@example.com","password":"correct horse battery"}""").statusCode()).isEqualTo(423)
    }

    @Test
    fun `requests that did not come through the gateway are refused`() {
        val direct = SignedClient(port, secret)
        assertThat(direct.post("/api/v1/auth/login", """{"email":"x@example.com","password":"y"}""", signed = false).statusCode()).isEqualTo(401)
        assertThat(SignedClient(port, secret, caller = "account-server").get("/internal/v1/auth/jwks").statusCode()).isEqualTo(403)
    }
}
