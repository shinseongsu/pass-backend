package com.pass.admin

import com.pass.admin.application.AdminRefusal
import com.pass.admin.application.AuditChainService
import com.pass.admin.application.port.AdminTargets
import com.pass.admin.application.port.CustomerLookups
import com.pass.admin.application.port.OtpCheck
import com.pass.admin.application.port.TargetFailure
import com.pass.contracts.event.EventTypes
import com.pass.support.internalapi.InternalHeaders
import com.pass.support.internalapi.InternalSignature
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * 02 12장 on real MySQL: every action = two audit lines + two `admin.audit` outbox rows, OTP before risky actions, the chain
 * holds after a read back from MySQL, UPDATE and DELETE are refused, and only the gateway's signed calls get in. The target
 * servers and auth's OTP check are fakes; no other server runs.
 */
@Testcontainers
@Import(AdminIntegrationTest.Fakes::class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["pass.env.enabled=false", "server.address=127.0.0.1"])
class AdminIntegrationTest {
    companion object {
        private val secret = ByteArray(32) { 9 }

        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("admin").withCopyFileToContainer(
            MountableFile.forHostPath(Path.of(System.getProperty("pass.root-dir"), "infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @JvmStatic
        @org.springframework.test.context.DynamicPropertySource
        fun properties(registry: org.springframework.test.context.DynamicPropertyRegistry) {
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
        }
    }

    @TestConfiguration
    class Fakes {
        val calls = CopyOnWriteArrayList<String>()

        @Bean @Primary
        fun fakeOtp(): OtpCheck = OtpCheck { if (it != "123456") throw AdminRefusal.otpInvalid() }

        @Bean @Primary
        fun fakeTargets(): AdminTargets = object : AdminTargets {
            override fun killSwitch(): Any = listOf(mapOf("scope" to "GLOBAL", "on" to false, "version" to 3))
            override fun killSwitchOn(scope: String, reason: String) = mapOf<String, Any?>("on" to true, "version" to 4).also { calls += "on" }
            override fun killSwitchRelease(scope: String, reason: String, expectedVersion: Long): Map<String, Any?> {
                calls += "off:$expectedVersion"
                if (expectedVersion != 4L) throw TargetFailure(TargetFailure.Kind.REJECTED, "risk-server", 409, "VERSION_CHANGED")
                return mapOf("on" to false, "version" to 5)
            }
            override fun limits(): Any = emptyMap<String, Any>()
            override fun changeLimit(scope: String, limitKey: String, value: String?, reason: String) = mapOf<String, Any?>("after" to value)
            override fun unknownOrders() = mapOf<String, Any?>("orders" to emptyList<Any>(), "count" to 2)
            override fun recheck(orderId: String) = mapOf<String, Any?>("status" to "ACCEPTED")
            override fun ledgerHolds(): Any = mapOf("holds" to emptyList<Any>())
            override fun ledgerCheck(market: String) = mapOf<String, Any?>("checked" to 1)
            override fun releaseHold(accountId: String) = mapOf<String, Any?>("released" to true)
            override fun premarket(market: String): Map<String, Any?> = throw TargetFailure(TargetFailure.Kind.UNKNOWN, "instrument-server", null, null)
            override fun marketStatus(): Any = mapOf("state" to "OK")
            override fun brokerHealth() = listOf(mapOf<String, Any?>("server" to "broker-kis-server", "status" to "UP"))
            override fun kisBalance(environment: String): Any = mapOf("environment" to environment)
            override fun strategies(): Any = mapOf("strategies" to emptyList<Any>())
            override fun strategyRuns(): Any = mapOf("runs" to emptyList<Any>())
            override fun disableStrategy(strategyId: String) = mapOf<String, Any?>("enabled" to false).also { calls += "strategy-off" }
            override fun corporateActions(): Any = mapOf("actions" to emptyList<Any>())
            override fun confirmCorporateAction(actionId: String, payDate: String?) = mapOf<String, Any?>("confirmed" to true).also { calls += "ca-confirm" }
            override fun holdCorporateAction(actionId: String, reason: String) = mapOf<String, Any?>("held" to true).also { calls += "ca-hold" }
            override fun runCorporateActions() = mapOf<String, Any?>("applied" to emptyList<Any>())
            override fun insightSources(): Any = mapOf("sources" to emptyList<Any>())
            override fun runInsightSource(code: String) = mapOf<String, Any?>("result" to "OK").also { calls += "insight-run-$code" }
            override fun reindexInsight() = mapOf<String, Any?>("documents" to 3).also { calls += "insight-reindex" }
        }

        companion object {
            const val MEMBER = "01a2b0e1-2345-7abc-8def-9a8b7c6d50a1"
            val lookups = CopyOnWriteArrayList<String>()
        }

        /** 고객 조회 (02 6.3.1): the owner servers' answers; ledger 404 for an account that is not this member's. */
        @Bean @Primary
        fun fakeLookups(): CustomerLookups = object : CustomerLookups {
            override fun searchMembers(conditions: Map<String, Any?>): Map<String, Any?> {
                lookups += "search:${conditions["email"]}:${conditions["joinedFrom"]}"
                return mapOf("members" to listOf(mapOf("userId" to MEMBER, "emailMasked" to "ab***@example.com")), "nextCursor" to MEMBER)
            }
            override fun member(userId: String) = mapOf<String, Any?>("userId" to userId, "emailMasked" to "ab***@example.com")
            override fun memberEmail(userId: String) = mapOf<String, Any?>("userId" to userId, "email" to "abcd@example.com").also { lookups += "email" }
            override fun accounts(userId: String) = mapOf<String, Any?>("accounts" to listOf(mapOf("accountId" to "a1"), mapOf("accountId" to "a2")))
            override fun ledger(userId: String, accountId: String, query: Map<String, String?>): Map<String, Any?> =
                if (accountId.endsWith("0bad")) throw TargetFailure(TargetFailure.Kind.REJECTED, "broker-virtual-server", 404, "ACCOUNT_NOT_FOUND")
                else mapOf("lines" to emptyList<Any>(), "nextCursor" to null)
            override fun orders(query: Map<String, String?>) = mapOf<String, Any?>("orders" to listOf(mapOf("userId" to MEMBER)),
                "nextCursor" to null).also { lookups += "orders:${query["from"]}:${query["to"]}" }
            override fun order(orderId: String, userId: String?) = mapOf<String, Any?>("row" to mapOf("userId" to MEMBER))
        }
    }

    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var chain: AuditChainService
    @Autowired lateinit var fakes: Fakes
    @LocalServerPort var port = 0
    private val http = HttpClient.newHttpClient()
    private val mapper = JsonMapper()
    private val operator = "01a2b0e0-0000-7000-8000-0000000000d1"

    private class Answer(val status: Int, val json: JsonNode, val headers: Map<String, List<String>> = emptyMap())

    private fun call(method: String, path: String, body: Any? = null, caller: String = "gateway-admin", user: String? = operator): Answer {
        val bytes = body?.let { mapper.writeValueAsBytes(it) } ?: ByteArray(0)
        val now = System.currentTimeMillis() / 1000
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
            .method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(bytes))
            .header("Content-Type", "application/json").header("X-Pass-Client-Ip-Masked", "127.0.0.x")
            .header(InternalHeaders.CALLER, caller).header(InternalHeaders.TIMESTAMP, now.toString())
            .header(InternalHeaders.SIGNATURE, InternalSignature.sign(secret, caller, now, method, path, bytes, user))
        if (user != null) builder.header(InternalHeaders.USER_ID, user)
        val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        val json = runCatching { mapper.readTree(response.body().ifBlank { "{}" }) }.getOrElse { mapper.createObjectNode() }
        return Answer(response.statusCode(), json, response.headers().map())
    }

    private fun lines(operationId: String) =
        jdbc.queryForList("SELECT phase, result, error_code, step_up, client_ip_masked FROM admin_audit_log WHERE operation_id = ? ORDER BY id", operationId)

    @Test
    fun `turning the kill switch on and off leaves two lines and two events each, OTP only for off`() {
        val on = call("POST", "/admin/v1/kill-switch/on", mapOf("scope" to "GLOBAL", "reason" to "점검 시작"))
        assertThat(on.status).isEqualTo(200)
        val onLines = lines(on.json["operationId"].asString())
        assertThat(onLines.map { it["phase"] to it["result"] }).containsExactly("REQUESTED" to "REQUESTED", "COMPLETED" to "SUCCEEDED")
        assertThat(onLines.map { it["client_ip_masked"] }).containsOnly("127.0.0.x")
        val types = jdbc.queryForList("SELECT type FROM outbox WHERE aggregate_id = ? ORDER BY created_at", String::class.java, on.json["operationId"].asString())
        assertThat(types).containsExactlyInAnyOrder("admin.audit.requested", "admin.audit.completed")
        assertThat(types.map { EventTypes.find(it, 1) }).doesNotContainNull()

        val before = jdbc.queryForObject("SELECT COUNT(*) FROM admin_audit_log", Int::class.java)
        val noOtp = call("POST", "/admin/v1/kill-switch/off", mapOf("reason" to "끝", "expectedVersion" to 4))
        assertThat(noOtp.status).isEqualTo(428)
        assertThat(noOtp.json["code"].asString()).isEqualTo("STEP_UP_REQUIRED")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM admin_audit_log", Int::class.java)).isEqualTo(before)
        val wrong = call("POST", "/admin/v1/kill-switch/off", mapOf("reason" to "끝", "expectedVersion" to 4, "otp" to "000000"))
        assertThat(wrong.status).isEqualTo(403)
        assertThat(fakes.calls).doesNotContain("off:4")
        val stale = call("POST", "/admin/v1/kill-switch/off", mapOf("reason" to "끝", "expectedVersion" to 3, "otp" to "123456"))
        assertThat(stale.status).isEqualTo(409)
        assertThat(stale.json["code"].asString()).isEqualTo("VERSION_CHANGED")
        val off = call("POST", "/admin/v1/kill-switch/off", mapOf("reason" to "끝", "expectedVersion" to 4, "otp" to "123456"))
        assertThat(off.status).isEqualTo(200)
        assertThat(lines(off.json["operationId"].asString()).map { it["step_up"] }).containsOnly("OTP")
        assertThat(jdbc.queryForList("SELECT request_json FROM admin_audit_log", String::class.java).joinToString()).doesNotContain("123456", "000000")
        assertThat(call("GET", "/admin/v1/kill-switch").json["unknownOrders"].asInt()).isEqualTo(2)
    }

    @Test
    fun `a target that never answers is UNKNOWN, the chain holds after reading back and lines cannot be changed`() {
        val premarket = call("POST", "/admin/v1/instruments/premarket/DOMESTIC", mapOf("reason" to "다시"))
        assertThat(premarket.status).isEqualTo(504)
        assertThat(jdbc.queryForObject("SELECT result FROM admin_audit_log WHERE action = 'INSTRUMENT_RELOAD' AND phase = 'COMPLETED'", String::class.java))
            .isEqualTo("UNKNOWN")
        call("PUT", "/admin/v1/limits", mapOf("scope" to "GLOBAL", "limitKey" to "max_order_amount", "value" to "10", "reason" to "줄임", "otp" to "123456"))
        assertThat(chain.check().brokenAt).isNull()
        assertThat(call("GET", "/admin/v1/audit?limit=3").json["lines"].size()).isEqualTo(3)
        assertThatThrownBy { jdbc.update("UPDATE admin_audit_log SET reason = 'x'") }.hasMessageContaining("insert-only")
        assertThatThrownBy { jdbc.update("DELETE FROM admin_audit_log") }.hasMessageContaining("insert-only")
    }

    @Test
    fun `an operator turns a user's strategy off with a reason, without OTP, and it is audited`() {
        val strategy = "0193a1f2-7c00-7000-8a11-1b2c3d4e5f61"
        assertThat(call("POST", "/admin/v1/strategies/$strategy/disable", mapOf("reason" to "")).status).isEqualTo(400)
        val off = call("POST", "/admin/v1/strategies/$strategy/disable", mapOf("reason" to "이상 주문 확인"))
        assertThat(off.status).isEqualTo(200)
        assertThat(fakes.calls).contains("strategy-off")
        assertThat(jdbc.queryForList("SELECT phase FROM admin_audit_log WHERE action = 'STRATEGY_DISABLE' AND target_id = ? ORDER BY id", String::class.java, strategy))
            .containsExactly("REQUESTED", "COMPLETED")
        assertThat(call("GET", "/admin/v1/strategies").json["strategies"].isArray).isTrue()
    }

    @Test
    fun `only the gateway's signed calls get in, and bad IDs never reach a target`() {
        assertThat(call("GET", "/admin/v1/kill-switch", caller = "trade-server").status).isEqualTo(403)
        // The customer entrance never reaches the admin API (three entrances, 사용자 결정 2026-12-14).
        assertThat(call("GET", "/admin/v1/kill-switch", caller = "gateway").status).isEqualTo(403)
        assertThat(call("POST", "/admin/v1/orders/..%2F..%2Fx/recheck", mapOf("reason" to "x")).status).isIn(400, 404)
        assertThat(call("POST", "/admin/v1/ledger/checks", mapOf("market" to "MOON", "reason" to "x")).json["code"].asString())
            .isEqualTo("MARKET_INVALID")
        assertThat(call("GET", "/admin/v1/brokers/kis/balance?environment=kr-live").json["code"].asString()).isEqualTo("ENVIRONMENT_INVALID")
        assertThat(call("POST", "/admin/v1/kill-switch/on", mapOf("reason" to "x"), user = null).status).isEqualTo(401)
    }

    @Test
    fun `holding a corporate action needs a reason only, confirming it needs the OTP and a real date`() {
        val action = "0193a1f2-7c00-7000-8a11-1b2c3d4e5f62"
        assertThat(call("POST", "/admin/v1/corporate-actions/$action/hold", mapOf("reason" to "비율 확인")).status).isEqualTo(200)
        assertThat(fakes.calls).contains("ca-hold")
        assertThat(call("POST", "/admin/v1/corporate-actions/$action/confirm", mapOf("reason" to "공시 확인")).status).isEqualTo(428)
        assertThat(call("POST", "/admin/v1/corporate-actions/$action/confirm", mapOf("reason" to "x", "payDate" to "4월", "otp" to "123456"))
            .json["code"].asString()).isEqualTo("PAY_DATE_INVALID")
        assertThat(fakes.calls).doesNotContain("ca-confirm")
        assertThat(jdbc.queryForList("SELECT phase FROM admin_audit_log WHERE action = 'CORPORATE_ACTION_HOLD' AND target_id = ? ORDER BY id",
            String::class.java, action)).containsExactly("REQUESTED", "COMPLETED")
    }

    @Test
    fun `customer lookups need a reason, leave one READ line each with masked conditions, and send no event`() {
        val search = call("POST", "/admin/v1/members/search", mapOf("reason" to "고객 문의 1214-03", "email" to "ABCD@example.com",
            "joinedFrom" to "2026-12-01"))
        assertThat(search.status).isEqualTo(200)
        assertThat(search.json["members"][0]["emailMasked"].asString()).isEqualTo("ab***@example.com")
        // The fragment goes to auth lower-cased; the Seoul day starts at 15:00 UTC the day before.
        assertThat(Fakes.lookups).contains("search:abcd@example.com:2026-11-30T15:00:00Z")
        val readId = search.json["readId"].asString()
        val line = jdbc.queryForMap("SELECT phase, action, result, reason, request_json, after_json, step_up FROM admin_audit_log WHERE operation_id = ?", readId)
        assertThat(line["phase"]).isEqualTo("READ")
        assertThat(line["action"]).isEqualTo("MEMBER_SEARCH")
        assertThat(line["reason"]).isEqualTo("고객 문의 1214-03")
        assertThat(line["request_json"].toString()).contains("ab***@example.com").doesNotContain("abcd@")
        assertThat(line["after_json"].toString()).contains(Fakes.MEMBER, "\"more\": \"true\"")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM admin_audit_log WHERE operation_id = ?", Int::class.java, readId)).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE aggregate_id = ?", Int::class.java, readId)).isZero()

        val before = jdbc.queryForObject("SELECT COUNT(*) FROM admin_audit_log", Int::class.java)
        assertThat(call("GET", "/admin/v1/members/${Fakes.MEMBER}").json["code"].asString()).isEqualTo("REASON_REQUIRED")
        assertThat(call("POST", "/admin/v1/members/${Fakes.MEMBER}/email", mapOf("reason" to "본인 확인")).status).isEqualTo(428)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM admin_audit_log", Int::class.java)).isEqualTo(before)
        assertThat(call("POST", "/admin/v1/members/${Fakes.MEMBER}/email", mapOf("reason" to "본인 확인", "otp" to "000000")).status).isEqualTo(403)
        assertThat(Fakes.lookups).doesNotContain("email")
        val email = call("POST", "/admin/v1/members/${Fakes.MEMBER}/email", mapOf("reason" to "본인 확인", "otp" to "123456"))
        assertThat(email.json["email"].asString()).isEqualTo("abcd@example.com")
        assertThat(email.headers).containsEntry("cache-control", listOf("no-store"))
        assertThat(jdbc.queryForList("SELECT result FROM admin_audit_log WHERE action = 'MEMBER_EMAIL_VIEW' ORDER BY id", String::class.java))
            .containsExactly("REJECTED", "SUCCEEDED")

        val reason = "reason=%EB%AC%B8%EC%9D%98"
        assertThat(call("GET", "/admin/v1/members/${Fakes.MEMBER}/accounts?$reason").json["accounts"].size()).isEqualTo(2)
        val other = call("GET", "/admin/v1/members/${Fakes.MEMBER}/accounts/01a2b0e1-2345-7abc-8def-9a8b7c6d0bad/ledger?$reason")
        assertThat(other.status).isEqualTo(404)
        assertThat(jdbc.queryForObject("SELECT error_code FROM admin_audit_log WHERE action = 'LEDGER_VIEW' ORDER BY id DESC LIMIT 1", String::class.java))
            .isEqualTo("ACCOUNT_NOT_FOUND")
        assertThat(call("GET", "/admin/v1/orders?$reason&from=2026-01-01&to=2026-12-14").json["code"].asString()).isEqualTo("PERIOD_TOO_LONG")
        assertThat(call("GET", "/admin/v1/orders?$reason&from=2026-12-08&to=2026-12-14").status).isEqualTo(200)
        assertThat(Fakes.lookups).contains("orders:2026-12-07T15:00:00Z:2026-12-14T15:00:00Z")
        assertThat(call("GET", "/admin/v1/orders/01a2b0e1-2345-7abc-8def-9a8b7c6dc0de?$reason&userId=${Fakes.MEMBER}").status).isEqualTo(200)
        assertThat(jdbc.queryForObject("SELECT after_json FROM admin_audit_log WHERE action = 'ORDER_VIEW'", String::class.java)).contains(Fakes.MEMBER)
        assertThat(chain.check().brokenAt).isNull()
    }

    @Test
    fun `17단계 collecting filings now and rebuilding the index need a reason and leave two audit lines`() {
        assertThat(call("POST", "/admin/v1/insight/sources/dart/run", mapOf("reason" to "새 공시 확인")).status).isEqualTo(200)
        assertThat(fakes.calls).contains("insight-run-DART")
        assertThat(call("POST", "/admin/v1/insight/sources/kind/run", mapOf("reason" to "x")).json["code"].asString()).isEqualTo("SOURCE_UNKNOWN")
        assertThat(call("POST", "/admin/v1/insight/reindex", mapOf("reason" to "")).status).isEqualTo(400)
        assertThat(call("POST", "/admin/v1/insight/reindex", mapOf("reason" to "색인 다시")).status).isEqualTo(200)
        assertThat(jdbc.queryForList("SELECT phase FROM admin_audit_log WHERE action = 'INSIGHT_RUN' AND target_id = 'DART' ORDER BY id",
            String::class.java)).containsExactly("REQUESTED", "COMPLETED")
    }
}
