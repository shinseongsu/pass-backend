package com.pass.auth.infrastructure.persistence

import com.pass.auth.application.port.Devices
import com.pass.auth.application.port.EmailTokens
import com.pass.auth.application.port.SocialIdentities
import com.pass.auth.application.port.UserAccounts
import com.pass.auth.domain.AppUser
import com.pass.auth.domain.EmailToken
import com.pass.auth.domain.EmailTokenPurpose
import com.pass.auth.domain.LocalCredential
import com.pass.auth.domain.QEmailToken
import com.pass.auth.domain.SocialIdentity
import com.pass.auth.domain.SocialProvider
import com.pass.auth.domain.TermsAgreement
import com.pass.auth.domain.UserDevice
import com.querydsl.jpa.impl.JPAQueryFactory
import java.time.Instant
import org.springframework.stereotype.Repository

@Repository
class JpaUserAccounts(
    private val users: AppUserRepository,
    private val credentials: LocalCredentialRepository,
    private val terms: TermsAgreementRepository,
) : UserAccounts {
    override fun user(id: String): AppUser? = users.findById(id).orElse(null)

    override fun credentialByEmail(email: String): LocalCredential? = credentials.findByLoginEmail(email)

    override fun credential(userId: String): LocalCredential? = credentials.findById(userId).orElse(null)

    override fun save(user: AppUser): AppUser = users.save(user)

    override fun save(credential: LocalCredential): LocalCredential = credentials.save(credential)

    // Agreement rows are a legal record: an existing (user, document, version) row is never overwritten.
    override fun saveTerms(agreements: List<TermsAgreement>) {
        terms.saveAll(agreements.filterNot { terms.existsById(it.id) })
    }

    override fun deleteCredential(userId: String) = credentials.deleteById(userId)
}

@Repository
class JpaEmailTokens(private val tokens: EmailTokenRepository, private val queries: JPAQueryFactory) : EmailTokens {
    override fun save(token: EmailToken): EmailToken = tokens.save(token)

    override fun byHash(hash: String): EmailToken? = tokens.findByTokenHash(hash)

    // One bulk UPDATE instead of loading every old token (QueryDSL for writes the derived queries cannot express).
    override fun retireOpen(userId: String, purpose: EmailTokenPurpose, now: Instant): Long {
        val token = QEmailToken.emailToken
        return queries.update(token)
            .set(token.usedAt, now)
            .set(token.updatedAt, now)
            .where(token.userId.eq(userId), token.purpose.eq(purpose), token.usedAt.isNull, token.expiresAt.gt(now))
            .execute()
    }
}

@Repository
class JpaDevices(private val devices: UserDeviceRepository) : Devices {
    override fun find(userId: String, deviceKeyHash: String): UserDevice? = devices.findByUserIdAndDeviceKeyHash(userId, deviceKeyHash)

    override fun save(device: UserDevice): UserDevice = devices.save(device)

    override fun deleteAll(userId: String) = devices.deleteAll(devices.findByUserId(userId))
}

@Repository
class JpaSocialIdentities(private val identities: SocialIdentityRepository) : SocialIdentities {
    override fun find(provider: SocialProvider, subject: String): SocialIdentity? = identities.findByProviderAndProviderSubject(provider, subject)

    override fun ofUser(userId: String): List<SocialIdentity> = identities.findByUserId(userId)

    override fun save(identity: SocialIdentity): SocialIdentity = identities.save(identity)

    override fun delete(identity: SocialIdentity) = identities.delete(identity)
}

@Repository
class JpaOperators(private val operators: OperatorAccountRepository) : com.pass.auth.application.port.Operators {
    override fun byLoginId(loginId: String) = operators.findByLoginId(loginId)

    override fun byId(id: String): com.pass.auth.domain.OperatorAccount? = operators.findById(id).orElse(null)

    override fun save(operator: com.pass.auth.domain.OperatorAccount) = operators.save(operator)
}
