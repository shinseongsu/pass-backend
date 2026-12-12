package com.pass.auth.application

import com.pass.auth.application.port.Operators
import com.pass.auth.application.port.PasswordHasher
import com.pass.auth.application.port.SecretBox
import com.pass.auth.application.port.UserAccounts
import com.pass.auth.domain.EmailAddress
import com.pass.auth.domain.OperatorAccount
import com.pass.auth.domain.PasswordPolicy
import com.pass.auth.domain.Totp
import com.pass.core.UuidV7
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** What a new operator needs once: the OTP link for their authenticator app. Shown on the terminal only. */
data class CreatedOperator(val id: String, val otpUri: String, val otpSecret: String)

/** Local server commands (09 16장, 02 14장 결정 3): there is no API for these on purpose. */
@Service
class OperatorAdminService(
    private val operators: Operators,
    private val accounts: UserAccounts,
    private val hasher: PasswordHasher,
    private val box: SecretBox,
) {
    @Transactional
    fun create(loginId: String, displayName: String, password: String): CreatedOperator {
        require(loginIdShape.matches(loginId)) { "login ID: 3-64 letters, digits, '.', '_' or '-'" }
        require(displayName.isNotBlank() && displayName.length <= 40) { "name: 1-40 characters" }
        PasswordPolicy.violation(password, null)?.let { throw IllegalArgumentException("password: $it (12 characters or more)") }
        require(operators.byLoginId(loginId) == null) { "an operator with this login ID already exists" }
        val secret = Totp.newSecret()
        val operator = operators.save(OperatorAccount(UuidV7.next().toString(), loginId, displayName.trim(), hasher.hash(password), box.seal(secret)))
        AuthLog.event("auth.operator.created", "ok", fields = arrayOf("operatorId" to operator.id))
        return CreatedOperator(operator.id, Totp.uri("pass 관리자", loginId, secret), Totp.base32(secret))
    }

    @Transactional
    fun unlockOperator(loginId: String) {
        val operator = operators.byLoginId(loginId) ?: throw IllegalArgumentException("no operator with this login ID")
        operator.unlock()
        operators.save(operator)
        AuthLog.event("auth.operator.unlocked", "ok", fields = arrayOf("operatorId" to operator.id))
    }

    /** "모든 기기에서 잠겼을 때" for customers (02 6.2 흐름 규칙). */
    @Transactional
    fun unlockUser(email: String) {
        val credential = EmailAddress.normalize(email)?.let(accounts::credentialByEmail) ?: throw IllegalArgumentException("no user with this email")
        val user = accounts.user(credential.userId) ?: throw IllegalArgumentException("no user with this email")
        user.unlock()
        accounts.save(user)
        AuthLog.event("auth.account.unlocked", "ok", fields = arrayOf("userId" to user.id))
    }

    private companion object {
        val loginIdShape = Regex("[A-Za-z0-9._-]{3,64}")
    }
}
