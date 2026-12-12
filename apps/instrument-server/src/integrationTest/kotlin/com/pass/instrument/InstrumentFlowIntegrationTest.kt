package com.pass.instrument

import com.pass.instrument.application.CalendarService
import com.pass.instrument.application.CryptoInstrumentSync
import com.pass.instrument.application.port.CryptoPair
import com.pass.instrument.application.HolidayFile
import com.pass.instrument.application.ImportService
import com.pass.instrument.domain.CalendarMarket
import com.pass.instrument.domain.DayFlags
import com.pass.contracts.ContractExamples
import com.pass.support.internalapi.InternalHeaders
import com.pass.support.internalapi.InternalSignature
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration
import java.time.LocalDate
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
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.images.builder.ImageFromDockerfile
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

/** Import, change detection, Korean search, calendar and the MySQL fallback on real MySQL, Redis and Elasticsearch (nori). */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["pass.env.enabled=false", "pass.instrument.temporal.enabled=false",
    "pass.instrument.crypto-sync.enabled=false"])
class InstrumentFlowIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))

        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("instrument")
            .withCopyFileToContainer(MountableFile.forHostPath(root.resolve("infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @Container @ServiceConnection(name = "redis") @JvmStatic
        val redis: GenericContainer<*> = GenericContainer("redis:8.12.1").withExposedPorts(6379)

        // Built from infra/elasticsearch (run `pnpm infra:up` once so the nori plugin file is downloaded).
        @Container @JvmStatic
        val elastic: GenericContainer<*> = GenericContainer(ImageFromDockerfile("pass-es-nori-test", false)
            .withFileFromPath(".", root.resolve("infra/elasticsearch")))
            .withEnv("discovery.type", "single-node").withEnv("xpack.security.enabled", "false")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m").withExposedPorts(9200)
            .waitingFor(Wait.forHttp("/_cluster/health?wait_for_status=yellow").forPort(9200).withStartupTimeout(Duration.ofMinutes(3)))

        val secret = ByteArray(32) { 5 }

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.instrument.search.url") { "http://${elastic.host}:${elastic.getMappedPort(9200)}" }
            registry.add("pass.instrument.search.username") { "" }
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
        }
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var imports: ImportService
    @Autowired lateinit var calendar: CalendarService
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var instruments: com.pass.instrument.application.InstrumentService
    @Autowired lateinit var store: com.pass.instrument.application.port.InstrumentStore
    private val http = HttpClient.newHttpClient()
    private val mapper = tools.jackson.databind.json.JsonMapper.builder().build()

    private val csv = """
        exchange,symbol,std_code,name_ko,name_en,type,buy_unit_qty,sell_unit_qty,listed
        KRX,005930,KR7005930003,삼성전자,Samsung Electronics,STOCK,1,1,true
        KRX,000660,,SK하이닉스,SK hynix,STOCK,1,1,true
        KRX,069500,,KODEX 200,KODEX 200,ETF,1,1,true
        NASD,AAPL,US0378331005,애플,Apple Inc,STOCK,1,1,true
        NYSE,XX X,,잘못된 줄,,STOCK,,,true
    """.trimIndent()

    private fun get(path: String, caller: String = "gateway"): HttpResponse<String> {
        val now = System.currentTimeMillis() / 1000
        val signature = InternalSignature.sign(secret, caller, now, "GET", path, ByteArray(0), "user-1")
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).header(InternalHeaders.CALLER, caller)
            .header(InternalHeaders.TIMESTAMP, now.toString()).header(InternalHeaders.SIGNATURE, signature).header(InternalHeaders.USER_ID, "user-1").build()
        return http.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private fun search(q: String) = get("/api/v1/instruments/search?q=${URLEncoder.encode(q, Charsets.UTF_8)}")

    private fun waitForIndex() {
        val deadline = System.currentTimeMillis() + 10_000
        while (!search("삼성").body().contains("005930") && System.currentTimeMillis() < deadline) Thread.sleep(200)
    }

    @Test
    fun `import, search in Korean, change detection, holidays and the MySQL fallback`() {
        // Start-up generated this year and next for both markets, each day once, each with an event.
        val days = jdbc.queryForObject("SELECT COUNT(*) FROM trading_day", Int::class.java)!!
        assertThat(days).isBetween(4 * 365, 4 * 366)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE type = 'instrument.calendar.upserted'", Int::class.java)).isEqualTo(days)

        val first = imports.importCsv(csv.reader())
        assertThat(first.added).isEqualTo(4)
        assertThat(first.rejected).singleElement().asString().startsWith("line 6")
        assertThat(imports.importCsv(csv.reader()).unchanged).isEqualTo(4)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE topic = 'instrument.updated' AND type = 'instrument.instrument.upserted'", Int::class.java)).isEqualTo(4)

        waitForIndex()
        assertThat(search("삼성전").body()).contains("\"symbol\":\"005930\"")
        assertThat(search("ㅅㅅㅈㅈ").body()).contains("\"nameKo\":\"삼성전자\"")
        assertThat(search("하이닉스").body()).contains("000660")
        assertThat(search("하이닉").body()).contains("000660").doesNotContain("005930")
        assertThat(search("apple").body()).contains("AAPL")
        assertThat(search("005930").body()).startsWith("[{\"instrumentId\"").contains("005930")
        assertThat(get("/api/v1/instruments/KRX/005930").body()).contains("\"tickBands\"", "\"kind\":\"PERCENT_OF_BASE\"")
        // Order rules for risk (05 6-7 3번·5번): same fields as the shared contract example; unknown is 404.
        val rules = get("/internal/v1/instruments/KRX/005930/order-rules", "risk-server")
        assertThat(rules.statusCode()).isEqualTo(200)
        val example = mapper.readTree(ContractExamples.internal("instrument-server", "order-rules"))
        assertThat(mapper.readTree(rules.body()).propertyNames().toSet()).isEqualTo(example.propertyNames().toSet())
        assertThat(mapper.readTree(rules.body()).get("tickBands").get(0).propertyNames().toSet())
            .isEqualTo(example.get("tickBands").get(0).propertyNames().toSet())
        assertThat(get("/internal/v1/instruments/KRX/999999/order-rules", "risk-server").statusCode()).isEqualTo(404)
        assertThat(get("/internal/v1/instruments/KRX/005930/order-rules", "gateway").statusCode()).isEqualTo(403)

        imports.importCsv(csv.replace("삼성전자,Samsung", "삼성전자 보통주,Samsung").reader())
        assertThat(jdbc.queryForObject("SELECT version FROM instrument WHERE symbol = '005930'", Long::class.java)).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT JSON_EXTRACT(payload, '$.aggregateVersion') FROM outbox WHERE aggregate_id = 'INSTRUMENT:KRX:005930' ORDER BY created_at DESC LIMIT 1", Long::class.java)).isEqualTo(1)

        // Wall-clock session times survive the trip through MySQL (this JVM runs in Asia/Seoul on purpose).
        val monday = LocalDate.of(LocalDate.now().year + 1, 3, 1).with(java.time.temporal.TemporalAdjusters.firstInMonth(java.time.DayOfWeek.MONDAY))
        assertThat(get("/api/v1/calendar?market=DOMESTIC&from=$monday&to=$monday").body())
            .contains("\"session\":\"REGULAR\",\"opensAt\":\"${monday}T00:00:00Z\",\"closesAt\":\"${monday}T06:30:00Z\"")
            .contains("\"opensAtLocal\":\"${monday}T09:00:00\"")
        val usRegular = Regex("\"session\":\"REGULAR\",\"opensAt\":\"([^\"]+)\"").find(get("/api/v1/calendar?market=US&from=$monday&to=$monday").body())!!
        // First Monday of March: before the US daylight-saving switch (second Sunday of March), so 09:30 EST = 14:30Z.
        assertThat(usRegular.groupValues[1]).isEqualTo("${monday}T14:30:00Z")

        val christmas = LocalDate.of(LocalDate.now().year, 12, 25)
        calendar.set(CalendarMarket.DOMESTIC, christmas, DayFlags.CLOSED)
        val day = get("/api/v1/calendar?market=DOMESTIC&from=$christmas&to=$christmas").body()
        assertThat(day).contains("\"tradingDay\":false", "\"source\":\"MANUAL\"", "\"sessions\":[]")

        // Holiday file: a US half day keeps a shorter regular session (13:00 EST = 18:00Z); loading it again changes nothing.
        val halfDay = LocalDate.of(LocalDate.now().year + 1, 11, 26).with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.FRIDAY))
        val file = HolidayFile.read("market,date,status\nUS,$halfDay,EARLY_CLOSE\nDOMESTIC,$monday,CLOSED".reader())
        assertThat(calendar.importDays(file.entries)).isEqualTo(2)
        assertThat(calendar.importDays(file.entries)).isZero()
        assertThat(get("/api/v1/calendar?market=US&from=$halfDay&to=$halfDay").body())
            .contains("\"earlyClose\":true", "\"source\":\"FILE\"", "\"session\":\"REGULAR\",\"opensAt\":\"${halfDay}T14:30:00Z\",\"closesAt\":\"${halfDay}T18:00:00Z\"")
        assertThat(get("/api/v1/calendar?market=DOMESTIC&from=$monday&to=$monday").body()).contains("\"tradingDay\":false", "\"source\":\"FILE\"")

        // 결정 A8 (screen's market line, through the gateway path): times keep the market's offset, next open is known.
        val krNow = mapper.readTree(get("/api/v1/calendar/now?market=DOMESTIC").body())
        assertThat(krNow.get("nextOpenAt").asString()).matches("\\d{4}-\\d{2}-\\d{2}T09:00(:00)?\\+09:00")
        val usNow = mapper.readTree(get("/api/v1/calendar/now?market=US").body())
        assertThat(usNow.get("nextOpenAt").asString()).matches("\\d{4}-\\d{2}-\\d{2}T09:30(:00)?-0[45]:00")
        assertThat(get("/api/v1/calendar/now?market=XX").statusCode()).isEqualTo(400)

        elastic.stop()
        val degraded = search("삼성")
        assertThat(degraded.headers().firstValue("X-Search-Degraded")).hasValue("true")
        assertThat(degraded.body()).contains("005930")
        assertThat(search("ㅅㅅㅈㅈ").body()).isEqualTo("[]")
    }

    /** 19-d: Upbit KRW pairs become UPBIT/CRYPTO instruments; a missing pair is delisted; coins stay out of public search (C-13). */
    @Test
    fun `coin pairs from Upbit's list, delisting, Upbit ticks and no coin in public search`() {
        var pairs = listOf(CryptoPair("KRW-BTC", "비트코인", "Bitcoin", false, emptyList()),
            CryptoPair("KRW-XRP", "엑스알피(리플)", "XRP", true, listOf("PRICE_FLUCTUATIONS")), CryptoPair("BTC-ETH", "이더리움", "Ethereum", false, emptyList()))
        val sync = CryptoInstrumentSync({ pairs }, store, instruments, java.time.Clock.systemUTC())
        assertThat(sync.run().pairs).isEqualTo(2)
        assertThat(sync.run().counts!!.unchanged).isEqualTo(2)
        val rules = get("/internal/v1/instruments/UPBIT/KRW-XRP/order-rules", "risk-server").body()
        assertThat(rules).contains("\"market\":\"CRYPTO\"", "\"type\":\"CRYPTO\"", "\"warning\":true", "PRICE_FLUCTUATIONS",
            "{\"from\":\"2000000\",\"to\":null,\"tick\":\"1000\"}", "{\"from\":\"0\",\"to\":\"0.00001\",\"tick\":\"0.00000001\"}")
        assertThat(get("/internal/v1/instruments/crypto-pairs", "market-server").body()).contains("KRW-BTC", "KRW-XRP").doesNotContain("BTC-ETH")
        assertThat(get("/internal/v1/calendar/now?market=CRYPTO", "risk-server").body()).contains("\"tradingDay\":true", "\"session\":\"CONTINUOUS\"")
        assertThat(get("/api/v1/instruments/UPBIT/KRW-BTC").statusCode()).isEqualTo(404)
        assertThat(search("비트코인").body()).doesNotContain("KRW-BTC")
        // A failed or empty read never delists; a pair missing from a real list does.
        pairs = emptyList()
        assertThat(sync.run().result).isEqualTo("EMPTY")
        pairs = listOf(CryptoPair("KRW-BTC", "비트코인", "Bitcoin", false, emptyList()))
        assertThat(sync.run().delisted).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT listed FROM instrument WHERE symbol = 'KRW-XRP'", Boolean::class.java)).isFalse()
        assertThat(get("/internal/v1/instruments/UPBIT/KRW-XRP/order-rules", "risk-server").body()).contains("\"listed\":false")
    }
}
