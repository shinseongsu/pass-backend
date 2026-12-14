package com.pass.strategy.infrastructure.clients

import com.pass.contracts.internal.broker.VirtualAccountTerms
import com.pass.contracts.internal.instrument.InstrumentOrderRules
import com.pass.contracts.internal.market.MarketBars
import com.pass.core.Market
import com.pass.strategy.application.port.AccountTerms
import com.pass.strategy.application.port.BarSeries
import com.pass.strategy.application.port.BarsUnavailable
import com.pass.strategy.application.port.HistoricalBars
import com.pass.strategy.application.port.InstrumentTypes
import com.pass.strategy.domain.backtest.BacktestBar
import com.pass.strategy.domain.backtest.BacktestTerms
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import java.math.BigDecimal
import java.time.LocalDate
import org.slf4j.MDC

/** market `GET /internal/v1/market/bars` (04 6.3 과거 봉) signed as the user the backtest is for. */
class MarketBarsClient(private val market: InternalClient) : HistoricalBars {
    override fun bars(userId: String, market: Market, symbol: String, interval: String, from: LocalDate, to: LocalDate): BarSeries {
        val before = MDC.get(com.pass.support.internalapi.InternalClients.USER_ID_MDC_KEY)
        MDC.put(com.pass.support.internalapi.InternalClients.USER_ID_MDC_KEY, userId)
        val answer = try {
            this.market.get<MarketBars>("/internal/v1/market/bars/${market.name}/$symbol",
                mapOf("interval" to interval, "from" to from.toString(), "to" to to.toString()))
        } catch (failure: InternalCallFailure) {
            throw BarsUnavailable(if (failure.problem?.code == "SYMBOL_NOT_FOUND") "SYMBOL_NOT_FOUND" else "BARS_UNAVAILABLE")
        } catch (_: RuntimeException) {
            throw BarsUnavailable("BARS_UNAVAILABLE")
        } finally {
            if (before == null) MDC.remove(com.pass.support.internalapi.InternalClients.USER_ID_MDC_KEY)
            else MDC.put(com.pass.support.internalapi.InternalClients.USER_ID_MDC_KEY, before)
        }
        return BarSeries(answer.source, answer.attribution, answer.visibility, answer.currency,
            answer.bars.sortedBy { it.openAt }.map { BacktestBar(it.openAt, it.tradingDate, it.open, it.high, it.low, it.close) })
    }
}

/** broker-virtual `GET /internal/v1/broker/accounts/terms` (09 14장): the same numbers the virtual accounts use. */
class VirtualTermsClient(private val broker: InternalClient) : AccountTerms {
    override fun terms(market: Market, type: String?): BacktestTerms {
        val terms = broker.get<VirtualAccountTerms>("/internal/v1/broker/accounts/terms")
        val fees = type?.let { terms.feesByType[market]?.get(it) } ?: terms.fees[market] ?: error("no fees for $market")
        return BacktestTerms(BigDecimal(terms.openingCash[market] ?: error("no opening cash for $market")), BigDecimal(fees.commissionRate),
            BigDecimal(fees.sellTaxRate), BigDecimal(terms.marketOrderBufferRate), terms.minOrderAmount[market]?.let(::BigDecimal))
    }
}

/** instrument order-rules `type` (B5: 국내 ETF·ETN have no sell tax); any failure = null, the market's default rates. */
class InstrumentTypeClient(private val instrument: InternalClient) : InstrumentTypes {
    override fun typeOf(exchange: String, symbol: String): String? = try {
        instrument.get<InstrumentOrderRules>("/internal/v1/instruments/$exchange/$symbol/order-rules").type.takeIf { it.matches(Regex("[A-Z]{1,16}")) }
    } catch (_: RuntimeException) {
        null
    }
}
