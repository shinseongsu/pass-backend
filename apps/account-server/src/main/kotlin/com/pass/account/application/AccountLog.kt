package com.pass.account.application

import com.pass.support.logging.field
import com.pass.core.InvestEnvironment
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * Allow-listed account log fields, written as structured key/value pairs (01-공통-인프라.md 11.1).
 * KIS call details are logged by broker-kis-server under the same traceId.
 */
@Component
class AccountLog {
    private val logger = LoggerFactory.getLogger("account.audit")

    fun event(requestId: String, env: InvestEnvironment?, event: String, result: String, page: Int? = null, code: String? = null, brokerCode: String? = null) {
        val fields = linkedMapOf<String, Any?>(
            "environment" to env?.id, "broker" to "KIS", "target" to BROKER_TARGET,
            "event" to event, "result" to result, "page" to page, "errorClass" to code,
            "brokerCode" to brokerCode?.takeIf { it.matches(Regex("[A-Z0-9]{8}")) },
            // Inside a request Micrometer already put traceId in MDC; `field` then leaves this one out.
            "traceId" to requestId,
        )
        val builder = if (result == "failed") logger.atError() else logger.atInfo()
        fields.forEach { (key, value) -> if (value != null) builder.field(key, value) }
        builder.log(event)
    }

    companion object {
        const val BROKER_TARGET = "broker-kis-server"
    }
}
