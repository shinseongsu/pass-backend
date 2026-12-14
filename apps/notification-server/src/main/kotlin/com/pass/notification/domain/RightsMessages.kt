package com.pass.notification.domain

import java.math.BigDecimal
import java.text.DecimalFormat
import java.time.LocalDate

/**
 * 배당·분할 문장 (07 B7 `CA_DIVIDEND`·`CA_SPLIT`, 09 4.2-2). Only the symbol, quantities and amounts of the user's own account;
 * no account ID. Money is written like the fill sentences (원, 달러).
 */
object RightsMessages {
    fun entitled(label: String, quantity: BigDecimal, net: BigDecimal?, currency: String, payDate: LocalDate?): String {
        val pay = when {
            net == null -> ""
            payDate == null -> " · 지급일이 정해지면 ${money(net, currency)} 입금돼요"
            else -> " · ${payDate.monthValue}월 ${payDate.dayOfMonth}일에 ${money(net, currency)} 입금 예정"
        }
        return "$label 배당 받을 권리가 생겼어요 (${shares(quantity)}주)$pay"
    }

    fun paid(label: String, net: BigDecimal, tax: BigDecimal?, currency: String): String =
        "$label 배당금 ${money(net, currency)} 입금" + (tax?.takeIf { it.signum() > 0 }?.let { " (세금 ${money(it, currency)} 원천징수)" } ?: "")

    fun split(label: String, reverse: Boolean, before: BigDecimal, after: BigDecimal?, fractionCash: BigDecimal?, currency: String): String {
        val kind = if (reverse) "주식병합" else "주식분할"
        val cash = fractionCash?.takeIf { it.signum() > 0 }?.let { " · 1주 미만 ${money(it, currency)} 입금" } ?: ""
        return "$label $kind 반영: ${shares(before)}주 → ${shares(after ?: BigDecimal.ZERO)}주$cash"
    }

    private fun shares(value: BigDecimal) = DecimalFormat("#,##0.####").format(value)

    private fun money(value: BigDecimal, currency: String) = when (currency) {
        "KRW" -> "${DecimalFormat("#,##0").format(value)}원"
        "USD" -> "${DecimalFormat("#,##0.00").format(value)}달러"
        else -> "${shares(value)} $currency"
    }
}
