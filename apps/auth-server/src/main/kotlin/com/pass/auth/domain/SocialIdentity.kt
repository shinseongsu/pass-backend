package com.pass.auth.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** Social login providers (09-회원-가상계좌.md 6.1). All four are OpenID Connect providers. */
enum class SocialProvider {
    KAKAO, GOOGLE, NAVER, APPLE;

    val key: String get() = name.lowercase()

    companion object {
        fun of(key: String): SocialProvider? = entries.firstOrNull { it.key == key.lowercase() }
    }
}

/** One provider account linked to one user. Provider tokens are never stored (09 6.1 rule 4). */
@Entity
@Table(name = "social_identity")
class SocialIdentity(
    @Id @Column(length = 36) val id: String,
    @Column(name = "user_id", length = 36) val userId: String,
    @Enumerated(EnumType.STRING) val provider: SocialProvider,
    @Column(name = "provider_subject") val providerSubject: String,
    @Column(name = "linked_at") val linkedAt: Instant,
) : AuditedEntity() {
    var lastLoginAt: Instant? = null
        protected set

    fun loggedIn(now: Instant) {
        lastLoginAt = now
    }
}
