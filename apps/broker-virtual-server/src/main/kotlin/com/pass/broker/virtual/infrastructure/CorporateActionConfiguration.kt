package com.pass.broker.virtual.infrastructure

import com.pass.broker.virtual.application.CorporateActionSettings
import com.pass.broker.virtual.domain.DividendTax
import com.pass.core.Market
import java.math.BigDecimal
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** `pass.broker-virtual.corporate-action.*` (09 4.2-2): withholding per market. Rates are settings, not code. */
@ConfigurationProperties("pass.broker-virtual.corporate-action")
data class CorporateActionProperties(val dividendTax: Map<Market, Tax> = emptyMap()) {
    data class Tax(val rate: BigDecimal = BigDecimal.ZERO, val localRate: BigDecimal = BigDecimal.ZERO, val unit: BigDecimal = BigDecimal.ONE)
}

@Configuration
@EnableConfigurationProperties(CorporateActionProperties::class)
class CorporateActionConfiguration {
    @Bean
    fun corporateActionSettings(p: CorporateActionProperties) =
        CorporateActionSettings(p.dividendTax.mapValues { (_, t) -> DividendTax(t.rate, t.localRate, t.unit) })
}
