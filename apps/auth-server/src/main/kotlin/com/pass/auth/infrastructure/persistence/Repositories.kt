package com.pass.auth.infrastructure.persistence

import com.pass.auth.domain.AppUser
import com.pass.auth.domain.EmailToken
import com.pass.auth.domain.LocalCredential
import com.pass.auth.domain.SocialIdentity
import com.pass.auth.domain.SocialProvider
import com.pass.auth.domain.TermsAgreement
import com.pass.auth.domain.TermsAgreementId
import com.pass.auth.domain.UserDevice
import org.springframework.data.jpa.repository.JpaRepository

interface AppUserRepository : JpaRepository<AppUser, String>

interface LocalCredentialRepository : JpaRepository<LocalCredential, String> {
    fun findByLoginEmail(loginEmail: String): LocalCredential?
}

interface EmailTokenRepository : JpaRepository<EmailToken, String> {
    fun findByTokenHash(tokenHash: String): EmailToken?
}

interface TermsAgreementRepository : JpaRepository<TermsAgreement, TermsAgreementId>

interface UserDeviceRepository : JpaRepository<UserDevice, String> {
    fun findByUserIdAndDeviceKeyHash(userId: String, deviceKeyHash: String): UserDevice?
    fun findByUserId(userId: String): List<UserDevice>
}

interface SocialIdentityRepository : JpaRepository<SocialIdentity, String> {
    fun findByProviderAndProviderSubject(provider: SocialProvider, providerSubject: String): SocialIdentity?
    fun findByUserId(userId: String): List<SocialIdentity>
}

interface SecurityEventRepository : JpaRepository<SecurityEventRecord, String>


interface OperatorAccountRepository : JpaRepository<com.pass.auth.domain.OperatorAccount, String> {
    fun findByLoginId(loginId: String): com.pass.auth.domain.OperatorAccount?
}
