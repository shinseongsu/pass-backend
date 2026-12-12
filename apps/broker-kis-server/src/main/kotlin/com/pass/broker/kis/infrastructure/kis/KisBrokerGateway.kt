package com.pass.broker.kis.infrastructure.kis

import com.pass.broker.kis.application.BrokerFailure
import com.pass.broker.kis.application.BrokerGateway
import com.pass.broker.kis.domain.AccountBinding
import com.pass.client.kis.KisBalanceClient
import com.pass.client.kis.KisCredentialResolver
import com.pass.client.kis.KisFailure
import com.pass.client.kis.KisQuoteClient
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.core.Currency
import com.pass.core.InvestEnvironment
import java.time.Clock
import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.core.Broker
import org.springframework.stereotype.Component

@Component
class KisBrokerGateway(
    private val credentials: KisCredentialResolver,
    private val balances: KisBalanceClient,
    private val quotes: KisQuoteClient,
    private val clock: Clock,
) : BrokerGateway {
    override val broker: Broker = Broker.KIS

    override fun balance(binding: AccountBinding): BalanceSnapshot = try {
        KisBalanceMapper.snapshot(balances.fetch(binding.environment, credentials.resolve(binding.environment)))
    } catch (failure: KisFailure) {
        // KIS failure kinds share their names with the broker contract codes.
        throw BrokerFailure(BrokerErrorCode.valueOf(failure.kind.name), failure.detail, failure.brokerCode)
    }

    override fun quote(environment: InvestEnvironment, exchange: String?, symbol: String): BrokerQuote = try {
        val quote = quotes.fetch(environment, credentials.resolve(environment), exchange, symbol)
        BrokerQuote(environment.id, broker, if (environment.us) "OVERSEAS" else "DOMESTIC", exchange, symbol,
            if (environment.us) Currency.USD else Currency.KRW, quote.price, quote.base, quote.open, quote.high, quote.low,
            quote.volume, clock.instant())
    } catch (failure: KisFailure) {
        throw BrokerFailure(BrokerErrorCode.valueOf(failure.kind.name), QUOTE_DETAIL, failure.brokerCode)
    }

    private companion object {
        // KIS failure sentences talk about account queries; a quote failure gets its own fixed sentence.
        const val QUOTE_DETAIL = "증권사에서 현재가를 받지 못했습니다. 잠시 후 다시 시도해 주세요."
    }
}
