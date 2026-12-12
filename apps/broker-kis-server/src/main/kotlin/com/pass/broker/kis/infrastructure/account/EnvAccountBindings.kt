package com.pass.broker.kis.infrastructure.account

import com.pass.support.logging.field
import com.pass.broker.kis.application.AccountBindings
import com.pass.broker.kis.domain.AccountBinding
import com.pass.client.kis.KisCredentialResolver
import com.pass.client.kis.KisFailure
import com.pass.core.Currency
import com.pass.core.InvestEnvironment
import com.pass.core.Market
import com.pass.core.UuidV7
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component

/**
 * The one KIS paper account from .env, served for kr-demo and us-demo under one internal accountId
 * (`pass.broker.kis.account-id`: KIS_ACCOUNT_ID, or the fixed local value in application-local.yml).
 * The ID is not secret. If neither is set, a new ID is made at start-up and a warning is logged.
 */
@Component
class EnvAccountBindings(settings: Environment, private val credentials: KisCredentialResolver) : AccountBindings {
    private val log = LoggerFactory.getLogger(EnvAccountBindings::class.java)
    private val accountId: String = configuredId(settings.getProperty("pass.broker.kis.account-id"))

    override fun all(): List<AccountBinding> = listOf(
        binding(InvestEnvironment.KR_DEMO, Market.DOMESTIC, Currency.KRW),
        binding(InvestEnvironment.US_DEMO, Market.OVERSEAS, Currency.USD),
    )

    private fun binding(environment: InvestEnvironment, market: Market, currency: Currency): AccountBinding {
        val ready = try { credentials.resolve(environment); true } catch (_: KisFailure) { false }
        return AccountBinding(accountId, environment, market, currency, ready)
    }

    private fun configuredId(value: String?): String {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isNotEmpty()) {
            val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull()
            check(parsed != null && parsed.toString() == trimmed.lowercase()) { "pass.broker.kis.account-id (KIS_ACCOUNT_ID) must be a UUID" }
            return parsed.toString()
        }
        log.atWarn().field("event", "env.missing").field("name", "KIS_ACCOUNT_ID")
            .field("result", "generated").log("env.missing")
        return UuidV7.next().toString()
    }
}
