package com.pass.corporateaction.domain

import com.pass.core.Market
import java.math.BigDecimal

/**
 * DART 공시 → [ActionDraft] (07 D4). Which filings: by `report_nm` — "현금ㆍ현물배당결정", "주식분할결정", "주식병합결정"
 * (거래소공시 `pblntf_ty=I`; 정정 공시는 "[기재정정]" 같은 꼬리표가 앞에 붙는다). Their values are read from the original
 * document's table rows (`document.xml`): there is no structured API for them. Always `confirmed=false` (operator confirms).
 */
object DartFilings {
    fun kindOf(reportName: String): ActionType? {
        val name = FilingText.squash(reportName).replace("ㆍ", "").replace("·", "")
        return when {
            name.contains("현금현물배당결정") || name.contains("현금배당결정") -> ActionType.CASH_DIVIDEND
            name.contains("주식분할결정") -> ActionType.SPLIT
            name.contains("주식병합결정") -> ActionType.REVERSE_SPLIT
            else -> null
        }
    }

    fun draft(type: ActionType, symbol: String, receiptNo: String, title: String, rows: List<List<String>>): ActionDraft {
        fun row(label: String) = rows.firstOrNull { cells -> cells.any { FilingText.squash(it).contains(label) } }
        fun date(vararg labels: String) = labels.firstNotNullOfOrNull { label -> row(label)?.let { r -> r.drop(1).firstNotNullOfOrNull(FilingText::koreanDate) } }
        val base = ActionDraft(Market.DOMESTIC, symbol, type, "DART", "document.xml", receiptNo, title, null, null, null, null, null, null,
            null, null, "KRW")
        return if (type == ActionType.CASH_DIVIDEND) {
            // "배당종류" must be 현금배당; 주식배당 is not handled here (missing cash per share keeps it from accounts).
            val cash = row("배당종류")?.drop(1)?.joinToString(" ")?.contains("현금") ?: true
            base.copy(cashPerShare = if (cash) commonShare(row("1주당배당금")) else null,
                recordDate = date("배당기준일"), payDate = date("배당금지급예정일자", "지급예정일"))
        } else {
            val (from, to) = ratio(row("1주당가액"), row("발행주식총수"))
            base.copy(ratioFrom = from, ratioTo = to, effectiveDate = date("신주권상장예정일", "신주상장예정일"),
                recordDate = date("신주의효력발생일", "효력발생일"),
                tradingHalt = row("매매거래정지")?.drop(1)?.joinToString(" ~ ")?.takeIf { it.isNotBlank() })
        }
    }

    /** The number after the "보통주식" cell in the row, else the row's last number. */
    private fun commonShare(cells: List<String>?): BigDecimal? {
        if (cells == null) return null
        val at = cells.indexOfFirst { FilingText.squash(it).contains("보통주") }
        val after = if (at >= 0) cells.drop(at + 1) else cells.drop(1)
        return after.firstNotNullOfOrNull { FilingText.numbers(it).firstOrNull() }?.takeIf { it.signum() > 0 }
    }

    /**
     * Old shares → new shares. Face values (1주당 가액) before 5,000 / after 1,000 → 1:5; share counts before 1,000,000 / after
     * 5,000,000 → the same. Reduced to the smallest whole numbers.
     */
    private fun ratio(face: List<String>?, shares: List<String>?): Pair<BigDecimal?, BigDecimal?> {
        fun pair(cells: List<String>?) = cells?.drop(1)?.flatMap(FilingText::numbers)?.filter { it.signum() > 0 }?.take(2)?.takeIf { it.size == 2 }
        pair(face)?.let { (before, after) -> return reduce(after, before) }
        pair(shares)?.let { (before, after) -> return reduce(before, after) }
        return null to null
    }

    private fun reduce(from: BigDecimal, to: BigDecimal): Pair<BigDecimal, BigDecimal> {
        if (from.stripTrailingZeros().scale() > 0 || to.stripTrailingZeros().scale() > 0) return from to to
        val gcd = from.toBigInteger().gcd(to.toBigInteger()).toBigDecimal()
        return from.divide(gcd) to to.divide(gcd)
    }
}
