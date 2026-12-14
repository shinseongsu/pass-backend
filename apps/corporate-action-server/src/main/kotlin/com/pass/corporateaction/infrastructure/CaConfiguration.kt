package com.pass.corporateaction.infrastructure

import com.pass.corporateaction.application.ApplyService
import com.pass.corporateaction.application.CaLog
import com.pass.corporateaction.application.CaSettings
import com.pass.corporateaction.application.CollectService
import com.pass.corporateaction.infrastructure.dart.DartClient
import com.pass.corporateaction.infrastructure.edgar.EdgarClient
import java.net.http.HttpClient
import java.time.Clock
import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

/** `pass.corporate-action.*` (application.yaml). Keys come from backend/.env names in `pass.env.allowed`; empty = that source is off. */
@ConfigurationProperties("pass.corporate-action")
data class CaProperties(
    val dart: Dart = Dart(),
    val edgar: Edgar = Edgar(),
    val lookbackDays: Long = 90,
    val extraSymbols: Map<String, List<String>> = emptyMap(),
) {
    data class Dart(val baseUrl: String = "https://opendart.fss.or.kr", val apiKey: String = "")
    data class Edgar(val wwwUrl: String = "https://www.sec.gov", val dataUrl: String = "https://data.sec.gov", val userAgent: String = "",
                     val minInterval: Duration = Duration.ofMillis(200))
}

@Configuration
@EnableScheduling
@EnableConfigurationProperties(CaProperties::class)
class CaConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun caSettings(p: CaProperties) = CaSettings(p.lookbackDays, p.extraSymbols)

    @Bean
    fun dartSource(p: CaProperties, mapper: JsonMapper, clock: Clock) = DartClient(rest(p.dart.baseUrl, null), p.dart.apiKey.trim(), mapper, clock)

    @Bean
    fun edgarSource(p: CaProperties, mapper: JsonMapper, clock: Clock): EdgarClient {
        val agent = p.edgar.userAgent.trim()
        return EdgarClient(rest(p.edgar.wwwUrl, agent), rest(p.edgar.dataUrl, agent), mapper, agent.isNotEmpty(), p.edgar.minInterval, clock)
    }

    private fun rest(baseUrl: String, userAgent: String?): RestClient {
        val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NORMAL).build()
        val factory = JdkClientHttpRequestFactory(http).apply { setReadTimeout(Duration.ofSeconds(30)) }
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory)
            .defaultHeaders { headers -> userAgent?.takeIf { it.isNotEmpty() }?.let { headers.set("User-Agent", it) } }.build()
    }
}

/** 07 D9: 수집 once a day after the close (Seoul), 반영 every minute (cheap when nothing is due). */
@Component
class CaJobs(private val collector: CollectService, private val applier: ApplyService, private val log: CaLog) {
    @Scheduled(cron = "\${pass.corporate-action.collect-cron:0 30 18 * * *}", zone = "Asia/Seoul")
    fun collect() = guarded("collect") { collector.collect() }

    @Scheduled(fixedDelayString = "\${pass.corporate-action.apply-every:1m}", initialDelayString = "\${pass.corporate-action.apply-delay:30s}")
    fun apply() = guarded("apply") { applier.runDue() }

    private fun guarded(job: String, work: () -> Unit) = try { work() } catch (failure: RuntimeException) {
        log.warn("ca.job.failed", "job" to job, "errorClass" to failure.javaClass.simpleName)
    }
}
