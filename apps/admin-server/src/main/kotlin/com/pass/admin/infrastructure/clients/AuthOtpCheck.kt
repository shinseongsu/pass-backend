package com.pass.admin.infrastructure.clients

import com.pass.admin.application.AdminRefusal
import com.pass.admin.application.port.OtpCheck
import com.pass.admin.application.port.TargetFailure
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.InternalFailureKind
import org.springframework.stereotype.Component

/**
 * auth-server `POST /internal/v1/auth/operators/otp-check` (02 6.3). The operator is the signed user (the gateway's
 * `X-Pass-User-Id`, passed on from MDC), so an operator can only spend their own OTP.
 */
@Component
class AuthOtpCheck(private val clients: InternalClients) : OtpCheck {
    override fun confirm(otp: String) {
        try {
            clients.forTarget("auth-server").post("/internal/v1/auth/operators/otp-check", mapOf("otp" to otp), Map::class.java)
        } catch (failure: InternalCallFailure) {
            when {
                failure.status == 403 -> throw AdminRefusal.otpInvalid()
                failure.status == 423 -> throw AdminRefusal.locked()
                failure.kind == InternalFailureKind.NOT_SENT -> throw TargetFailure(TargetFailure.Kind.NOT_SENT, "auth-server", null, null)
                else -> throw TargetFailure(TargetFailure.Kind.FAILED, "auth-server", failure.status, null)
            }
        }
    }
}
