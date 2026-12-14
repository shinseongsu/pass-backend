package com.pass.insight

import com.pass.contracts.event.CorporateActionSchedulePayload
import com.pass.insight.application.InsightViews
import com.pass.support.internalapi.InternalHeaders
import com.pass.support.internalapi.InternalSignature
import java.math.BigDecimal
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.images.builder.ImageFromDockerfile
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mongodb.MongoDBContainer
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.neo4j.Neo4jContainer
import org.testcontainers.utility.MountableFile
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * 07 C12 통합 (17단계): fake DART·EDGAR answers → Mongo → Elasticsearch (nori) → Neo4j on real containers. Collected filings
 * are found by words, listed per stock, related through company and sector, ranked by count; DART 020 stops DART for the
 * day with the cursor kept, EDGAR 403 stops EDGAR; Elasticsearch down → titles from Mongo.
 */
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "pass.insight.jobs=false", "spring.kafka.listener.auto-startup=false", "spring.kafka.bootstrap-servers=127.0.0.1:1",
    "pass.insight.dart.api-key=test-dart-key", "pass.insight.edgar.user-agent=pass-test test@example.com", "pass.insight.edgar.min-interval=1ms",
    "pass.insight.dart.viewer-url=https://dart.example/view?rcpNo=", "spring.data.redis.username=", "spring.data.redis.password=",
])
class InsightIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))
        private val secret = ByteArray(32) { 9 }
        private val fake = FakeSources()

        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("insight")
            .withCopyFileToContainer(MountableFile.forHostPath(root.resolve("infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @Container @ServiceConnection @JvmStatic
        val mongo: MongoDBContainer = MongoDBContainer("mongo:9.0.8")

        @Container @JvmStatic
        val neo4j: Neo4jContainer = Neo4jContainer("neo4j:2026.10.2").withAdminPassword("test-neo4j-pass")

        @Container @JvmStatic
        val redis: GenericContainer<*> = GenericContainer("redis:8.12.1").withExposedPorts(6379)

        // Built from infra/elasticsearch (run `pnpm infra:up` once so the nori plugin file is downloaded).
        @Container @JvmStatic
        val elastic: GenericContainer<*> = GenericContainer(ImageFromDockerfile("pass-es-nori-test", false)
            .withFileFromPath(".", root.resolve("infra/elasticsearch")))
            .withEnv("discovery.type", "single-node").withEnv("xpack.security.enabled", "false")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m").withExposedPorts(9200)
            .waitingFor(Wait.forHttp("/_cluster/health?wait_for_status=yellow").forPort(9200).withStartupTimeout(Duration.ofMinutes(3)))

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
            registry.add("pass.insight.dart.base-url") { fake.url }
            registry.add("pass.insight.edgar.www-url") { fake.url }
            registry.add("pass.insight.edgar.data-url") { fake.url }
            registry.add("pass.internal-api.targets.instrument-server.base-url") { fake.url }
            registry.add("pass.insight.neo4j.uri") { neo4j.boltUrl }
            registry.add("pass.insight.neo4j.password") { "test-neo4j-pass" }
            registry.add("pass.insight.search.url") { "http://${elastic.host}:${elastic.getMappedPort(9200)}" }
            registry.add("pass.insight.search.username") { "" }
            registry.add("spring.data.redis.host") { redis.host }
            registry.add("spring.data.redis.port") { redis.getMappedPort(6379) }
        }

        @AfterAll @JvmStatic
        fun stop() = fake.stop()
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var views: InsightViews
    @Autowired lateinit var indexer: com.pass.insight.application.IndexService
    @Autowired lateinit var mongo: org.springframework.data.mongodb.core.MongoTemplate
    private val http = HttpClient.newHttpClient()
    private val mapper = JsonMapper()

    private fun call(method: String, path: String, caller: String = "gateway"): Pair<Int, JsonNode> {
        val now = System.currentTimeMillis() / 1000
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).method(method, HttpRequest.BodyPublishers.noBody())
            .header(InternalHeaders.CALLER, caller).header(InternalHeaders.TIMESTAMP, now.toString())
            .header(InternalHeaders.SIGNATURE, InternalSignature.sign(secret, caller, now, method, path, ByteArray(0), null)).build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        return response.statusCode() to mapper.readTree(response.body().ifBlank { "{}" })
    }

    private fun get(path: String) = call("GET", path)
    private fun run(source: String) = call("POST", "/internal/v1/admin/insight/sources/$source/run", "admin-server").second
    private fun JsonNode.items(): List<JsonNode> = (0 until size()).map { get(it) }
    private fun q(text: String) = URLEncoder.encode(text, Charsets.UTF_8)

    @Test @Order(1)
    fun `DART filings of listed stocks are stored once, big reports keep only the title, and the next run stops at the cursor`() {
        val first = run("DART")
        assertThat(first["result"].asString()).isEqualTo("OK")
        assertThat(first["fetched"].asInt()).isEqualTo(4)
        assertThat(first["inserted"].asInt()).isEqualTo(3) // the unlisted company is not a target
        assertThat(fake.documents).containsExactlyInAnyOrder("${fake.day}000004", "${fake.yesterday}000002")
        assertThat(jdbc.queryForObject("SELECT cursor_value FROM source_config WHERE code = 'DART'", String::class.java)).isEqualTo("${fake.day}000004")
        val again = run("DART")
        assertThat(again["fetched"].asInt()).isEqualTo(0)
        assertThat(fake.dartQueries.last()).contains("bgn_de=${fake.day}").doesNotContain("corp_code").doesNotContain("pblntf_ty")
        val list = get("/api/v1/insight/documents?market=DOMESTIC&symbol=005930").second["items"]
        assertThat(list.items().map { it["docId"].asString() }).containsExactly("DART:${fake.day}000004", "DART:${fake.yesterday}000001")
        assertThat(list[0]["url"].asString()).isEqualTo("https://dart.example/view?rcpNo=${fake.day}000004")
        assertThat(list[0]["companyName"].asString()).isEqualTo("삼성전자(주)")
        val detail = get("/api/v1/insight/documents/DART:${fake.day}000004").second
        // DART text is searched but not shown (사용자 결정 07 E-3, 재배포 안 함): title, company, day and the DART link only.
        assertThat(detail["body"].asString() to detail["textShown"].asBoolean()).isEqualTo("" to false)
        assertThat(detail["stocks"][0]["name"].asString() to detail["stocks"][0]["exchange"].asString()).isEqualTo("삼성전자" to "KRX")
        assertThat(get("/api/v1/insight/documents/DART:${fake.yesterday}000001").second["body"].asString()).isEmpty()
        assertThat(get("/api/v1/insight/documents/DART:404").first).isEqualTo(404)
    }

    @Test @Order(2)
    fun `EDGAR filings since the cursor date keep the current report text, and words find both sources`() {
        val edgar = run("EDGAR")
        assertThat(edgar["result"].asString()).isEqualTo("OK")
        assertThat(edgar["inserted"].asInt()).isEqualTo(2) // 2025's 8-K is before the first 30 days
        val aapl = get("/api/v1/insight/documents?market=OVERSEAS&symbol=AAPL").second["items"]
        assertThat(aapl[0]["title"].asString()).isEqualTo("Apple Inc. 8-K (Items 5.03, 9.01)")
        assertThat(aapl[0]["url"].asString()).endsWith("/Archives/edgar/data/320193/000032019326000010/aapl-8k.htm")
        val korean = get("/api/v1/insight/search?q=${q("배당금")}").second
        assertThat(korean["degraded"].asBoolean()).isFalse()
        assertThat(korean["items"][0]["docId"].asString()).isEqualTo("DART:${fake.day}000004")
        assertThat(korean["items"][0]["snippet"].isNull).isTrue()
        val split = get("/api/v1/insight/search?q=${q("split")}").second["items"][0]
        assertThat(split["snippet"].asString()).contains("split").doesNotContain("8-K") // the title is not repeated in the snippet
        // An English stem (splits → split) matches `text.en` only; the snippet still comes back.
        assertThat(get("/api/v1/insight/search?q=${q("splits")}").second["items"][0]["snippet"].asString()).contains("split")
        val eightK = get("/api/v1/insight/documents/EDGAR:0000320193-26-000010").second
        assertThat(eightK["body"].asString()).contains("four-for-one stock split").doesNotContain("<")
        val english = get("/api/v1/insight/search?q=${q("stock splits")}").second["items"]
        assertThat(english.items().map { it["docId"].asString() }).containsExactly("EDGAR:0000320193-26-000010")
        assertThat(get("/api/v1/insight/search?q=${q("배당")}&market=DOMESTIC&symbol=000660").second["items"].size()).isEqualTo(0)
        assertThat(get("/api/v1/insight/search?q=").first).isEqualTo(400)
        assertThat(call("GET", "/api/v1/insight/search?q=x", caller = "trade-server").first).isEqualTo(403)
        // Found in the real run: a company seen for the first time reads its whole lookback even when the cursor moved on;
        // a known one reads only from the cursor.
        val aaplDocs = org.springframework.data.mongodb.core.query.Query(
            org.springframework.data.mongodb.core.query.Criteria.where("symbols.symbol").`is`("AAPL"))
        jdbc.update("UPDATE source_config SET cursor_value = ? WHERE code = 'EDGAR'", fake.today.toString())
        jdbc.update("DELETE FROM issuer_map WHERE symbol = 'AAPL'")
        mongo.remove(aaplDocs, "raw_docs")
        assertThat(run("EDGAR")["inserted"].asInt()).isEqualTo(2)
        mongo.remove(aaplDocs, "raw_docs")
        jdbc.update("UPDATE source_config SET cursor_value = ? WHERE code = 'EDGAR'", fake.today.toString())
        assertThat(run("EDGAR")["inserted"].asInt()).isEqualTo(0)
        jdbc.update("UPDATE source_config SET cursor_value = NULL WHERE code = 'EDGAR'")
        assertThat(run("EDGAR")["inserted"].asInt()).isEqualTo(2)
    }

    @Test @Order(3)
    fun `the graph relates company, sector peers, filings and corporate actions, and rankings count filings`() {
        val action = CorporateActionSchedulePayload("0193a9c1-0000-7000-8000-000000000001", "ANNOUNCED", "DOMESTIC", "005930", "SPLIT",
            LocalDate.of(2026, 12, 18), LocalDate.of(2026, 12, 17), "CALCULATED", LocalDate.of(2026, 12, 21), null,
            CorporateActionSchedulePayload.Ratio(BigDecimal.ONE, BigDecimal("50")), BigDecimal("0.02"), BigDecimal("50"), null, "KRW", true, true,
            "SCHEDULED", "DART", "list.json", Instant.now())
        views.onSchedule(action, 2)
        views.onSchedule(action.copy(status = "CANCELED"), 1) // older: changes nothing
        val graph = get("/api/v1/insight/graph/DOMESTIC/005930").second
        assertThat(graph["available"].asBoolean()).isTrue()
        val view = graph["view"]
        assertThat(view["company"]["name"].asString()).isEqualTo("삼성전자(주)")
        assertThat(view["company"]["sectorCode"].asString()).isEqualTo("KSIC:264")
        assertThat(view["peers"].items().map { it["symbol"].asString() to it["exchange"].asString() }).containsExactly("000660" to "KRX")
        assertThat(view["documents"].items().map { it["docId"].asString() }).containsExactly("DART:${fake.day}000004", "DART:${fake.yesterday}000001")
        assertThat(view["corporateActions"][0]["status"].asString()).isEqualTo("SCHEDULED")
        assertThat(view["corporateActions"][0]["ratio"].asString()).isEqualTo("1:50")
        assertThat(get("/api/v1/insight/graph/DOMESTIC/999999").first).isEqualTo(404)
        val ranking = get("/api/v1/insight/rankings/DISCLOSURES?market=DOMESTIC").second
        assertThat(ranking["items"].items().map { it["symbol"].asString() to it["count"].asLong() }).containsExactly("005930" to 2L, "000660" to 1L)
        assertThat(ranking["items"][0]["name"].asString()).isEqualTo("삼성전자")
        assertThat(get("/api/v1/insight/rankings/VOLUME").let { it.first to it.second["code"].asString() }).isEqualTo(409 to "RANKING_UNAVAILABLE")
    }

    @Test @Order(4)
    fun `DART 020 stops DART for the day with the cursor kept, EDGAR 403 stops EDGAR, and search falls back to Mongo titles`() {
        fake.dartStatus = "020"
        val limited = run("DART")
        assertThat(limited["result"].asString() to limited["errorCode"].asString()).isEqualTo("FAILED" to "DART_020")
        assertThat(jdbc.queryForObject("SELECT cursor_value FROM source_config WHERE code = 'DART'", String::class.java)).isEqualTo("${fake.day}000004")
        assertThat(run("DART")["result"].asString()).isEqualTo("PAUSED")
        fake.edgarStatus = 403
        jdbc.update("UPDATE source_config SET cursor_value = NULL WHERE code = 'EDGAR'")
        assertThat(run("EDGAR")["errorCode"].asString()).isEqualTo("EDGAR_403")
        val sources = call("GET", "/internal/v1/admin/insight/sources", "admin-server").second["sources"]
        assertThat(sources.first { it["code"].asString() == "DART" }["pausedUntil"].isNull).isFalse()
        assertThat(sources.first { it["code"].asString() == "EDGAR" }["configured"].asBoolean()).isTrue()
        assertThat(call("POST", "/internal/v1/admin/insight/reindex", "admin-server").second["documents"].asInt()).isEqualTo(5)
        elastic.stop()
        val degraded = get("/api/v1/insight/search?q=${q("사업보고서")}").second
        assertThat(degraded["degraded"].asBoolean()).isTrue()
        assertThat(degraded["items"][0]["docId"].asString()).isEqualTo("DART:${fake.yesterday}000001")
        // 보관 1년 (07 E-6), here 10 days: the 13-day-old 10-Q goes; the search copy is down and is skipped quietly.
        assertThat(indexer.cleanup(Instant.now(), 10)).isEqualTo(1)
        assertThat(get("/api/v1/insight/documents?market=OVERSEAS&symbol=AAPL").second["items"].size()).isEqualTo(1)
    }
}
