package com.pass.strategy.domain

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * 정기 매수 cycle (07 A4-1): every day, one weekday a week, or one day (1~28) a month. [nextOn] is the first due date on or
 * after a day. A due date the market is closed waits for the next trading day (NEXT_TRADING_DAY, 사용자 결정 E-11): the
 * strategy stays due until a run on an open day moves it on, so several missed due dates still make one buy.
 */
sealed interface RegularBuySchedule {
    fun nextOn(from: LocalDate): LocalDate

    data object Daily : RegularBuySchedule {
        override fun nextOn(from: LocalDate): LocalDate = from
    }

    data class Weekly(val day: DayOfWeek) : RegularBuySchedule {
        override fun nextOn(from: LocalDate): LocalDate = from.plusDays(((day.value - from.dayOfWeek.value + 7) % 7).toLong())
    }

    data class Monthly(val day: Int) : RegularBuySchedule {
        override fun nextOn(from: LocalDate): LocalDate {
            val inMonth = from.withDayOfMonth(day)
            return if (inMonth >= from) inMonth else inMonth.plusMonths(1)
        }
    }

    companion object {
        fun of(cycle: String?, dayOfWeek: String?, dayOfMonth: Int?): RegularBuySchedule = when (cycle) {
            "DAILY" -> Daily
            "WEEKLY" -> Weekly(dayOfWeek(dayOfWeek)?.takeIf { it.value <= 5 } ?: StrategyParams.bad("주마다 살 요일(월~금)을 골라 주세요."))
            "MONTHLY" -> Monthly(dayOfMonth?.takeIf { it in 1..28 } ?: StrategyParams.bad("달마다 살 날짜는 1~28일이에요."))
            else -> StrategyParams.bad("매일·매주·매달 가운데 골라 주세요.")
        }
    }
}
