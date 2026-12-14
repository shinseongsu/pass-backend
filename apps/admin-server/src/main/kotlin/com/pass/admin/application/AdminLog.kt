package com.pass.admin.application

import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import org.springframework.stereotype.Component

/**
 * 02 11장 admin log events (`admin.action.requested` …). Fields are IDs, action names and codes only: never the OTP,
 * the operator's reason text or a target's whole answer.
 */
@Component
class AdminLog {
    private val log = LoggerFactory.getLogger("admin")

    fun info(event: String, result: String, vararg fields: Pair<String, Any?>) = write(Level.INFO, event, result, fields)

    fun warn(event: String, result: String, vararg fields: Pair<String, Any?>) = write(Level.WARN, event, result, fields)

    fun error(event: String, result: String, vararg fields: Pair<String, Any?>) = write(Level.ERROR, event, result, fields)

    private fun write(level: Level, event: String, result: String, fields: Array<out Pair<String, Any?>>) {
        var builder = log.atLevel(level).field("event", event).field("result", result)
        fields.forEach { (key, value) -> if (value != null) builder = builder.field(key, value) }
        builder.log(event)
    }
}
