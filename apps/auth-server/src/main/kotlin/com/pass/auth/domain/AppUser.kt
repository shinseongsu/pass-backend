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

enum class UserStatus { PENDING_EMAIL, ACTIVE, LOCKED, WITHDRAWN }

/** A customer (09-회원-가상계좌.md 4.1). Operators are a different table (09 16장) and never get roles here. */
@Entity
@Table(name = "app_user")
class AppUser(
    @Id @Column(length = 36) val id: String,
    displayName: String,
) : AuditedEntity() {
    @Enumerated(EnumType.STRING)
    var status: UserStatus = UserStatus.PENDING_EMAIL
        protected set

    var roles: String = CUSTOMER_ROLE
        protected set

    @Column(name = "display_name")
    var displayName: String = displayName
        protected set

    var contactEmail: String? = null
        protected set

    var contactEmailVerifiedAt: Instant? = null
        protected set

    @JdbcTypeCode(SqlTypes.TINYINT)
    var lockLevel: Int = 0
        protected set

    var lockedUntil: Instant? = null
        protected set

    var withdrawnAt: Instant? = null
        protected set

    @Version
    var version: Long = 0
        protected set

    val roleList: List<String> get() = roles.split(',').filter { it.isNotBlank() }

    /** Someone signed up again before confirming: the latest sign-up decides the name. */
    fun renamePending(name: String) {
        check(status == UserStatus.PENDING_EMAIL) { "only an unconfirmed sign-up can be replaced" }
        displayName = name
    }

    /** The address was confirmed through a mailed link (sign-up or password reset). */
    fun confirmEmail(email: String, now: Instant) {
        if (status == UserStatus.PENDING_EMAIL) status = UserStatus.ACTIVE
        contactEmail = email
        contactEmailVerifiedAt = contactEmailVerifiedAt ?: now
    }

    /** A user who signed up with a social account: active at once, the provider already checked who they are. */
    fun activateSocial(email: String?, now: Instant) {
        check(status == UserStatus.PENDING_EMAIL) { "only a new user can be activated" }
        status = UserStatus.ACTIVE
        contactEmail = email
        contactEmailVerifiedAt = email?.let { now }
    }

    /**
     * Withdrawal (09 9장): personal data is removed at once; only the ID stays so ledgers and legal records
     * (terms agreements, security events) keep pointing at someone without saying who.
     */
    fun withdraw(now: Instant) {
        check(status != UserStatus.WITHDRAWN) { "already withdrawn" }
        status = UserStatus.WITHDRAWN
        withdrawnAt = now
        displayName = WITHDRAWN_NAME
        contactEmail = null
        contactEmailVerifiedAt = null
        lockLevel = 0
        lockedUntil = null
    }

    fun lockedAt(now: Instant): Instant? = lockedUntil?.takeIf { it.isAfter(now) }

    /** Locks after too many failures and returns until when (02-입구-인증-관리.md 6.2 흐름 규칙). */
    fun lock(now: Instant): Instant {
        val next = LockPolicy.next(lockLevel, lockedUntil, now)
        lockLevel = next.level
        lockedUntil = next.until
        return next.until
    }

    /** Local command for "locked on every device" (02 14장 결정 3). */
    fun unlock() {
        lockLevel = 0
        lockedUntil = null
    }

    companion object {
        const val CUSTOMER_ROLE = "USER"
        const val WITHDRAWN_NAME = "탈퇴한 사용자"
    }
}
