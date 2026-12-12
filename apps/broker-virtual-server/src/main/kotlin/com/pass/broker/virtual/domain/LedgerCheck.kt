package com.pass.broker.virtual.domain

import java.math.BigDecimal

/** Totals of one account: what the balance tables say, or what the ledger lines add up to. Positions by symbol. */
data class LedgerTotals(
    val cash: BigDecimal,
    val reserved: BigDecimal,
    val quantities: Map<String, BigDecimal>,
    val reservedQuantities: Map<String, BigDecimal>,
)

/** 원장 대사 (09 4.2 원장 규칙, 9장): balances must equal the sum of the ledger. Returns what differs, empty = match. */
object LedgerCheck {
    fun differences(balances: LedgerTotals, ledger: LedgerTotals): List<String> = buildList {
        if (balances.cash.compareTo(ledger.cash) != 0) add("cash")
        if (balances.reserved.compareTo(ledger.reserved) != 0) add("reserved")
        (balances.quantities.keys + ledger.quantities.keys).sorted().forEach { symbol ->
            if (same(balances.quantities[symbol], ledger.quantities[symbol]).not()) add("quantity:$symbol")
            if (same(balances.reservedQuantities[symbol], ledger.reservedQuantities[symbol]).not()) add("reservedQuantity:$symbol")
        }
    }

    private fun same(a: BigDecimal?, b: BigDecimal?) = (a ?: BigDecimal.ZERO).compareTo(b ?: BigDecimal.ZERO) == 0
}
