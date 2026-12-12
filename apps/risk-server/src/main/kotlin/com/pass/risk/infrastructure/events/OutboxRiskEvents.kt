package com.pass.risk.infrastructure.events

import com.pass.contracts.event.KillSwitchPayload
import com.pass.contracts.event.RiskAlertPayload
import com.pass.contracts.event.RiskEventTypes
import com.pass.contracts.event.RiskTopics
import com.pass.risk.application.port.RiskEvents
import com.pass.risk.domain.KillSwitch
import com.pass.support.kafka.OutboxWriter
import org.springframework.stereotype.Component

/** `risk.kill-switch` (key = scope, compacted) and a CRITICAL `risk.alert`, in the switch's transaction (05 7-2). */
@Component
class OutboxRiskEvents(private val outbox: OutboxWriter) : RiskEvents {
    override fun killSwitchChanged(switch: KillSwitch) {
        val payload = KillSwitchPayload(switch.scope, switch.state, switch.triggerKind, switch.reason, switch.version, switch.changedAt)
        outbox.append(RiskTopics.KILL_SWITCH, "kill_switch",
            outbox.envelope(RiskEventTypes.KILL_SWITCH_CHANGED, switch.scope, switch.version, payload, switch.changedAt))
        val on = switch.on
        val alert = RiskAlertPayload("KILL_SWITCH_CHANGED", if (on) "CRITICAL" else "WARN", null, switch.scope,
            if (on) "긴급 정지가 켜졌습니다" else "긴급 정지가 꺼졌습니다", mapOf("version" to switch.version.toString()), on)
        outbox.append(RiskTopics.ALERT, "risk_alert", outbox.envelope(RiskEventTypes.ALERT_RAISED, switch.scope, 0, alert, switch.changedAt))
    }
}
