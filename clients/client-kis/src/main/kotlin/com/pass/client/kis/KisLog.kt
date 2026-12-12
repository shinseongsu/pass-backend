package com.pass.client.kis

import com.pass.support.logging.field
import com.pass.core.InvestEnvironment
import org.slf4j.LoggerFactory

/**
 * Allow-listed KIS call log (01-공통-인프라.md 11.1). Never add query strings, headers, credentials, raw JSON,
 * account numbers or KIS message text. traceId comes from MDC.
 */
class KisLog {
    private val logger = LoggerFactory.getLogger("broker.kis")

    fun call(env: InvestEnvironment, endpoint: KisEndpoint, event: String, result: String, page: Int? = null, errorClass: String? = null, brokerCode: String? = null) {
        val builder = if (result == "failed") logger.atError() else logger.atInfo()
        val fields = linkedMapOf<String, Any?>(
            "environment" to env.id, "broker" to "KIS", "apiId" to endpoint.apiId, "trId" to endpoint.trId(env),
            "target" to endpoint.path, "event" to event, "result" to result, "page" to page, "errorClass" to errorClass,
            "brokerCode" to brokerCode?.takeIf { it.matches(Regex("[A-Z0-9]{8}")) },
        )
        fields.forEach { (key, value) -> if (value != null) builder.field(key, value) }
        builder.log(event)
    }

    /**
     * WebSocket connection and subscription events (AGENTS.md 5장: 연결·해제·재시도·오류). Not one line per tick.
     * [target] is the WebSocket address without query; [trKey] is a public symbol code, never the HTS ID.
     */
    fun realtime(env: InvestEnvironment, event: String, result: String, trId: String? = null, trKey: String? = null,
                 reason: String? = null, count: Int? = null, target: String? = null, brokerCode: String? = null) {
        val builder = when (result) { "failed" -> logger.atError(); "retry", "dropped" -> logger.atWarn(); else -> logger.atInfo() }
        val fields = linkedMapOf<String, Any?>(
            "environment" to env.id, "broker" to "KIS", "apiId" to trId?.let { KisRealtimeTr.of(it)?.apiId }, "trId" to trId,
            "symbol" to trKey?.take(16), "target" to target, "event" to event, "result" to result, "reason" to reason, "count" to count,
            "brokerCode" to brokerCode?.takeIf { it.matches(Regex("[A-Z0-9]{8}")) },
        )
        fields.forEach { (key, value) -> if (value != null) builder.field(key, value) }
        builder.log(event)
    }
}
