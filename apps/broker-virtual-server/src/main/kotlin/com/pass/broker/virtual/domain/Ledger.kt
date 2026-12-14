package com.pass.broker.virtual.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.Instant

/** DIVIDEND·SPLIT_ADJUST (16단계, 09 4.2-2): written by corporate actions; a dividend's withholding is a TAX line with the action ID. */
enum class EntryType { OPENING_DEPOSIT, BUY_FILL, SELL_FILL, FEE, TAX, RESERVE, RELEASE, CLOSE, DIVIDEND, SPLIT_ADJUST }

/**
 * One line of the ledger (09 4.2). Only ever inserted. `cashAfter` is the account's total after this line, so the
 * nightly check (09 9장) can compare the ledger with `cash_balance` line by line.
 */
@Entity
@Table(name = "ledger_entry")
class LedgerEntry(
    @Id @Column(name = "entry_id", length = 36) val entryId: String,
    @Column(name = "account_id", length = 36) val accountId: String,
    @Enumerated(EnumType.STRING) @Column(name = "entry_type") val entryType: EntryType,
    @Column(name = "cash_delta") val cashDelta: BigDecimal,
    @Column(name = "reserved_delta") val reservedDelta: BigDecimal,
    val symbol: String?,
    @Column(name = "quantity_delta") val quantityDelta: BigDecimal?,
    @Column(name = "reserved_quantity_delta") val reservedQuantityDelta: BigDecimal?,
    val price: BigDecimal?,
    @Column(name = "order_id", length = 36) val orderId: String?,
    @Column(name = "fill_id", length = 36) val fillId: String?,
    @Column(name = "action_id", length = 36) val actionId: String?,
    @Column(name = "cash_after") val cashAfter: BigDecimal,
    @Column(name = "occurred_at") val occurredAt: Instant,
    @Column(name = "trace_id", length = 32) val traceId: String?,
) : AuditedEntity()
