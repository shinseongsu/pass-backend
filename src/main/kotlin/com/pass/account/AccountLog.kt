package com.pass.account

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

@Component
class AccountLog(private val mapper: JsonMapper) {
    private val logger = LoggerFactory.getLogger("account.audit")
    fun event(requestId: String, env: InvestEnvironment?, stage: String, outcome: String, page: Int? = null, code: String? = null, brokerCode: String? = null) {
        // Allowlist only. No query strings, headers, credentials, raw JSON, account numbers or exception messages.
        val entry = mapOf("time" to Instant.now().toString(), "level" to if (outcome == "failed") "error" else "info",
            "module" to "account", "requestId" to requestId, "environment" to env?.id,
            "apiId" to if (stage.startsWith("token")) "인증-001" else env?.apiId,
            "trId" to env?.trId, "target" to if (stage.startsWith("token")) "/oauth2/tokenP" else env?.path,
            "stage" to stage, "outcome" to outcome, "page" to page, "code" to code,
            "brokerCode" to brokerCode?.takeIf { it.matches(Regex("[A-Z0-9]{8}")) })
        if (outcome == "failed") logger.error(mapper.writeValueAsString(entry)) else logger.info(mapper.writeValueAsString(entry))
    }
}
