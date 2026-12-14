package com.pass.auth

import com.pass.auth.application.OperatorAdminService
import com.pass.auth.application.port.SecretBox
import com.pass.auth.domain.Totp
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.util.Base64
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

/** Operator login with password + OTP, its own cookie and Redis session, on real MySQL and Redis (09 16장). */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["pass.env.enabled=false", "pass.auth.signup.allowed-emails=@example.com"])
class OperatorFlowIntegrationTest {
    companion object {
        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("auth").withCopyFileToContainer(
            MountableFile.forHostPath(Path.of(System.getProperty("pass.root-dir"), "infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @Container @ServiceConnection(name = "redis") @JvmStatic
        val redis: GenericContainer<*> = GenericContainer("redis:8.12.1").withExposedPorts(6379)

        val secret: ByteArray = ByteArray(32) { (it * 3).toByte() }

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            val key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().private
            val pem = "-----BEGIN PRIVATE KEY-----\n${Base64.getEncoder().encodeToString(key.encoded)}\n-----END PRIVATE KEY-----"
            registry.add("pass.auth.token.signing-key") { Base64.getEncoder().encodeToString(pem.toByteArray()) }
            registry.add("pass.auth.token.key-id") { "it-3" }
            registry.add("pass.auth.totp-key") { Base64.getEncoder().encodeToString(ByteArray(32) { 9 }) }
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
            registry.add("pass.auth.mail.from") { "pass <no-reply@pass.local>" }
            registry.add("spring.mail.host") { "127.0.0.1" }
        }
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var admin: OperatorAdminService
    @Autowired lateinit var box: SecretBox
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var redisTemplate: StringRedisTemplate

    private fun otp(loginId: String): String {
        val sealed = jdbc.queryForObject("SELECT totp_secret_enc FROM operator_account WHERE login_id = ?", ByteArray::class.java, loginId)!!
        return Totp.code(box.open(sealed), System.currentTimeMillis() / 1000 / Totp.STEP_SECONDS)
    }

    @Test
    fun `password plus OTP opens an operator session that customers cannot use`() {
        admin.create("ops-it", "운영자", "operator password 1")
        // The OTP secret is stored encrypted, never as the base32 text the app shows.
        val stored = jdbc.queryForObject("SELECT totp_secret_enc FROM operator_account WHERE login_id = 'ops-it'", ByteArray::class.java)!!
        assertThat(stored.size).isEqualTo(12 + 20 + 16)
        // Operator calls come through the admin entrance (사용자 결정 2026-12-14); the customer entrance is refused.
        assertThat(SignedClient(port, secret).post("/admin/v1/auth/login", "{}").statusCode()).isEqualTo(403)
        val browser = SignedClient(port, secret, caller = "gateway-admin")

        val wrong = browser.post("/admin/v1/auth/login", """{"loginId":"ops-it","password":"operator password 1","otp":"000000"}""")
        assertThat(wrong.statusCode()).isEqualTo(401)
        val ok = browser.post("/admin/v1/auth/login", """{"loginId":"ops-it","password":"operator password 1","otp":"${otp("ops-it")}"}""")
        assertThat(ok.statusCode()).isEqualTo(200)
        assertThat(ok.headers().firstValue("set-cookie").get()).startsWith("pass_admin_at=").contains("Path=/admin/v1", "HttpOnly", "SameSite=Strict").containsPattern("Max-Age=28(79[0-9]|800);")
        val sessionKey = redisTemplate.keys("auth:op-session:*").single()
        assertThat(redisTemplate.getExpire(sessionKey)).isBetween(1700L, 1800L)

        assertThat(browser.get("/admin/v1/auth/me").body()).contains("\"loginId\":\"ops-it\"", "\"roles\":[\"ADMIN\"]")
        assertThat(browser.post("/admin/v1/auth/refresh").statusCode()).isEqualTo(200)
        // The operator token is not a customer token.
        val asCustomer = SignedClient(port, secret).apply { cookies["pass_at"] = browser.cookies.getValue("pass_admin_at") }
        assertThat(asCustomer.get("/api/v1/auth/session").statusCode()).isEqualTo(401)

        assertThat(browser.post("/admin/v1/auth/logout").statusCode()).isEqualTo(204)
        assertThat(redisTemplate.hasKey(sessionKey)).isFalse()
        val events = jdbc.queryForList("SELECT type FROM security_event ORDER BY occurred_at, id", String::class.java)
        assertThat(events).contains("OPERATOR_LOGIN_FAILED", "OPERATOR_LOGIN_SUCCEEDED", "OPERATOR_LOGGED_OUT")
    }

    @Test
    fun `a right OTP for a risky action clears the earlier wrong ones, so mistakes on different days never add up to a lock`() {
        admin.create("ops-step", "운영자", "operator password 1")
        val operatorId = jdbc.queryForObject("SELECT id FROM operator_account WHERE login_id = 'ops-step'", String::class.java)!!
        val adminServer = SignedClient(port, secret, caller = "admin-server").apply { user = operatorId }
        fun check(otp: String) = adminServer.post("/internal/v1/auth/operators/otp-check", """{"otp":"$otp"}""").statusCode()
        fun failures() = jdbc.queryForObject("SELECT failed_count FROM operator_account WHERE id = ?", Int::class.java, operatorId)
        assertThat((1..3).map { check("000000") }).containsOnly(403)
        assertThat(failures()).isEqualTo(3)
        assertThat(check(otp("ops-step"))).isEqualTo(200)
        assertThat(failures()).isZero()
        // Four more mistakes would have been the fifth without the reset; the operator stays usable.
        assertThat((1..4).map { check("000000") }).containsOnly(403)
        assertThat(jdbc.queryForObject("SELECT status FROM operator_account WHERE id = ?", String::class.java, operatorId)).isEqualTo("ACTIVE")
        // Only admin-server may ask.
        assertThat(SignedClient(port, secret, caller = "trade-server").apply { user = operatorId }
            .post("/internal/v1/auth/operators/otp-check", """{"otp":"000000"}""").statusCode()).isEqualTo(403)
    }

    @Test
    fun `five failures lock the operator in MySQL until the local command`() {
        admin.create("ops-lock", "운영자", "operator password 1")
        val browser = SignedClient(port, secret, caller = "gateway-admin")
        val codes = (1..5).map { browser.post("/admin/v1/auth/login", """{"loginId":"ops-lock","password":"wrong password!!","otp":"000000"}""").statusCode() }
        assertThat(codes).containsExactly(401, 401, 401, 401, 423)
        assertThat(jdbc.queryForObject("SELECT status FROM operator_account WHERE login_id = 'ops-lock'", String::class.java)).isEqualTo("LOCKED")

        admin.unlockOperator("ops-lock")

        val ok = browser.post("/admin/v1/auth/login", """{"loginId":"ops-lock","password":"operator password 1","otp":"${otp("ops-lock")}"}""")
        assertThat(ok.statusCode()).isEqualTo(200)
    }
}
