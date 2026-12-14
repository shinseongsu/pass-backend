package com.pass.insight.infrastructure

import com.pass.insight.application.DartCollector
import com.pass.insight.application.EdgarCollector
import com.pass.insight.application.InsightLog
import com.pass.insight.application.InsightSettings
import com.pass.insight.application.port.InsightTables
import com.pass.insight.infrastructure.dart.DartClient
import com.pass.insight.infrastructure.edgar.EdgarClient
import com.pass.insight.infrastructure.elastic.ElasticIndex
import com.pass.insight.infrastructure.elastic.SearchSettings
import com.pass.insight.infrastructure.mongo.MongoFilingStore
import com.pass.insight.infrastructure.neo4j.Neo4jGraph
import com.pass.support.kafka.UnreadableEvent
import java.net.http.HttpClient
import java.time.Clock
import java.time.Duration
import org.apache.kafka.common.TopicPartition
import org.neo4j.driver.AuthTokens
import org.neo4j.driver.Driver
import org.neo4j.driver.GraphDatabase
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.util.backoff.ExponentialBackOff
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

/** `pass.insight.*` (application.yaml). Keys come from backend/.env names in `pass.env.allowed`; empty = that source is off. */
@ConfigurationProperties("pass.insight")
data class InsightProperties(
    val dart: Dart = Dart(),
    val edgar: Edgar = Edgar(),
    val neo4j: Neo4j = Neo4j(),
    val collect: InsightSettings = InsightSettings(),
    val jobs: Boolean = true,
) {
    data class Dart(val baseUrl: String = "https://opendart.fss.or.kr", val apiKey: String = "",
                    val viewerUrl: String = "https://dart.fss.or.kr/dsaf001/main.do?rcpNo=")
    data class Edgar(val wwwUrl: String = "https://www.sec.gov", val dataUrl: String = "https://data.sec.gov", val userAgent: String = "",
                     val minInterval: Duration = Duration.ofMillis(200))
    data class Neo4j(val uri: String = "bolt://127.0.0.1:7687", val username: String = "neo4j", val password: String = "")
}

@Configuration
@EnableScheduling
@EnableConfigurationProperties(InsightProperties::class, SearchSettings::class)
class InsightConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun insightSettings(p: InsightProperties): InsightSettings = p.collect

    @Bean
    fun dartSource(p: InsightProperties, mapper: JsonMapper, clock: Clock) =
        DartClient(rest(p.dart.baseUrl, null), p.dart.apiKey.trim(), p.dart.viewerUrl, mapper, clock)

    @Bean
    fun edgarSource(p: InsightProperties, mapper: JsonMapper, clock: Clock): EdgarClient {
        val agent = p.edgar.userAgent.trim()
        return EdgarClient(rest(p.edgar.wwwUrl, agent), rest(p.edgar.dataUrl, agent), p.edgar.wwwUrl, mapper, agent.isNotEmpty(), p.edgar.minInterval, clock)
    }

    /** Connects lazily: Neo4j down at start is not fatal (the graph answers `available: false`, 07 C10). */
    @Bean(destroyMethod = "close")
    fun neo4jDriver(p: InsightProperties): Driver = GraphDatabase.driver(p.neo4j.uri, AuthTokens.basic(p.neo4j.username, p.neo4j.password))

    @Bean
    fun graph(driver: Driver) = Neo4jGraph(driver)

    @Bean
    fun searchIndex(settings: SearchSettings, builder: RestClient.Builder, mapper: JsonMapper) = ElasticIndex(settings, builder, mapper)

    /** Record listener: retry 1s, 2s, 4s, then `<topic>.dlq` without exception text (01 7.4). Unreadable = DLQ at once. */
    @Bean
    fun kafkaErrorHandler(kafka: KafkaTemplate<String, String>): DefaultErrorHandler {
        val recoverer = DeadLetterPublishingRecoverer(kafka) { record, _ -> TopicPartition("${record.topic()}.dlq", -1) }
        recoverer.excludeHeader(DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_MSG,
            DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_STACKTRACE)
        val backOff = ExponentialBackOff(1_000, 2.0).apply { maxAttempts = 3 }
        return DefaultErrorHandler(recoverer, backOff).apply { addNotRetryableExceptions(UnreadableEvent::class.java) }
    }

    private fun rest(baseUrl: String, userAgent: String?): RestClient {
        val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NORMAL).build()
        val factory = JdkClientHttpRequestFactory(http).apply { setReadTimeout(Duration.ofSeconds(30)) }
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory)
            .defaultHeaders { headers -> userAgent?.takeIf { it.isNotEmpty() }?.let { headers.set("User-Agent", it) } }.build()
    }
}

/**
 * Start-up: Mongo indexes, the search index, graph constraints — each may fail without stopping the server (07 C10).
 * Every minute: run a source whose `poll_interval_sec` has passed (07 C9, server jobs instead of Temporal like 07 D9).
 */
@Component
class InsightJobs(
    private val store: MongoFilingStore,
    private val search: ElasticIndex,
    private val graph: Neo4jGraph,
    private val tables: InsightTables,
    private val dart: DartCollector,
    private val edgar: EdgarCollector,
    private val indexer: com.pass.insight.application.IndexService,
    private val properties: InsightProperties,
    private val log: InsightLog,
    private val clock: Clock,
) {
    @EventListener(ApplicationReadyEvent::class)
    fun prepare() {
        listOf("mongo" to store::ensureIndexes, "search" to search::ensureIndex, "graph" to graph::ensureConstraints).forEach { (target, work) ->
            runCatching { work() }.onFailure { log.warn("insight.prepare.failed", "target" to target, "errorClass" to it.javaClass.simpleName) }
        }
    }

    /** 사용자 결정 07 E-6: filings are kept a year (Mongo, search rows, graph). */
    @Scheduled(cron = "\${pass.insight.cleanup-cron:0 40 4 * * *}", zone = "Asia/Seoul")
    fun cleanup() {
        if (!properties.jobs) return
        runCatching { indexer.cleanup(clock.instant(), properties.collect.keepDays) }
            .onFailure { log.warn("insight.job.failed", "job" to "cleanup", "errorClass" to it.javaClass.simpleName) }
    }

    @Scheduled(fixedDelayString = "\${pass.insight.tick:60s}", initialDelayString = "\${pass.insight.first-tick:20s}")
    fun tick() {
        if (!properties.jobs) return
        listOf(DartCollector.SOURCE to dart::collect, EdgarCollector.SOURCE to edgar::collect).forEach { (code, collect) ->
            val row = tables.source(code)
            val due = row?.lastRunAt?.plusSeconds(row.pollIntervalSec.toLong())?.isAfter(clock.instant()) != true
            if (due) runCatching { collect() }.onFailure { log.warn("insight.job.failed", "source" to code, "errorClass" to it.javaClass.simpleName) }
        }
    }
}
