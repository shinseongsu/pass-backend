package com.pass.account

import org.springframework.core.env.Environment
import org.springframework.stereotype.Component

@Component
class CredentialResolver(private val properties: Environment) {
    fun resolve(environment: InvestEnvironment): Credentials {
        // These variables are paper-only. Never use them for a live environment.
        if (environment.live) throw configurationRequired()
        fun value(name: String) = properties.getProperty(name)?.trim().orEmpty()
        val key = value("KIS_APP_KEY"); val secret = value("KIS_APP_SECRET")
        val accountInput = value("KIS_ACCOUNT_NO"); val explicitProduct = value("KIS_ACCOUNT_PRODUCT_CODE")
        if (key.isBlank() || secret.isBlank() || accountInput.isBlank())
            throw configurationRequired()
        // Support a single existing account variable containing 8-2 or 10 digits, or two variables.
        val joined = accountInput.replace("-", "")
        val account = if (joined.length == 10 && explicitProduct.isBlank()) joined.take(8) else joined
        val product = if (joined.length == 10 && explicitProduct.isBlank()) joined.takeLast(2) else explicitProduct
        if (!account.matches(Regex("\\d{8}")) || !product.matches(Regex("\\d{2}")))
            throw AccountFailure("CONFIGURATION_INVALID", "계좌 연결 설정의 형식이 올바르지 않습니다. 서버 설정을 확인해 주세요.", 503)
        return Credentials(key, secret, account, product)
    }

    private fun configurationRequired() = AccountFailure(
        "CONFIGURATION_REQUIRED", "선택한 환경의 계좌 연결이 아직 설정되지 않았습니다. 서버 설정을 확인한 후 다시 조회해 주세요.", 503)
}
