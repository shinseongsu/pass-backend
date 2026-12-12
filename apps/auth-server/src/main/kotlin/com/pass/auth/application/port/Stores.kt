package com.pass.auth.application.port

import com.pass.auth.domain.AppUser
import com.pass.auth.domain.EmailToken
import com.pass.auth.domain.EmailTokenPurpose
import com.pass.auth.domain.LocalCredential
import com.pass.auth.domain.TermsAgreement
import com.pass.auth.domain.UserDevice
import java.time.Instant

/** MySQL `auth` schema. Callers run inside one transaction per use case. */
interface UserAccounts {
    fun user(id: String): AppUser?
    fun credentialByEmail(email: String): LocalCredential?
    fun credential(userId: String): LocalCredential?
    fun save(user: AppUser): AppUser
    fun save(credential: LocalCredential): LocalCredential
    fun saveTerms(agreements: List<TermsAgreement>)
    fun deleteCredential(userId: String)
}

interface EmailTokens {
    fun save(token: EmailToken): EmailToken
    fun byHash(hash: String): EmailToken?
    /** Marks every still-usable token of this purpose as used, so only the newest mail works. Returns the count. */
    fun retireOpen(userId: String, purpose: EmailTokenPurpose, now: Instant): Long
}

interface Devices {
    fun find(userId: String, deviceKeyHash: String): UserDevice?
    fun save(device: UserDevice): UserDevice
    fun deleteAll(userId: String)
}
