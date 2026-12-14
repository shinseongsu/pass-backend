package com.pass.risk.application

import com.pass.contracts.internal.risk.RiskCheckRequest
import com.pass.contracts.internal.risk.RiskCheckResult
import com.pass.contracts.internal.risk.RiskDecision
import com.pass.contracts.internal.risk.RiskRejectCodes
import com.pass.contracts.internal.trade.StrategySources
import com.pass.core.InvestEnvironment
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.core.UuidV7
import com.pass.risk.application.port.AccountSnapshots
import com.pass.risk.application.port.CheckStore
import com.pass.risk.application.port.KillSwitchStore
import com.pass.risk.application.port.QuoteReader
import com.pass.risk.application.port.ReferenceData
import com.pass.risk.application.port.ReservationStore
import com.pass.risk.application.port.UsageStore
import com.pass.risk.domain.CheckFacts
import com.pass.risk.domain.LimitReservation
import com.pass.risk.domain.OrderFacts
import com.pass.risk.domain.RiskCheckRecord
import com.pass.risk.domain.RiskRules
import com.pass.risk.domain.StrategyUsage
import com.pass.risk.domain.UsageFacts
import com.pass.risk.domain.UsageKey
import com.pass.support.logging.TraceIds
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

/**
 * `POST /internal/v1/risk/checks` (05 6-7, 6-8). Redis and instrument are read before the transaction to keep lock time
 * short; inside it the kill switch is read `FOR SHARE` and the account's usage rows are locked `FOR UPDATE`, so checks of
 * one account line up and a limit can never be passed by two orders at once. One `orderId` = one decision.
 */
@Service
class RiskCheckService(
    private val quotes: QuoteReader,
    private val accounts: AccountSnapshots,
    private val reference: ReferenceData,
    private val limits: LimitService,
    private val settings: RiskSettings,
    private val killSwitches: KillSwitchStore,
    private val usage: UsageStore,
    private val reservations: ReservationStore,
    private val checks: CheckStore,
    private val transactions: TransactionTemplate,
    private val mapper: JsonMapper,
    private val log: RiskLog,
    private val clock: Clock,
) {
    fun check(signedUser: String?, request: RiskCheckRequest): RiskCheckResult {
        val user = signedUser ?: throw RiskRequestRefused(400, "USER_REQUIRED")
        if (request.userId != user) throw RiskRequestRefused(400, "USER_MISMATCH")
        RiskRequestCheck.check(request)
        stored(user, request.orderId)?.let { return it }
        val environment = InvestEnvironment.fromId(request.environment)
        if (environment == null || !environment.orderAllowed) {
            log.error("order.live.blocked", "orderId" to request.orderId, "environment" to request.environment, "where" to "risk")
            return record(user, request, RiskRejectCodes.LIVE_ENV_FORBIDDEN, null, mapOf("environment" to request.environment))
        }
        RiskRequestCheck.matches(request, environment)
        val gathered = gather(user, request)
        transactions.execute { usage.prepare(gathered.keys, user) }
        return try {
            transactions.execute { decide(user, request, gathered) }!!
        } catch (_: DataIntegrityViolationException) {
            stored(user, request.orderId) ?: throw RiskRequestRefused(409, "CHECK_IN_PROGRESS")
        }
    }

    /** Everything outside the database, read once per check. */
    private class Gathered(val facts: (Boolean, UsageFacts, StrategyUsage?) -> CheckFacts, val inputs: Map<String, Any?>, val tradeDate: LocalDate,
                           val keys: List<UsageKey>, val limits: com.pass.risk.domain.RiskLimits, val accountAsOf: java.time.Instant?)

    private fun gather(user: String, request: RiskCheckRequest): Gathered {
        val now = clock.instant()
        val limit = limits.effective(user, request.market)
        // Coins trade around the clock (C-3): no session check, the quote-age check stops orders during exchange upkeep.
        val requireSession = settings.requireRegularSession && !request.market.continuous
        val session = if (requireSession) reference.sessionOpen(request.market) else true
        val quote = quotes.latest(request.market, request.exchange, request.symbol)
        val fx = if (request.currency == "KRW") BigDecimal.ONE else reference.usdKrw()
        val instrument = reference.instrument(request.exchange, request.symbol)
        // 11·12번 need the account only for buys (05 6-7); a sell never waits on account-server.
        val account = if (request.side == Side.BUY) accounts.current(user, request.accountId, fx) else null
        val order = OrderFacts(request.environment, request.side, request.orderType, request.quantity, request.price, request.currency,
            request.orderAmount)
        val inputs = mapOf("quotePrice" to quote?.price?.toPlainString(), "quoteState" to quote?.state,
            "quoteVerifiedAt" to quote?.verifiedAt?.toString(), "fxToKrw" to fx?.toPlainString(), "sessionOpen" to session,
            "instrument" to instrument.toString(), "limits" to limit, "checkedAt" to now.toString(),
            "accountAsOf" to account?.asOf?.toString(), "accountStale" to account?.stale, "dailyPnlKrw" to account?.dailyPnlKrw?.toPlainString(),
            "totalAssetKrw" to account?.totalKrw?.toPlainString())
        return Gathered({ killOn, used, strategy -> CheckFacts(order, killOn, session, quote, fx, used, limit, now, requireSession, instrument,
            account, request.symbol, strategy) },
            inputs, tradeDate(request.market, now), usageKeys(request, tradeDate(request.market, now)), limit, account?.asOf)
    }

    private fun decide(user: String, request: RiskCheckRequest, gathered: Gathered): RiskCheckResult {
        val strategy = request.source.startsWith("strategy:")
        val killOn = killSwitches.shared(listOf("GLOBAL", "STRATEGIES")).any { it.on && (it.scope == "GLOBAL" || strategy) }
        val keys = gathered.keys
        val rows = usage.lock(keys)
        val all = rows.first { it.key.scope == "ALL" }
        // 13번 is counted under the account's row lock, so two identical clicks cannot both see "one fewer".
        val window = gathered.limits.abnormalRepeatWindowSeconds
        val same = reservations.countSame(request.accountId, request.symbol, request.side.name, request.quantity,
            clock.instant().minusSeconds(window))
        // 12번 adds this symbol's buys the snapshot does not show yet, counted under the same row lock as 13번.
        val pending = gathered.accountAsOf?.let { reservations.pendingBuyKrw(request.accountId, request.symbol, it) } ?: BigDecimal.ZERO
        // 6-7 STRATEGY 줄 (11단계): the strategy's own row, locked with ALL above, now part of the decision.
        val strategyRow = rows.firstOrNull { it.key.scope.startsWith("STRATEGY:") }
        val strategyUsage = strategyRow?.let { StrategyUsage(settings.strategyLimits, it.orderCount, it.buyAmountKrw) }
        val facts = gathered.facts(killOn, UsageFacts(all.orderCount, all.buyAmountKrw, same, pending), strategyUsage)
        val refusal = RiskRules.refusal(facts)
        val amount = facts.quote?.let { RiskRules.amountKrw(facts.order, it.price, facts.fxToKrw, facts.limits) }
        val inputs = gathered.inputs + mapOf("usedOrderCount" to all.orderCount, "usedBuyAmountKrw" to all.buyAmountKrw.toPlainString(),
            "sameOrdersInWindow" to same, "pendingBuyKrw" to pending.toPlainString(),
            "strategyOrderCount" to strategyUsage?.orderCount, "strategyBuyAmountKrw" to strategyUsage?.buyAmountKrw?.toPlainString())
        if (refusal == null) {
            val held = amount!!
            reservations.insert(LimitReservation(request.orderId, user, request.accountId, gathered.tradeDate, keys.joinToString(",") { it.scope },
                request.symbol, request.side.name, if (request.side == Side.BUY) held else BigDecimal.ZERO, request.quantity,
                facts.fxToKrw.takeIf { request.currency != "KRW" }))
            rows.forEach { it.reserve(if (request.side == Side.BUY) held else BigDecimal.ZERO) }
        }
        return record(user, request, refusal, amount, inputs)
    }

    private fun record(user: String, request: RiskCheckRequest, refusal: String?, amount: BigDecimal?, inputs: Map<String, Any?>): RiskCheckResult {
        val decision = if (refusal == null) RiskDecision.APPROVED else RiskDecision.REJECTED
        val row = RiskCheckRecord(UuidV7.next().toString(), request.orderId, user, decision.name, refusal, amount,
            mapper.writeValueAsString(inputs), TraceIds.current())
        transactions.execute { checks.insert(row) }
        log.info("risk.check.decision", "orderId" to request.orderId, "accountId" to request.accountId, "market" to request.market.name,
            "result" to decision.name, "code" to refusal, "source" to request.source)
        return RiskCheckResult(decision, row.id, amount.takeIf { refusal == null }, refusal, refusal?.let(RiskRules::message), clock.instant())
    }

    private fun stored(user: String, orderId: String): RiskCheckResult? {
        val row = checks.firstOf(orderId) ?: return null
        if (row.userId != user) throw RiskRequestRefused(409, "ORDER_ID_TAKEN")
        val approved = row.decision == RiskDecision.APPROVED.name
        return RiskCheckResult(RiskDecision.valueOf(row.decision), row.id, row.amountKrw.takeIf { approved }, row.rejectCode,
            row.rejectCode?.let(RiskRules::message), row.createdAt, replayed = true)
    }

    /** ALL, plus STRATEGY:<strategy ID> for strategy orders (05 6-8, source `strategy:<UUID>`). */
    private fun usageKeys(request: RiskCheckRequest, date: LocalDate): List<UsageKey> =
        listOf(UsageKey(request.accountId, date, "ALL")) + if (request.source.startsWith("strategy:"))
            listOf(UsageKey(request.accountId, date, "STRATEGY:${request.source.removePrefix("strategy:")}")) else emptyList()

    /** The market's own day (coins: KST 0시, C-7). */
    private fun tradeDate(market: Market, at: java.time.Instant): LocalDate = market.dateOf(at)
}

/** Shape checks of a check request; a broken request is a 400, not a decision. */
object RiskRequestCheck {
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val code = Regex("[A-Z0-9][A-Z0-9.\\-]{0,31}")

    fun check(request: RiskCheckRequest) {
        fun bad(): Nothing = throw RiskRequestRefused(400, "INVALID_REQUEST")
        if (!uuid.matches(request.orderId) || !uuid.matches(request.accountId) || request.kind != "NEW") bad()
        if (!code.matches(request.symbol) || !code.matches(request.exchange) || request.source.length > 64) bad()
        // manual, or strategy:<strategy ID> (07 A6): the STRATEGY:<id> usage row must be one strategy, not free text.
        if (request.source != "manual" && !StrategySources.PATTERN.matches(request.source)) bad()
        // C-2: a crypto market buy names an amount and no quantity; every other order a positive quantity and no amount.
        val byAmount = request.market == Market.CRYPTO && request.orderType == OrderType.MARKET && request.side == Side.BUY
        if (byAmount && (request.quantity.signum() != 0 || (request.orderAmount?.signum() ?: 0) <= 0)) bad()
        if (!byAmount && (request.quantity.signum() <= 0 || request.orderAmount != null)) bad()
        when (request.orderType) {
            OrderType.LIMIT -> if ((request.price?.signum() ?: 0) <= 0) bad()
            OrderType.MARKET -> if (request.price != null) bad()
        }
    }

    fun matches(request: RiskCheckRequest, environment: InvestEnvironment) {
        if (request.market != environment.market || request.currency != environment.currency) throw RiskRequestRefused(400, "INVALID_REQUEST")
    }
}
