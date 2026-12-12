package com.pass.market

import com.pass.contracts.ContractExamples
import com.pass.contracts.internal.InternalProblem
import com.pass.market.application.port.FeedFailureKind
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.domain.SymbolKey
import com.pass.market.infrastructure.broker.KisQuoteFeed
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalFailureKind
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper

// Receiving side of the broker quote contract (01 3.5, 아키텍처 점검 N-2) and failure classes (N-5).
class KisQuoteFeedTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private var failure: RuntimeException? = null
    private val client = object : InternalClient {
        override val target = "broker-kis-server"
        override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T {
            failure?.let { throw it }
            return mapper.readValue(ContractExamples.internal("broker-kis-server", "quote"), type)
        }
        override fun <T : Any> post(path: String, body: Any, type: Class<T>): T = error("unused")
    }
    private val key = SymbolKey.of("DOMESTIC", "005930")!!

    @Test
    fun `reads the shared example`() {
        val quote = KisQuoteFeed(client).fetch(key)
        assertEquals(BigDecimal("71200"), quote.price)
        assertEquals(BigDecimal("71500"), quote.prevClose)
        assertEquals("KIS_REST", quote.source)
    }

    @Test
    fun `only an unknown symbol is NOT_FOUND, a broker rejection is an unavailable source`() {
        fun kind(code: String): FeedFailureKind {
            failure = InternalCallFailure(InternalFailureKind.FAILED, "broker-kis-server", 502, InternalProblem("about:blank", "x", 502, null, code, null, null))
            return assertThrows<QuoteFeedFailure> { KisQuoteFeed(client).fetch(key) }.kind
        }
        assertEquals(FeedFailureKind.NOT_FOUND, kind("INVALID_SYMBOL"))
        assertEquals(FeedFailureKind.UNAVAILABLE, kind("BROKER_REJECTED"))
        assertEquals(FeedFailureKind.UNAVAILABLE, kind("RATE_LIMITED"))
        failure = IllegalStateException("unreadable body")
        assertEquals(FeedFailureKind.UNAVAILABLE, assertThrows<QuoteFeedFailure> { KisQuoteFeed(client).fetch(key) }.kind)
    }
}
