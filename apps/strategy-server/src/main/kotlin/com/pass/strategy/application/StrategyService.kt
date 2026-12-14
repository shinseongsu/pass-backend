package com.pass.strategy.application

import com.pass.contracts.internal.broker.CryptoQuotes
import com.pass.core.Market
import com.pass.core.UuidV7
import com.pass.strategy.application.port.SignalStore
import com.pass.strategy.application.port.StepUpCheck
import com.pass.strategy.application.port.StrategyStore
import com.pass.strategy.domain.InvalidStrategy
import com.pass.strategy.domain.ParamsInput
import com.pass.strategy.domain.SignalLog
import com.pass.strategy.domain.StopReasons
import com.pass.strategy.domain.Strategy
import com.pass.strategy.domain.StrategyKind
import com.pass.strategy.domain.StrategyParams
import com.pass.strategy.domain.StrategyState
import java.time.Clock
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.stereotype.Service
import tools.jackson.databind.json.JsonMapper

/**
 * The user's strategies (07 A6). The user is always the signed `X-Pass-User-Id`; somebody else's strategy is 404.
 * Turning on needs the password typed again (one-time step-up `STRATEGY_ENABLE` for this strategy, 사용자 결정 2026-12-13);
 * turning off never does.
 */
@Service
class StrategyService(
    private val strategies: StrategyStore,
    private val signals: SignalStore,
    private val stepUps: StepUpCheck,
    private val killSwitch: KillSwitchState,
    private val active: ActiveStrategies,
    private val settings: StrategySettings,
    private val mapper: JsonMapper,
    private val log: StrategyLog,
    private val clock: Clock,
    private val leaseModes: LeaseModes,
    private val jumps: PriceJumpDays,
) {
    /** 07 A7: a rule resting on a split day, or a price condition made before today's split or 배당락일. */
    private fun resting(s: Strategy): String? = when {
        !s.enabled -> null
        s.kind == StrategyKind.RULE -> jumps.today(s.market, s.symbol, clock.instant())
        s.kind == StrategyKind.PRICE_CONDITION && s.state == StrategyState.ACTIVE -> jumps.holding(s, clock.instant())
        else -> null
    }

    fun list(userId: String?): StrategyList {
        val mine = strategies.ofUser(user(userId))
        return StrategyList(views(mine, withUser = false), killSwitch.blocks(), settings.maxPerUser)
    }

    fun create(userId: String?, request: NewStrategy): StrategyView {
        val user = user(userId)
        val name = request.name?.trim()?.takeIf { it.length in 1..40 } ?: invalid("이름은 1~40자로 지어 주세요.")
        val (kind, environment, place, params) = draft(request)
        val market = environment.market
        val (exchange, symbol) = place
        val input = request.params ?: ParamsInput()
        if (strategies.countOfUser(user) >= settings.maxPerUser) {
            throw StrategyFailure(409, "TOO_MANY_STRATEGIES", "전략은 ${settings.maxPerUser}개까지 만들 수 있어요.")
        }
        val next = (params as? StrategyParams.RegularBuy)?.schedule?.nextOn(market.dateOf(clock.instant()))
        val strategy = Strategy(UuidV7.next().toString(), user, name, kind, environment.id, market, exchange, symbol,
            mapper.writeValueAsString(input), false, next)
        val saved = try {
            strategies.save(strategy)
        } catch (_: DataIntegrityViolationException) {
            throw StrategyFailure(409, "NAME_TAKEN", "같은 이름의 전략이 이미 있어요.")
        }
        log.info("strategy.created", "strategyId" to saved.id, "userId" to user, "kind" to kind.name, "environment" to environment.id,
            "symbol" to symbol)
        return views(listOf(saved), withUser = false).single()
    }

    /** [stepUpToken]: the `X-Step-Up-Token` from `POST /api/v1/auth/step-up` (purpose STRATEGY_ENABLE, target = this ID). */
    fun enable(userId: String?, id: String, stepUpToken: String?): StrategyView {
        val strategy = owned(userId, id)
        if (strategy.state == StrategyState.DONE) throw StrategyFailure(409, "STRATEGY_DONE", "이미 끝난 가격 조건 주문이에요. 새로 만들어 주세요.")
        if (killSwitch.blocks()) throw StrategyFailure(409, "KILL_SWITCH_ON", "지금은 긴급 정지 중이라 전략을 켤 수 없어요.")
        if (strategy.enabled) return views(listOf(strategy), withUser = false).single()
        if (stepUpToken.isNullOrBlank()) throw StrategyFailure(428, "STEP_UP_REQUIRED", "전략을 켜려면 비밀번호를 다시 입력해 주세요.")
        if (!stepUps.consume(strategy.userId, stepUpToken, strategy.id)) {
            throw StrategyFailure(403, "STEP_UP_INVALID", "비밀번호 확인이 만료되었어요. 다시 입력해 주세요.")
        }
        strategy.turnOn()
        if (strategy.kind == StrategyKind.REGULAR_BUY) {
            // Off for a while: start from the next due date, never buy the missed ones at once.
            strategy.nextRunOn = (params(strategy) as StrategyParams.RegularBuy).schedule.nextOn(strategy.market.dateOf(clock.instant()))
        }
        return toggled(strategy, true)
    }

    fun disable(userId: String?, id: String): StrategyView {
        val strategy = owned(userId, id)
        if (!strategy.enabled) return views(listOf(strategy), withUser = false).single()
        strategy.turnOff(StopReasons.USER)
        return toggled(strategy, false)
    }

    fun delete(userId: String?, id: String) {
        val strategy = owned(userId, id)
        if (strategy.enabled) throw StrategyFailure(409, "STRATEGY_ENABLED", "켜진 전략은 끈 뒤에 지울 수 있어요.")
        strategies.delete(strategy)
        active.refresh()
        log.info("strategy.deleted", "strategyId" to id, "userId" to strategy.userId)
    }

    fun runs(userId: String?, strategyId: String?, limit: Int): RunList {
        val user = user(userId)
        val names = strategies.ofUser(user).associate { it.id to it.name }
        return RunList(signals.ofUser(user, strategyId, limit.coerceIn(1, 100)).map { run(it, names[it.strategyId], withUser = false) })
    }

    // ── operators (07 A6 관리자, admin-server only) ──
    fun adminList(limit: Int): StrategyList = StrategyList(views(strategies.recent(limit.coerceIn(1, 200)), withUser = true),
        killSwitch.blocks(), settings.maxPerUser)

    fun adminRuns(limit: Int): RunList {
        val rows = signals.recent(limit.coerceIn(1, 200))
        val names = rows.map { it.strategyId }.distinct().mapNotNull(strategies::find).associate { it.id to it.name }
        return RunList(rows.map { run(it, names[it.strategyId], withUser = true) })
    }

    fun adminDisable(id: String): StrategyView {
        val strategy = strategies.find(id) ?: throw notFound()
        if (strategy.enabled) {
            strategy.turnOff(StopReasons.OPERATOR)
            toggled(strategy, false)
        }
        return views(listOf(strategies.find(id)!!), withUser = true).single()
    }

    /** The checks of [create] without saving (07 A15-7: a backtest of a strategy before it is made). */
    fun draft(request: NewStrategy): Draft {
        val kind = StrategyKind.entries.firstOrNull { it.name == request.kind } ?: invalid("전략 종류를 골라 주세요.")
        val environment = Strategy.environmentOf(request.environment)
            ?: throw StrategyFailure(400, "INVALID_ENVIRONMENT", "전략은 내 가상계좌에서만 주문할 수 있어요.")
        val place = instrument(environment.market, request.symbol, request.exchangeCode)
        val params = try { StrategyParams.of(kind, environment.market, request.params ?: ParamsInput()) } catch (failure: InvalidStrategy) {
            invalid(failure.message!!)
        }
        return Draft(kind, environment, place, params)
    }

    /** The user's own strategy, or 404 (also for somebody else's). */
    fun mine(userId: String?, id: String): Strategy = owned(userId, id)

    fun params(strategy: Strategy): StrategyParams =
        StrategyParams.of(strategy.kind, strategy.market, mapper.readValue(strategy.params, ParamsInput::class.java))

    private fun toggled(strategy: Strategy, on: Boolean): StrategyView {
        val saved = try { strategies.save(strategy) } catch (_: ObjectOptimisticLockingFailureException) {
            throw StrategyFailure(409, "VERSION_CONFLICT", "전략이 방금 바뀌었어요. 다시 불러와 주세요.")
        }
        active.refresh()
        log.info("strategy.toggled", "strategyId" to saved.id, "userId" to saved.userId, "enabled" to on, "reason" to saved.stopReason)
        return views(listOf(saved), withUser = false).single()
    }

    private fun views(rows: List<Strategy>, withUser: Boolean): List<StrategyView> {
        // T-8: "today" is the strategy market's own day, as risk counts the strategy's daily orders (US: New York).
        val now = clock.instant()
        val counts = rows.groupBy { it.market }.flatMap { (market, group) ->
            signals.ordersSince(group.map { it.id }, market.dateOf(now).atStartOfDay(market.zone).toInstant()).entries
        }.associate { it.key to it.value }
        return rows.map {
            StrategyView(it.id, it.name, it.kind.name, it.environment, it.market.name, it.exchange, it.symbol,
                mapper.readValue(it.params, ParamsInput::class.java), it.enabled, it.state.name, it.stopReason, it.nextRunOn,
                counts[it.id] ?: 0, it.createdAt, it.version, if (withUser) it.userId else null, it.attempt, it.retryOn, it.lastRejectCode,
                if (it.enabled) leaseModes.quoteState(it.market, it.exchange, it.symbol) else null,
                resting(it))
        }
    }

    /** T-3: the owner left (`auth.user.withdrawn`): every strategy of the user is turned off; the signal rows stay their year. */
    fun withdrawn(userId: String): Int {
        val turned = strategies.ofUser(userId).filter { it.enabled }.onEach { it.turnOff(StopReasons.WITHDRAWN); strategies.save(it) }
        if (turned.isNotEmpty()) active.refresh()
        log.info("strategy.user.withdrawn", "userId" to userId, "count" to turned.size)
        return turned.size
    }

    @Suppress("UNCHECKED_CAST")
    private fun run(row: SignalLog, name: String?, withUser: Boolean) = RunView(row.id, row.strategyId, name, row.kind, row.reason,
        (mapper.readValue(row.inputs, Map::class.java) as Map<String, Any?>) - "order", row.clientOrderId, row.orderId, row.orderResult,
        row.rejectCode, row.createdAt, if (withUser) row.userId else null)

    private fun owned(userId: String?, id: String): Strategy =
        strategies.find(id)?.takeIf { it.userId == user(userId) } ?: throw notFound()

    private fun instrument(market: Market, symbol: String?, exchangeCode: String?): Pair<String, String> {
        val code = symbol?.trim()?.uppercase().orEmpty()
        return when (market) {
            Market.DOMESTIC -> "KRX" to (code.takeIf { DOMESTIC.matches(it) } ?: invalid("국내 종목 코드는 6자리예요."))
            Market.CRYPTO -> "UPBIT" to (code.takeIf { CryptoQuotes.PAIR.matches(it) } ?: invalid("코인은 KRW-BTC처럼 원화 마켓 코드로 넣어 주세요."))
            Market.OVERSEAS -> (exchangeCode?.uppercase()?.takeIf { it in setOf("NASD", "NYSE", "AMEX") } ?: invalid("미국 종목은 거래소를 골라 주세요.")) to
                (code.takeIf { OVERSEAS.matches(it) } ?: invalid("미국 종목 코드를 확인해 주세요."))
        }
    }

    private fun user(userId: String?) = userId ?: throw StrategyFailure(401, "LOGIN_REQUIRED", "로그인이 필요해요.")

    private fun notFound() = StrategyFailure(404, "STRATEGY_NOT_FOUND", "전략을 찾을 수 없어요.")

    private fun invalid(message: String): Nothing = throw StrategyFailure(400, "INVALID_STRATEGY", message)

    private companion object {
        val DOMESTIC = Regex("Q?[0-9A-Z]{6}")
        val OVERSEAS = Regex("[A-Z0-9][A-Z0-9.\\-]{0,15}")
    }
}
