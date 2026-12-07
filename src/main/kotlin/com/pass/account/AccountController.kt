package com.pass.account

import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
class AccountController(private val credentials: CredentialResolver, private val service: KisAccountService, private val audit: AccountLog) {
    @GetMapping("/api/account")
    fun account(@RequestParam(required = false) environment: String?): ResponseEntity<Any> {
        val id = UUID.randomUUID().toString()
        var env: InvestEnvironment? = null
        return try {
            env = InvestEnvironment.parse(environment)
            audit.event(id, env, "account.start", "started")
            val result = service.query(env, credentials.resolve(env), id)
            audit.event(id, env, "account.complete", "success")
            ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Request-Id", id).body(result)
        } catch (e: Exception) {
            val failure = e as? AccountFailure ?: AccountFailure("INTERNAL_ERROR", "계좌를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.", 500)
            audit.event(id, env, "account.failed", "failed", code = failure.code)
            ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore()).header("X-Request-Id", id)
                .body(mapOf("code" to failure.code, "message" to failure.message, "requestId" to id))
        }
    }
}
