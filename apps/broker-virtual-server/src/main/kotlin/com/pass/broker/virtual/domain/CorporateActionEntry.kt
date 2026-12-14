package com.pass.broker.virtual.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.io.Serializable
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

enum class EntryStatus { ENTITLED, PAID, ADJUSTED, SKIPPED }

@Embeddable
data class EntryKey(
    @Column(name = "action_id", length = 36) val actionId: String,
    @Column(name = "account_id", length = 36) val accountId: String,
) : Serializable

/**
 * One account's share of one corporate action (09 4.2-2). The key (actionId, accountId) is the idempotency key of the
 * apply API: a second ENTITLE or ADJUST finds the row and changes nothing; PAY moves an ENTITLED row to PAID once.
 */
@Entity
@Table(name = "corporate_action_entry")
class CorporateActionEntry(
    @EmbeddedId val key: EntryKey,
    @Column(name = "user_id", length = 36) val userId: String,
    val market: String,
    val symbol: String,
    val exchange: String?,
    @Column(name = "action_type") val actionType: String,
    val currency: String,
    @Column(name = "quantity_before") val quantityBefore: BigDecimal,
    @Column(name = "cash_per_share") val cashPerShare: BigDecimal?,
    @Column(name = "pay_date") val payDate: LocalDate?,
) : AuditedEntity() {
    @Enumerated(EnumType.STRING)
    var status: EntryStatus = EntryStatus.ENTITLED
        protected set

    @Column(name = "skip_reason")
    var skipReason: String? = null
        protected set

    @Column(name = "quantity_after") var quantityAfter: BigDecimal? = null
        protected set
    @Column(name = "gross_amount") var grossAmount: BigDecimal? = null
        protected set
    @Column(name = "tax_amount") var taxAmount: BigDecimal? = null
        protected set
    @Column(name = "net_amount") var netAmount: BigDecimal? = null
        protected set
    @Column(name = "fraction_cash") var fractionCash: BigDecimal? = null
        protected set
    @Column(name = "average_price_after") var averagePriceAfter: BigDecimal? = null
        protected set
    @Column(name = "paid_at") var paidAt: Instant? = null
        protected set

    @Version
    var version: Long = 0
        protected set

    fun entitle(amounts: DividendAmounts) {
        grossAmount = amounts.gross
        taxAmount = amounts.tax
        netAmount = amounts.net
    }

    fun paid(at: Instant) {
        check(status == EntryStatus.ENTITLED) { "only an entitled dividend is paid" }
        status = EntryStatus.PAID
        paidAt = at
    }

    fun adjusted(result: SplitResult) {
        status = EntryStatus.ADJUSTED
        quantityAfter = result.quantityAfter
        averagePriceAfter = result.averagePriceAfter
        fractionCash = result.fractionCash
    }

    fun skipped(reason: String) {
        status = EntryStatus.SKIPPED
        skipReason = reason
    }
}
