package com.pass.corporateaction.application

import com.pass.contracts.internal.broker.CorporateActionApplyRequest
import com.pass.corporateaction.application.port.ActionStore
import com.pass.corporateaction.application.port.ScheduleEvents
import com.pass.corporateaction.application.port.VirtualLedger
import com.pass.corporateaction.domain.ApplyStep
import com.pass.corporateaction.domain.CorporateAction
import com.pass.corporateaction.domain.Steps
import java.time.Clock
import java.time.LocalDate
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * 반영 (아키텍처 F-11, 07 D9): every minute, each confirmed action whose step is due today (the market's local date) is sent
 * to broker-virtual, then the action moves on and `corporate-action.schedule` says so (`EX_DATE`, `PAID`). The call is outside
 * any transaction; broker-virtual applies each (action, account) once, so a failed or repeated call is safe to send again.
 */
@Service
class ApplyService(
    private val store: ActionStore,
    private val ledger: VirtualLedger,
    private val events: ScheduleEvents,
    private val transactions: TransactionTemplate,
    private val log: CaLog,
    private val clock: Clock,
) {
    data class Applied(val actionId: String, val symbol: String, val step: String, val accounts: Int, val applied: Int, val result: String)

    fun runDue(): List<Applied> = store.open().flatMap { action -> steps(action) }

    private fun steps(first: CorporateAction): List<Applied> {
        val done = mutableListOf<Applied>()
        var action = first
        repeat(2) {
            val today = LocalDate.now(clock.withZone(action.market.zone))
            val step = Steps.due(action, today) ?: return done
            val outcome = send(action, step) ?: return done.also { it += Applied(action.id, action.symbol, step.name, 0, 0, "FAILED") }
            done += outcome
            action = store.find(action.id) ?: return done
        }
        return done
    }

    private fun send(action: CorporateAction, step: ApplyStep): Applied? {
        val result = try { ledger.apply(request(action, step)) } catch (failure: RuntimeException) {
            log.warn("ca.apply.failed", "actionId" to action.id, "step" to step.name, "errorClass" to failure.javaClass.simpleName)
            transactions.execute { store.lock(action.id)?.let { it.failed("APPLY_${step.name}_FAILED"); store.save(it) } }
            return null
        }
        transactions.execute {
            val locked = store.lock(action.id) ?: return@execute
            if (Steps.due(locked, LocalDate.now(clock.withZone(locked.market.zone))) != step) return@execute
            locked.moved(Steps.after(step), result.accounts)
            locked.bump()
            store.save(locked)
            events.publish(locked, if (step == ApplyStep.PAY) "PAID" else "EX_DATE")
        }
        log.info("ca.apply.done", "actionId" to action.id, "symbol" to action.symbol, "step" to step.name, "accounts" to result.accounts,
            "applied" to result.applied, "already" to result.already, "skipped" to result.skipped)
        return Applied(action.id, action.symbol, step.name, result.accounts, result.applied, "OK")
    }

    private fun request(a: CorporateAction, step: ApplyStep) = CorporateActionApplyRequest(a.id, step.name, a.market, a.symbol, a.actionType.name,
        cutoff = a.exDate?.atStartOfDay(a.market.zone)?.toInstant()?.takeIf { step == ApplyStep.ENTITLE }, payDate = a.payDate,
        cashPerShare = a.cashPerShare?.plain(), currency = a.currency, ratioFrom = a.ratioFrom?.plain(), ratioTo = a.ratioTo?.plain())

    // "361", "50": no trailing zeros of the DECIMAL columns and never an exponent.
    private fun java.math.BigDecimal.plain() = stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
}
