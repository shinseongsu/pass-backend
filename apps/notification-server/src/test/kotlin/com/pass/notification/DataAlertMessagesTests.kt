package com.pass.notification

import com.pass.contracts.ContractExamples
import com.pass.contracts.event.DataAlertPayload
import com.pass.notification.application.EventMessages
import com.pass.notification.domain.Audience
import com.pass.notification.domain.Severity
import com.pass.notification.domain.TemplateCode
import com.pass.support.kafka.EventReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper

/** 08 7.1 → 07 B7: a Flink data alert is an operator message, one per state change of its key (계약: 받는 쪽). */
class DataAlertMessagesTests {
    private val reader = EventReader(JsonMapper.builder().findAndAddModules().build())
    private val example = ContractExamples.event("data.alert.fired", 1)

    @Test
    fun `a firing alert is a critical operator message with the job's sentence`() {
        val read = reader.read(example, "data.alert")
        val payload = read.envelope.payload as DataAlertPayload
        val message = EventMessages.dataAlert(read.envelope, payload)
        assertEquals(Audience.OPERATOR, message.audience)
        assertNull(message.userId)
        assertEquals(TemplateCode.DATA_ALERT, message.template)
        assertEquals(Severity.CRIT, message.severity)
        assertEquals("data:BROKER_QUALITY_DROP:VIRTUAL:1765681260123", message.dedupeKey)
        assertTrue(message.text.startsWith("[데이터 알림 발생] BROKER_QUALITY_DROP: VIRTUAL 증권사 주문 실패 급증"), message.text)
    }

    @Test
    fun `the resolution is a new message at information level`() {
        val resolved = example.replace("data.alert.fired", "data.alert.resolved").replace("\"FIRING\"", "\"RESOLVED\"")
            .replace("1765681260123", "1765681320456")
        val read = reader.read(resolved, "data.alert")
        val message = EventMessages.dataAlert(read.envelope, read.envelope.payload as DataAlertPayload)
        assertEquals(Severity.INFO, message.severity)
        assertEquals("data:BROKER_QUALITY_DROP:VIRTUAL:1765681320456", message.dedupeKey)
        assertTrue(message.text.startsWith("[데이터 알림 해결됨]"), message.text)
    }
}
