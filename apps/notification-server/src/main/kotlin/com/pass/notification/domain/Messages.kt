package com.pass.notification.domain

import java.math.BigDecimal
import java.text.DecimalFormat

/**
 * Message texts (07 B7). No account numbers or account IDs ever go in: only symbols, quantities, prices and codes. A user's
 * order ID appears as its last 6 characters only.
 */
object Messages {
    /** "삼성전자(005930)" when the name is known (결정 A4), else the code alone. */
    fun label(symbol: String, name: String?): String = name?.takeIf { it.isNotBlank() }?.let { "$it($symbol)" } ?: symbol

    fun filled(symbol: String, quantity: BigDecimal, side: String, price: BigDecimal, currency: String) =
        "$symbol ${amount(quantity)}주 ${sideKo(side)} 체결 (${money(price, currency)})"

    fun rejected(symbol: String, side: String, code: String?) = "$symbol ${sideKo(side)} 주문 거부: ${reason(code)}"

    fun unknown(symbol: String, side: String, orderId: String) =
        "$symbol ${sideKo(side)} 주문 결과를 확인하고 있습니다 (주문 끝 6자리 ${orderId.takeLast(6)}). 다시 주문하기 전에 주문 목록을 확인해 주세요."

    fun riskAlert(alertType: String, message: String, killSwitchOn: Boolean) =
        "[한도] $alertType: $message" + if (killSwitchOn) " — 긴급 정지 켜짐" else ""

    fun brokerHealth(broker: String, environment: String, component: String, status: String) =
        "[증권사 연결] $broker $environment $component ${statusKo(status)}"

    fun grafana(firing: Boolean, title: String, summary: String?) =
        "[${if (firing) "발생" else "해결됨"}] $title" + (summary?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")

    private fun sideKo(side: String) = when (side) { "BUY" -> "매수"; "SELL" -> "매도"; else -> side }

    private fun statusKo(status: String) = when (status) { "UP" -> "정상"; "DEGRADED" -> "불안정"; "DOWN" -> "차단됨"; else -> status }

    /** Reasons the user can act on get words; others keep their code (risk 05 6-7, broker-virtual 09 8장). */
    private fun reason(code: String?) = when (code) {
        null -> "사유 없음"
        "INSUFFICIENT_CASH" -> "주문 가능 금액 부족"
        "INSUFFICIENT_QUANTITY" -> "매도 가능 수량 부족"
        "MARKET_CLOSED" -> "정규장 시간이 아님"
        "PRICE_TOO_FAR" -> "현재가와 차이가 큰 가격"
        "TICK_SIZE_INVALID" -> "호가 단위에 맞지 않는 가격"
        "QUOTE_STALE", "QUOTE_UNAVAILABLE" -> "현재가를 확인할 수 없음"
        "KILL_SWITCH_ON" -> "긴급 정지 중"
        "DAILY_COUNT_EXCEEDED" -> "하루 주문 횟수 한도"
        "DAILY_AMOUNT_EXCEEDED" -> "하루 매수 금액 한도"
        "ORDER_AMOUNT_EXCEEDED", "ORDER_QTY_EXCEEDED" -> "한 번 주문 한도"
        "DAILY_LOSS_REACHED" -> "하루 손실 한도"
        else -> "사유 코드 $code"
    }

    private fun amount(value: BigDecimal) = DecimalFormat("#,##0.####").format(value)

    private fun money(value: BigDecimal, currency: String) = when (currency) {
        "KRW" -> "${DecimalFormat("#,##0").format(value)}원"
        "USD" -> "${DecimalFormat("#,##0.00##").format(value)}달러"
        else -> "${amount(value)} $currency"
    }
}
