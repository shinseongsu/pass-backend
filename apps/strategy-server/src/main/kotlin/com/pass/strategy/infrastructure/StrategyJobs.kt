package com.pass.strategy.infrastructure

import com.pass.strategy.application.ActiveStrategies
import com.pass.strategy.application.QuoteSymbols
import com.pass.strategy.application.RecoveryService
import com.pass.strategy.application.StrategyLog
import com.pass.strategy.application.StrategyReadiness
import com.pass.strategy.application.StrategySettings
import com.pass.strategy.application.port.MarketLease
import com.pass.strategy.application.port.SignalStore
import com.pass.strategy.infrastructure.kafka.KillSwitchBootstrap
import io.micrometer.core.instrument.MeterRegistry
import java.time.Clock
import java.util.concurrent.atomic.AtomicInteger
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * Start-up (07 A10): read the kill switch topic to its end (retried every 30 s; until then nothing is judged), load the
 * turned-on strategies, recover unanswered signals, then judge. Every few seconds: reload strategies, renew the market
 * lease; daily: drop signals older than a year (사용자 결정 E-6).
 */
@Component
class StrategyJobs(
    private val bootstrap: KillSwitchBootstrap,
    private val active: ActiveStrategies,
    private val recovery: RecoveryService,
    private val readiness: StrategyReadiness,
    private val lease: MarketLease,
    private val modes: com.pass.strategy.application.LeaseModes,
    private val signals: SignalStore,
    private val jumps: com.pass.strategy.application.PriceJumpDays,
    private val settings: StrategySettings,
    private val log: StrategyLog,
    private val clock: Clock,
    meters: MeterRegistry,
) {
    private val enabledCount = AtomicInteger().also { meters.gauge("pass.strategy.enabled", it) }
    private var leasedCount = -1

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        Thread.ofVirtual().name("strategy-start").start {
            while (true) {
                try { bootstrap.readAll(); break } catch (failure: RuntimeException) {
                    log.warn("strategy.killswitch.unavailable", "result" to "retry", "errorClass" to failure.javaClass.simpleName)
                    Thread.sleep(30_000)
                }
            }
            active.refresh()
            jumps.refresh()
            runCatching { recovery.recover() }.onFailure { log.warn("strategy.recovery.failed", "errorClass" to it.javaClass.simpleName) }
            readiness.markReady()
            log.info("strategy.ready", "enabled" to active.all.size)
        }
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 5_000)
    fun reload() {
        if (!readiness.ready) return
        active.refresh()
        jumps.refresh()
        enabledCount.set(active.all.size)
    }

    /** 07 A7 권리락일: finish the price conditions made before a reached split day (once per day row). */
    @Scheduled(fixedDelay = 60_000, initialDelay = 10_000)
    fun settlePriceJumps() {
        if (!readiness.ready) return
        runCatching { if (jumps.settleDue() > 0) active.refresh() }
            .onFailure { log.warn("strategy.price-jump.failed", "errorClass" to it.javaClass.simpleName) }
    }

    /** 04 6.3: the whole list every 20 s, kept 60 s by market; an empty list releases at once. */
    @Scheduled(fixedDelayString = "\${pass.strategy.lease-every:20s}", initialDelay = 3_000)
    fun renewLease() {
        // T-4: market takes at most 200 symbols a lease; the oldest strategies' symbols go first, the rest are LIMITED.
        val all = active.all.map { it.strategy }.sortedBy { it.createdAt }
            .map { it.market.name to QuoteSymbols.lease(it.market, it.exchange, it.symbol) }.distinct()
        val symbols = all.take(MAX_LEASE)
        if (symbols.isEmpty() && leasedCount == 0) return
        runCatching { lease.send(symbols, settings.leaseSeconds) }
            .onSuccess {
                modes.replace(it, all.drop(MAX_LEASE))
                if (symbols.size != leasedCount) log.info("strategy.subscriptions.sent", "count" to symbols.size, "limited" to all.size - symbols.size)
                leasedCount = symbols.size
            }
            .onFailure { log.warn("strategy.subscriptions.failed", "errorClass" to it.javaClass.simpleName) }
    }

    private companion object {
        /** market `LeaseController` MAX_SYMBOLS (04 6.3). */
        const val MAX_LEASE = 200
    }

    @Scheduled(cron = "0 50 4 * * *", zone = "Asia/Seoul")
    fun cleanup() {
        val before = clock.instant().minus(settings.signalKeep)
        var total = 0
        do { val deleted = signals.deleteOlderThan(before, 1_000); total += deleted } while (deleted == 1_000)
        log.info("strategy.signals.cleaned", "count" to total)
    }
}
