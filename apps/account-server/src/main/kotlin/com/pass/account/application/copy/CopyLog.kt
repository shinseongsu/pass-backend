package com.pass.account.application.copy

import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * Copy log events of 03 11장 (`account.event.*`, `account.copy.*`, `account.reconcile.*`, `account.compare`) with allowed
 * fields only: internal IDs, codes, counts, field names. Never amounts per user, names, e-mails or tokens.
 */
@Component
class CopyLog {
    private val log = LoggerFactory.getLogger("account.copy")

    fun info(event: String, vararg fields: Pair<String, Any?>) = write(false, event, fields)

    fun warn(event: String, vararg fields: Pair<String, Any?>) = write(true, event, fields)

    private fun write(warn: Boolean, event: String, fields: Array<out Pair<String, Any?>>) {
        var builder = (if (warn) log.atWarn() else log.atInfo()).field("event", event)
        fields.forEach { (key, value) -> if (value != null) builder = builder.field(key, value) }
        builder.log(event)
    }
}
