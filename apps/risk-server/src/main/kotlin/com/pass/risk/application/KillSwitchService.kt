package com.pass.risk.application

import com.pass.risk.application.port.KillSwitchStore
import com.pass.risk.application.port.RiskEvents
import com.pass.risk.domain.KillSwitch
import com.pass.support.logging.TraceIds
import java.time.Clock
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The state shown to screens: no reason text (it may name an operator's note), only on/off and when. */
data class KillSwitchView(val scope: String, val on: Boolean, val triggerKind: String, val version: Long, val changedAt: String)

/**
 * Kill switch (05 6-9). Turning on needs only a reason and is fast; the row, its history and the outbox events
 * (`risk.kill-switch`, `risk.alert`) are one transaction, and checks read the row `FOR SHARE`, so every check that commits
 * after the switch sees ON. Turning off is a separate, slower path (release); nothing turns it off automatically.
 */
@Service
class KillSwitchService(
    private val switches: KillSwitchStore,
    private val events: RiskEvents,
    private val log: RiskLog,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun status(): List<KillSwitchView> = switches.all().map(::view)

    @Transactional
    fun turnOn(scope: String, trigger: String, reason: String): KillSwitchView = change(scope, true, trigger, reason, null)

    /**
     * Off, only if nobody changed the switch since [expectedVersion] was read (05 9-6 4번). The release workflow with its
     * second confirmation and "no unresolved orders" wait is not built yet (05 13장 나중); this is its last step.
     */
    @Transactional
    fun release(scope: String, reason: String, expectedVersion: Long): KillSwitchView = change(scope, false, "MANUAL", reason, expectedVersion)

    private fun change(scope: String, on: Boolean, trigger: String, reason: String, expectedVersion: Long?): KillSwitchView {
        if (reason.isBlank()) throw RiskRequestRefused(400, "REASON_REQUIRED")
        val switch = switches.lock(scope) ?: throw RiskRequestRefused(404, "SCOPE_NOT_FOUND")
        if (expectedVersion != null && switch.version != expectedVersion) throw RiskRequestRefused(409, "VERSION_CHANGED")
        if (switch.change(on, trigger, reason, clock.instant())) {
            switches.history(switch, TraceIds.current())
            events.killSwitchChanged(switch)
            log.warn("risk.killswitch.changed", "scope" to scope, "state" to switch.state, "triggerKind" to trigger, "version" to switch.version)
        }
        return view(switch)
    }

    private fun view(switch: KillSwitch) = KillSwitchView(switch.scope, switch.on, switch.triggerKind, switch.version, switch.changedAt.toString())
}
