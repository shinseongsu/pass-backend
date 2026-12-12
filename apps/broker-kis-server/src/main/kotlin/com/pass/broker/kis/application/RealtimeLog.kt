package com.pass.broker.kis.application

import com.pass.broker.kis.domain.RealtimeItem
import com.pass.support.logging.field
import org.slf4j.LoggerFactory

/** Allow-listed realtime subscription log (06 11장). Changes only, never one line per tick. Symbols are public codes. */
class RealtimeLog {
    private val logger = LoggerFactory.getLogger("broker.realtime")

    fun subscription(item: RealtimeItem, event: String, reason: String?) {
        val builder = if (reason == null) logger.atInfo() else logger.atWarn()
        builder.field("event", event).field("result", if (reason == null) "ok" else "failed").field("broker", "KIS")
            .field("market", item.market.name).field("symbol", item.symbol).field("channel", item.channel.name)
        if (item.exchange != null) builder.field("exchange", item.exchange)
        if (reason != null) builder.field("reason", reason)
        builder.log(event)
    }

    fun state(event: String, result: String, count: Int? = null, reason: String? = null) {
        val builder = if (result == "failed") logger.atWarn() else logger.atInfo()
        builder.field("event", event).field("result", result).field("broker", "KIS")
        if (count != null) builder.field("count", count)
        if (reason != null) builder.field("reason", reason)
        builder.log(event)
    }
}
