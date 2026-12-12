package com.pass.broker.fake.presentation

import com.pass.broker.fake.application.FakeBrokerState
import com.pass.broker.fake.domain.FakeAccount
import com.pass.broker.fake.domain.FakeHolding
import com.pass.broker.fake.domain.Scenario
import com.pass.broker.fake.domain.ScenarioName
import com.pass.core.InvestEnvironment
import java.math.BigDecimal
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Test control API (06-증권사-연결.md 12-1). Listens on 127.0.0.1 only; the fake server is never deployed. */
@RestController
@RequestMapping("/internal/v1/admin/fake")
class FakeAdminController(private val state: FakeBrokerState) {
    data class ScenarioMatch(val path: String)
    data class ScenarioRequest(val name: ScenarioName, val match: ScenarioMatch, val times: Int = 1, val delayMs: Long = 0, val msgCd: String = "FAKE0001")
    data class HoldingRequest(
        val symbol: String, val name: String, val exchange: String, val quantity: BigDecimal, val availableQuantity: BigDecimal? = null,
        val averagePrice: BigDecimal, val currentPrice: BigDecimal, val priceChangeRate: BigDecimal? = null,
    )
    data class AccountRequest(val environment: String, val cash: BigDecimal? = null, val holdings: List<HoldingRequest> = emptyList())

    @PostMapping("/reset")
    fun reset(): ResponseEntity<Any> = state.reset().let { ResponseEntity.noContent().build() }

    @PostMapping("/scenarios")
    fun arm(@RequestBody request: ScenarioRequest): ResponseEntity<Any> = guarded {
        state.arm(Scenario(request.name, request.match.path, request.times, request.delayMs, request.msgCd))
        ResponseEntity.noContent().build()
    }

    @DeleteMapping("/scenarios")
    fun disarm(): ResponseEntity<Any> = state.disarmAll().let { ResponseEntity.noContent().build() }

    @PostMapping("/accounts")
    fun replaceAccount(@RequestBody request: AccountRequest): ResponseEntity<Any> = guarded {
        val environment = InvestEnvironment.fromId(request.environment)?.takeIf { it.brokerPaper }
            ?: return@guarded ResponseEntity.badRequest().body(mapOf("code" to "INVALID_ENVIRONMENT"))
        val holdings = request.holdings.map {
            FakeHolding(it.symbol, it.name, it.exchange, it.quantity, it.availableQuantity ?: it.quantity,
                it.averagePrice, it.currentPrice, it.priceChangeRate)
        }
        state.replaceAccount(environment, FakeAccount(request.cash, holdings))
        ResponseEntity.noContent().build()
    }

    // How many calls the fake broker actually received, per path. Used to prove nothing was sent twice.
    @GetMapping("/requests")
    fun requests(): Map<String, Int> = state.requestCounts()

    private fun guarded(block: () -> ResponseEntity<Any>): ResponseEntity<Any> = try {
        block()
    } catch (exception: IllegalArgumentException) {
        ResponseEntity.badRequest().body(mapOf("code" to "INVALID_REQUEST", "message" to exception.message))
    }
}
