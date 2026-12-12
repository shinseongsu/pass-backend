package com.pass.auth.infrastructure.persistence

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/** `security_event`: append-only history of security events (02-입구-인증-관리.md 4.1). */
@Entity
@Table(name = "security_event")
class SecurityEventRecord(
    @Id @Column(length = 36) val id: String,
    @Column(name = "user_id", length = 36) val userId: String?,
    val type: String,
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition = "json") val detail: String,
    @Column(name = "trace_id") val traceId: String,
    @Column(name = "occurred_at") val occurredAt: Instant,
) : AuditedEntity()
