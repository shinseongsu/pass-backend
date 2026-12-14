package com.pass.corporateaction.application

import com.pass.core.UuidV7
import com.pass.corporateaction.application.port.ActionStore
import com.pass.corporateaction.application.port.ScheduleEvents
import com.pass.corporateaction.application.port.TradingCalendar
import com.pass.corporateaction.domain.ActionDraft
import com.pass.corporateaction.domain.ActionType
import com.pass.corporateaction.domain.CorporateAction
import com.pass.corporateaction.domain.ExDate
import com.pass.corporateaction.domain.ExDates
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

/**
 * Stores what a filing says (07 D9 수집 → upsert): new → `ANNOUNCED`; different values (정정 공시) → `UPDATED` and the
 * confirmation is taken back; a withdrawn filing → `CANCELED`. An action that already reached accounts is never changed by
 * a later filing (logged instead: a person must look).
 */
@Service
class ActionWriter(
    private val store: ActionStore,
    private val events: ScheduleEvents,
    private val calendar: TradingCalendar,
    private val mapper: JsonMapper,
    private val transactions: TransactionTemplate,
    private val log: CaLog,
) {
    /** True when a row was added or changed. */
    fun upsert(draft: ActionDraft): Boolean {
        val ex = exDate(draft)
        val raw = mapper.writeValueAsString(mapOf("source" to draft.source, "docKey" to draft.sourceDocKey, "title" to draft.title,
            "draft" to draft.toString()))
        return transactions.execute {
            val found = store.bySource(draft.source, draft.sourceKey)
            when {
                found == null -> {
                    val action = CorporateAction(UuidV7.next().toString(), draft.market, draft.symbol, draft.actionType, draft.source, draft.sourceKey)
                    action.take(draft, ex, raw)
                    store.insert(action)
                    events.publish(action, "ANNOUNCED")
                    log.info("ca.action.upserted", "actionId" to action.id, "symbol" to draft.symbol, "type" to draft.actionType.name,
                        "changed" to "new", "missing" to action.missing().joinToString(","))
                    true
                }
                found.sameAs(draft) -> false
                found.status != com.pass.corporateaction.domain.ActionStatus.SCHEDULED -> {
                    log.warn("ca.action.changed-after-apply", "actionId" to found.id, "symbol" to draft.symbol, "status" to found.status.name)
                    false
                }
                else -> {
                    found.take(draft, ex, raw)
                    found.bump()
                    store.save(found)
                    events.publish(found, "UPDATED")
                    log.info("ca.action.upserted", "actionId" to found.id, "symbol" to draft.symbol, "changed" to "updated")
                    true
                }
            }
        } == true
    }

    /** A withdrawn filing (DART `rm` "철"): an action that has not reached accounts yet is canceled. */
    fun cancel(source: String, sourceKey: String) = transactions.execute {
        val found = store.bySource(source, sourceKey) ?: return@execute
        if (found.status != com.pass.corporateaction.domain.ActionStatus.SCHEDULED) return@execute
        found.cancel()
        found.bump()
        store.save(found)
        events.publish(found, "CANCELED")
        log.info("ca.action.canceled", "actionId" to found.id, "symbol" to found.symbol)
    }

    private fun exDate(draft: ActionDraft): ExDate? {
        draft.exDate?.let { return ExDate(it, "SOURCE") }
        val record = draft.recordDate?.takeIf { draft.actionType == ActionType.CASH_DIVIDEND } ?: return null
        val days = try { calendar.days(draft.market, record.minusDays(14), record) } catch (failure: RuntimeException) {
            log.warn("ca.calendar.unavailable", "symbol" to draft.symbol, "errorClass" to failure.javaClass.simpleName)
            emptyMap()
        }
        return ExDates.of(draft.market, record) { days[it] }
    }
}
