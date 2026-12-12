package com.pass.broker.fake.application

import com.pass.broker.fake.domain.FakeAccount
import com.pass.broker.fake.domain.Scenario
import com.pass.core.InvestEnvironment
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service

/** In-memory state of the fake broker: accounts, issued tokens, armed scenarios and received requests. */
@Service
class FakeBrokerState(@Value("\${pass.fake.page-size:20}") val pageSize: Int) {
    private class Armed(val scenario: Scenario, val remaining: AtomicInteger)

    private val accounts = ConcurrentHashMap<InvestEnvironment, FakeAccount>()
    private val tokens = ConcurrentHashMap.newKeySet<String>()
    private val approvals = ConcurrentHashMap.newKeySet<String>()
    private val armed = mutableListOf<Armed>()
    private val requests = ConcurrentHashMap<String, AtomicInteger>()

    init {
        require(pageSize in 1..100) { "pass.fake.page-size must be 1..100" }
        reset()
    }

    @Synchronized
    fun reset() {
        accounts.clear()
        accounts.putAll(FakeSeed.accounts())
        tokens.clear()
        approvals.clear()
        armed.clear()
        requests.clear()
    }

    // Only paper accounts exist in the fake broker.
    fun account(environment: InvestEnvironment): FakeAccount? = if (!environment.brokerPaper) null else accounts[environment]

    fun replaceAccount(environment: InvestEnvironment, account: FakeAccount) {
        require(environment.brokerPaper) { "the fake broker has paper accounts only" }
        accounts[environment] = account
    }

    fun issueToken(): String = "fake-token-${UUID.randomUUID()}".also(tokens::add)

    fun isValidToken(token: String): Boolean = token in tokens

    fun issueApproval(): String = "fake-approval-${UUID.randomUUID()}".also(approvals::add)

    fun isValidApproval(key: String): Boolean = key in approvals

    @Synchronized
    fun arm(scenario: Scenario) {
        armed += Armed(scenario, AtomicInteger(scenario.times))
    }

    @Synchronized
    fun disarmAll() = armed.clear()

    /** Returns the first armed scenario for [path] and uses up one of its remaining times. */
    @Synchronized
    fun take(path: String): Scenario? {
        val match = armed.firstOrNull { it.scenario.path == path } ?: return null
        if (match.remaining.decrementAndGet() <= 0) armed.remove(match)
        return match.scenario
    }

    fun record(path: String) {
        requests.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
    }

    fun requestCounts(): Map<String, Int> = requests.mapValues { it.value.get() }.toSortedMap()
}
