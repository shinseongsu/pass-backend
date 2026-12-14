package com.pass.admin.presentation

import com.pass.admin.application.AdminRefusal
import com.pass.admin.application.CommandOutcome
import com.pass.support.internalapi.InternalAuthFilter
import jakarta.servlet.http.HttpServletRequest

/** Who acts: the operator the gateway checked and signed (`X-Pass-User-Id`), and their masked IP (02 6.1.2). */
data class Operator(val id: String, val ipMasked: String)

object Operators {
    const val IP_MASKED_HEADER = "X-Pass-Client-Ip-Masked"
    private val uuid = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    fun of(request: HttpServletRequest): Operator {
        val id = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?
            ?: throw AdminRefusal(401, "UNAUTHENTICATED", "운영자 로그인이 필요해요.")
        return Operator(id, request.getHeader(IP_MASKED_HEADER)?.takeIf { it.length <= MAX_IP } ?: "unknown")
    }

    /** IDs that go into another server's path: UUIDs only. */
    fun id(value: String): String = value.takeIf(uuid::matches) ?: throw AdminRefusal.invalid("ID_INVALID")

    fun oneOf(value: String, allowed: Set<String>, code: String): String = value.takeIf { it in allowed } ?: throw AdminRefusal.invalid(code)

    /** The answer to every action: its audit operation ID, the result and the target's own answer. */
    fun answer(outcome: CommandOutcome) = linkedMapOf("operationId" to outcome.operationId, "result" to outcome.result.name, "answer" to outcome.answer)

    private const val MAX_IP = 45
}
