package com.pass.broker.kis.application

import com.pass.support.logging.field
import com.pass.core.InvestEnvironment
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/** Allow-listed broker request log. KIS call details are logged by client-kis (`broker.kis`). */
@Component
class BrokerLog {
    private val logger = LoggerFactory.getLogger("broker.audit")

    fun event(environment: InvestEnvironment?, accountId: String, event: String, result: String, errorClass: String? = null, brokerCode: String? = null) {
        val builder = if (result == "failed") logger.atError() else logger.atInfo()
        val fields = linkedMapOf<String, Any?>(
            "environment" to environment?.id, "broker" to "KIS", "accountId" to accountId.take(36), "event" to event,
            "result" to result, "errorClass" to errorClass, "brokerCode" to brokerCode?.takeIf { it.matches(Regex("[A-Z0-9]{8}")) },
        )
        fields.forEach { (key, value) -> if (value != null) builder.field(key, value) }
        builder.log(event)
    }

    /** Quote calls: no account, the symbol is public data. */
    fun quote(environment: InvestEnvironment?, symbol: String, event: String, result: String, errorClass: String? = null, brokerCode: String? = null) {
        val builder = if (result == "failed") logger.atWarn() else logger.atDebug()
        val fields = linkedMapOf<String, Any?>(
            "environment" to environment?.id, "broker" to "KIS", "symbol" to symbol.take(16), "event" to event, "result" to result,
            "errorClass" to errorClass, "brokerCode" to brokerCode?.takeIf { it.matches(Regex("[A-Z0-9]{8}")) },
        )
        fields.forEach { (key, value) -> if (value != null) builder.field(key, value) }
        builder.log(event)
    }
}
