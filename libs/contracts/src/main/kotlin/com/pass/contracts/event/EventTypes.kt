package com.pass.contracts.event

/**
 * One registered event kind (01-공통-인프라.md 3.5 "등록부"). [versioned] = false: `aggregateVersion` is not a per-aggregate
 * counter (security events, quotes), so receivers filter by `eventId` only and never drop "older" versions.
 */
data class EventType(val eventType: String, val schemaVersion: Int, val topic: String, val payload: Class<*>, val versioned: Boolean)

/**
 * Every `(eventType, schemaVersion)` a server may send or read. A receiver sends an unknown pair to the DLQ without
 * retrying (01 7.4); a sender refuses to send one. Types that nobody sends yet (e.g. `instrument.price-limit.upserted`)
 * are not listed.
 */
object EventTypes {
    val all: List<EventType> = buildList {
        SecurityEventType.entries.forEach { add(EventType(it.eventType, 1, AuthTopics.SECURITY, AuthSecurityPayload::class.java, versioned = false)) }
        UserEventType.entries.forEach { add(EventType(it.eventType, 1, AuthTopics.USER, AuthUserPayload::class.java, versioned = true)) }
        add(EventType(InstrumentEventTypes.INSTRUMENT_UPSERTED, 1, InstrumentTopics.UPDATED, InstrumentPayload::class.java, versioned = true))
        add(EventType(InstrumentEventTypes.TICK_RULE_REPLACED, 1, InstrumentTopics.UPDATED, TickRulePayload::class.java, versioned = true))
        add(EventType(InstrumentEventTypes.CALENDAR_UPSERTED, 1, InstrumentTopics.UPDATED, CalendarPayload::class.java, versioned = true))
        add(EventType(InstrumentEventTypes.FX_UPDATED, 1, InstrumentTopics.UPDATED, FxPayload::class.java, versioned = true))
        add(EventType(QuoteEventTypes.BROKER_TRADE, 1, QuoteTopics.BROKER_QUOTE, BrokerQuotePayload::class.java, versioned = false))
        add(EventType(QuoteEventTypes.BROKER_ORDERBOOK, 1, QuoteTopics.BROKER_QUOTE, BrokerQuotePayload::class.java, versioned = false))
        add(EventType(QuoteEventTypes.BROKER_HEALTH_CHANGED, 1, QuoteTopics.BROKER_HEALTH, BrokerHealthPayload::class.java, versioned = true))
        add(EventType(QuoteEventTypes.MARKET_QUOTE_UPDATED, 1, QuoteTopics.MARKET_QUOTE, MarketQuotePayload::class.java, versioned = false))
        ExecutionNotice.entries.forEach { add(EventType(it.eventType, 1, ExecutionTopics.EXECUTION, BrokerExecutionPayload::class.java, versioned = true)) }
        add(EventType(AccountEventTypes.RESET, 1, AccountTopics.ACCOUNT, AccountResetPayload::class.java, versioned = true))
        add(EventType(AccountEventTypes.CORPORATE_ACTION, 1, AccountTopics.ACCOUNT, AccountCorporateActionPayload::class.java, versioned = false))
        add(EventType(CorporateActionEventTypes.SCHEDULE, 1, CorporateActionTopics.SCHEDULE, CorporateActionSchedulePayload::class.java,
            versioned = true))
        TradeOrderEventType.entries.forEach { add(EventType(it.eventType, 1, TradeTopics.ORDER_EVENT, TradeOrderPayload::class.java, versioned = true)) }
        add(EventType(RiskEventTypes.KILL_SWITCH_CHANGED, 1, RiskTopics.KILL_SWITCH, KillSwitchPayload::class.java, versioned = true))
        add(EventType(RiskEventTypes.ALERT_RAISED, 1, RiskTopics.ALERT, RiskAlertPayload::class.java, versioned = false))
        add(EventType(AdminEventTypes.REQUESTED, 1, AdminTopics.AUDIT, AdminAuditPayload::class.java, versioned = true))
        add(EventType(AdminEventTypes.COMPLETED, 1, AdminTopics.AUDIT, AdminAuditPayload::class.java, versioned = true))
        add(EventType(DataEventTypes.ALERT_FIRED, 1, DataTopics.ALERT, DataAlertPayload::class.java, versioned = true))
        add(EventType(DataEventTypes.ALERT_RESOLVED, 1, DataTopics.ALERT, DataAlertPayload::class.java, versioned = true))
    }

    private val byKey = all.associateBy { it.eventType to it.schemaVersion }

    init {
        require(byKey.size == all.size) { "an (eventType, schemaVersion) pair is registered twice" }
    }

    fun find(eventType: String?, schemaVersion: Int?): EventType? =
        if (eventType == null || schemaVersion == null) null else byKey[eventType to schemaVersion]
}
