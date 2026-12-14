package com.pass.auth.application

import com.pass.auth.application.port.AuthorizationRequest
import com.pass.auth.application.port.OAuthState
import com.pass.auth.application.port.OAuthStates
import com.pass.auth.application.port.PendingSignUp
import com.pass.auth.application.port.SocialIdentities
import com.pass.auth.application.port.SocialProfile
import com.pass.auth.application.port.SocialSignIn
import com.pass.auth.domain.SocialIdentity
import com.pass.auth.domain.SocialProvider
import java.time.Duration
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate

/** Social-login stand-ins on top of [Fixture]: a provider that answers with whatever profile the test sets. */
class SocialFixture(val f: Fixture = Fixture()) {
    val identities = mutableListOf<SocialIdentity>()
    val states = mutableMapOf<String, OAuthState>()
    val pendings = mutableMapOf<String, PendingSignUp>()
    var profile = SocialProfile(SocialProvider.KAKAO, "kakao-1", "me@example.com", true, "카카오사용자")
    val sentCodes = mutableListOf<Pair<String, String?>>()
    var lastAuthorization: AuthorizationRequest? = null

    val identityStore = object : SocialIdentities {
        override fun find(provider: SocialProvider, subject: String) = identities.firstOrNull { it.provider == provider && it.providerSubject == subject }
        override fun ofUser(userId: String) = identities.filter { it.userId == userId }
        override fun save(identity: SocialIdentity) = identity.also { if (it !in identities) identities += it }
        override fun delete(identity: SocialIdentity) { identities.remove(identity) }
    }
    val stateStore = object : OAuthStates {
        override fun saveState(key: String, state: OAuthState, ttl: Duration) { states[key] = state }
        override fun takeState(key: String) = states.remove(key)
        override fun savePending(key: String, pending: PendingSignUp, ttl: Duration) { pendings[key] = pending }
        override fun pending(key: String) = pendings[key]
        override fun deletePending(key: String) { pendings.remove(key) }
    }
    val provider = object : SocialSignIn {
        override fun enabled() = SocialProvider.entries.toList()
        override fun usesPkce(provider: SocialProvider) = provider != SocialProvider.APPLE
        override fun authorizationUrl(provider: SocialProvider, request: AuthorizationRequest): String {
            lastAuthorization = request
            return "https://idp.example/authorize?state=${request.state}"
        }
        override fun signIn(provider: SocialProvider, code: String, codeVerifier: String?, nonce: String, redirectUri: String, appleUser: String?): SocialProfile {
            if (code == "bad") throw IllegalStateException("token rejected")
            sentCodes += code to codeVerifier
            return profile.copy(provider = provider)
        }
    }
    private val noTransactions = object : PlatformTransactionManager {
        override fun getTransaction(definition: TransactionDefinition?): TransactionStatus = SimpleTransactionStatus()
        override fun commit(status: TransactionStatus) = Unit
        override fun rollback(status: TransactionStatus) = Unit
    }

    val opener = SocialSessionOpener(f.accounts, identityStore, DeviceService(f.deviceStore, f.events), f.sessionService, f.events, f.clock)
    val socialSignUp = SocialSignUpService(f.accounts, identityStore, TermsCatalog(f.settings), opener, f.events, f.invitations, f.clock)
    val grants = mutableMapOf<String, com.pass.auth.application.port.StepUpGrant>()
    val stepUps = StepUpService(f.accounts, f.hasher, f.counterStore, object : com.pass.auth.application.port.StepUpTokens {
        override fun save(tokenHash: String, grant: com.pass.auth.application.port.StepUpGrant, ttl: Duration) { grants[tokenHash] = grant }
        override fun take(tokenHash: String) = grants.remove(tokenHash)
    }, f.sessionStore, f.clock)
    val social = SocialLoginService(provider, stateStore, identityStore, socialSignUp, opener, f.settings, stepUps, TransactionTemplate(noTransactions), f.clock)
    val membership = MembershipService(f.accounts, identityStore, f.deviceStore, provider, f.hasher, f.sessionService, f.events, f.clock)

    /** Runs the browser round trip: start, then the provider sends the browser back with [code]. */
    fun roundTrip(mode: com.pass.auth.application.port.OAuthMode = com.pass.auth.application.port.OAuthMode.LOGIN, userId: String? = null, code: String = "code-1"): SocialOutcome {
        val url = social.start(SocialProvider.KAKAO, mode, userId, "/holdings")
        val state = url.substringAfter("state=")
        return social.callback(SocialProvider.KAKAO, code, state, null, null, null, com.pass.auth.domain.ClientNetwork("203.0.113.7", "Chrome/140"))
    }
}
