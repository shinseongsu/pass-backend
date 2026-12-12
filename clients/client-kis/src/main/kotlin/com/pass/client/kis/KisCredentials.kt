package com.pass.client.kis

import com.pass.core.InvestEnvironment

class KisCredentials(val appKey: String, val appSecret: String, val account: String, val product: String) {
    override fun toString(): String = "KisCredentials(***)"
}

/** Reads the paper-only KIS_* settings through [lookup]. Never used for a live environment. */
class KisCredentialResolver(private val lookup: (String) -> String?) {
    fun resolve(environment: InvestEnvironment): KisCredentials {
        if (!environment.brokerPaper) throw KisFailure(KisErrorKind.CONFIGURATION_REQUIRED)
        fun value(name: String) = lookup(name)?.trim().orEmpty()
        val key = value("KIS_APP_KEY")
        val secret = value("KIS_APP_SECRET")
        val accountInput = value("KIS_ACCOUNT_NO")
        val explicitProduct = value("KIS_ACCOUNT_PRODUCT_CODE")
        if (key.isBlank() || secret.isBlank() || accountInput.isBlank()) throw KisFailure(KisErrorKind.CONFIGURATION_REQUIRED)
        // Accept one variable with 8-2 or 10 digits, or the two separate variables.
        val joined = accountInput.replace("-", "")
        val split = joined.length == 10 && explicitProduct.isBlank()
        val account = if (split) joined.take(8) else joined
        val product = if (split) joined.takeLast(2) else explicitProduct
        if (!account.matches(Regex("\\d{8}")) || !product.matches(Regex("\\d{2}"))) throw KisFailure(KisErrorKind.CONFIGURATION_INVALID)
        return KisCredentials(key, secret, account, product)
    }
}
