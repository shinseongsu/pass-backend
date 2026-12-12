package com.pass.trade.application

import com.pass.trade.domain.TradeOrder

/** What the screen gets back for an order (05 6-1 응답). Amounts are strings; `message` is a fixed sentence. */
data class OrderView(
    val orderId: String, val clientOrderId: String, val accountId: String, val environment: String, val symbol: String,
    val exchangeCode: String, val side: String, val orderType: String, val quantity: String, val price: String?, val status: String,
    val version: Long, val brokerOrderNo: String?, val rejectKind: String?, val rejectCode: String?, val message: String?,
    val filledQuantity: String, val avgFillPrice: String?, val closeReason: String?, val replayed: Boolean, val createdAt: String,
    /** 19-d C-2: KRW to spend of a crypto market buy; null for other orders. */
    val amount: String? = null,
) {
    companion object {
        fun of(order: TradeOrder, replayed: Boolean = false, riskMessage: String? = null) = OrderView(order.id, order.clientOrderId,
            order.accountId, order.environment, order.symbol, order.exchange, order.side.name, order.orderType.name,
            order.quantity.plain(), order.price?.plain(), order.status.name, order.version, order.brokerOrderNo,
            order.rejectKind, order.rejectCode, riskMessage ?: message(order), order.filledQuantity.plain(),
            order.avgFillPrice?.plain(), order.closeReason, replayed, order.createdAt.toString(), order.orderAmount?.plain())

        /** Without the column's trailing zeros (DECIMAL(30,8) since 19-d): "10", "0.00012345", never "1E+1". */
        private fun java.math.BigDecimal.plain(): String = stripTrailingZeros().toPlainString()

        private fun message(order: TradeOrder): String? = when (order.rejectKind) {
            null -> if (order.status.name == "UNKNOWN") "주문 결과를 확인하는 중입니다. 다시 보내지 말고 잠시 기다려 주세요." else null
            "RISK_REJECTED" -> "주문 전 검사에서 거부되었습니다."
            "RISK_UNAVAILABLE" -> "주문 전 검사 서버가 응답하지 않아 주문을 보내지 않았습니다."
            "KILL_SWITCH" -> "지금은 모든 주문이 멈춰 있습니다(긴급 정지)."
            "NOT_SENT" -> "가상 체결 서버에 연결하지 못해 주문을 보내지 않았습니다."
            "RATE_LIMITED" -> "요청이 너무 많아 주문을 보내지 않았습니다."
            "BROKER_REJECTED" -> "가상 체결 서버가 주문을 거절했습니다."
            "CONFIRMED_ABSENT" -> "주문이 접수되지 않은 것으로 확인되었습니다."
            "ABANDONED" -> "처리 중 서버가 다시 시작되어 주문을 보내지 않았습니다."
            else -> null
        }
    }
}
