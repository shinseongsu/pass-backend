package com.pass.insight

import com.pass.insight.application.InsightFailure
import com.pass.insight.application.InsightQueries
import com.pass.insight.domain.Chunks
import com.pass.insight.domain.DartBodies
import com.pass.insight.domain.DartStatus
import com.pass.insight.domain.EdgarForms
import com.pass.insight.domain.PlainText
import com.pass.insight.domain.RankingCode
import com.pass.insight.domain.SecIds
import com.pass.insight.domain.StockRef
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** 07 C12 단위: chunks, DART status codes, ticker and CIK rules, plain text, which filings keep a body, query checks. */
class InsightRuleTests {
    @Test
    fun `a filing's text becomes chunks that end at sentences and stop at the limit, without the title`() {
        assertThat(Chunks.of("")).containsExactly("")
        val body = (1..300).joinToString(" ") { "문장 $it 입니다." }
        val chunks = Chunks.of(body, size = 200, max = 5)
        assertThat(chunks).hasSize(5)
        assertThat(chunks.first()).startsWith("문장 1 입니다.")
        assertThat(chunks.all { it.length <= 200 }).isTrue()
        // Pieces end after a sentence, not in the middle of a word, and follow each other without a gap.
        assertThat(chunks.all { it.endsWith(".") }).isTrue()
        assertThat(chunks.joinToString(" ")).isEqualTo(body.take(chunks.joinToString(" ").length))
    }

    @Test
    fun `DART status codes decide between nothing, stop for today, key problem and try again`() {
        assertThat(DartStatus.of("000")).isEqualTo(DartStatus.OK)
        assertThat(DartStatus.of("013")).isEqualTo(DartStatus.EMPTY)
        assertThat(DartStatus.of("020")).isEqualTo(DartStatus.DAILY_LIMIT)
        assertThat(listOf("010", "011", "012", "901").map(DartStatus::of)).containsOnly(DartStatus.KEY_PROBLEM)
        assertThat(listOf("800", "900", null).map(DartStatus::of)).containsOnly(DartStatus.RETRY_LATER)
    }

    @Test
    fun `tickers compare with a dash and CIKs have ten digits`() {
        assertThat(SecIds.ticker("brk.b")).isEqualTo("BRK-B")
        assertThat(SecIds.ticker("BRK-B")).isEqualTo("BRK-B")
        assertThat(SecIds.cik("320193")).isEqualTo("0000320193")
        assertThat(SecIds.cik("0000320193")).isEqualTo("0000320193")
    }

    @Test
    fun `plain text drops tags and scripts and keeps line breaks of blocks`() {
        val html = "<html><head><title>x</title></head><body><script>alert(1)</script><p>Apple&nbsp;Inc. &amp; Co</p>" +
            "<div>Items&#160;2.02 &#x2014; results</div></body></html>"
        assertThat(PlainText.of(html)).isEqualTo("Apple Inc. & Co\nItems 2.02 — results")
        assertThat(PlainText.of("<TABLE><TR><TD>1주당 배당금</TD><TD>361</TD></TR></TABLE>")).isEqualTo("1주당 배당금\n361")
    }

    @Test
    fun `big reports keep only title and link, current reports keep text`() {
        assertThat(DartBodies.wanted("사업보고서 (2026.12)")).isFalse()
        assertThat(DartBodies.wanted("[기재정정]반기보고서 (2026.06)")).isFalse()
        assertThat(DartBodies.wanted("주요사항보고서(유상증자결정)")).isTrue()
        assertThat(DartBodies.wanted("현금ㆍ현물배당결정")).isTrue()
        assertThat("8-K" in EdgarForms.WITH_BODY && "10-K" !in EdgarForms.WITH_BODY && "10-K" in EdgarForms.COLLECTED).isTrue()
    }

    @Test
    fun `market and symbol come together, price rankings stay off`() {
        assertThat(InsightQueries.stock(null, null)).isNull()
        assertThat(InsightQueries.stock("domestic", "005930")).isEqualTo(StockRef("DOMESTIC", "005930"))
        assertThat(InsightQueries.stock("OVERSEAS", "brk.b")).isEqualTo(StockRef("OVERSEAS", "BRK.B"))
        assertThatThrownBy { InsightQueries.stock("CRYPTO", "KRW-BTC") }.isInstanceOf(InsightFailure::class.java)
        assertThatThrownBy { InsightQueries.stock(null, "005930") }.isInstanceOf(InsightFailure::class.java)
        assertThatThrownBy { InsightQueries.stock("DOMESTIC", "00 59;30") }.isInstanceOf(InsightFailure::class.java)
        assertThat(RankingCode.of("disclosures")?.available).isTrue()
        assertThat(RankingCode.of("VOLUME")?.available).isFalse()
        assertThat(RankingCode.of("nope")).isNull()
    }
}
