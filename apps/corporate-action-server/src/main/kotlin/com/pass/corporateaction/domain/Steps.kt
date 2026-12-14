package com.pass.corporateaction.domain

import java.time.LocalDate

/** The broker-virtual apply steps (09 6.2). */
enum class ApplyStep { ENTITLE, PAY, ADJUST }

/**
 * Which step is due today (local date of the market), or null (07 D9, 아키텍처 F-11). Only confirmed, not held actions move:
 * a dividend is entitled from its ex-date and paid on its pay date; a split is adjusted on its first new-price day.
 */
object Steps {
    fun due(action: CorporateAction, today: LocalDate): ApplyStep? {
        if (!action.confirmed || action.held || action.missing().isNotEmpty()) return null
        return when (action.actionType) {
            ActionType.CASH_DIVIDEND -> when {
                action.status == ActionStatus.SCHEDULED && !action.exDate!!.isAfter(today) -> ApplyStep.ENTITLE
                action.status == ActionStatus.ENTITLED && action.payDate?.isAfter(today) == false -> ApplyStep.PAY
                else -> null
            }
            else -> if (action.status == ActionStatus.SCHEDULED && !action.applyDate()!!.isAfter(today)) ApplyStep.ADJUST else null
        }
    }

    fun after(step: ApplyStep): ActionStatus = when (step) {
        ApplyStep.ENTITLE -> ActionStatus.ENTITLED
        ApplyStep.PAY -> ActionStatus.PAID
        ApplyStep.ADJUST -> ActionStatus.ADJUSTED
    }
}
