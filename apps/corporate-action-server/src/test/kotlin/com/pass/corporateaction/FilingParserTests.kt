package com.pass.corporateaction

import com.pass.corporateaction.domain.ActionType
import com.pass.corporateaction.domain.DartFilings
import com.pass.corporateaction.domain.EdgarFilings
import com.pass.corporateaction.domain.FilingText
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.assertj.core.api.Assertions.assertThat

/** 07 D4: the filing texts we read (DART table rows, EDGAR press release sentences), with values a person can check. */
class FilingParserTests {
    private fun table(vararg rows: List<String>) =
        rows.joinToString("") { r -> "<TR>" + r.joinToString("") { "<TD><P>$it</P></TD>" } + "</TR>" }

    @Test
    fun `report names pick the kind, corrections included`() {
        assertEquals(ActionType.CASH_DIVIDEND, DartFilings.kindOf("현금ㆍ현물배당결정"))
        assertEquals(ActionType.CASH_DIVIDEND, DartFilings.kindOf("[기재정정]현금ㆍ현물배당결정"))
        assertEquals(ActionType.SPLIT, DartFilings.kindOf("주식분할결정"))
        assertEquals(ActionType.REVERSE_SPLIT, DartFilings.kindOf("주식병합결정"))
        assertNull(DartFilings.kindOf("현금ㆍ현물배당을위한주주명부폐쇄(기준일)결정"))
    }

    @Test
    fun `a dividend decision gives the common share amount and the dates`() {
        val xml = table(listOf("1. 배당구분", "결산배당"), listOf("2. 배당종류", "현금배당"),
            listOf("3. 1주당 배당금(원)", "보통주식", "361"), listOf("", "종류주식", "362"), listOf("5. 배당기준일", "2026-12-31"),
            listOf("6. 배당금지급 예정일자", "2027년 04월 20일"))
        val draft = DartFilings.draft(ActionType.CASH_DIVIDEND, "005930", "20261208000123", "현금ㆍ현물배당결정", FilingText.rows(xml))
        assertThat(draft.cashPerShare).isEqualByComparingTo("361")
        assertEquals(LocalDate.of(2026, 12, 31), draft.recordDate)
        assertEquals(LocalDate.of(2027, 4, 20), draft.payDate)
        assertEquals("005930:CASH_DIVIDEND:2026-12-31", draft.sourceKey)
        // A blank pay date (결산배당, 주주총회 뒤에 정함) stays null.
        val blank = FilingText.rows(table(listOf("3. 1주당 배당금(원)", "보통주식", "100"), listOf("6. 배당금지급 예정일자", "-")))
        assertNull(DartFilings.draft(ActionType.CASH_DIVIDEND, "005930", "1", "x", blank).payDate)
    }

    @Test
    fun `a split decision reads the face values, a merger the other way round`() {
        val split = FilingText.rows(table(listOf("1. 주식분할 내용", "구분", "분할 전", "분할 후"), listOf("1주당 가액(원)", "5,000", "1,000"),
            listOf("신주권상장예정일", "2027-02-04"), listOf("매매거래정지기간", "2027-01-14", "2027-02-03")))
        val d = DartFilings.draft(ActionType.SPLIT, "000660", "2", "주식분할결정", split)
        assertThat(d.ratioFrom).isEqualByComparingTo("1")
        assertThat(d.ratioTo).isEqualByComparingTo("5")
        assertEquals(LocalDate.of(2027, 2, 4), d.effectiveDate)
        assertEquals("2027-01-14 ~ 2027-02-03", d.tradingHalt)
        val merge = FilingText.rows(table(listOf("1주당 가액(원)", "100", "500")))
        val m = DartFilings.draft(ActionType.REVERSE_SPLIT, "035720", "3", "주식병합결정", merge)
        assertThat(m.ratioFrom).isEqualByComparingTo("5")
        assertThat(m.ratioTo).isEqualByComparingTo("1")
    }

    @Test
    fun `an 8-K press release gives a dividend and a split`() {
        val text = "The Board declared a quarterly cash dividend of $0.26 per share, payable on February 12, 2027 to shareholders of record " +
            "as of the close of business on February 9, 2027. The Board also approved a 4-for-1 stock split; shares will begin trading on a " +
            "split-adjusted basis on March 1, 2027."
        val drafts = EdgarFilings.drafts("AAPL", "0000320193-27-000010", "8-K", text)
        val dividend = drafts.first { it.actionType == ActionType.CASH_DIVIDEND }
        assertThat(dividend.cashPerShare).isEqualByComparingTo("0.26")
        assertEquals(LocalDate.of(2027, 2, 12), dividend.payDate)
        assertEquals(LocalDate.of(2027, 2, 9), dividend.recordDate)
        val split = drafts.first { it.actionType == ActionType.SPLIT }
        assertThat(split.ratioFrom).isEqualByComparingTo("1")
        assertThat(split.ratioTo).isEqualByComparingTo("4")
        assertEquals(LocalDate.of(2027, 3, 1), split.effectiveDate)
        // 2026-12-14 실제 실행: the dividend's record date leaked into the split; it is the dividend's only.
        assertNull(split.recordDate)
        assertEquals("AAPL:SPLIT:2027-03-01", split.sourceKey)
        val reverse = EdgarFilings.drafts("X", "a", "8-K", "a 1-for-10 reverse stock split").single()
        assertEquals(ActionType.REVERSE_SPLIT, reverse.actionType)
        assertThat(reverse.ratioFrom).isEqualByComparingTo("10")
    }
}
