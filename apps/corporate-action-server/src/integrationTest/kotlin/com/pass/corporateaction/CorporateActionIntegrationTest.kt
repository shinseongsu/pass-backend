package com.pass.corporateaction

import com.pass.support.internalapi.InternalHeaders
import com.pass.support.internalapi.InternalSignature
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.util.Base64
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * 16단계 on real MySQL with fake DART·EDGAR·broker-virtual (07 D, 아키텍처 F-11): collect → nothing reaches accounts until an
 * operator confirms → confirmed dividend is entitled and paid in one run (dates already past), a held split waits, the same
 * filings collected again change nothing, and every step leaves a `corporate-action.schedule` outbox row.
 */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "pass.corporate-action.apply-delay=1h", "pass.corporate-action.collect-cron=-",
    "pass.corporate-action.dart.api-key=test-dart-key", "pass.corporate-action.edgar.user-agent=pass-test test@example.com",
    "pass.corporate-action.edgar.min-interval=1ms",
])
class CorporateActionIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))
        private val secret = ByteArray(32) { 3 }
        private val fake = FakeSources()

        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("corporate_action")
            .withCopyFileToContainer(MountableFile.forHostPath(root.resolve("infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
            registry.add("pass.corporate-action.dart.base-url") { fake.url }
            registry.add("pass.corporate-action.edgar.www-url") { fake.url }
            registry.add("pass.corporate-action.edgar.data-url") { fake.url }
            registry.add("pass.internal-api.targets.broker-virtual-server.base-url") { fake.url }
            registry.add("pass.internal-api.targets.instrument-server.base-url") { fake.url }
        }

        @AfterAll @JvmStatic
        fun stop() = fake.stop()
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    private val http = HttpClient.newHttpClient()
    private val mapper = JsonMapper()

    private fun call(method: String, path: String, body: Any? = null, caller: String = "admin-server"): Pair<Int, JsonNode> {
        val bytes = body?.let { mapper.writeValueAsBytes(it) } ?: ByteArray(0)
        val now = System.currentTimeMillis() / 1000
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
            .method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(bytes))
            .header("Content-Type", "application/json").header(InternalHeaders.CALLER, caller)
            .header(InternalHeaders.TIMESTAMP, now.toString())
            .header(InternalHeaders.SIGNATURE, InternalSignature.sign(secret, caller, now, method, path, bytes, null)).build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        return response.statusCode() to mapper.readTree(response.body().ifBlank { "{}" })
    }

    private fun actions() = call("GET", "/internal/v1/admin/corporate-actions").second["actions"].let { list -> (0 until list.size()).map { list[it] } }
    private fun outbox() = jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE type = 'corporate-action.schedule'", Int::class.java)!!

    @Test
    fun `collect, confirm, apply once, hold`() {
        assertThat(call("GET", "/internal/v1/admin/corporate-actions", caller = "trade-server").first).isEqualTo(403)
        val run = call("POST", "/internal/v1/admin/corporate-actions/run", emptyMap<String, Any>()).second
        assertThat(run["collected"][0]["upserted"].asInt()).isEqualTo(1)   // DART: the dividend only, the other filing is not a right
        assertThat(run["collected"][1]["upserted"].asInt()).isEqualTo(2)   // EDGAR: dividend and split in one exhibit
        assertThat(fake.applies).isEmpty()                                  // nothing confirmed yet
        assertThat(fake.dartQueries).allMatch { it.contains("crtfc_key=test-dart-key") }

        val list = actions()
        assertThat(list).hasSize(3).allMatch { !it["confirmed"].asBoolean() }
        val dart = list.first { it["source"].asString() == "DART" }
        assertThat(BigDecimal(dart["cashPerShare"].asString())).isEqualByComparingTo("361")
        // 기준일 2026-12-10(목) → 배당락일 12-09 (calendar unknown here: weekdays)
        assertThat(dart["exDate"].asString()).isEqualTo("2026-12-09")
        assertThat(dart["exDateSource"].asString()).isEqualTo("CALCULATED_WEEKDAYS")
        val events = outbox()
        call("POST", "/internal/v1/admin/corporate-actions/run", emptyMap<String, Any>())
        assertThat(outbox()).isEqualTo(events)                              // same filings: no change, no event

        val split = list.first { it["actionType"].asString() == "SPLIT" }["id"].asString()
        call("POST", "/internal/v1/admin/corporate-actions/$split/hold", mapOf("reason" to "비율 확인 중"))
        call("POST", "/internal/v1/admin/corporate-actions/${dart["id"].asString()}/confirm", emptyMap<String, Any>())
        call("POST", "/internal/v1/admin/corporate-actions/run", emptyMap<String, Any>())
        assertThat(fake.applies).hasSize(2)
        assertThat(fake.applies[0]).contains("\"step\":\"ENTITLE\"", "\"cutoff\":\"2026-12-08T15:00:00Z\"", "\"cashPerShare\":\"361\"")
        assertThat(fake.applies[1]).contains("\"step\":\"PAY\"")
        assertThat(actions().first { it["id"] == dart["id"] }["status"].asString()).isEqualTo("PAID")

        call("POST", "/internal/v1/admin/corporate-actions/run", emptyMap<String, Any>())
        assertThat(fake.applies).hasSize(2)                                 // PAID: never sent again
        assertThat(call("POST", "/internal/v1/admin/corporate-actions/${dart["id"].asString()}/hold", mapOf("reason" to "x")).first).isEqualTo(409)
        assertThat(call("POST", "/internal/v1/admin/corporate-actions/$split/confirm", emptyMap<String, Any>()).first).isEqualTo(200)
        call("POST", "/internal/v1/admin/corporate-actions/run", emptyMap<String, Any>())
        assertThat(fake.applies.last()).contains("\"step\":\"ADJUST\"", "\"ratioFrom\":\"1\"", "\"ratioTo\":\"4\"")
        val phases = jdbc.queryForList("SELECT JSON_UNQUOTE(JSON_EXTRACT(payload, '$.payload.phase')) FROM outbox ORDER BY created_at", String::class.java)
        assertThat(phases).contains("ANNOUNCED", "HELD", "UPDATED", "EX_DATE", "PAID")
        assertThat(call("POST", "/internal/v1/admin/corporate-actions/0193a9c1-0000-7000-8000-000000000000/confirm", emptyMap<String, Any>()).first)
            .isEqualTo(404)
    }
}
