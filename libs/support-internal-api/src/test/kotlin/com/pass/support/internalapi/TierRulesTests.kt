package com.pass.support.internalapi

import com.pass.core.ServerName
import com.pass.core.SystemTier
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.springframework.util.AntPathMatcher
import org.yaml.snakeyaml.Yaml

/**
 * 업무 계층 규칙 (서버구성_아키텍처.md 2-1장, 아키텍처 점검 C-12), checked on every server's real call table:
 * `pass.internal-api.allowed-callers` (who may call me) and `targets` (whom I call), against `ServerName.tier`.
 */
class TierRulesTests {
    private data class Call(val caller: String, val target: String, val path: String, val where: String)

    private val apps = File(System.getProperty("pass.apps-dir")).listFiles()!!.filter { File(it, CONFIG).isFile }.sortedBy { it.name }

    @Suppress("UNCHECKED_CAST")
    private fun internalApi(app: File): Map<String, Any?> {
        val root = File(app, CONFIG).inputStream().use { Yaml().load<Map<String, Any?>>(it) } ?: emptyMap()
        return ((root["pass"] as Map<String, Any?>?)?.get("internal-api") as Map<String, Any?>?).orEmpty()
    }

    @Suppress("UNCHECKED_CAST")
    private val calls: List<Call> = apps.flatMap { app ->
        val config = internalApi(app)
        val allowed = (config["allowed-callers"] as List<Map<String, Any?>>?).orEmpty().flatMap { rule ->
            (rule["callers"] as List<String>).map { Call(it, app.name, rule["pattern"] as String, "${app.name} allowed-callers") }
        }
        // A target key may be a second name for a server (`server:`, e.g. `market-bars`); the server is what counts.
        val targets = (config["targets"] as Map<String, Any?>?).orEmpty().map { (key, value) ->
            Call(app.name, ((value as Map<String, Any?>?)?.get("server") as String?) ?: key, "*", "${app.name} targets")
        }
        allowed + targets
    }

    private fun tier(name: String): SystemTier? = ServerName.fromId(name)?.tier

    /**
     * Who really gets in on [path] at [app]: the callers of the first matching rule, like `InternalAuthFilter` (first match
     * wins). A broad rule above the order rule (broker 경로 전체 ← account-server) opens orders without naming
     * the order path, so the order rule alone proves nothing (보안 점검 5회차 S-20).
     */
    @Suppress("UNCHECKED_CAST")
    private fun admitted(app: File, path: String): List<String> =
        (internalApi(app)["allowed-callers"] as List<Map<String, Any?>>?).orEmpty()
            .firstOrNull { AntPathMatcher().match(it["pattern"] as String, path) }?.let { it["callers"] as List<String> }.orEmpty()

    @Test
    fun `order, cancel, order lookup, risk check and kill switch paths admit exactly their one caller (first match wins)`() {
        val brokerOrders = listOf("/internal/v1/broker/orders", "/internal/v1/broker/orders/cancel", "/internal/v1/broker/orders/by-request/x:1")
        val wrong = apps.filter { it.name.startsWith("broker-") }.flatMap { app ->
            brokerOrders.map { "${app.name} $it" to admitted(app, it) }.filter { (_, callers) -> callers.isNotEmpty() && callers != listOf(ServerName.TRADE.id) }
        } + apps.filter { it.name == "risk-server" }.flatMap { app ->
            listOf("/internal/v1/risk/checks" to ServerName.TRADE.id, "/internal/v1/admin/risk/kill-switch/on" to ServerName.ADMIN.id,
                "/internal/v1/admin/risk/kill-switch/release" to ServerName.ADMIN.id)
                .map { (path, only) -> Triple("${app.name} $path", admitted(app, path), only) }
                .filter { (_, callers, only) -> callers != listOf(only) }.map { it.first to it.second }
        }
        assertEquals(emptyList(), wrong)
        assertTrue(apps.any { admitted(it, brokerOrders.first()) == listOf(ServerName.TRADE.id) }, "no broker order rule was read")
        // 11단계 (07 A6): trade's strategy entry admits strategy-server alone, signed with the strategy owner's user ID.
        assertEquals(listOf(ServerName.STRATEGY.id), admitted(apps.single { it.name == ServerName.TRADE.id }, "/internal/v1/orders"))
    }

    /** 아키텍처 T-13: the other one-caller paths of 11·18단계 — step-up consume, the quote lease, past bars, broker bars. */
    @Test
    fun `strategy-only and market-only paths admit exactly that one caller`() {
        val expected = listOf(
            Triple("auth-server", "/internal/v1/auth/step-up/consume", ServerName.STRATEGY.id),
            Triple("market-server", "/internal/v1/market/subscriptions/strategy/strategy-server", ServerName.STRATEGY.id),
            Triple("market-server", "/internal/v1/market/bars/DOMESTIC/005930", ServerName.STRATEGY.id),
            Triple("broker-kis-server", "/internal/v1/broker/bars/DOMESTIC/005930", ServerName.MARKET.id),
            Triple("broker-upbit-server", "/internal/v1/broker/bars/CRYPTO/KRW-BTC", ServerName.MARKET.id),
        )
        val wrong = expected.map { (server, path, only) -> "$server $path" to (admitted(apps.single { it.name == server }, path) to only) }
            .filter { (_, pair) -> pair.first != listOf(pair.second) }
        assertEquals(emptyList(), wrong)
    }

    /**
     * 12단계 (02 6.3): every operator path behind admin-server admits admin-server alone, and admin-server itself only the
     * admin entrance (사용자 결정 2026-12-14: three entrances, 02 6.1.0).
     */
    @Test
    fun `operator admin paths admit only admin-server, and admin-server only the admin entrance`() {
        val expected = listOf(
            "risk-server" to "/internal/v1/admin/risk/limits", "trade-server" to "/internal/v1/admin/orders/unknown",
            "trade-server" to "/internal/v1/admin/orders/x/recheck", "broker-virtual-server" to "/internal/v1/broker/admin/holds",
            "broker-virtual-server" to "/internal/v1/broker/admin/accounts/x/release-hold", "market-server" to "/internal/v1/admin/market/status",
            "instrument-server" to "/internal/v1/admin/premarket/DOMESTIC", "auth-server" to "/internal/v1/auth/operators/otp-check",
            "strategy-server" to "/internal/v1/admin/strategies/x/disable",
            // 고객 조회 (02 6.3.1, 2026-12-14): member, account, order and ledger reads.
            "auth-server" to "/internal/v1/admin/members/search", "auth-server" to "/internal/v1/admin/members/x/email",
            "account-server" to "/internal/v1/admin/accounts", "trade-server" to "/internal/v1/admin/orders",
            "trade-server" to "/internal/v1/admin/orders/x", "broker-virtual-server" to "/internal/v1/broker/admin/accounts/x/ledger",
        )
        val wrong = expected.map { (server, path) -> "$server $path" to admitted(apps.single { it.name == server }, path) }
            .filter { (_, callers) -> callers != listOf(ServerName.ADMIN.id) }
        assertEquals(emptyList(), wrong)
        assertEquals(listOf(ServerName.GATEWAY_ADMIN.id), admitted(apps.single { it.name == ServerName.ADMIN.id }, "/admin/v1/kill-switch/off"))
        assertEquals(listOf(ServerName.GATEWAY_ADMIN.id), admitted(apps.single { it.name == ServerName.AUTH.id }, "/admin/v1/auth/login"))
    }

    /** 사용자 결정 2026-12-14 (02 6.1.0): streams only through the stream entrance, the rest of /api only through the customer one. */
    @Test
    fun `stream paths admit only the stream entrance and other customer paths only the customer entrance`() {
        val expected = listOf(
            Triple(ServerName.MARKET.id, "/api/v1/market/stream", ServerName.GATEWAY_STREAM.id),
            Triple(ServerName.MARKET.id, "/api/v1/market/streams/s-1/symbols", ServerName.GATEWAY_STREAM.id),
            Triple(ServerName.ACCOUNT.id, "/api/v1/accounts/stream", ServerName.GATEWAY_STREAM.id),
            Triple(ServerName.MARKET.id, "/api/v1/market/quotes", ServerName.GATEWAY.id),
            Triple(ServerName.ACCOUNT.id, "/api/v1/accounts", ServerName.GATEWAY.id),
            Triple(ServerName.AUTH.id, "/api/v1/auth/login", ServerName.GATEWAY.id),
        )
        val wrong = expected.map { (server, path, only) -> "$server $path" to (admitted(apps.single { it.name == server }, path) to only) }
            .filter { (_, pair) -> pair.first != listOf(pair.second) }
        assertEquals(emptyList(), wrong)
    }

    /** 결정 A4: notification reads one instrument's name only — never order rules, ticks, calendar or hand entry (보안 9회차). */
    @Test
    fun `notification-server reaches instrument-server only on the one-instrument path`() {
        val instrument = apps.single { it.name == "instrument-server" }
        val notification = ServerName.NOTIFICATION.id
        assertTrue(notification in admitted(instrument, "/internal/v1/instruments/KRX/005930"))
        val closed = listOf("/internal/v1/instruments/KRX/005930/order-rules", "/internal/v1/instruments/KRX/005930/", "/internal/v1/instruments/tick",
            "/internal/v1/calendar/now", "/internal/v1/fx/latest", "/internal/v1/admin/instruments/KRX/005930", "/api/v1/instruments/KRX/005930")
        assertEquals(emptyList(), closed.filter { notification in admitted(instrument, it) })
    }

    @Test
    fun `every server named in a call table is a known server`() {
        val unknown = calls.flatMap { listOf(it.caller, it.target).map { name -> name to it.where } }
            .filter { (name, _) -> name != "*" && ServerName.fromId(name) == null }
        assertEquals(emptyList(), unknown)
        assertTrue(calls.size > 20, "the call tables were not read")
    }

    @Test
    fun `core ledger servers never call information or operations servers (rule 3)`() {
        val wrong = calls.filter { tier(it.caller) == SystemTier.CORE_LEDGER && tier(it.target) in setOf(SystemTier.INFORMATION, SystemTier.OPERATIONS) }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `core ledger servers read market data only from Kafka and Redis, never by a call (rule 4)`() {
        assertEquals(emptyList(), calls.filter { tier(it.caller) == SystemTier.CORE_LEDGER && tier(it.target) == SystemTier.MARKET_DATA })
    }

    @Test
    fun `only trade-server may send orders to a broker, and the gateway reaches internal paths only of channel servers (rule 2)`() {
        val orderRules = calls.filter { it.target.startsWith("broker-") && it.path.startsWith("/internal/v1/broker/orders") }
        assertTrue(orderRules.isNotEmpty())
        assertEquals(emptyList(), orderRules.filter { it.caller != ServerName.TRADE.id })
        // The gateway's own internal calls are its login checks (auth JWKS); orders reach trade only through /api.
        val entrances = setOf(ServerName.GATEWAY.id, ServerName.GATEWAY_STREAM.id, ServerName.GATEWAY_ADMIN.id)
        assertEquals(emptyList(), calls.filter {
            it.caller in entrances && it.path.startsWith("/internal/") && tier(it.target) != SystemTier.CHANNEL
        })
    }

    private companion object {
        const val CONFIG = "src/main/resources/application.yaml"
    }
}
