package com.pass.corporateaction

import com.pass.core.Market
import com.pass.corporateaction.domain.ActionDraft
import com.pass.corporateaction.domain.ActionStatus
import com.pass.corporateaction.domain.ActionType
import com.pass.corporateaction.domain.ApplyStep
import com.pass.corporateaction.domain.CorporateAction
import com.pass.corporateaction.domain.ExDate
import com.pass.corporateaction.domain.ExDates
import com.pass.corporateaction.domain.Steps
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 07 D4 배당락일, 07 D9 단계: what is due on which day, and nothing before an operator confirms. */
class ScheduleRuleTests {
    private val friday = LocalDate.of(2026, 12, 11)

    @Test
    fun `korean ex-date is the trading day before the record date, us ex-date the record date`() {
        // 기준일 2026-12-14(월) → 12-11(금). 12-11이 휴장이면 12-10.
        assertEquals(ExDate(friday, "CALCULATED"), ExDates.of(Market.DOMESTIC, LocalDate.of(2026, 12, 14)) { it.dayOfWeek.value < 6 })
        assertEquals(friday.minusDays(1), ExDates.of(Market.DOMESTIC, LocalDate.of(2026, 12, 14)) { it != friday && it.dayOfWeek.value < 6 }.date)
        assertEquals(ExDate(friday, "CALCULATED"), ExDates.of(Market.OVERSEAS, friday) { true })
        // Calendar unknown: weekends skipped only, and it says so.
        assertEquals(ExDate(friday, "CALCULATED_WEEKDAYS"), ExDates.of(Market.DOMESTIC, LocalDate.of(2026, 12, 14)) { null })
    }

    private fun dividend(pay: LocalDate?): CorporateAction {
        val draft = ActionDraft(Market.DOMESTIC, "005930", ActionType.CASH_DIVIDEND, "DART", "document.xml", "1", "t", friday, null, null, pay,
            null, null, null, BigDecimal("361"), "KRW")
        return CorporateAction("01a2b0e0-0000-7000-8000-0000000ca001", Market.DOMESTIC, "005930", ActionType.CASH_DIVIDEND, "DART", draft.sourceKey)
            .apply { take(draft, ExDate(friday.minusDays(1), "CALCULATED"), "{}") }
    }

    @Test
    fun `a dividend is entitled from the ex-date and paid on the pay date, only once confirmed and not held`() {
        val action = dividend(friday.plusDays(10))
        assertNull(Steps.due(action, friday))
        action.confirm(null)
        assertNull(Steps.due(action, friday.minusDays(2)))
        assertEquals(ApplyStep.ENTITLE, Steps.due(action, friday.minusDays(1)))
        action.moved(ActionStatus.ENTITLED, 2)
        assertNull(Steps.due(action, friday))
        assertEquals(ApplyStep.PAY, Steps.due(action, friday.plusDays(10)))
        action.hold("확인 중")
        assertNull(Steps.due(action, friday.plusDays(10)))
        // No pay date yet: entitled, then waits.
        val open = dividend(null).apply { confirm(null); moved(ActionStatus.ENTITLED, 1) }
        assertNull(Steps.due(open, friday.plusDays(100)))
    }
}
