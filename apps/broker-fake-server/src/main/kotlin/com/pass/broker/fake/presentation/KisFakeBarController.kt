package com.pass.broker.fake.presentation

import com.pass.broker.fake.application.FakeBrokerState
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * KIS daily-bar imitation (06 12-1, 18단계 백테스트): 국내주식기간별시세 FHKST03010100 and 해외주식 기간별시세 HHDFS76240000,
 * only the fields broker-kis reads, newest first, at most 100 rows. Weekdays only. Prices follow a fixed 10-day wave around
 * the same made-up base as the current price, so a backtest can be checked by hand: close = base × [STEPS] % of the day;
 * open = the previous weekday's close; high = max(open, close) + 1% of base; low = min(open, close) − 1% of base.
 */
@RestController
class KisFakeBarController(private val state: FakeBrokerState) {
    private val quotes = KisFakeQuoteController(state)

    @GetMapping(DOMESTIC_PATH)
    fun domestic(@RequestHeader headers: Map<String, String>, @RequestParam query: Map<String, String>): ResponseEntity<Any> =
        quotes.answerList(DOMESTIC_PATH, DOMESTIC_TR_ID, headers) {
            val symbol = query["FID_INPUT_ISCD"].orEmpty()
            val from = day(query["FID_INPUT_DATE_1"]) ?: return@answerList null
            val to = day(query["FID_INPUT_DATE_2"]) ?: return@answerList null
            if (query["FID_COND_MRKT_DIV_CODE"] != "J" || !symbol.matches(Regex("Q?[0-9A-Z]{6}"))) return@answerList null
            val base = quotes.base(symbol, 10_000, 200_000, 0)
            weekdays(from, to).map { date ->
                val bar = bar(base, date, 0)
                mapOf("stck_bsop_date" to DAY.format(date), "stck_oprc" to bar[0], "stck_hgpr" to bar[1], "stck_lwpr" to bar[2], "stck_clpr" to bar[3])
            }
        }

    @GetMapping(OVERSEAS_PATH)
    fun overseas(@RequestHeader headers: Map<String, String>, @RequestParam query: Map<String, String>): ResponseEntity<Any> =
        quotes.answerList(OVERSEAS_PATH, OVERSEAS_TR_ID, headers) {
            val symbol = query["SYMB"].orEmpty()
            val to = day(query["BYMD"]) ?: return@answerList null
            if (query["EXCD"] !in setOf("NAS", "NYS", "AMS") || symbol.isBlank() || query["GUBN"] != "0") return@answerList null
            val base = quotes.base(symbol, 20, 600, 4)
            weekdays(to.minusDays(200), to).map { date ->
                val bar = bar(base, date, 4)
                mapOf("xymd" to DAY.format(date), "open" to bar[0], "high" to bar[1], "low" to bar[2], "clos" to bar[3])
            }
        }

    /** open, high, low, close as plain strings. */
    private fun bar(base: BigDecimal, date: LocalDate, scale: Int): List<String> {
        val close = close(base, date, scale)
        val open = close(base, previousWeekday(date), scale)
        val pad = base.movePointLeft(2).setScale(scale, RoundingMode.HALF_UP)
        return listOf(open, open.max(close) + pad, open.min(close) - pad, close).map { it.toPlainString() }
    }

    private fun close(base: BigDecimal, date: LocalDate, scale: Int): BigDecimal =
        base.multiply(BigDecimal(STEPS[Math.floorMod(index(date), STEPS.size)])).movePointLeft(2).setScale(scale, RoundingMode.HALF_UP)

    /** Weekdays counted from Monday 1970-01-05. */
    private fun index(date: LocalDate): Long {
        val days = ChronoUnit.DAYS.between(MONDAY, date)
        return Math.floorDiv(days, 7) * 5 + minOf(Math.floorMod(days, 7), 4)
    }

    private fun previousWeekday(date: LocalDate): LocalDate = generateSequence(date.minusDays(1)) { it.minusDays(1) }.first { it.dayOfWeek < DayOfWeek.SATURDAY }

    // Newest first, at most 100 rows like KIS.
    private fun weekdays(from: LocalDate, to: LocalDate): List<LocalDate> =
        generateSequence(to) { it.minusDays(1) }.takeWhile { !it.isBefore(from) }.filter { it.dayOfWeek < DayOfWeek.SATURDAY }.take(100).toList()

    private fun day(text: String?): LocalDate? = runCatching { LocalDate.parse(text, DAY) }.getOrNull()

    companion object {
        const val DOMESTIC_PATH = "/uapi/domestic-stock/v1/quotations/inquire-daily-itemchartprice"
        const val OVERSEAS_PATH = "/uapi/overseas-price/v1/quotations/dailyprice"
        const val DOMESTIC_TR_ID = "FHKST03010100"
        const val OVERSEAS_TR_ID = "HHDFS76240000"
        val STEPS = listOf(100, 102, 104, 106, 108, 110, 108, 106, 104, 102)
        private val DAY: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
        private val MONDAY: LocalDate = LocalDate.of(1970, 1, 5)
    }
}
