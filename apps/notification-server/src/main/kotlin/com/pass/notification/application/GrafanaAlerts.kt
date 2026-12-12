package com.pass.notification.application

import com.pass.notification.domain.Audience
import com.pass.notification.domain.Messages
import com.pass.notification.domain.OutgoingMessage
import com.pass.notification.domain.Severity
import com.pass.notification.domain.TemplateCode
import java.time.Instant

/**
 * One alert of a Grafana webhook body (08 11.4; fields Grafana documents for webhook notifications: `status`, `labels`,
 * `annotations`, `startsAt`, `fingerprint`). Unknown fields are ignored.
 */
data class GrafanaAlert(
    val status: String?,
    val labels: Map<String, String>?,
    val annotations: Map<String, String>?,
    val startsAt: String?,
    val fingerprint: String?,
)

data class GrafanaWebhook(val alerts: List<GrafanaAlert>?)

object GrafanaAlerts {
    /** firing and resolved are two messages; a repeat of the same state (repeat_interval) is a duplicate. */
    fun messages(body: GrafanaWebhook, now: Instant): List<OutgoingMessage> = body.alerts.orEmpty().take(MAX).mapNotNull { a ->
        val fingerprint = a.fingerprint?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val firing = a.status != "resolved"
        val title = a.labels?.get("alertname") ?: "Grafana 알림"
        val severity = when (a.labels?.get("severity")) { "critical" -> Severity.CRIT; "warning" -> Severity.WARN; else -> Severity.INFO }
        OutgoingMessage("grafana:$fingerprint:${if (firing) "firing" else "resolved"}:${a.startsAt.orEmpty()}".take(160), Audience.OPERATOR, null,
            TemplateCode.GRAFANA_ALERT, if (firing) severity else Severity.INFO, Messages.grafana(firing, title, a.annotations?.get("summary")),
            null, null, now, null)
    }

    /** At most this many alerts per webhook call (Grafana groups alerts; more is not a real call from our rules). */
    private const val MAX = 50
}
