package com.pass.corporateaction.application

import com.pass.corporateaction.application.port.ActionStore
import com.pass.corporateaction.application.port.DartSource
import com.pass.corporateaction.application.port.EdgarSource
import com.pass.corporateaction.application.port.ScheduleEvents
import com.pass.corporateaction.domain.ActionStatus
import com.pass.corporateaction.domain.CorporateAction
import java.time.LocalDate
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/** A refused operator request (409/404/400 with a code). */
class CaRefusal(val status: Int, val code: String) : RuntimeException(code, null, false, false)

/**
 * 관리자 (07 D7, 16단계): the list, 확인 (parsed values are right, optionally with the pay date the filing left blank), 보류
 * (stop before the next step), and "지금 수집하고 반영". admin-server writes the audit lines; this server only does the change.
 */
@Service
class AdminActions(
    private val store: ActionStore,
    private val events: ScheduleEvents,
    private val collector: CollectService,
    private val applier: ApplyService,
    private val dart: DartSource,
    private val edgar: EdgarSource,
    private val transactions: TransactionTemplate,
    private val log: CaLog,
) {
    fun overview(limit: Int): Map<String, Any?> = mapOf(
        "actions" to store.recent(limit.coerceIn(1, 200)).map(ActionViews::of),
        "sources" to mapOf("DART" to dart.enabled, "EDGAR" to edgar.enabled),
        "runs" to store.lastRuns(),
    )

    fun confirm(id: String, payDate: LocalDate?): Map<String, Any?> = change(id) { action ->
        if (action.status == ActionStatus.CANCELED || action.applied) throw CaRefusal(409, "ALREADY_FINISHED")
        action.confirm(payDate)
        val missing = action.missing()
        if (missing.isNotEmpty()) throw CaRefusal(409, "VALUES_MISSING")
        "UPDATED"
    }

    fun hold(id: String, reason: String): Map<String, Any?> = change(id) { action ->
        if (action.status == ActionStatus.CANCELED || action.applied) throw CaRefusal(409, "ALREADY_FINISHED")
        action.hold(reason.ifBlank { "운영자 보류" })
        "HELD"
    }

    fun run(): Map<String, Any?> = mapOf("collected" to collector.collect(), "applied" to applier.runDue())

    private fun change(id: String, work: (CorporateAction) -> String): Map<String, Any?> = transactions.execute {
        val action = store.lock(id) ?: throw CaRefusal(404, "ACTION_NOT_FOUND")
        val phase = work(action)
        action.bump()
        store.save(action)
        events.publish(action, phase)
        log.info("ca.action.$phase".lowercase(), "actionId" to id, "symbol" to action.symbol, "confirmed" to action.confirmed, "held" to action.held)
        ActionViews.of(action)
    }!!
}

/** One action for the admin screen. Amounts as strings; `missing` names what blocks it from accounts. */
object ActionViews {
    fun of(a: CorporateAction): Map<String, Any?> = linkedMapOf(
        "id" to a.id, "market" to a.market.name, "symbol" to a.symbol, "actionType" to a.actionType.name, "status" to a.status.name,
        "confirmed" to a.confirmed, "held" to a.held, "holdReason" to a.holdReason, "source" to a.source, "sourceDocKey" to a.sourceDocKey,
        "title" to a.title, "recordDate" to a.recordDate, "exDate" to a.exDate, "exDateSource" to a.exDateSource,
        "effectiveDate" to a.effectiveDate, "payDate" to a.payDate, "ratioFrom" to a.ratioFrom?.plain(), "ratioTo" to a.ratioTo?.plain(),
        "cashPerShare" to a.cashPerShare?.plain(), "currency" to a.currency, "accounts" to a.accounts, "lastError" to a.lastError,
        "missing" to a.missing(), "updatedAt" to a.updatedAt,
    )

    private fun java.math.BigDecimal.plain() = stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }.toPlainString()
}
