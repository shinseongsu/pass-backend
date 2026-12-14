package com.pass.broker.virtual.presentation

import com.pass.broker.virtual.application.AccountService
import com.pass.broker.virtual.application.BalanceService
import com.pass.broker.virtual.application.LedgerReconciler
import com.pass.broker.virtual.application.LedgerRun
import com.pass.core.Market
import com.pass.broker.virtual.application.OrderService
import com.pass.broker.virtual.application.ResetAccountService
import com.pass.contracts.internal.broker.AccountResetResult
import com.pass.broker.virtual.application.VirtualRequestRefused
import com.pass.broker.virtual.application.VirtualSettings
import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.contracts.internal.broker.VirtualAccountTerms
import com.pass.broker.virtual.domain.FeeSchedule
import com.pass.contracts.internal.broker.VirtualOrdersResponse
import com.pass.contracts.internal.broker.BrokerAccountsResponse
import com.pass.contracts.internal.broker.BrokerCancelRequest
import com.pass.contracts.internal.broker.BrokerOrderRequest
import com.pass.contracts.internal.broker.BrokerOrderResult
import com.pass.contracts.internal.broker.BrokerOrderState
import com.pass.contracts.internal.InternalProblem
import com.pass.core.Broker
import com.pass.core.InvestEnvironment
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.internalapi.InternalProblems
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.http.converter.HttpMessageNotReadableException

/**
 * Internal API (09 6.2, 06 6장 모양). The user is the signed `X-Pass-User-Id` from the caller, never a query value, so a
 * caller cannot name someone else's account. Orders ← trade-server only; accounts ← account, trade, risk (application.yaml).
 */
@RestController
@RequestMapping("/internal/v1/broker")
class BrokerVirtualController(
    private val accounts: AccountService,
    private val balances: BalanceService,
    private val orders: OrderService,
    private val settings: VirtualSettings,
    private val reconciler: LedgerReconciler,
    private val resets: ResetAccountService,
) {
    @GetMapping("/health")
    fun health() = mapOf("broker" to Broker.VIRTUAL.name, "status" to "UP")

    @GetMapping("/accounts")
    fun accounts(request: HttpServletRequest): BrokerAccountsResponse =
        view(accounts.accountsOf(user(request) ?: throw VirtualRequestRefused(400, "USER_REQUIRED")))

    /**
     * The same list without opening missing accounts (보안 L-27). account-server's copy calls this with the user ID of a Kafka
     * event or a ledger row, so a forged event can never open an account with opening cash. Allow list: account-server only.
     */
    @GetMapping("/accounts/existing")
    fun existing(request: HttpServletRequest): BrokerAccountsResponse =
        view(accounts.existingOf(user(request) ?: throw VirtualRequestRefused(400, "USER_REQUIRED")))

    private fun view(list: List<com.pass.broker.virtual.domain.VirtualAccount>) = BrokerAccountsResponse(Broker.VIRTUAL, list.filter { it.open }.map {
        BrokerAccountView(it.accountId, Broker.VIRTUAL, InvestEnvironment.virtualFor(it.market).id, it.market, it.currency, orderEnabled = true,
            generation = it.generation, openedAt = it.openedAt)
    })

    /** The numbers behind virtual accounts, so the screen can label undecided ones "임시값" (09 14장). */
    @GetMapping("/accounts/terms")
    fun terms(): VirtualAccountTerms {
        fun view(fee: FeeSchedule) = VirtualAccountTerms.Fees(fee.commissionRate.toPlainString(), fee.sellTaxRate.toPlainString())
        // `fees` = each market's default type (older readers), `feesByType` = every row (B5: 국내 ETF·ETN 매도세 0).
        return VirtualAccountTerms(settings.provisional, settings.openingCash.mapValues { it.value.toPlainString() },
            settings.fees.keys.associateWith { view(settings.fees(it, null)) },
            settings.settlement, settings.marketOrderBufferRate.toPlainString(), settings.minOrderAmount.mapValues { it.value.toPlainString() },
            settings.fees.mapValues { (_, types) -> types.mapValues { view(it.value) } })
    }

    @GetMapping("/accounts/{accountId}/balance")
    fun balance(@PathVariable accountId: String, request: HttpServletRequest): BalanceSnapshot = balances.balance(user(request), accountId)

    @GetMapping("/accounts/{accountId}/orders")
    fun orders(@PathVariable accountId: String, @RequestParam(defaultValue = "50") limit: Int, request: HttpServletRequest) =
        VirtualOrdersResponse(balances.orders(user(request), accountId, limit).map(OrderViews::of))

    /** One order of the account (결정 C3): account-server's check of old open copy lines. 404 `ORDER_NOT_FOUND` when absent. */
    @GetMapping("/accounts/{accountId}/orders/{orderId}")
    fun order(@PathVariable accountId: String, @PathVariable orderId: String, request: HttpServletRequest) =
        OrderViews.of(balances.order(user(request), accountId, orderId))

    /** 계좌 초기화 (결정 B4, 09 4.2-1): account-server only (application.yaml), for the signed user's own account. */
    @PostMapping("/accounts/{accountId}/reset")
    fun reset(@PathVariable accountId: String, request: HttpServletRequest): AccountResetResult = resets.reset(user(request), accountId)

    @PostMapping("/orders")
    fun place(@RequestBody body: BrokerOrderRequest, request: HttpServletRequest): BrokerOrderResult = orders.place(user(request), body)

    @PostMapping("/orders/cancel")
    fun cancel(@RequestBody body: BrokerCancelRequest, request: HttpServletRequest): BrokerOrderResult = orders.cancel(user(request), body)

    @GetMapping("/orders/by-request/{brokerRequestId}")
    fun byRequest(@PathVariable brokerRequestId: String, request: HttpServletRequest): BrokerOrderState =
        orders.state(user(request), brokerRequestId)

    /** 원장 대사 now (09 9장), admin only (application.yaml). */
    @PostMapping("/admin/ledger-check")
    fun ledgerCheck(@RequestParam market: Market): LedgerRun = reconciler.run(market)

    /** Accounts whose new orders are stopped by a ledger difference (12단계 관리자 화면), admin only. */
    @GetMapping("/admin/holds")
    fun holds(): Map<String, Any> = mapOf("holds" to reconciler.holds())

    /** Lifts one account's hold only if its ledger matches again now (409 `LEDGER_STILL_MISMATCHED` otherwise), admin only. */
    @PostMapping("/admin/accounts/{accountId}/release-hold")
    fun releaseHold(@PathVariable accountId: String) = reconciler.release(accountId)

    @ExceptionHandler(VirtualRequestRefused::class)
    fun refused(failure: VirtualRequestRefused): ResponseEntity<InternalProblem> = InternalProblems.response(failure.status, failure.code)

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(): ResponseEntity<InternalProblem> = InternalProblems.response(400, "INVALID_REQUEST")

    private fun user(request: HttpServletRequest) = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?
}
