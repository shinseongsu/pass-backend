package com.pass.notification.presentation

import com.pass.notification.application.GrafanaAlerts
import com.pass.notification.application.GrafanaWebhook
import com.pass.notification.application.NotificationLog
import com.pass.notification.application.NotificationService
import com.pass.notification.application.WebhookToken
import java.time.Clock
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

/**
 * Grafana alert webhook (08 11.4). Grafana cannot make our HMAC signature, so it sends `Authorization: Bearer <token>` (its
 * documented webhook `authorization_scheme`/`authorization_credentials`) and the token must equal `PASS_GRAFANA_WEBHOOK_TOKEN`.
 * The path is outside `/internal/` because that prefix always requires the server signature. Without a configured token
 * every call is refused. The server listens on 127.0.0.1 only.
 */
@RestController
class GrafanaWebhookController(
    private val service: NotificationService,
    private val token: WebhookToken,
    private val log: NotificationLog,
    private val clock: Clock,
) {
    @PostMapping("/webhooks/v1/grafana")
    fun receive(@RequestHeader("Authorization", required = false) authorization: String?, @RequestBody body: GrafanaWebhook): ResponseEntity<Any> {
        if (!token.accepts(authorization)) {
            log.warn("notification.grafana.rejected", "result" to "rejected")
            return ResponseEntity.status(401).build()
        }
        val messages = GrafanaAlerts.messages(body, clock.instant())
        log.info("notification.grafana.received", "alerts" to messages.size)
        messages.forEach(service::accept)
        return ResponseEntity.accepted().build()
    }
}
