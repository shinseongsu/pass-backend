package com.pass.corporateaction.application

import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/** Log events of 07 D11 (`ca.*`) with IDs, symbols, codes and counts only. Never the DART key or the User-Agent. */
@Component
class CaLog {
    private val log = LoggerFactory.getLogger("corporate.action")

    fun info(event: String, vararg fields: Pair<String, Any?>) = write(false, event, fields)

    fun warn(event: String, vararg fields: Pair<String, Any?>) = write(true, event, fields)

    private fun write(warn: Boolean, event: String, fields: Array<out Pair<String, Any?>>) {
        var builder = (if (warn) log.atWarn() else log.atInfo()).field("event", event)
        fields.forEach { (key, value) -> if (value != null) builder = builder.field(key, value) }
        builder.log(event)
    }
}
