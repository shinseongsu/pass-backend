package com.pass.auth.application

import com.pass.auth.application.port.Counters
import com.pass.auth.application.port.EventLog
import com.pass.auth.application.port.PasswordHasher
import com.pass.auth.application.port.RevokeReason
import com.pass.auth.application.port.UserAccounts
import com.pass.auth.domain.EmailAddress
import com.pass.auth.domain.EmailTokenPurpose
import com.pass.auth.domain.PasswordPolicy
import com.pass.auth.domain.UserStatus
import com.pass.contracts.event.AuthSecurityPayload
import com.pass.contracts.event.SecurityEventType
import java.time.Clock
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Password reset by mail and password change while logged in (02 6.2, 09 6.1). */
@Service
class PasswordService(
    private val accounts: UserAccounts,
    private val links: EmailLinkService,
    private val hasher: PasswordHasher,
    private val sessions: SessionService,
    private val counters: Counters,
    private val events: EventLog,
    private val mails: AuthMails,
    private val clock: Clock,
) {
    /** Always the same answer, registered or not (09 6.1). */
    @Transactional
    fun requestReset(rawEmail: String) {
        val email = EmailAddress.normalize(rawEmail) ?: return
        val credential = accounts.credentialByEmail(email) ?: return
        if (accounts.user(credential.userId)?.status == UserStatus.WITHDRAWN) return
        links.send(credential.userId, EmailTokenPurpose.RESET_PASSWORD, clock.instant()) { mails.reset(email, it) }
        AuthLog.event("auth.password.reset_requested", "sent", fields = arrayOf("userId" to credential.userId))
    }

    /** Sets a new password from a mailed link and logs the user out everywhere. The link also proves the address. */
    @Transactional
    fun reset(rawToken: String, newPassword: String) {
        val now = clock.instant()
        val token = links.consume(rawToken, EmailTokenPurpose.RESET_PASSWORD, now)
        val credential = accounts.credential(token.userId) ?: throw AuthFailure.tokenInvalid()
        val user = accounts.user(token.userId) ?: throw AuthFailure.tokenInvalid()
        checkNewPassword(newPassword, credential.loginEmail, credential.passwordHash)
        credential.changePassword(hasher.hash(newPassword), now)
        credential.markVerified(now)
        user.confirmEmail(credential.loginEmail, now)
        accounts.save(credential)
        accounts.save(user)
        counters.delete(LoginService.userFailureKey(user.id))
        sessions.revokeAll(user.id, RevokeReason.PASSWORD_CHANGED, keep = null)
        events.security(AuthSecurityPayload(SecurityEventType.PASSWORD_CHANGED, user.id, SecurityEventType.PASSWORD_CHANGED.severity, null, reason = "RESET"), now)
        AuthLog.event("auth.password.changed", "ok", fields = arrayOf("userId" to user.id, "via" to "reset"))
    }

    /** Changes the password with the current one; every other session of the user is logged out. */
    @Transactional
    fun change(principal: Principal, currentPassword: String, newPassword: String) {
        val now = clock.instant()
        val credential = accounts.credential(principal.userId)
            ?: throw AuthFailure.badRequest("NO_PASSWORD", "비밀번호로 로그인하는 계정이 아닙니다.")
        if (!hasher.matches(currentPassword, credential.passwordHash)) throw AuthFailure.invalidCredentials()
        checkNewPassword(newPassword, credential.loginEmail, credential.passwordHash)
        credential.changePassword(hasher.hash(newPassword), now)
        accounts.save(credential)
        sessions.revokeAll(principal.userId, RevokeReason.PASSWORD_CHANGED, keep = principal.sessionId)
        events.security(AuthSecurityPayload(SecurityEventType.PASSWORD_CHANGED, principal.userId, SecurityEventType.PASSWORD_CHANGED.severity, null, reason = "CHANGE"), now)
        AuthLog.event("auth.password.changed", "ok", fields = arrayOf("userId" to principal.userId, "via" to "change"))
    }

    private fun checkNewPassword(password: String, email: String, currentHash: String) {
        PasswordPolicy.violation(password, email)?.let { throw AuthFailure.passwordPolicy(it) }
        if (hasher.matches(password, currentHash)) throw AuthFailure.passwordPolicy("SAME_AS_CURRENT")
    }
}
