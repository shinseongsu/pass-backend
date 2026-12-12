package com.pass.auth.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.io.Serializable
import java.time.Instant

@Embeddable
data class TermsAgreementId(
    @Column(name = "user_id", length = 36) val userId: String,
    @Column(name = "terms_code") val termsCode: String,
    @Column(name = "version") val version: String,
) : Serializable

/** What the user decided for one version of one document. A legal record: never updated or deleted. */
@Entity
@Table(name = "terms_agreement")
class TermsAgreement(
    @EmbeddedId val id: TermsAgreementId,
    val agreed: Boolean,
    @Column(name = "decided_at") val decidedAt: Instant,
) : AuditedEntity()

/** One document the user is asked to agree to. [required] ones block sign-up when not agreed. */
data class TermsDocument(val code: String, val version: String, val title: String, val required: Boolean)
