package com.pass.contracts.event

import java.time.Instant

/** Topics owned by risk-server (05 7-2). `risk.kill-switch` is compacted: the latest value per scope is the state. */
object RiskTopics {
    const val KILL_SWITCH = "risk.kill-switch"
    const val ALERT = "risk.alert"
}

object RiskEventTypes {
    const val KILL_SWITCH_CHANGED = "risk.kill-switch.changed"
    const val ALERT_RAISED = "risk.alert.raised"
}

/** `risk.kill-switch` (05 7-2). Key and `aggregateId` = scope (`GLOBAL`, `STRATEGIES`); `aggregateVersion` = [version]. */
data class KillSwitchPayload(
    val scope: String,
    /** ON, OFF. */
    val state: String,
    /** MANUAL, AUTO_UNKNOWN_BURST, AUTO_DAILY_LOSS, AUTO_BROKER_DOWN, AUTO_RECONCILE_CONFLICT, AUTO_ABNORMAL_ORDER. */
    val triggerKind: String,
    val reason: String,
    val version: Long,
    val changedAt: Instant,
)

/** `risk.alert` (05 7-2). Key = account ID or `GLOBAL`. [metrics] values are decimal strings. */
data class RiskAlertPayload(
    val alertType: String,
    /** INFO, WARN, CRITICAL. */
    val severity: String,
    val accountId: String?,
    val scope: String,
    val message: String,
    val metrics: Map<String, String>,
    val killSwitchTurnedOn: Boolean,
)
