package com.pass.notification

import com.pass.contracts.ContractExamples
import com.pass.contracts.event.AccountCorporateActionPayload
import com.pass.notification.application.EventMessages
import com.pass.notification.domain.Audience
import com.pass.notification.domain.RightsMessages
import com.pass.notification.domain.TemplateCode
import com.pass.support.kafka.EventReader
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import tools.jackson.databind.json.JsonMapper

/** 09 4.2-2 계약(받는 쪽): the shared `broker.account.corporate-action` example becomes the user's dividend sentence. */
class RightsMessagesTests {
    private val reader = EventReader(JsonMapper.builder().findAndAddModules().build())

    @Test
    fun `a paid dividend is the user's sentence with net and withheld tax, never the account`() {
        val read = reader.read(ContractExamples.event("broker.account.corporate-action", 1), "broker.account")
        val payload = read.envelope.payload as AccountCorporateActionPayload
        val message = EventMessages.corporateAction(read.envelope, payload)!!
        assertEquals(Audience.USER, message.audience)
        assertEquals(payload.userId, message.userId)
        assertEquals(TemplateCode.CA_DIVIDEND, message.template)
        assertEquals("005930 배당금 3,060원 입금 (세금 550원 원천징수)", message.text)
        assertEquals("ca:${payload.actionId}:${payload.accountId}:DIVIDEND_PAID", message.dedupeKey)
        assert(!message.text.contains(payload.accountId))
        assertNull(EventMessages.corporateAction(read.envelope, payload.copy(kind = "SOMETHING_ELSE")))
    }

    @Test
    fun `entitlement and splits read as plain sentences`() {
        assertEquals("삼성전자(005930) 배당 받을 권리가 생겼어요 (10주) · 4월 20일에 3,060원 입금 예정",
            RightsMessages.entitled("삼성전자(005930)", BigDecimal("10"), BigDecimal("3060"), "KRW", LocalDate.of(2027, 4, 20)))
        assertEquals("AAPL 배당 받을 권리가 생겼어요 (7주) · 지급일이 정해지면 1.55달러 입금돼요",
            RightsMessages.entitled("AAPL", BigDecimal("7"), BigDecimal("1.55"), "USD", null))
        assertEquals("035720 주식병합 반영: 7주 → 1주 · 1주 미만 60,000원 입금",
            RightsMessages.split("035720", true, BigDecimal("7"), BigDecimal("1"), BigDecimal("60000"), "KRW"))
        assertEquals("000660 주식분할 반영: 10주 → 500주", RightsMessages.split("000660", false, BigDecimal("10"), BigDecimal("500"), BigDecimal.ZERO, "KRW"))
    }
}
