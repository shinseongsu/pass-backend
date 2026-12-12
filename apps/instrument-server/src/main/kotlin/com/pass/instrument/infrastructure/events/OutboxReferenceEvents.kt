package com.pass.instrument.infrastructure.events

import com.pass.contracts.event.CalendarPayload
import com.pass.contracts.event.FxPayload
import com.pass.contracts.event.InstrumentEventTypes
import com.pass.contracts.event.InstrumentPayload
import com.pass.contracts.event.InstrumentTopics
import com.pass.instrument.application.port.AfterCommit
import com.pass.instrument.application.port.ReferenceEvents
import com.pass.support.kafka.OutboxWriter
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

/** `instrument.updated` through the outbox: key `{kind}:{key}`, version = the row's version (03 7.3). */
@Component
class OutboxReferenceEvents(private val outbox: OutboxWriter) : ReferenceEvents {
    override fun instrument(payload: InstrumentPayload, version: Long) = write(
        "instrument", InstrumentTopics.instrumentKey(payload.exchange, payload.symbol), InstrumentEventTypes.INSTRUMENT_UPSERTED, version, payload)

    override fun calendar(payload: CalendarPayload, version: Long) = write(
        "calendar", InstrumentTopics.calendarKey(payload.market, payload.tradeDate), InstrumentEventTypes.CALENDAR_UPSERTED, version, payload)

    override fun fx(payload: FxPayload, version: Long) = write(
        "fx", InstrumentTopics.fxKey(payload.pair), InstrumentEventTypes.FX_UPDATED, version, payload)

    private fun write(aggregateType: String, key: String, type: String, version: Long, payload: Any) {
        outbox.append(InstrumentTopics.UPDATED, aggregateType, outbox.envelope(type, key, version, payload))
    }
}

@Component
class TransactionAfterCommit : AfterCommit {
    override fun run(action: () -> Unit) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return action()
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() = action()
        })
    }
}
