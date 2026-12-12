package com.pass.auth.presentation

import com.pass.auth.application.AuthFailure
import com.pass.auth.application.LoginMethods
import com.pass.auth.application.MembershipService
import com.pass.auth.application.SessionService
import com.pass.auth.domain.SocialProvider
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** The logged-in user's own account: login methods and withdrawal (09-회원-가상계좌.md 6.1). */
@RestController
@RequestMapping("/api/v1/me")
class MeController(private val membership: MembershipService, private val sessions: SessionService, private val cookies: AuthCookies) {
    @GetMapping("/login-methods")
    fun methods(request: HttpServletRequest): LoginMethodsResponse {
        val methods: LoginMethods = membership.methods(request.principal(sessions).userId)
        return LoginMethodsResponse(methods.email, methods.hasPassword,
            methods.identities.map { IdentityResponse(it.provider.key, it.linkedAt.toString(), it.lastLoginAt?.toString()) },
            methods.available.map { it.key })
    }

    @DeleteMapping("/identities/{provider}")
    fun unlink(@PathVariable provider: String, request: HttpServletRequest): ResponseEntity<Void> {
        val target = SocialProvider.of(provider) ?: throw AuthFailure(404, "NOT_LINKED", "연결되지 않은 로그인 방법입니다.")
        membership.unlink(request.principal(sessions).userId, target)
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping
    fun withdraw(@RequestBody(required = false) body: WithdrawRequest?, request: HttpServletRequest): ResponseEntity<Void> {
        membership.withdraw(request.principal(sessions), body?.password)
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, *cookies.cleared().toTypedArray()).build()
    }
}
