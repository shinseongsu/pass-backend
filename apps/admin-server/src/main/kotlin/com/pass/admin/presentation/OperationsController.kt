package com.pass.admin.presentation

import com.pass.admin.application.AdminCommand
import com.pass.admin.application.AdminCommandService
import com.pass.admin.application.port.AdminTargets
import com.pass.admin.domain.AdminAction
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

data class ReasonOnly(val reason: String = "")

data class LedgerCheckRun(val market: String = "", val reason: String = "")

data class HoldRelease(val reason: String = "", val otp: String? = null)

/**
 * 주문 운영 (02 6.3): orders with an unknown result and the virtual ledger's holds (09 9장), plus 장 시작 준비 (03 6.5).
 * "Ask again" only queries; nothing here sends an order. Lifting a hold needs the OTP and a matching ledger.
 */
@RestController
class OperationsController(private val commands: AdminCommandService, private val targets: AdminTargets) {
    @GetMapping("/admin/v1/orders/unknown")
    fun unknownOrders(): Any = targets.unknownOrders()

    @PostMapping("/admin/v1/orders/{orderId}/recheck")
    fun recheck(@PathVariable orderId: String, @RequestBody body: ReasonOnly, request: HttpServletRequest): Map<String, Any?> {
        val id = Operators.id(orderId)
        val command = command(request, AdminAction.ORDER_RECHECK, body.reason, id, mapOf("orderId" to id), null)
        return Operators.answer(commands.run(command) { targets.recheck(id) })
    }

    @GetMapping("/admin/v1/ledger/holds")
    fun holds(): Any = targets.ledgerHolds()

    @PostMapping("/admin/v1/ledger/checks")
    fun ledgerCheck(@RequestBody body: LedgerCheckRun, request: HttpServletRequest): Map<String, Any?> {
        val market = Operators.oneOf(body.market, setOf("DOMESTIC", "OVERSEAS", "CRYPTO"), "MARKET_INVALID")
        val command = command(request, AdminAction.LEDGER_CHECK_RUN, body.reason, market, mapOf("market" to market), null)
        return Operators.answer(commands.run(command) { targets.ledgerCheck(market) })
    }

    @PostMapping("/admin/v1/ledger/holds/{accountId}/release")
    fun releaseHold(@PathVariable accountId: String, @RequestBody body: HoldRelease, request: HttpServletRequest): Map<String, Any?> {
        val id = Operators.id(accountId)
        val command = command(request, AdminAction.LEDGER_HOLD_RELEASE, body.reason, id, mapOf("accountId" to id), body.otp)
        return Operators.answer(commands.run(command) { targets.releaseHold(id) })
    }

    @PostMapping("/admin/v1/instruments/premarket/{market}")
    fun premarket(@PathVariable market: String, @RequestBody body: ReasonOnly, request: HttpServletRequest): Map<String, Any?> {
        val name = Operators.oneOf(market, setOf("DOMESTIC", "US"), "MARKET_INVALID")
        val command = command(request, AdminAction.INSTRUMENT_RELOAD, body.reason, name, mapOf("market" to name), null)
        return Operators.answer(commands.run(command) { targets.premarket(name) })
    }

    private fun command(request: HttpServletRequest, action: AdminAction, reason: String, targetId: String, fields: Map<String, String>,
                        otp: String?): AdminCommand {
        val operator = Operators.of(request)
        return AdminCommand(action, operator.id, operator.ipMasked, reason, targetId, null, fields, otp)
    }
}
