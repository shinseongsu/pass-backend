package com.pass.broker.virtual.application

import com.pass.contracts.internal.broker.BrokerOrderRequest
import com.pass.contracts.internal.broker.CryptoQuotes
import com.pass.contracts.internal.broker.CryptoTrading
import com.pass.core.InvestEnvironment
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate

/** Shape checks of an order request (09 6.2, 06 6-1 오류 표). Throws [VirtualRequestRefused]; nothing is stored. */
object OrderRequestCheck {
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val domestic = Regex("Q?[0-9A-Z]{6}")
    private val overseas = Regex("[A-Z0-9][A-Z0-9.\\-]{0,15}")
    private val instrumentType = Regex("[A-Z]{1,16}")
    private val exchanges = mapOf(Market.DOMESTIC to setOf("KRX"), Market.OVERSEAS to setOf("NASD", "NYSE", "AMEX"), Market.CRYPTO to setOf("UPBIT"))

    fun environment(id: String): InvestEnvironment {
        val environment = InvestEnvironment.fromId(id) ?: throw VirtualRequestRefused(400, "INVALID_ENVIRONMENT")
        if (environment.live) throw VirtualRequestRefused(403, "LIVE_ORDER_BLOCKED")
        // Only *-virtual; a broker's paper environment never reaches virtual accounts (05 0장).
        if (!environment.orderAllowed) throw VirtualRequestRefused(400, "INVALID_ENVIRONMENT")
        return environment
    }

    fun check(request: BrokerOrderRequest, environment: InvestEnvironment) {
        fun bad(): Nothing = throw VirtualRequestRefused(400, "INVALID_REQUEST")
        if (!uuid.matches(request.orderId) || request.brokerRequestId !in setOf("${request.orderId}:1", "${request.orderId}:2")) bad()
        if (request.clientOrderId.isBlank() || request.clientOrderId.length > 64) bad()
        if (request.market != environment.market || request.currency != environment.currency) bad()
        if (request.exchange !in exchanges.getValue(request.market)) bad()
        request.instrumentType?.let { if (!instrumentType.matches(it)) bad() }
        val symbolShape = when (request.market) { Market.DOMESTIC -> domestic; Market.OVERSEAS -> overseas; Market.CRYPTO -> CryptoQuotes.PAIR }
        if (!symbolShape.matches(request.symbol)) bad()
        // Stocks: whole shares, prices to 4 decimals. Coins: up to 8 decimals for both (C-6); more is refused, never cut.
        val scale = if (request.market == Market.CRYPTO) CryptoTrading.SCALE else 0
        val priceScale = if (request.market == Market.CRYPTO) CryptoTrading.SCALE else 4
        if (byAmount(request)) {
            // C-2: a crypto market buy names only the KRW to spend.
            val amount = request.orderAmount ?: bad()
            if (request.quantity.signum() != 0 || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > CryptoTrading.SCALE || !fitsColumn(amount)) bad()
        } else {
            if (request.orderAmount != null) bad()
            if (request.quantity.signum() <= 0 || request.quantity.stripTrailingZeros().scale() > scale || !fitsColumn(request.quantity)) bad()
        }
        when (request.orderType) {
            OrderType.LIMIT -> {
                val price = request.price ?: bad()
                if (price.signum() <= 0 || price.stripTrailingZeros().scale() > priceScale || !fitsColumn(price)) bad()
            }
            OrderType.MARKET -> if (request.price != null) bad()
        }
    }

    /** A crypto market buy is by amount (C-2); every other order names a quantity. */
    fun byAmount(request: BrokerOrderRequest): Boolean =
        request.market == Market.CRYPTO && request.orderType == OrderType.MARKET && request.side == Side.BUY

    /**
     * At most [MAX_INTEGER_DIGITS] digits before the point (the columns allow 22). Checked before any arithmetic:
     * `1E+300000000` is short JSON but `setScale`/`toPlainString` on it would take minutes and gigabytes (보안 점검 S-16).
     */
    private fun fitsColumn(value: BigDecimal): Boolean = value.precision() - value.scale() <= MAX_INTEGER_DIGITS

    private const val MAX_INTEGER_DIGITS = 16

    /** SHA-256 of the fields that make the order; the same key with other content is a conflict (06 4-1). */
    fun hash(request: BrokerOrderRequest): String {
        val parts = listOf(request.orderId, request.clientOrderId, request.accountId, request.environment, request.market, request.exchange,
            request.symbol, request.side, request.orderType, request.quantity.stripTrailingZeros().toPlainString(),
            request.price?.stripTrailingZeros()?.toPlainString())
        // The amount and the instrument type (B5) join the text only when present, so every earlier order keeps its hash.
        val text = (parts + listOfNotNull(request.orderAmount?.stripTrailingZeros()?.toPlainString(), request.instrumentType)).joinToString("|")
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** The market's own date (KRX in Seoul, US in New York, coins in Seoul: C-7), the key for end-of-day work. */
    fun tradeDate(market: Market, at: Instant): LocalDate = market.dateOf(at)

    fun quantityOf(value: BigDecimal): BigDecimal = value.stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
}
