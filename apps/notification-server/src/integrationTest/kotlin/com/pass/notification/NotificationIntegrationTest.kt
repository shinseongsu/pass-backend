package com.pass.notification

import com.pass.contracts.ContractExamples
import com.pass.notification.application.NotificationService
import com.pass.notification.application.port.ChannelSender
import com.pass.notification.application.port.DeliveryStore
import com.pass.notification.application.port.SendOutcome
import com.pass.notification.domain.SendResult
import com.pass.notification.infrastructure.kafka.NotificationListeners
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.client.RestClient
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

/**
 * 07 B12 통합: real MySQL (same my.cnf as infra), the shared event examples through the real listeners (받는 쪽 계약), a fake
 * operator messenger that fails first (no real Slack is ever called), and the Grafana webhook over HTTP with its token.
 */
@Testcontainers
@Import(NotificationIntegrationTest.FakeMessenger::class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "server.address=127.0.0.1",
    "pass.notification.slack-webhook-url=https://hooks.slack.com/services/TEST/NOT/USED", "pass.notification.retry-interval=1h",
    "pass.notification.grafana-webhook-token=integration-test-token-0123456789abcdef",
    "pass.internal-api.secret=dGVzdC1vbmx5LWludGVybmFsLWtleS0zMi1ieXRlcyE=",
])
class NotificationIntegrationTest {
    companion object {
        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withCopyFileToContainer(
            MountableFile.forHostPath(Path.of(System.getProperty("pass.root-dir"), "infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")
    }

    @TestConfiguration
    class FakeMessenger {
        val sent = CopyOnWriteArrayList<String>()
        @Volatile var failNext = 0

        @Bean @Primary
        fun fakeSender(): ChannelSender = ChannelSender { _, text ->
            if (failNext > 0) { failNext--; SendOutcome(SendResult.RETRYABLE, "HTTP_503") } else { sent += text; SendOutcome(SendResult.SENT) }
        }
    }

    @Autowired lateinit var listeners: NotificationListeners
    @Autowired lateinit var service: NotificationService
    @Autowired lateinit var store: DeliveryStore
    @Autowired lateinit var messenger: FakeMessenger
    @Autowired lateinit var jdbc: JdbcTemplate
    @LocalServerPort var port: Int = 0

    private fun record(topic: String, json: String) = ConsumerRecord<String, String?>(topic, 0, 0L, "k", json)

    @Test
    fun `the same fill twice is one message in its owner's list, nobody else's`() {
        val fill = ContractExamples.event("broker.execution.fill", 1)
        listeners.execution(record("broker.execution", fill))
        listeners.execution(record("broker.execution", fill))
        val owner = jdbc.queryForObject("SELECT user_id FROM notification_delivery WHERE template_code = 'EXECUTION_FILLED'", String::class.java)!!
        assertThat(store.inbox(owner, null, null, 50)).singleElement().satisfies({ assertThat(it.status.name).isEqualTo("SENT") })
        assertThat(store.inbox("01a2a0e0-0000-7000-8000-00000000ffff", null, null, 50)).isEmpty()
        assertThat(messenger.sent).noneMatch { it.contains("체결") }
    }

    @Test
    fun `a failing messenger leaves the operator message FAILED and the retry sends it once`() {
        messenger.failNext = 1
        val alert = ContractExamples.event("risk.alert.raised", 1)
        listeners.risk(record("risk.alert", alert))
        val row = jdbc.queryForMap("SELECT id, status, attempts, last_error FROM notification_delivery WHERE template_code = 'RISK_ALERT'")
        assertThat(row["status"]).isEqualTo("FAILED")
        assertThat(row["last_error"]).isEqualTo("HTTP_503")
        jdbc.update("UPDATE notification_delivery SET next_attempt_at = ? WHERE id = ?", java.sql.Timestamp.from(Instant.now().minusSeconds(1)), row["id"])
        assertThat(service.retryDue(10)).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT status FROM notification_delivery WHERE id = ?", String::class.java, row["id"])).isEqualTo("SENT")
        assertThat(service.retryDue(10)).isEqualTo(0)
        listeners.risk(record("risk.alert", alert))
        assertThat(messenger.sent.count { it.startsWith("[한도]") }).isEqualTo(1)
    }

    @Test
    fun `grafana's webhook with the bearer token becomes one operator message, without it 401`() {
        val client = RestClient.create("http://127.0.0.1:$port")
        val body = """{"receiver":"pass-notification","status":"firing","alerts":[{"status":"firing","labels":{"alertname":"서버 응답 없음",
            "severity":"critical"},"annotations":{"summary":"지표 없음"},"startsAt":"2026-12-10T01:00:00Z","fingerprint":"f1"}]}"""
        fun post(auth: String?) = client.post().uri("/webhooks/v1/grafana").contentType(MediaType.APPLICATION_JSON)
            .headers { h -> auth?.let { h.set("Authorization", it) } }.body(body).exchange { _, response -> response.statusCode.value() }
        assertThat(post(null)).isEqualTo(401)
        assertThat(post("Bearer wrong-token-0123456789abcdef-0123456789")).isEqualTo(401)
        assertThat(post("Bearer integration-test-token-0123456789abcdef")).isEqualTo(202)
        assertThat(post("Bearer integration-test-token-0123456789abcdef")).isEqualTo(202)
        assertThat(messenger.sent.count { it == "[발생] 서버 응답 없음 — 지표 없음" }).isEqualTo(1)
    }

    @Test
    fun `a broker health event sends only when the state changes`() {
        val up = ContractExamples.event("broker.health.changed", 1)
        listeners.health(record("broker.health", up))
        fun version(json: String, v: Long) = json.replace(Regex("\"aggregateVersion\": \\d+"), "\"aggregateVersion\": $v")
        val down = version(up.replace("\"status\": \"UP\"", "\"status\": \"DOWN\""), 1765238400000002)
        listeners.health(record("broker.health", down))
        listeners.health(record("broker.health", version(down, 1765238400000003)))
        listeners.health(record("broker.health", version(up, 1765238400000001)))
        assertThat(messenger.sent.count { it.startsWith("[증권사 연결]") }).isEqualTo(1)
    }
}
