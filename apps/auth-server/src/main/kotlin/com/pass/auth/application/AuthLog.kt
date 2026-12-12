package com.pass.auth.application

import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.slf4j.event.Level

/** auth log events (02-입구-인증-관리.md 11장, 09 11장). Never logs passwords, tokens or full emails. */
object AuthLog {
    private val log = LoggerFactory.getLogger("auth")

    fun event(event: String, result: String, level: Level = Level.INFO, vararg fields: Pair<String, Any?>) {
        var builder = log.atLevel(level).field("event", event).field("result", result)
        fields.forEach { (key, value) -> builder = builder.field(key, value) }
        builder.log(event)
    }
}
