package com.pass.broker.kis.application

import com.pass.contracts.internal.broker.BarIntervals
import com.pass.contracts.internal.broker.BrokerBars
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.core.Currency
import com.pass.core.InvestEnvironment
import java.time.LocalDate
import java.time.format.DateTimeParseException
import org.springframework.stereotype.Service

/**
 * Daily bars for market-server (06 6-6 봉, 18단계 백테스트). Paper connection only, like current prices: DOMESTIC →
 * kr-demo, OVERSEAS → us-demo. KIS paper has no past minute bars (FHKST03010230·HHDFS76950200 모의 미지원), so `1m` is
 * refused. At most a year (366 days) a request.
 */
@Service
class BarQueryService(private val gateway: BrokerGateway, private val log: BrokerLog) {
    fun bars(market: String, symbol: String, exchange: String?, interval: String, from: String, to: String): BrokerBars {
        val environment = when (market) {
            "DOMESTIC" -> InvestEnvironment.KR_DEMO
            "OVERSEAS" -> InvestEnvironment.US_DEMO
            else -> null
        }
        val code = symbol.trim().uppercase()
        try {
            if (environment == null) throw BrokerFailure(BrokerErrorCode.INVALID_ENVIRONMENT)
            if (interval != BarIntervals.DAY) throw BrokerFailure(BrokerErrorCode.INTERVAL_NOT_SUPPORTED)
            val validSymbol = if (environment.us) code.matches(OVERSEAS_SYMBOL) else code.matches(DOMESTIC_SYMBOL)
            if (!validSymbol || (environment.us && exchange !in OVERSEAS_EXCHANGES)) throw BrokerFailure(BrokerErrorCode.INVALID_SYMBOL)
            val (start, end) = range(from, to)
            log.quote(environment, code, "broker.bars.start", "started")
            val bars = gateway.dailyBars(environment, exchange.takeIf { environment.us }, code, start, end)
            log.quote(environment, code, "broker.bars.complete", "success")
            return BrokerBars(gateway.broker, market, exchange.takeIf { environment.us }, code, interval,
                if (environment.us) Currency.USD else Currency.KRW, bars)
        } catch (exception: Exception) {
            val failure = exception as? BrokerFailure ?: BrokerFailure(BrokerErrorCode.INTERNAL_ERROR)
            log.quote(environment, code, "broker.bars.failed", "failed", failure.code.name, failure.brokerCode)
            throw failure
        }
    }

    private fun range(from: String, to: String): Pair<LocalDate, LocalDate> {
        val (start, end) = try { LocalDate.parse(from) to LocalDate.parse(to) } catch (_: DateTimeParseException) {
            throw BrokerFailure(BrokerErrorCode.INVALID_RANGE)
        }
        if (start.isAfter(end) || start.plusDays(MAX_DAYS).isBefore(end)) throw BrokerFailure(BrokerErrorCode.INVALID_RANGE)
        return start to end
    }

    private companion object {
        const val MAX_DAYS = 366L
        val DOMESTIC_SYMBOL = Regex("Q?[0-9A-Z]{6}")
        val OVERSEAS_SYMBOL = Regex("[A-Z0-9.\\-]{1,16}")
        val OVERSEAS_EXCHANGES = setOf("NAS", "NYS", "AMS")
    }
}
