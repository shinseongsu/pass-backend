package com.pass.trade.application

import com.pass.contracts.internal.broker.CryptoQuotes
import com.pass.contracts.internal.broker.CryptoTrading
import com.pass.core.InvestEnvironment
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.trade.domain.OrderDraft
import java.math.BigDecimal
import java.security.MessageDigest

/**
 * The screen's new-order body (05 6-1). Amounts are strings so nothing is rounded on the way. [amount]: KRW to spend of a
 * crypto market buy (19-d C-2, Upbit `ord_type=price`); then [quantity] is left out.
 */
data class NewOrderRequest(
    val clientOrderId: String? = null, val accountId: String? = null, val environment: String? = null, val symbol: String? = null,
    val exchangeCode: String? = null, val side: String? = null, val orderType: String? = null, val quantity: String? = null,
    val price: String? = null, val currency: String? = null, val amount: String? = null,
)

/**
 * Input checks of a new order (05 6-1, 3장 `OrderRule`): markets differ in symbol shape, exchange and decimals.
 * Environment first: anything but a `*-virtual` environment is 403 and never becomes an order (05 0장, `orderAllowed`).
 * Coins (19-d): KRW market pairs on Upbit (C-11), quantity and price to 8 decimals (C-6), a market buy by amount (C-2).
 */
object OrderRules {
    private val clientId = Regex("[A-Za-z0-9:_\\-]{8,64}")
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val domestic = Regex("Q?[0-9A-Z]{6}")
    private val overseas = Regex("[A-Z0-9][A-Z0-9.\\-]{0,15}")
    private val overseasExchanges = setOf("NASD", "NYSE", "AMEX")

    fun environment(id: String?): InvestEnvironment {
        val environment = InvestEnvironment.fromId(id)
        if (environment == null || !environment.orderAllowed) throw TradeFailure(403, "LIVE_ORDER_FORBIDDEN", "가상계좌에서만 주문할 수 있습니다.")
        return environment
    }

    fun draft(userId: String, request: NewOrderRequest, environment: InvestEnvironment, source: String): OrderDraft {
        fun bad(why: String): Nothing = throw TradeFailure(400, "INVALID_ORDER", why)
        val clientOrderId = request.clientOrderId?.takeIf { clientId.matches(it) } ?: bad("주문 번호(clientOrderId)가 올바르지 않습니다.")
        val accountId = request.accountId?.takeIf { uuid.matches(it) } ?: bad("계좌를 선택해 주세요.")
        val market = environment.market
        val shape = when (market) { Market.DOMESTIC -> domestic; Market.OVERSEAS -> overseas; Market.CRYPTO -> CryptoQuotes.PAIR }
        val symbol = request.symbol?.trim()?.uppercase()?.takeIf { shape.matches(it) } ?: bad("종목 코드가 올바르지 않습니다.")
        val exchange = when (market) {
            Market.DOMESTIC -> "KRX"
            Market.CRYPTO -> if (request.exchangeCode.isNullOrBlank() || request.exchangeCode.uppercase() == "UPBIT") "UPBIT"
                else bad("코인은 업비트 원화 마켓만 주문할 수 있습니다.")
            Market.OVERSEAS -> request.exchangeCode?.uppercase()?.takeIf { it in overseasExchanges } ?: bad("미국 종목은 거래소(NASD, NYSE, AMEX)가 필요합니다.")
        }
        val side = Side.entries.firstOrNull { it.name == request.side } ?: bad("매수·매도를 골라 주세요.")
        val type = OrderType.entries.firstOrNull { it.name == request.orderType } ?: bad("주문 종류를 골라 주세요.")
        val crypto = market == Market.CRYPTO
        val byAmount = crypto && type == OrderType.MARKET && side == Side.BUY
        val amount = if (byAmount) {
            decimal(request.amount, CryptoTrading.SCALE) ?: bad("시장가 매수는 주문할 원화 금액을 넣어 주세요.")
        } else if (!request.amount.isNullOrBlank()) bad("주문 금액은 코인 시장가 매수에만 넣습니다.") else null
        val quantity = when {
            byAmount -> if (request.quantity.isNullOrBlank() || request.quantity.toBigDecimalOrNull()?.signum() == 0) BigDecimal.ZERO
                else bad("시장가 매수는 수량 대신 금액으로 주문합니다.")
            crypto -> decimal(request.quantity, CryptoTrading.SCALE) ?: bad("수량은 0보다 크고 소수 8자리까지입니다.")
            else -> decimal(request.quantity, 0) ?: bad("수량은 1 이상의 정수입니다.")
        }
        val price = when (type) {
            OrderType.LIMIT -> decimal(request.price, when (market) { Market.DOMESTIC -> 0; Market.OVERSEAS -> 4; Market.CRYPTO -> CryptoTrading.SCALE })
                ?: bad("지정가 주문에는 올바른 가격이 필요합니다.")
            OrderType.MARKET -> if (request.price.isNullOrBlank()) null else bad("시장가 주문에는 가격을 넣지 않습니다.")
        }
        if (request.currency != environment.currency) bad("통화가 계좌와 다릅니다.")
        // The amount joins the hash only when present, so every earlier order keeps its hash.
        val hash = hash(listOf(accountId, environment.id, symbol, exchange, side.name, type.name, quantity.toPlainString(), price?.toPlainString())
            + listOfNotNull(amount?.toPlainString()))
        return OrderDraft(clientOrderId, hash, userId, accountId, environment.id, market, symbol, exchange, side, type, quantity, price,
            environment.currency, source, amount)
    }

    /** A positive decimal with at most [scale] decimals, as entered (never rounded); null otherwise. */
    private fun decimal(text: String?, scale: Int): BigDecimal? = text?.toBigDecimalOrNull()?.takeIf(::fitsColumn)?.stripTrailingZeros()
        ?.takeIf { it.signum() > 0 && it.scale() <= scale }?.let { if (it.scale() < 0) it.setScale(0) else it }

    /**
     * At most 16 digits before the point (the columns allow 22). Checked from the digit count before any arithmetic:
     * `1E+30000000` is short JSON, but `setScale`/`toPlainString` on it take seconds to minutes and gigabytes
     * (보안 점검 S-16, S-19).
     */
    private fun fitsColumn(value: BigDecimal): Boolean = value.precision() - value.scale() <= MAX_INTEGER_DIGITS

    private const val MAX_INTEGER_DIGITS = 16

    private fun hash(parts: List<String?>): String =
        MessageDigest.getInstance("SHA-256").digest(parts.joinToString("|").toByteArray()).joinToString("") { "%02x".format(it) }
}
