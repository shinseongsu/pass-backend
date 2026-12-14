package com.pass.corporateaction.domain

import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Small helpers to read numbers, dates and table rows out of filing text (DART XML, EDGAR HTML). No guessing beyond them. */
object FilingText {
    private val ROW = Regex("<TR[^>]*>(.*?)</TR>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val CELL = Regex("<(TD|TH|TE|TU)\\b[^>]*>(.*?)</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TAG = Regex("<[^>]+>")
    private val NUMBER = Regex("-?[0-9][0-9,]*(\\.[0-9]+)?")
    private val KO_DATE = Regex("(\\d{4})\\s*[-./년]\\s*(\\d{1,2})\\s*[-./월]\\s*(\\d{1,2})")
    private val COMPACT_DATE = Regex("(?<!\\d)(\\d{4})(\\d{2})(\\d{2})(?!\\d)")
    private val EN_DATE = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US)

    /** Table rows of a DART document: each row's cell texts, tags removed, spaces collapsed. */
    fun rows(xml: String): List<List<String>> = ROW.findAll(xml).map { row ->
        CELL.findAll(row.groupValues[1]).map { text(it.groupValues[2]) }.toList()
    }.filter { it.isNotEmpty() }.toList()

    /** Plain text of HTML or XML: tags gone, the common entities decoded, whitespace collapsed. */
    fun text(html: String): String = TAG.replace(html, " ").replace("&nbsp;", " ").replace("&#160;", " ").replace("&amp;", "&")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&#8217;", "'").replace("&#36;", "$").replace(Regex("\\s+"), " ").trim()

    /** "1주당 배당금(원)" → "1주당배당금(원)": labels compared without spaces. */
    fun squash(value: String) = value.replace(Regex("\\s+"), "")

    fun numbers(value: String): List<BigDecimal> = NUMBER.findAll(value).mapNotNull { it.value.replace(",", "").toBigDecimalOrNull() }.toList()

    fun koreanDate(value: String): LocalDate? = (KO_DATE.find(value) ?: COMPACT_DATE.find(value))?.let {
        runCatching { LocalDate.of(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt()) }.getOrNull()
    }

    /** "January 5, 2027" (EDGAR press releases). */
    fun englishDate(value: String): LocalDate? = runCatching { LocalDate.parse(value.trim().replace(Regex("\\s+"), " "), EN_DATE) }.getOrNull()
}
