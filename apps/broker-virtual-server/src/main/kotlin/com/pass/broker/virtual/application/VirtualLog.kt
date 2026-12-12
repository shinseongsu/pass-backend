package com.pass.broker.virtual.application

import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * Log events of 09 11장 with allowed fields only: IDs (UUIDs), symbols, codes and amounts. Never names, e-mails or tokens.
 * Lives in application so services never import infrastructure (아키텍처 점검 C-10).
 */
@Component
class VirtualLog {
    private val log = LoggerFactory.getLogger("broker.virtual")

    fun info(event: String, vararg fields: Pair<String, Any?>) = write(false, event, fields)

    fun warn(event: String, vararg fields: Pair<String, Any?>) = write(true, event, fields)

    /** Something a person must look at (원장 대사 불일치). */
    fun error(event: String, vararg fields: Pair<String, Any?>) = write(null, event, fields)

    private fun write(warn: Boolean?, event: String, fields: Array<out Pair<String, Any?>>) {
        var builder = when (warn) { null -> log.atError(); true -> log.atWarn(); false -> log.atInfo() }.field("event", event)
        fields.forEach { (key, value) -> if (value != null) builder = builder.field(key, value) }
        builder.log(event)
    }
}
