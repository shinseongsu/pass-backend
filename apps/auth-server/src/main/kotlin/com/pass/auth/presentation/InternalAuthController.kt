package com.pass.auth.presentation

import com.pass.auth.application.OperatorStepUpService
import com.pass.auth.application.port.AccessTokenIssuer
import com.pass.contracts.internal.auth.JwkSet
import com.pass.support.internalapi.InternalAuthFilter
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

data class OtpCheckRequest(val otp: String = "")

data class StepUpConsumeRequest(val token: String = "", val purpose: String = "", val target: String = "")

/** Internal auth API (02-입구-인증-관리.md 6.2 내부 API). Callers per path in application.yaml. */
@RestController
class InternalAuthController(
    private val tokens: AccessTokenIssuer,
    private val stepUps: OperatorStepUpService,
    private val customerStepUps: com.pass.auth.application.StepUpService,
) {
    /** Public keys for the gateway's token check. */
    @GetMapping("/internal/v1/auth/jwks")
    fun jwks(): JwkSet = tokens.jwks()

    /**
     * admin-server: the operator (signed `X-Pass-User-Id`) typed this OTP again for a risky action (02 6.3). 200 = good once,
     * 403 `STEP_UP_INVALID`, 423 locked, 401 when the operator does not exist or is disabled.
     */
    @PostMapping("/internal/v1/auth/operators/otp-check")
    fun otpCheck(@RequestBody body: OtpCheckRequest, request: HttpServletRequest): Map<String, Boolean> {
        stepUps.confirm(request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?, body.otp)
        return mapOf("valid" to true)
    }

    /**
     * The server doing a customer's risky action (strategy-server: 켜기) uses the user's one-time step-up token (02 6.2
     * 내부 API). The user is the signed `X-Pass-User-Id`. 200 `{valid:true}` once, otherwise 409 `STEP_UP_INVALID`.
     */
    @PostMapping("/internal/v1/auth/step-up/consume")
    fun consume(@RequestBody body: StepUpConsumeRequest, request: HttpServletRequest): org.springframework.http.ResponseEntity<Map<String, Any?>> =
        if (customerStepUps.consume(request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?, body.token, body.purpose, body.target)) {
            org.springframework.http.ResponseEntity.ok(mapOf("valid" to true))
        } else {
            // T-14: the common error body (code, message, traceId — 02 6장).
            org.springframework.http.ResponseEntity.status(409)
                .body(com.pass.support.logging.ErrorBodies.of("STEP_UP_INVALID", "다시 확인이 만료되었거나 이미 쓰였어요."))
        }
}
