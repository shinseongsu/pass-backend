package com.pass.auth.application

import com.pass.auth.application.port.UserAccounts
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** What the screen may show about the logged-in user. No secrets, no internal state. */
data class UserView(val id: String, val displayName: String, val email: String?, val roles: List<String>)

@Service
class ProfileService(private val accounts: UserAccounts) {
    @Transactional(readOnly = true)
    fun view(userId: String): UserView {
        val user = accounts.user(userId) ?: throw AuthFailure.unauthenticated()
        return UserView(user.id, user.displayName, user.contactEmail, user.roleList)
    }
}
