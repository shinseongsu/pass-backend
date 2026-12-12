package com.pass.auth.infrastructure.oauth

import java.math.BigInteger
import java.net.URI
import java.security.KeyFactory
import java.security.PublicKey
import java.security.spec.RSAPublicKeySpec
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

/**
 * Providers' ID-token signing keys (RSA JWKs), kept one hour per provider. An unknown key ID fetches again,
 * at most once a minute, so a forged `kid` cannot make us hammer the provider.
 */
class RsaKeys(private val http: RestClient, private val mapper: JsonMapper, private val clock: Clock) {
    private class Cached(val keys: Map<String, PublicKey>, val fetchedAt: Instant)
    private val cache = ConcurrentHashMap<URI, Cached>()

    fun find(jwksUri: URI, keyId: String): PublicKey? {
        val now = clock.instant()
        val cached = cache[jwksUri]
        cached?.keys?.get(keyId)?.takeIf { cached.fetchedAt.plus(KEEP).isAfter(now) }?.let { return it }
        if (cached != null && cached.fetchedAt.plus(REFETCH_GAP).isAfter(now) && cached.keys.isNotEmpty()) return cached.keys[keyId]
        val fresh = fetch(jwksUri)
        cache[jwksUri] = Cached(fresh, now)
        return fresh[keyId]
    }

    private fun fetch(uri: URI): Map<String, PublicKey> {
        val body = http.get().uri(uri).retrieve().body(String::class.java) ?: return emptyMap()
        val keys = mapper.readTree(body).path("keys")
        val decoder = Base64.getUrlDecoder()
        return (0 until keys.size()).map { keys.get(it) }
            .filter { it.path("kty").asString("") == "RSA" && it.path("use").asString("sig") == "sig" }
            .associate { key ->
                val spec = RSAPublicKeySpec(BigInteger(1, decoder.decode(key.path("n").asString())), BigInteger(1, decoder.decode(key.path("e").asString())))
                key.path("kid").asString("") to KeyFactory.getInstance("RSA").generatePublic(spec)
            }
    }

    private companion object {
        val KEEP: Duration = Duration.ofHours(1)
        val REFETCH_GAP: Duration = Duration.ofMinutes(1)
    }
}
