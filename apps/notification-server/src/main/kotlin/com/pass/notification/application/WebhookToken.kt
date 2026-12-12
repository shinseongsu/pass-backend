package com.pass.notification.application

import java.security.MessageDigest

/**
 * The Grafana webhook's shared token (08 11.4, `PASS_GRAFANA_WEBHOOK_TOKEN`). Grafana sends `Authorization: Bearer <token>`.
 * A missing or short configured token refuses every call. Compared in constant time.
 */
class WebhookToken(configured: String) {
    private val expected = configured.takeIf { it.length >= MIN_LENGTH }?.toByteArray()

    fun accepts(authorization: String?): Boolean {
        val token = expected ?: return false
        if (authorization == null || !authorization.startsWith(PREFIX)) return false
        return MessageDigest.isEqual(token, authorization.removePrefix(PREFIX).toByteArray())
    }

    private companion object {
        const val PREFIX = "Bearer "
        /** 01 부록 C: 무작위 문자열 32자 이상. */
        const val MIN_LENGTH = 32
    }
}
