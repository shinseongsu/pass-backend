package com.pass.corporateaction.domain

import com.pass.core.Market
import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.LocalDate

enum class ActionType(val priceJump: Boolean) { CASH_DIVIDEND(false), SPLIT(true), REVERSE_SPLIT(true) }

/** SCHEDULED → (배당) ENTITLED → PAID, (분할) ADJUSTED. CANCELED = the filing was withdrawn. */
enum class ActionStatus { SCHEDULED, ENTITLED, PAID, ADJUSTED, CANCELED }

/**
 * One dividend or split (07 D5). Values parsed from a filing's text are never trusted on their own: [confirmed] stays false
 * until an operator confirms them, and nothing reaches the accounts before that (아키텍처 F-11). [held] stops it at any step.
 */
@Entity
@Table(name = "corporate_action")
class CorporateAction(
    @Id @Column(length = 36) val id: String,
    @Enumerated(EnumType.STRING) val market: Market,
    val symbol: String,
    @Enumerated(EnumType.STRING) @Column(name = "action_type") val actionType: ActionType,
    val source: String,
    @Column(name = "source_key") val sourceKey: String,
) : AuditedEntity() {
    @Column(name = "source_api_id") var sourceApiId: String = ""
        protected set
    @Column(name = "source_doc_key") var sourceDocKey: String? = null
        protected set
    var title: String? = null
        protected set
    @Column(name = "record_date") var recordDate: LocalDate? = null
        protected set
    @Column(name = "ex_date") var exDate: LocalDate? = null
        protected set
    @Column(name = "ex_date_source") var exDateSource: String? = null
        protected set
    @Column(name = "effective_date") var effectiveDate: LocalDate? = null
        protected set
    @Column(name = "pay_date") var payDate: LocalDate? = null
        protected set
    @Column(name = "trading_halt") var tradingHalt: String? = null
        protected set
    @Column(name = "ratio_from") var ratioFrom: BigDecimal? = null
        protected set
    @Column(name = "ratio_to") var ratioTo: BigDecimal? = null
        protected set
    @Column(name = "cash_per_share") var cashPerShare: BigDecimal? = null
        protected set
    var currency: String? = null
        protected set
    var confirmed: Boolean = false
        protected set
    var held: Boolean = false
        protected set
    @Column(name = "hold_reason") var holdReason: String? = null
        protected set
    @Enumerated(EnumType.STRING) var status: ActionStatus = ActionStatus.SCHEDULED
        protected set
    var accounts: Int = 0
        protected set
    @Column(name = "last_error") var lastError: String? = null
        protected set
    @Column(columnDefinition = "json") var raw: String = "{}"
        protected set
    var version: Long = 1
        protected set

    /** Takes the newest values of the filing (first time, or a correction). Changed values need a new confirmation. */
    fun take(draft: ActionDraft, ex: ExDate?, rawJson: String) {
        sourceApiId = draft.sourceApiId; sourceDocKey = draft.sourceDocKey; title = draft.title?.take(200)
        recordDate = draft.recordDate; effectiveDate = draft.effectiveDate; payDate = draft.payDate
        exDate = ex?.date; exDateSource = ex?.source; tradingHalt = draft.tradingHalt?.take(64)
        ratioFrom = draft.ratioFrom; ratioTo = draft.ratioTo; cashPerShare = draft.cashPerShare; currency = draft.currency
        raw = rawJson; confirmed = false
    }

    /** Same values as [draft] (ignoring the raw text): nothing to update. */
    fun sameAs(draft: ActionDraft): Boolean = recordDate == draft.recordDate && effectiveDate == draft.effectiveDate &&
        payDate == draft.payDate && same(ratioFrom, draft.ratioFrom) && same(ratioTo, draft.ratioTo) && same(cashPerShare, draft.cashPerShare)

    /** What is still missing before this can reach accounts (화면 "값 확인 필요"). */
    fun missing(): List<String> = buildList {
        if (actionType == ActionType.CASH_DIVIDEND) {
            if ((cashPerShare?.signum() ?: 0) <= 0) add("cashPerShare")
            if (exDate == null) add("exDate")
        } else {
            if ((ratioFrom?.signum() ?: 0) <= 0 || (ratioTo?.signum() ?: 0) <= 0) add("ratio")
            if (applyDate() == null) add("effectiveDate")
        }
    }

    /** The day a split reaches holdings: the first day trading at the new price (신주 상장일 / split-adjusted date). */
    fun applyDate(): LocalDate? = if (actionType == ActionType.CASH_DIVIDEND) exDate else effectiveDate ?: exDate

    fun confirm(newPayDate: LocalDate?) {
        if (newPayDate != null) payDate = newPayDate
        confirmed = true; held = false; holdReason = null
    }

    fun hold(reason: String) { held = true; holdReason = reason.take(200) }

    fun cancel() { status = ActionStatus.CANCELED }

    fun moved(to: ActionStatus, reached: Int) { status = to; accounts = reached; lastError = null }

    fun failed(code: String) { lastError = code.take(64) }

    fun bump() { version += 1 }

    val applied: Boolean get() = status == ActionStatus.PAID || status == ActionStatus.ADJUSTED

    private fun same(a: BigDecimal?, b: BigDecimal?) = if (a == null || b == null) a == b else a.compareTo(b) == 0
}
