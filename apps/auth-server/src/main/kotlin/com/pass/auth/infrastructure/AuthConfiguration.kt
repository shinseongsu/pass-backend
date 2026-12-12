package com.pass.auth.infrastructure

import com.pass.auth.application.AuthSettings
import com.pass.auth.infrastructure.token.AesGcmSecretBox
import com.pass.auth.infrastructure.token.SigningKeys
import java.time.Clock
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import com.pass.auth.infrastructure.oauth.OidcSettings

@Configuration
class AuthConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    /** 초대 목록 (결정 B1): `pass.auth.signup.allowed-emails`. */
    @Bean
    fun signupInvitations(settings: com.pass.auth.application.AuthSettings): com.pass.auth.domain.SignupInvitations {
        val invitations = com.pass.auth.domain.SignupInvitations(settings.signup.allowedEmails)
        com.pass.auth.application.AuthLog.event("auth.signup.invitations", if (invitations.size == 0) "closed" else "configured",
            fields = arrayOf("entries" to invitations.size))
        return invitations
    }

    @Bean
    fun transactionTemplate(manager: PlatformTransactionManager) = TransactionTemplate(manager)

    /** Provider endpoints may point at a fake provider only in local and test runs, never in a deployment. */
    @Bean
    fun oidcEndpointGuard(settings: OidcSettings, environment: Environment): Any {
        val local = environment.acceptsProfiles(Profiles.of("local", "test"))
        settings.providers.forEach { (name, provider) ->
            val endpoints = listOfNotNull(provider.authorizationUri, provider.tokenUri, provider.jwksUri)
            check(local || endpoints.all { it.scheme == "https" }) { "pass.auth.oauth.providers.$name must use https outside local/test" }
        }
        return Any()
    }

    @Bean
    fun secretBox(settings: AuthSettings, environment: Environment) =
        AesGcmSecretBox.resolve(settings.totpKey, environment.acceptsProfiles(Profiles.of("local", "test")))

    @Bean
    fun signingKeys(settings: AuthSettings, environment: Environment): SigningKeys = SigningKeys.resolve(
        settings.token.signingKey, settings.token.keyId, settings.token.previousPublicKey, settings.token.previousKeyId,
        localAllowed = environment.acceptsProfiles(Profiles.of("local", "test")),
    )
}
