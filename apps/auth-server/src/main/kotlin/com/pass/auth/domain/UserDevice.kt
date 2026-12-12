package com.pass.auth.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** A browser or app that logged in, known by the hash of its `pass_did` cookie (02-입구-인증-관리.md 4.1). */
@Entity
@Table(name = "user_device")
class UserDevice(
    @Id @Column(length = 36) val id: String,
    @Column(name = "user_id", length = 36) val userId: String,
    @Column(name = "device_key_hash", length = 64) val deviceKeyHash: String,
    @Column(name = "user_agent_label") val userAgentLabel: String,
    @Column(name = "first_ip_masked") val firstIpMasked: String,
    now: Instant,
) : AuditedEntity() {
    var lastIpMasked: String = firstIpMasked
        protected set

    @Column(name = "first_seen_at")
    val firstSeenAt: Instant = now

    var lastSeenAt: Instant = now
        protected set

    var trusted: Boolean = false
        protected set

    var revokedAt: Instant? = null
        protected set

    /** Records a new login and returns the previous network when it changed (`NEW_NETWORK_LOGIN`). */
    fun seen(ipMasked: String, now: Instant): String? {
        val previous = lastIpMasked.takeIf { it != ipMasked }
        lastIpMasked = ipMasked
        lastSeenAt = now
        return previous
    }
}
