package com.pass.broker.virtual

import com.pass.broker.virtual.application.FillEngine
import com.pass.broker.virtual.domain.TradePrice
import com.pass.broker.virtual.infrastructure.kafka.MarketQuoteListener
import com.pass.contracts.ContractExamples
import com.pass.contracts.redis.OwnAccountQuoteUse
import com.pass.support.kafka.DeadLetters
import com.pass.support.kafka.EventReader
import kotlin.test.Test
import kotlin.test.assertEquals
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.kafka.core.KafkaTemplate
import tools.jackson.databind.json.JsonMapper

/**
 * 결정 B9 "체결 멈춤은 시험으로 확인": when the feed breaks, market marks quotes STALE (04 5.1). A STALE `market.quote` never
 * reaches the fill engine, so no order fills on an old price; LIVE ones do. (A price older than 10 s is refused again in
 * `FillRule`, DomainRulesTest.)
 */
class StaleQuoteNoFillTest {
    private val example = ContractExamples.event("market.quote.updated", 1)

    @Suppress("UNCHECKED_CAST")
    private fun run(vararg states: String): List<TradePrice> {
        val engine = mock(FillEngine::class.java)
        val kafka = mock(KafkaTemplate::class.java) as KafkaTemplate<String, String>
        val listener = MarketQuoteListener(EventReader(JsonMapper.builder().findAndAddModules().build()), engine,
            DeadLetters(kafka, MarketQuoteListener.GROUP), OwnAccountQuoteUse.DEFAULTS)
        val records = states.mapIndexed { i, state ->
            ConsumerRecord<String, String?>("market.quote", 0, i.toLong(), "DOMESTIC:005930",
                example.replace("\"state\": \"LIVE\"", "\"state\": \"$state\""))
        }
        listener.consume(records)
        val captor = ArgumentCaptor.forClass(List::class.java) as ArgumentCaptor<List<TradePrice>>
        verify(engine, times(1)).onTrades(captor.capture() ?: emptyList())
        return captor.value
    }

    @Test
    fun `STALE quotes give the fill engine nothing, LIVE quotes reach it`() {
        assertEquals(emptyList(), run("STALE", "STALE"))
        assertEquals(listOf("71900"), run("LIVE").map { it.price.toPlainString() })
        assertEquals(emptyList(), run("STALE"))
    }
}
