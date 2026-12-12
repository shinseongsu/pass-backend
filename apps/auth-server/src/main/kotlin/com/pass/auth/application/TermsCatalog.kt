package com.pass.auth.application

import com.pass.auth.domain.TermsAgreement
import com.pass.auth.domain.TermsAgreementId
import com.pass.auth.domain.TermsDocument
import java.time.Instant
import org.springframework.stereotype.Component

data class AgreementInput(val code: String, val version: String, val agreed: Boolean)

/** The documents shown at sign-up and the check that every required one was agreed to (09 4.1 terms_agreement). */
@Component
class TermsCatalog(settings: AuthSettings) {
    val documents: List<TermsDocument> = settings.terms

    init {
        check(documents.any { it.required }) { "pass.auth.terms must list the required documents (SERVICE, PRIVACY)" }
    }

    fun agreements(userId: String, inputs: List<AgreementInput>, now: Instant): List<TermsAgreement> {
        val current = documents.associateBy { it.code }
        if (inputs.any { current[it.code]?.version != it.version }) {
            throw AuthFailure.badRequest("TERMS_OUTDATED", "약관이 바뀌었습니다. 화면을 새로 고친 뒤 다시 동의해 주세요.")
        }
        val agreed = inputs.filter { it.agreed }.map { it.code }.toSet()
        if (documents.any { it.required && it.code !in agreed }) {
            throw AuthFailure.badRequest("TERMS_REQUIRED", "필수 약관에 동의해 주세요.")
        }
        return inputs.distinctBy { it.code }.map { TermsAgreement(TermsAgreementId(userId, it.code, it.version), it.agreed, now) }
    }
}
