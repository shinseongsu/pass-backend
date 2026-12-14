package com.pass.corporateaction.domain

import com.pass.core.Market
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * 배당락일 (07 D4, 확인 필요 8번 정리):
 * - 국내 (결제 T+2): 기준일의 직전 거래일. 기준일 2거래일 전까지 산 사람이 기준일 주주명부에 오른다.
 * - 미국 (결제 T+1, FINRA Rule 11140, 2024-05-28부터): 기준일 당일(그날이 거래일이 아니면 그 전 거래일).
 * [tradingDay] answers from the instrument calendar; null = unknown, then weekends only are skipped (`CALCULATED_WEEKDAYS`).
 */
object ExDates {
    fun of(market: Market, recordDate: LocalDate, tradingDay: (LocalDate) -> Boolean?): ExDate {
        var known = true
        fun open(day: LocalDate): Boolean = tradingDay(day) ?: run {
            known = false
            day.dayOfWeek != DayOfWeek.SATURDAY && day.dayOfWeek != DayOfWeek.SUNDAY
        }
        var day = if (market == Market.DOMESTIC) recordDate.minusDays(1) else recordDate
        while (!open(day)) day = day.minusDays(1)
        return ExDate(day, if (known) "CALCULATED" else "CALCULATED_WEEKDAYS")
    }
}
