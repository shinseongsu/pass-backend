package com.pass.auth.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

enum class EmailTokenPurpose(val lifetime: Duration) {
    VERIFY_EMAIL(Duration.ofHours(24)),
    RESET_PASSWORD(Duration.ofMinutes(30)),
}

/** A one-time link token sent by mail. Only its SHA-256 is stored. */
@Entity
@Table(name = "email_token")
class EmailToken(
    @Id @Column(length = 36) val id: String,
    @Column(name = "user_id", length = 36) val userId: String,
    @Enumerated(EnumType.STRING) val purpose: EmailTokenPurpose,
    @Column(name = "token_hash", length = 64) val tokenHash: String,
    @Column(name = "expires_at") val expiresAt: Instant,
) : AuditedEntity() {
    var usedAt: Instant? = null
        protected set

    fun usable(now: Instant): Boolean = usedAt == null && expiresAt.isAfter(now)

    fun use(now: Instant) {
        check(usable(now)) { "token already used or expired" }
        usedAt = now
    }
}
