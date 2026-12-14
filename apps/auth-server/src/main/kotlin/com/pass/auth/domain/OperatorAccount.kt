package com.pass.auth.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.time.Instant
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

enum class OperatorStatus { ACTIVE, LOCKED, DISABLED }

/**
 * Someone who may use the admin screen (09-회원-가상계좌.md 16장). Not a customer: separate table, separate
 * cookie and token audience, password + OTP always. Locks after 5 failures; only a local command unlocks.
 */
@Entity
@Table(name = "operator_account")
class OperatorAccount(
    @Id @Column(length = 36) val id: String,
    @Column(name = "login_id") val loginId: String,
    @Column(name = "display_name") val displayName: String,
    passwordHash: String,
    @Column(name = "totp_secret_enc", columnDefinition = "varbinary(128)") val totpSecretEnc: ByteArray,
) : AuditedEntity() {
    var passwordHash: String = passwordHash
        protected set

    var roles: String = ADMIN_ROLE
        protected set

    @Enumerated(EnumType.STRING)
    var status: OperatorStatus = OperatorStatus.ACTIVE
        protected set

    @JdbcTypeCode(SqlTypes.TINYINT)
    var failedCount: Int = 0
        protected set

    var lastLoginAt: Instant? = null
        protected set

    @Version
    var version: Long = 0
        protected set

    val roleList: List<String> get() = roles.split(',').filter { it.isNotBlank() }

    /** Counts a failure and returns true when this one locked the account. */
    fun failed(): Boolean {
        failedCount = (failedCount + 1).coerceAtMost(MAX_FAILURES)
        if (failedCount >= MAX_FAILURES && status == OperatorStatus.ACTIVE) {
            status = OperatorStatus.LOCKED
            return true
        }
        return false
    }

    fun succeeded(now: Instant) {
        failedCount = 0
        lastLoginAt = now
    }

    /** A right OTP typed again for an admin action: earlier wrong numbers no longer count toward the lock. */
    fun clearFailures() {
        failedCount = 0
    }

    fun unlock() {
        failedCount = 0
        if (status == OperatorStatus.LOCKED) status = OperatorStatus.ACTIVE
    }

    companion object {
        const val ADMIN_ROLE = "ADMIN"
        const val MAX_FAILURES = 5
    }
}
