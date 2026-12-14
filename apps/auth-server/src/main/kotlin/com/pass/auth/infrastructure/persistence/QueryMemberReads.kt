package com.pass.auth.infrastructure.persistence

import com.pass.auth.application.port.LinkedProvider
import com.pass.auth.application.port.LoginRecord
import com.pass.auth.application.port.MemberCriteria
import com.pass.auth.application.port.MemberReads
import com.pass.auth.application.port.MemberRecord
import com.pass.auth.domain.QAppUser
import com.pass.auth.domain.QLocalCredential
import com.pass.auth.domain.QSocialIdentity
import com.querydsl.core.Tuple
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper

/**
 * Operators' member lookups (02 6.3.1) with QueryDSL: optional conditions, a left join to `local_credential` (social-only
 * users have no row) and a cursor on the UUID v7 user ID. Read-only; nothing here writes.
 */
@Repository
class QueryMemberReads(private val queries: JPAQueryFactory, private val mapper: JsonMapper) : MemberReads {
    private val user = QAppUser.appUser
    private val credential = QLocalCredential.localCredential
    private val social = QSocialIdentity.socialIdentity
    private val event = QSecurityEventRecord.securityEventRecord

    override fun search(criteria: MemberCriteria): List<MemberRecord> {
        val conditions = listOfNotNull(
            criteria.userId?.let(user.id::eq),
            criteria.emailPart?.let { part -> credential.loginEmail.contains(part).or(user.contactEmail.lower().contains(part)) },
            criteria.joinedFrom?.let(user.createdAt::goe),
            criteria.joinedTo?.let(user.createdAt::lt),
            criteria.after?.let(user.id::lt),
        )
        return select().where(*conditions.toTypedArray<BooleanExpression>()).orderBy(user.id.desc()).limit(criteria.limit.toLong())
            .fetch().map(::record)
    }

    override fun one(userId: String): MemberRecord? = select().where(user.id.eq(userId)).fetchOne()?.let(::record)

    override fun providers(userIds: Collection<String>): List<LinkedProvider> = if (userIds.isEmpty()) emptyList() else
        queries.selectFrom(social).where(social.userId.`in`(userIds)).fetch()
            .map { LinkedProvider(it.userId, it.provider, it.linkedAt, it.lastLoginAt) }

    override fun recentLogins(userId: String, types: Collection<String>, limit: Int): List<LoginRecord> =
        queries.selectFrom(event).where(event.userId.eq(userId), event.type.`in`(types)).orderBy(event.occurredAt.desc())
            .limit(limit.toLong()).fetch().map { stored ->
                // Only these fields leave auth: never the session ID, the device ID or anything else the payload may hold.
                val detail = runCatching { mapper.readTree(stored.detail) }.getOrNull()
                LoginRecord(stored.type, stored.occurredAt, detail?.get("ipMasked")?.takeIf { it.isString }?.asString(),
                    detail?.get("userAgentLabel")?.takeIf { it.isString }?.asString())
            }

    private fun select() = queries.select(user.id, user.status, user.displayName, credential.loginEmail, user.contactEmail,
        credential.emailVerifiedAt, user.contactEmailVerifiedAt, user.createdAt, user.lockedUntil, user.lockLevel, user.withdrawnAt)
        .from(user).leftJoin(credential).on(credential.userId.eq(user.id))

    private fun record(row: Tuple) = MemberRecord(
        row.get(user.id)!!, row.get(user.status)!!, row.get(user.displayName)!!, row.get(credential.loginEmail), row.get(user.contactEmail),
        row.get(credential.emailVerifiedAt) != null || row.get(user.contactEmailVerifiedAt) != null, row.get(user.createdAt)!!,
        row.get(user.lockedUntil), row.get(user.lockLevel) ?: 0, row.get(user.withdrawnAt),
    )
}
