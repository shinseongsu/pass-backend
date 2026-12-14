package com.pass.auth.application.port

import com.pass.auth.domain.SocialProvider
import com.pass.auth.domain.UserStatus
import java.time.Instant

/** What operators may search by (02 6.3.1). [emailPart] is lower-case; [after] is the last user ID of the page before. */
data class MemberCriteria(
    val emailPart: String?, val userId: String?, val joinedFrom: Instant?, val joinedTo: Instant?, val after: String?, val limit: Int,
)

/** One customer as stored: the raw emails stay inside auth-server (the queries mask them before answering). */
data class MemberRecord(
    val userId: String, val status: UserStatus, val displayName: String, val loginEmail: String?, val contactEmail: String?,
    val emailVerified: Boolean, val joinedAt: Instant, val lockedUntil: Instant?, val lockLevel: Int, val withdrawnAt: Instant?,
)

data class LinkedProvider(val userId: String, val provider: SocialProvider, val linkedAt: Instant, val lastLoginAt: Instant?)

/** One login-related `security_event`, already reduced to the allow-listed fields (no session ID, no full IP). */
data class LoginRecord(val type: String, val occurredAt: Instant, val ipMasked: String?, val device: String?)

/** Read-only lookups for operators (`auth` schema). Callers run in a read-only transaction. */
interface MemberReads {
    /** Newest first (user IDs are UUID v7), at most [MemberCriteria.limit] rows. */
    fun search(criteria: MemberCriteria): List<MemberRecord>
    fun one(userId: String): MemberRecord?
    fun providers(userIds: Collection<String>): List<LinkedProvider>
    fun recentLogins(userId: String, types: Collection<String>, limit: Int): List<LoginRecord>
}
