package com.pass.gateway.infrastructure

import com.pass.contracts.internal.auth.JwkSet
import com.pass.gateway.application.PublicKeySource
import com.pass.support.authtoken.Ed25519
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.get
import com.pass.support.logging.field
import java.security.PublicKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono

/**
 * auth-server's public keys, kept 10 minutes (02-입구-인증-관리.md 6.1.3). An unknown key ID triggers one fetch,
 * at most every 30 seconds. When auth-server is down, the keys already held keep working (02 10장).
 */
@Component
class JwksPublicKeys(private val clients: InternalClients, private val clock: Clock = Clock.systemUTC()) : PublicKeySource {
    private class Cached(val keys: Map<String, PublicKey>, val fetchedAt: Instant)
    private val cached = AtomicReference<Cached?>()
    private val log = LoggerFactory.getLogger("gateway.jwks")
    private val inFlight = AtomicReference<CompletableFuture<Map<String, PublicKey>>?>()
    // The internal client blocks (RestClient), so downloads run off the event loop.
    private val executor = Executors.newVirtualThreadPerTaskExecutor()

    override fun keys(): Mono<Map<String, PublicKey>> {
        val current = cached.get()
        if (current != null && current.fetchedAt.plus(CACHE_TIME).isAfter(clock.instant())) return Mono.just(current.keys)
        return fetch().onErrorResume { failure -> current?.let { Mono.just(it.keys) } ?: Mono.error(failure) }
    }

    override fun refreshed(): Mono<Map<String, PublicKey>> {
        val current = cached.get()
        if (current != null && current.fetchedAt.plus(REFETCH_GAP).isAfter(clock.instant())) return Mono.just(current.keys)
        return fetch().onErrorResume { failure -> current?.let { Mono.just(it.keys) } ?: Mono.error(failure) }
    }

    /**
     * One download at a time, shared by every request waiting for it. A request that is cancelled (browser gone)
     * stops waiting but does not interrupt the download the others need.
     */
    private fun fetch(): Mono<Map<String, PublicKey>> {
        val running = inFlight.updateAndGet { current ->
            current?.takeUnless { it.isDone } ?: CompletableFuture.supplyAsync(::download, executor)
        }!!
        return Mono.fromFuture(running, true)
    }

    private fun download(): Map<String, PublicKey> {
        val set = clients.forTarget(TARGET).get<JwkSet>(PATH)
        val keys = set.keys.mapNotNull { jwk -> Ed25519.fromJwk(jwk)?.let { jwk.kid to it } }.toMap()
        cached.set(Cached(keys, clock.instant()))
        log.atInfo().field("event", "gateway.jwks.refreshed").field("result", "ok").field("keyCount", keys.size).log("gateway.jwks.refreshed")
        return keys
    }

    private companion object {
        const val TARGET = "auth-server"
        const val PATH = "/internal/v1/auth/jwks"
        val CACHE_TIME: Duration = Duration.ofMinutes(10)
        val REFETCH_GAP: Duration = Duration.ofSeconds(30)
    }
}
