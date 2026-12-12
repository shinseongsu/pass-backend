package com.pass.auth.application

import com.pass.auth.application.port.Counters
import com.pass.auth.application.port.EventLog
import com.pass.auth.application.port.PasswordHasher
import com.pass.auth.application.port.UserAccounts
import com.pass.auth.domain.AppUser
import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.EmailAddress
import com.pass.auth.domain.LockPolicy
import com.pass.auth.domain.OpaqueToken
import com.pass.auth.domain.UserStatus
import com.pass.contracts.event.AuthSecurityPayload
import com.pass.contracts.event.SecurityEventType
import java.time.Clock
import org.slf4j.event.Level
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class LoginCommand(val email: String, val password: String, val deviceKey: String?)

/**
 * Email + password login with the failure lock (02-입구-인증-관리.md 6.2 흐름 규칙).
 * Wrong email and wrong password give the same answer after the same amount of work.
 */
@Service
class LoginService(
    private val accounts: UserAccounts,
    private val hasher: PasswordHasher,
    private val counters: Counters,
    private val events: EventLog,
    private val sessions: SessionService,
    private val devices: DeviceService,
    private val clock: Clock,
) {
    // Failures must survive the refusal: the lock and its events are what the refusal is for.
    @Transactional(noRollbackFor = [AuthFailure::class])
    fun login(command: LoginCommand, client: ClientNetwork): LoginResult {
        val now = clock.instant()
        val ipKey = "auth:login-fail:ip:${OpaqueToken.hash(client.ip)}"
        if (counters.get(ipKey) >= LockPolicy.MAX_IP_FAILURES) throw AuthFailure.rateLimited(LockPolicy.FAILURE_WINDOW.seconds)
        val credential = EmailAddress.normalize(command.email)?.let(accounts::credentialByEmail)
        val user = credential?.let { accounts.user(it.userId) }?.takeIf { it.status != UserStatus.WITHDRAWN }
        if (credential == null || user == null) {
            hasher.burn(command.password)
            counters.increment(ipKey, LockPolicy.FAILURE_WINDOW)
            AuthLog.event("auth.login.failed", "rejected", Level.WARN, "reason" to "invalid_credentials")
            throw AuthFailure.invalidCredentials()
        }
        user.lockedAt(now)?.let {
            AuthLog.event("auth.login.failed", "rejected", Level.WARN, "reason" to "locked", "userId" to user.id)
            throw AuthFailure.locked(it)
        }
        if (!hasher.matches(command.password, credential.passwordHash)) {
            counters.increment(ipKey, LockPolicy.FAILURE_WINDOW)
            throw failed(user, client)
        }
        if (!credential.verified) throw AuthFailure.emailNotVerified()
        counters.delete(userFailureKey(user.id))
        val device = devices.recognise(user.id, command.deviceKey, client, now)
        val opened = sessions.open(user, device.deviceId, now)
        events.security(AuthSecurityPayload(SecurityEventType.LOGIN_SUCCEEDED, user.id, SecurityEventType.LOGIN_SUCCEEDED.severity,
            client.ipMasked, deviceId = device.deviceId, newDevice = device.isNew), now)
        AuthLog.event("auth.login.succeeded", "ok", fields = arrayOf("userId" to user.id, "newDevice" to device.isNew, "method" to "password"))
        return LoginResult(user, opened, device)
    }

    private fun failed(user: AppUser, client: ClientNetwork): AuthFailure {
        val now = clock.instant()
        val count = counters.increment(userFailureKey(user.id), LockPolicy.FAILURE_WINDOW).toInt()
        if (count >= LockPolicy.REPORT_FROM_FAILURE) {
            events.security(AuthSecurityPayload(SecurityEventType.LOGIN_FAILED, user.id, SecurityEventType.LOGIN_FAILED.severity,
                client.ipMasked, failedCount = count), now)
        }
        if (count < LockPolicy.MAX_FAILURES) {
            AuthLog.event("auth.login.failed", "rejected", Level.WARN, "reason" to "invalid_credentials", "userId" to user.id, "failedCount" to count)
            return AuthFailure.invalidCredentials()
        }
        val until = user.lock(now)
        accounts.save(user)
        counters.delete(userFailureKey(user.id))
        events.security(AuthSecurityPayload(SecurityEventType.ACCOUNT_LOCKED, user.id, SecurityEventType.ACCOUNT_LOCKED.severity,
            client.ipMasked, failedCount = count, lockedUntil = until, lockLevel = user.lockLevel), now)
        AuthLog.event("auth.account.locked", "locked", Level.WARN, "userId" to user.id, "lockLevel" to user.lockLevel)
        return AuthFailure.locked(until)
    }

    companion object {
        fun userFailureKey(userId: String) = "auth:login-fail:user:$userId"
    }
}
