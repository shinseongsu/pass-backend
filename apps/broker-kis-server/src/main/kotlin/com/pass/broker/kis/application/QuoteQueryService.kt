package com.pass.broker.kis.application

import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.core.InvestEnvironment
import org.springframework.stereotype.Service

/**
 * Current price for market-server (06-증권사-연결.md 6-6). Paper connection only: DOMESTIC → kr-demo,
 * OVERSEAS → us-demo. Live keys stay off (6-12), so there is no way to ask for a live environment here.
 */
@Service
class QuoteQueryService(private val gateway: BrokerGateway, private val log: BrokerLog) {
    fun quote(market: String, symbol: String, exchange: String?): BrokerQuote {
        val environment = when (market) {
            "DOMESTIC" -> InvestEnvironment.KR_DEMO
            "OVERSEAS" -> InvestEnvironment.US_DEMO
            else -> null
        }
        val code = symbol.trim().uppercase()
        try {
            if (environment == null) throw BrokerFailure(BrokerErrorCode.INVALID_ENVIRONMENT)
            val validSymbol = if (environment.us) code.matches(OVERSEAS_SYMBOL) else code.matches(DOMESTIC_SYMBOL)
            if (!validSymbol || (environment.us && exchange !in OVERSEAS_EXCHANGES)) throw BrokerFailure(BrokerErrorCode.INVALID_SYMBOL)
            log.quote(environment, code, "broker.quote.start", "started")
            val quote = gateway.quote(environment, exchange.takeIf { environment.us }, code)
            log.quote(environment, code, "broker.quote.complete", "success")
            return quote
        } catch (exception: Exception) {
            val failure = exception as? BrokerFailure ?: BrokerFailure(BrokerErrorCode.INTERNAL_ERROR)
            log.quote(environment, code, "broker.quote.failed", "failed", failure.code.name, failure.brokerCode)
            throw failure
        }
    }

    private companion object {
        // kis-docs v1_국내주식-008 FID_INPUT_ISCD: 6-digit code, ETN with a leading Q.
        val DOMESTIC_SYMBOL = Regex("Q?[0-9A-Z]{6}")
        val OVERSEAS_SYMBOL = Regex("[A-Z0-9.\\-]{1,16}")
        // kis-docs v1_해외주식-009 EXCD: US exchanges only (정규장만, 04 사용자 결정 5).
        val OVERSEAS_EXCHANGES = setOf("NAS", "NYS", "AMS")
    }
}
