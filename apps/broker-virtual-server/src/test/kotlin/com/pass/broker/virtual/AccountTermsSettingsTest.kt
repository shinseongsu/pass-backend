package com.pass.broker.virtual

import com.pass.broker.virtual.domain.FeeSchedule
import com.pass.core.Side
import com.pass.broker.virtual.infrastructure.VirtualConfiguration
import com.pass.broker.virtual.infrastructure.VirtualProperties
import com.pass.core.Market
import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.io.ClassPathResource

/** The shipped application.yaml carries the decided account terms (결정 2026-12-10 B3·B5·B6, 09 8장 6번). */
class AccountTermsSettingsTest {
    private val properties: VirtualProperties = run {
        val environment = StandardEnvironment()
        YamlPropertySourceLoader().load("app", ClassPathResource("application.yaml"))
            .forEach(environment.propertySources::addLast)
        Binder.get(environment).bind("pass.broker-virtual", VirtualProperties::class.java).get()
    }

    private fun fee(market: Market, type: String) = properties.fees.getValue(market).getValue(type)

    @Test
    fun `opening cash and fees are the decided values and no longer provisional`() {
        assertFalse(properties.provisional)
        assertEquals(BigDecimal("10000000"), properties.openingCash[Market.DOMESTIC])
        assertEquals(BigDecimal("10000"), properties.openingCash[Market.OVERSEAS])
        assertEquals(BigDecimal("0.000140527"), fee(Market.DOMESTIC, "STOCK").commissionRate)
        assertEquals(BigDecimal("0.002"), fee(Market.DOMESTIC, "STOCK").sellTaxRate)
        assertEquals(BigDecimal("0.002"), fee(Market.OVERSEAS, "STOCK").commissionRate)
        assertEquals(BigDecimal("0.0000206"), fee(Market.OVERSEAS, "STOCK").sellTaxRate)
        assertEquals("IMMEDIATE", properties.settlement)
    }

    @Test
    fun `the coin account opens with 10 million won, pays 0_05 percent both ways and fills on Upbit only (19-d)`() {
        assertEquals(BigDecimal("10000000"), properties.openingCash[Market.CRYPTO])
        val coin = fee(Market.CRYPTO, "CRYPTO").let { FeeSchedule(it.commissionRate, it.sellTaxRate, 8) }
        // 5,000원 매수 수수료 2.5원: 주식처럼 원 미만을 버리면 2원이 되어 업비트와 어긋난다(기획 6-2)
        assertEquals(BigDecimal("2.50000000"), coin.fee(BigDecimal("5000"), "KRW"))
        assertEquals(BigDecimal("0E-8"), coin.tax(Side.SELL, BigDecimal("5000"), "KRW"))
        assertEquals(setOf("UPBIT"), properties.fillSources[Market.CRYPTO])
        assertEquals(BigDecimal("5000"), properties.minOrderAmount[Market.CRYPTO])
        assertEquals(true, properties.ownAccountQuoteSources["UPBIT"])
    }

    @Test
    fun `fees on a sale round down per currency`() {
        val kr = fee(Market.DOMESTIC, "STOCK").let { FeeSchedule(it.commissionRate, it.sellTaxRate) }
        // 1,000,000원 매도: 수수료 140.527 → 140원, 매도세 0.20% → 2,000원 (주식)
        assertEquals(BigDecimal("140"), kr.fee(BigDecimal("1000000"), "KRW"))
        assertEquals(BigDecimal("2000"), kr.tax(Side.SELL, BigDecimal("1000000"), "KRW"))
        val us = fee(Market.OVERSEAS, "STOCK").let { FeeSchedule(it.commissionRate, it.sellTaxRate) }
        // $1,000 매도: 수수료 0.2% → $2.00, SEC 0.00206% → $0.0206 → $0.02. 사는 쪽에는 SEC 없음
        assertEquals(BigDecimal("2.00"), us.fee(BigDecimal("1000"), "USD"))
        assertEquals(BigDecimal("0.02"), us.tax(Side.SELL, BigDecimal("1000"), "USD"))
        assertEquals(BigDecimal("0.00"), us.tax(Side.BUY, BigDecimal("1000"), "USD"))
    }

    @Test
    fun `domestic ETF and ETN sales pay no tax, unknown types pay the market default (B5)`() {
        val settings = VirtualConfiguration().virtualSettings(properties)
        val million = BigDecimal("1000000")
        for (type in listOf("ETF", "ETN")) {
            val etf = settings.fees(Market.DOMESTIC, type)
            assertEquals(BigDecimal("140"), etf.fee(million, "KRW"), type)
            assertEquals(BigDecimal("0"), etf.tax(Side.SELL, million, "KRW"), type)
        }
        // 유형을 모르는 주문(B5 전 주문, 조회 실패)과 표에 없는 유형은 주식 요율: 세금을 빼먹지 않는다
        assertEquals(BigDecimal("2000"), settings.fees(Market.DOMESTIC, null).tax(Side.SELL, million, "KRW"))
        assertEquals(BigDecimal("2000"), settings.fees(Market.DOMESTIC, "ELW").tax(Side.SELL, million, "KRW"))
        // 미국 ETF는 따로 줄이 없어 주식과 같은 SEC 수수료, 코인은 CRYPTO 줄
        assertEquals(BigDecimal("0.02"), settings.fees(Market.OVERSEAS, "ETF").tax(Side.SELL, BigDecimal("1000"), "USD"))
        assertEquals(BigDecimal("2.50000000"), settings.fees(Market.CRYPTO, "CRYPTO").fee(BigDecimal("5000"), "KRW"))
        assertEquals(BigDecimal("2.50000000"), settings.fees(Market.CRYPTO, null).fee(BigDecimal("5000"), "KRW"))
    }
}
