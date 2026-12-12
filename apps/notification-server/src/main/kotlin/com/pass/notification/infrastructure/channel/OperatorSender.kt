package com.pass.notification.infrastructure.channel

import com.pass.notification.application.port.ChannelSender
import com.pass.notification.application.port.SendOutcome
import com.pass.notification.domain.Channel
import com.pass.notification.domain.SendResult
import java.net.SocketTimeoutException
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException

/**
 * Operator channels (07 B3). SLACK posts `{"text": ...}` to the incoming webhook (Slack's documented format; 200 `ok` = sent).
 * 4xx other than 429 are permanent (bad or removed webhook — Slack says not to retry), 429·5xx·timeouts are retried.
 * The webhook URL is a secret: it is never logged, and errors keep only the status code. LOG writes the text to the
 * `notification.operator` log so alerts are visible before a webhook exists (local development).
 */
class OperatorSender(private val slack: RestClient?) : ChannelSender {
    private val operatorLog = LoggerFactory.getLogger("notification.operator")

    override fun send(channel: Channel, text: String): SendOutcome = when (channel) {
        Channel.LOG -> { operatorLog.warn("{}", text); SendOutcome(SendResult.SENT) }
        Channel.SLACK -> slack?.let { post(it, text) } ?: SendOutcome(SendResult.PERMANENT_FAIL, "SLACK_NOT_CONFIGURED")
        Channel.INBOX -> SendOutcome(SendResult.SENT)
    }

    private fun post(client: RestClient, text: String): SendOutcome = try {
        client.post().contentType(MediaType.APPLICATION_JSON).body(mapOf("text" to text)).retrieve().toBodilessEntity()
        SendOutcome(SendResult.SENT)
    } catch (failure: RestClientResponseException) {
        val code = failure.statusCode.value()
        SendOutcome(if (code == 429 || code >= 500) SendResult.RETRYABLE else SendResult.PERMANENT_FAIL, "HTTP_$code")
    } catch (failure: ResourceAccessException) {
        SendOutcome(SendResult.RETRYABLE, if (failure.cause is SocketTimeoutException) "TIMEOUT" else "NOT_REACHED")
    }
}
