package com.pass.contracts

// Loads the fixed JSON examples that both the sending and the receiving server test against (01-공통-인프라.md 3.5).
object ContractExamples {
    /** Every event example under `events/<eventType>/v<N>.json`. Add a line when adding an example file. */
    val events: List<Pair<String, Int>> = listOf(
        "auth.security.login-succeeded" to 1, "auth.user.activated" to 1,
        "instrument.instrument.upserted" to 1, "instrument.tick-rule.replaced" to 1, "instrument.calendar.upserted" to 1,
        "instrument.fx.updated" to 1, "broker.quote.trade" to 1, "broker.quote.orderbook" to 1, "broker.health.changed" to 1,
        "market.quote.updated" to 1, "broker.execution.fill" to 1, "trade.order.filled" to 1, "risk.kill-switch.changed" to 1,
        "risk.alert.raised" to 1, "broker.account.reset" to 1, "admin.audit.completed" to 1, "broker.account.corporate-action" to 1,
        "corporate-action.schedule" to 1, "data.alert.fired" to 1,
    )

    fun internal(server: String, name: String): String =
        requireNotNull(javaClass.getResource("/internal/$server/$name.json")) { "missing contract example $server/$name" }.readText()

    fun event(eventType: String, schemaVersion: Int): String =
        requireNotNull(javaClass.getResource("/events/$eventType/v$schemaVersion.json")) { "missing event example $eventType v$schemaVersion" }.readText()
}
