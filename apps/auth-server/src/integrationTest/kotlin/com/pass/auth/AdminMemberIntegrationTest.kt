package com.pass.auth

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
import tools.jackson.databind.json.JsonMapper

/** 관리자 고객 조회 (02 6.3.1) on real MySQL: masked emails, cursor pages, recent logins, the full email, admin-server only. */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["pass.env.enabled=false", "pass.auth.signup.allowed-emails=@example.com"])
class AdminMemberIntegrationTest {
    companion object {
        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("auth").withCopyFileToContainer(
            MountableFile.forHostPath(Path.of(System.getProperty("pass.root-dir"), "infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @Container @ServiceConnection(name = "redis") @JvmStatic
        val redis: GenericContainer<*> = GenericContainer("redis:8.12.1").withExposedPorts(6379)

        val secret: ByteArray = ByteArray(32) { (it * 5).toByte() }

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            val key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().private
            val pem = "-----BEGIN PRIVATE KEY-----\n${Base64.getEncoder().encodeToString(key.encoded)}\n-----END PRIVATE KEY-----"
            registry.add("pass.auth.token.signing-key") { Base64.getEncoder().encodeToString(pem.toByteArray()) }
            registry.add("pass.auth.token.key-id") { "it-m" }
            registry.add("pass.auth.totp-key") { Base64.getEncoder().encodeToString(ByteArray(32) { 7 }) }
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
            registry.add("pass.auth.mail.from") { "pass <no-reply@pass.local>" }
            registry.add("spring.mail.host") { "127.0.0.1" }
        }

        const val ANNA = "01a2b0e0-1111-7000-8000-00000000a001"
        const val BORA = "01a2b0e0-1111-7000-8000-00000000a002"
        const val CHUL = "01a2b0e0-1111-7000-8000-00000000a003"
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    private val mapper = JsonMapper()

    private fun ids(page: tools.jackson.databind.JsonNode) = (0 until page["members"].size()).map { page["members"][it]["userId"].asString() }

    private fun admin(caller: String = "admin-server") = SignedClient(port, secret, caller).apply { user = "01a2b0e0-1111-7000-8000-0000000000ff" }

    private fun user(id: String, email: String?, joined: String, social: String? = null) {
        jdbc.update("INSERT INTO app_user (id, status, roles, display_name, contact_email, contact_email_verified_at, created_at, updated_at) " +
            "VALUES (?, 'ACTIVE', 'USER', ?, ?, ?, ?, ?)", id, "이름$id".takeLast(8), email, joined, joined, joined)
        if (email != null) jdbc.update("INSERT INTO local_credential (user_id, login_email, password_hash, email_verified_at, password_changed_at, " +
            "created_at, updated_at) VALUES (?, ?, '\$argon2id\$secret-hash', ?, ?, ?, ?)", id, email, joined, joined, joined, joined)
        if (social != null) jdbc.update("INSERT INTO social_identity (id, user_id, provider, provider_subject, linked_at, created_at, updated_at) " +
            "VALUES (?, ?, ?, 'sub-1', ?, ?, ?)", id.replace("a00", "b00"), id, social, joined, joined, joined)
    }

    @Test
    fun `operators find members with masked emails, page by cursor, see recent logins, and get the full email only by its own path`() {
        user(ANNA, "anna.kim@example.com", "2026-12-01 01:00:00")
        user(BORA, "bora@example.com", "2026-12-05 01:00:00", social = "KAKAO")
        user(CHUL, null, "2026-12-10 01:00:00", social = "GOOGLE")
        jdbc.update("INSERT INTO security_event (id, user_id, type, detail, trace_id, occurred_at, created_at, updated_at) VALUES " +
            "('01a2b0e0-1111-7000-8000-00000000e001', ?, 'LOGIN_SUCCEEDED', '{\"ipMasked\":\"203.0.113.x\",\"userAgentLabel\":\"Chrome / macOS\",\"sessionId\":\"s-secret\"}', " +
            "'t1', '2026-12-11 01:00:00', NOW(6), NOW(6))", BORA)

        val all = mapper.readTree(admin().post("/internal/v1/admin/members/search", """{"limit":2}""").body())
        assertThat(ids(all)).containsExactly(CHUL, BORA)
        assertThat(all["nextCursor"].asString()).isEqualTo(BORA)
        val next = mapper.readTree(admin().post("/internal/v1/admin/members/search", """{"limit":2,"cursor":"$BORA"}""").body())
        assertThat(ids(next)).containsExactly(ANNA)
        assertThat(next["nextCursor"].isNull).isTrue()

        val found = admin().post("/internal/v1/admin/members/search", """{"email":"ANNA.k"}""")
        assertThat(found.headers().firstValue("cache-control").get()).contains("no-store")
        assertThat(found.body()).contains("\"emailMasked\":\"an***@example.com\"", "\"loginMethods\":[\"PASSWORD\"]")
            .doesNotContain("anna.kim", "argon2", "secret-hash")
        val joined = mapper.readTree(admin().post("/internal/v1/admin/members/search",
            """{"joinedFrom":"2026-12-04T15:00:00Z","joinedTo":"2026-12-06T15:00:00Z"}""").body())
        assertThat(ids(joined)).containsExactly(BORA)

        val detail = admin().get("/internal/v1/admin/members/$BORA")
        assertThat(detail.body()).contains("\"loginMethods\":[\"PASSWORD\",\"KAKAO\"]", "\"ipMasked\":\"203.0.113.x\"", "\"device\":\"Chrome / macOS\"")
            .doesNotContain("s-secret", "bora@", "argon2")
        assertThat(admin().get("/internal/v1/admin/members/$CHUL").body()).contains("\"loginMethods\":[\"GOOGLE\"]")
        assertThat(admin().get("/internal/v1/admin/members/$BORA/email").body()).contains("\"email\":\"bora@example.com\"")
        assertThat(admin().get("/internal/v1/admin/members/$CHUL/email").statusCode()).isEqualTo(404)
        val missing = admin().get("/internal/v1/admin/members/01a2b0e0-1111-7000-8000-00000000a0ff")
        assertThat(missing.statusCode()).isEqualTo(404)
        assertThat(missing.body()).contains("MEMBER_NOT_FOUND")
        assertThat(admin().post("/internal/v1/admin/members/search", """{"email":"a"}""").statusCode()).isEqualTo(400)
        // Only admin-server: neither the customer entrance nor another server may look members up.
        assertThat(admin("gateway").get("/internal/v1/admin/members/$BORA/email").statusCode()).isEqualTo(403)
        assertThat(admin("trade-server").post("/internal/v1/admin/members/search", "{}").statusCode()).isEqualTo(403)
    }
}
