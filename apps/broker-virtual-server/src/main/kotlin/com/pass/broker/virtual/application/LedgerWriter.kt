package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.LedgerStore
import com.pass.broker.virtual.domain.CashBalance
import com.pass.broker.virtual.domain.EntryType
import com.pass.broker.virtual.domain.LedgerEntry
import com.pass.core.UuidV7
import com.pass.support.logging.TraceIds
import java.math.BigDecimal
import java.time.Instant
import org.slf4j.MDC
import org.springframework.stereotype.Component

/** Writes one ledger line per change, right after the balance changed, so `cashAfter` is the new total (09 4.2). */
@Component
class LedgerWriter(private val ledger: LedgerStore) {
    data class Line(
        val type: EntryType,
        val cashDelta: BigDecimal = BigDecimal.ZERO,
        val reservedDelta: BigDecimal = BigDecimal.ZERO,
        val symbol: String? = null,
        val quantityDelta: BigDecimal? = null,
        val reservedQuantityDelta: BigDecimal? = null,
        val price: BigDecimal? = null,
        val orderId: String? = null,
        val fillId: String? = null,
        val actionId: String? = null,
    )

    fun write(cash: CashBalance, line: Line, at: Instant) {
        ledger.append(LedgerEntry(UuidV7.next(at.toEpochMilli()).toString(), cash.accountId, line.type, line.cashDelta,
            line.reservedDelta, line.symbol, line.quantityDelta, line.reservedQuantityDelta, line.price, line.orderId, line.fillId,
            line.actionId, cash.total, at, traceId()))
    }

    // Fills come from a quote, not a request: keep a real request's trace ID only, never make one up.
    private fun traceId(): String? = MDC.get(TraceIds.MDC_KEY)?.takeIf { it.matches(Regex("[0-9a-f]{32}")) && it.any { c -> c != '0' } }
}
