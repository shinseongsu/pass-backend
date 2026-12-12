package com.pass.notification.application

import com.pass.contracts.event.BrokerExecutionPayload
import com.pass.contracts.event.BrokerHealthPayload
import com.pass.contracts.event.EventEnvelope
import com.pass.contracts.event.ExecutionNotice
import com.pass.contracts.event.RiskAlertPayload
import com.pass.contracts.event.TradeOrderPayload
import com.pass.notification.application.port.InstrumentNames
import com.pass.notification.domain.Audience
import com.pass.notification.domain.Messages
import com.pass.notification.domain.OutgoingMessage
import com.pass.notification.domain.Severity
import com.pass.notification.domain.TemplateCode

/**
 * 07 B7 표: which events become which message. Returns null for events that send nothing (other order states, a fill without
 * its owner, a health event that did not change the state). Dedupe keys name the fact, not the Kafka record.
 * User messages name the instrument "삼성전자(005930)" through [InstrumentNames] (결정 A4), asked only when a message is made.
 */
object EventMessages {
    fun execution(e: EventEnvelope<*>, p: BrokerExecutionPayload, names: InstrumentNames = InstrumentNames.NONE): OutgoingMessage? {
        if (p.noticeType != ExecutionNotice.FILL) return null
        val user = p.userId ?: return null
        val orderId = p.orderId ?: return null
        val no = p.executionNo ?: return null
        val quantity = p.fillQuantity ?: return null
        val price = p.fillPrice ?: return null
        return OutgoingMessage("exec:$orderId:$no".take(160), Audience.USER, user, TemplateCode.EXECUTION_FILLED, Severity.INFO,
            Messages.filled(Messages.label(p.symbol, names.name(p.exchange, p.symbol)), quantity, p.side, price, p.currency), e.eventId, TOPIC_EXECUTION, e.occurredAt, e.traceId)
    }

    fun order(e: EventEnvelope<*>, p: TradeOrderPayload, names: InstrumentNames = InstrumentNames.NONE): OutgoingMessage? {
        if (p.status != "REJECTED" && p.status != "UNKNOWN") return null
        // trade sends KRX for every domestic order; an older event without the code is looked up as KRX when domestic.
        val exchange = p.exchangeCode ?: "KRX".takeIf { p.market == "DOMESTIC" }
        val label = Messages.label(p.symbol, exchange?.let { names.name(it, p.symbol) })
        return if (p.status == "REJECTED") {
            OutgoingMessage("order:${p.orderId}:REJECTED", Audience.USER, p.userId, TemplateCode.ORDER_REJECTED, Severity.WARN,
                Messages.rejected(label, p.side, p.rejectCode), e.eventId, TOPIC_ORDER, e.occurredAt, e.traceId)
        } else {
            OutgoingMessage("order:${p.orderId}:UNKNOWN", Audience.USER, p.userId, TemplateCode.ORDER_UNKNOWN, Severity.WARN,
                Messages.unknown(label, p.side, p.orderId), e.eventId, TOPIC_ORDER, e.occurredAt, e.traceId)
        }
    }

    fun riskAlert(e: EventEnvelope<*>, p: RiskAlertPayload) = OutgoingMessage("risk:${e.eventId}", Audience.OPERATOR, null,
        TemplateCode.RISK_ALERT, if (p.severity == "CRITICAL" || p.killSwitchTurnedOn) Severity.CRIT else Severity.WARN,
        Messages.riskAlert(p.alertType, p.message, p.killSwitchTurnedOn), e.eventId, TOPIC_RISK, e.occurredAt, e.traceId)

    /** Call only after [com.pass.notification.application.port.HealthStates.changed] said the state moved. */
    fun health(e: EventEnvelope<*>, p: BrokerHealthPayload) = OutgoingMessage("health:${e.aggregateId}:${e.aggregateVersion}".take(160),
        Audience.OPERATOR, null, TemplateCode.BROKER_HEALTH, if (p.status == "UP") Severity.INFO else Severity.CRIT,
        Messages.brokerHealth(p.broker, p.environment, p.component, p.status), e.eventId, TOPIC_HEALTH, e.occurredAt, e.traceId)

    const val TOPIC_EXECUTION = "broker.execution"
    const val TOPIC_ORDER = "trade.order-event"
    const val TOPIC_RISK = "risk.alert"
    const val TOPIC_HEALTH = "broker.health"
}
