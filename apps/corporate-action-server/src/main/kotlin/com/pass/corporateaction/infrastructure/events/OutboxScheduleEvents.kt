package com.pass.corporateaction.infrastructure.events

import com.pass.contracts.event.CorporateActionEventTypes
import com.pass.contracts.event.CorporateActionSchedulePayload
import com.pass.contracts.event.CorporateActionTopics
import com.pass.corporateaction.application.port.ScheduleEvents
import com.pass.corporateaction.domain.CorporateAction
import com.pass.support.kafka.OutboxWriter
import java.math.RoundingMode
import java.time.Clock
import org.springframework.stereotype.Component

/**
 * `corporate-action.schedule` (07 D8) through the outbox. Key = aggregate = the action ID (Debezium keys by `aggregate_id`;
 * 설계의 `<market>:<symbol>` 대신 — 한 종목의 여러 권리는 서로 순서가 필요 없고, 한 권리 안의 순서는 버전이 지킨다).
 */
@Component
class OutboxScheduleEvents(private val outbox: OutboxWriter, private val clock: Clock) : ScheduleEvents {
    override fun publish(action: CorporateAction, phase: String) {
        val from = action.ratioFrom
        val to = action.ratioTo
        val ratio = if (from != null && to != null && from.signum() > 0 && to.signum() > 0) CorporateActionSchedulePayload.Ratio(from, to) else null
        val now = clock.instant()
        val payload = CorporateActionSchedulePayload(action.id, phase, action.market.name, action.symbol, action.actionType.name, action.recordDate,
            action.exDate, action.exDateSource, action.effectiveDate, action.payDate, ratio,
            ratio?.let { it.from.divide(it.to, 10, RoundingMode.HALF_UP) }, ratio?.let { it.to.divide(it.from, 10, RoundingMode.HALF_UP) },
            action.cashPerShare, action.currency, action.actionType.priceJump, action.confirmed, action.status.name, action.source,
            action.sourceApiId, now)
        outbox.append(CorporateActionTopics.SCHEDULE, "corporate-action",
            outbox.envelope(CorporateActionEventTypes.SCHEDULE, action.id, action.version, payload, now))
    }
}
