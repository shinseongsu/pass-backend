package com.pass.notification.application

import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 07 B11 log events (`notification.received` … `notification.masked`) with allowed fields only: IDs, codes, channel, result.
 * The message text never goes to the log (it can hold a user's order details).
 */
@Component
class NotificationLog {
    private val log = LoggerFactory.getLogger("notification")

    fun info(event: String, vararg fields: Pair<String, Any?>) = write(false, event, fields)

    fun warn(event: String, vararg fields: Pair<String, Any?>) = write(true, event, fields)

    private fun write(warn: Boolean, event: String, fields: Array<out Pair<String, Any?>>) {
        var builder = (if (warn) log.atWarn() else log.atInfo()).field("event", event)
        fields.forEach { (key, value) -> if (value != null) builder = builder.field(key, value) }
        builder.log(event)
    }
}
