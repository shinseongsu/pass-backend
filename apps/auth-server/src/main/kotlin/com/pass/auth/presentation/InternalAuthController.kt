package com.pass.auth.presentation

import com.pass.auth.application.port.AccessTokenIssuer
import com.pass.contracts.internal.auth.JwkSet
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** Public keys for the gateway's token check (02-입구-인증-관리.md 6.2 내부 API). */
@RestController
class InternalAuthController(private val tokens: AccessTokenIssuer) {
    @GetMapping("/internal/v1/auth/jwks")
    fun jwks(): JwkSet = tokens.jwks()
}
