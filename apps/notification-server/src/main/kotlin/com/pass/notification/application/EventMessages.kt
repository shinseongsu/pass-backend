package com.pass.notification.application

import com.pass.contracts.event.AccountCorporateActionPayload
import com.pass.contracts.event.BrokerExecutionPayload
import com.pass.contracts.event.BrokerHealthPayload
import com.pass.contracts.event.DataAlertPayload
import com.pass.contracts.event.DataTopics
import com.pass.contracts.event.EventEnvelope
import com.pass.contracts.event.ExecutionNotice
import com.pass.contracts.event.RiskAlertPayload
import com.pass.contracts.event.TradeOrderPayload
import com.pass.notification.application.port.InstrumentNames
import com.pass.notification.domain.Audience
import com.pass.notification.domain.Messages
import com.pass.notification.domain.OutgoingMessage
import com.pass.notification.domain.RightsMessages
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
            filledText(p, names.name(p.exchange, p.symbol), quantity, price), e.eventId, TOPIC_EXECUTION, e.occurredAt, e.traceId)
    }

    private fun filledText(p: BrokerExecutionPayload, name: String?, quantity: java.math.BigDecimal, price: java.math.BigDecimal): String {
        val label = Messages.label(p.symbol, name)
        return if (p.market == "CRYPTO") Messages.filledCoin(label, p.symbol, quantity, p.side, price, p.currency)
        else Messages.filled(label, quantity, p.side, price, p.currency)
    }

    fun order(e: EventEnvelope<*>, p: TradeOrderPayload, names: InstrumentNames = InstrumentNames.NONE): OutgoingMessage? {
        if (p.status != "REJECTED" && p.status != "UNKNOWN") return null
        // trade's own refusals (the kill switch) carry only a kind, no code: the kind is the reason then.
        // trade sends KRX for every domestic order; an older event without the code is looked up as KRX when domestic.
        val exchange = p.exchangeCode ?: "KRX".takeIf { p.market == "DOMESTIC" }
        val label = Messages.label(p.symbol, exchange?.let { names.name(it, p.symbol) })
        return if (p.status == "REJECTED") {
            OutgoingMessage("order:${p.orderId}:REJECTED", Audience.USER, p.userId, TemplateCode.ORDER_REJECTED, Severity.WARN,
                Messages.rejected(label, p.side, p.rejectCode ?: p.rejectKind), e.eventId, TOPIC_ORDER, e.occurredAt, e.traceId)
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

    /**
     * Flink `data.alert` (08 7.1) → operators. One message per state change: the key names the alert and its version, so a
     * resent record is dropped and a new FIRING after a RESOLVED is a new message.
     */
    fun dataAlert(e: EventEnvelope<*>, p: DataAlertPayload): OutgoingMessage {
        val firing = p.state == "FIRING"
        val severity = when { !firing -> Severity.INFO; p.severity == "CRITICAL" -> Severity.CRIT; p.severity == "WARNING" -> Severity.WARN; else -> Severity.INFO }
        return OutgoingMessage("data:${p.dedupeKey}:${e.aggregateVersion}".take(160), Audience.OPERATOR, null, TemplateCode.DATA_ALERT, severity,
            Messages.dataAlert(firing, p.alertType, p.message), e.eventId, TOPIC_DATA_ALERT, e.occurredAt, e.traceId)
    }

    /** 09 4.2-2: one line per step of a dividend or split in the user's own account; the dedupe key is the fact. */
    fun corporateAction(e: EventEnvelope<*>, p: AccountCorporateActionPayload, names: InstrumentNames = InstrumentNames.NONE): OutgoingMessage? {
        val label = Messages.label(p.symbol, (p.exchange ?: "KRX".takeIf { p.market == "DOMESTIC" })?.let { names.name(it, p.symbol) })
        val (template, text) = when (p.kind) {
            "DIVIDEND_ENTITLED" -> TemplateCode.CA_DIVIDEND to RightsMessages.entitled(label, p.quantityBefore, p.netAmount, p.currency, p.payDate)
            "DIVIDEND_PAID" -> TemplateCode.CA_DIVIDEND to RightsMessages.paid(label, p.netAmount ?: return null, p.taxAmount, p.currency)
            "SPLIT_ADJUSTED" -> TemplateCode.CA_SPLIT to RightsMessages.split(label, p.actionType == "REVERSE_SPLIT", p.quantityBefore,
                p.quantityAfter, p.fractionCash, p.currency)
            else -> return null
        }
        return OutgoingMessage("ca:${p.actionId}:${p.accountId}:${p.kind}".take(160), Audience.USER, p.userId, template, Severity.INFO, text,
            e.eventId, TOPIC_ACCOUNT, e.occurredAt, e.traceId)
    }

    const val TOPIC_ACCOUNT = "broker.account"
    const val TOPIC_EXECUTION = "broker.execution"
    const val TOPIC_ORDER = "trade.order-event"
    const val TOPIC_RISK = "risk.alert"
    const val TOPIC_HEALTH = "broker.health"
    const val TOPIC_DATA_ALERT = DataTopics.ALERT
}
