package com.pass.corporateaction.domain

import com.pass.core.Market
import java.math.BigDecimal
import java.time.LocalDate

/**
 * SEC EDGAR 8-K → [ActionDraft] (07 D4). Dividend and split announcements are press releases filed as Exhibit 99.1 of an 8-K
 * (Regulation S-K Item 601(b)(99), usually with Item 7.01 or 8.01). The exhibit's plain text is searched with fixed English
 * patterns; whatever they do not find stays null. Always `confirmed=false`.
 */
object EdgarFilings {
    private const val DATE = "([A-Z][a-z]+\\s+\\d{1,2},\\s+\\d{4})"
    private val DIVIDEND = Regex("dividend of \\$\\s?([0-9]+(?:\\.[0-9]+)?)\\s+per (?:common )?share", RegexOption.IGNORE_CASE)
    private val PAYABLE = Regex("payable (?:on )?$DATE", RegexOption.IGNORE_CASE)
    private val RECORD = Regex("(?:holders|stockholders|shareholders) of record (?:as of |at the close of business on |on |as of the close of business on )?$DATE",
        RegexOption.IGNORE_CASE)
    private val SPLIT = Regex("(\\d+)-for-(\\d+)\\s+(forward |reverse )?(?:stock|share) split", RegexOption.IGNORE_CASE)
    private val ADJUSTED = Regex("split-adjusted basis (?:on|beginning(?: on)?|starting(?: on)?) $DATE", RegexOption.IGNORE_CASE)

    /** [text] = the exhibit's plain text. Up to one dividend and one split. */
    fun drafts(symbol: String, accession: String, title: String, text: String): List<ActionDraft> = buildList {
        fun date(regex: Regex): LocalDate? = regex.find(text)?.groupValues?.get(1)?.let(FilingText::englishDate)
        val base = ActionDraft(Market.OVERSEAS, symbol, ActionType.CASH_DIVIDEND, "EDGAR", "8-K EX-99.1", accession, title, date(RECORD),
            null, null, null, null, null, null, null, "USD")
        DIVIDEND.find(text)?.let { add(base.copy(cashPerShare = BigDecimal(it.groupValues[1]), payDate = date(PAYABLE))) }
        SPLIT.find(text)?.let {
            // "N-for-M": M old shares become N new ones.
            val to = BigDecimal(it.groupValues[1])
            val from = BigDecimal(it.groupValues[2])
            if (to.compareTo(from) == 0) return@let
            // The "of record" date in the same release belongs to the dividend; a split is keyed by its first new-price day.
            add(base.copy(actionType = if (to > from) ActionType.SPLIT else ActionType.REVERSE_SPLIT, ratioFrom = from, ratioTo = to,
                effectiveDate = date(ADJUSTED), recordDate = null))
        }
    }
}
