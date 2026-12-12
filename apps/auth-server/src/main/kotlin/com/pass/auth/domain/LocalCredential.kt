package com.pass.auth.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** Email + password login. Users who only use social login have no row (09-회원-가상계좌.md 4.1). */
@Entity
@Table(name = "local_credential")
class LocalCredential(
    @Id @Column(name = "user_id", length = 36) val userId: String,
    @Column(name = "login_email") val loginEmail: String,
    passwordHash: String,
    now: Instant,
) : AuditedEntity() {
    var passwordHash: String = passwordHash
        protected set

    var emailVerifiedAt: Instant? = null
        protected set

    var passwordChangedAt: Instant = now
        protected set

    val verified: Boolean get() = emailVerifiedAt != null

    fun changePassword(hash: String, now: Instant) {
        passwordHash = hash
        passwordChangedAt = now
    }

    fun markVerified(now: Instant) {
        if (emailVerifiedAt == null) emailVerifiedAt = now
    }
}
