package com.pass.trade.application

import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/** Log events of 05 11장 with allowed fields only: IDs, codes, statuses and amounts. No account numbers or tokens. */
@Component
class TradeLog {
    private val log = LoggerFactory.getLogger("trade")

    fun info(event: String, vararg fields: Pair<String, Any?>) = write(Level.INFO, event, fields)

    fun warn(event: String, vararg fields: Pair<String, Any?>) = write(Level.WARN, event, fields)

    fun error(event: String, vararg fields: Pair<String, Any?>) = write(Level.ERROR, event, fields)

    private enum class Level { INFO, WARN, ERROR }

    private fun write(level: Level, event: String, fields: Array<out Pair<String, Any?>>) {
        var builder = when (level) {
            Level.INFO -> log.atInfo()
            Level.WARN -> log.atWarn()
            Level.ERROR -> log.atError()
        }.field("event", event)
        fields.forEach { (key, value) -> if (value != null) builder = builder.field(key, value) }
        builder.log(event)
    }
}
