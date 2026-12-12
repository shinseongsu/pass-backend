package com.pass.contracts.event

import com.fasterxml.jackson.annotation.JsonInclude
import java.time.Instant

/** Topic names owned by auth-server (02-입구-인증-관리.md 7.1, 09-회원-가상계좌.md 7장). */
object AuthTopics {
    const val SECURITY = "auth.security"
    const val USER = "auth.user"
}

/** `auth.security` types (02 7.1). The event type is `auth.security.<type in lower-case-hyphen>`. */
enum class SecurityEventType(val severity: Severity) {
    LOGIN_SUCCEEDED(Severity.INFO),
    LOGIN_FAILED(Severity.WARN),
    ACCOUNT_LOCKED(Severity.CRITICAL),
    NEW_DEVICE_LOGIN(Severity.WARN),
    NEW_NETWORK_LOGIN(Severity.WARN),
    REFRESH_TOKEN_REUSED(Severity.CRITICAL),
    SESSION_REVOKED(Severity.WARN),
    STEP_UP_FAILED(Severity.WARN),
    PASSWORD_CHANGED(Severity.INFO),
    // Operators (09-회원-가상계좌.md 16장). `userId` holds the operator ID.
    OPERATOR_LOGIN_SUCCEEDED(Severity.INFO),
    OPERATOR_LOGIN_FAILED(Severity.WARN),
    OPERATOR_LOCKED(Severity.CRITICAL),
    OPERATOR_LOGGED_OUT(Severity.INFO),
    ;

    val eventType: String get() = "${AuthTopics.SECURITY}.${name.lowercase().replace('_', '-')}"

    enum class Severity { INFO, WARN, CRITICAL }
}

/**
 * Payload of `auth.security`. Only the fields of the event's type are present.
 * Never holds passwords, tokens, cookie values, the full IP or the full User-Agent.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class AuthSecurityPayload(
    val type: SecurityEventType,
    /** Null when a login named an account that does not exist. */
    val userId: String?,
    val severity: SecurityEventType.Severity,
    val ipMasked: String?,
    val deviceId: String? = null,
    val newDevice: Boolean? = null,
    val userAgentLabel: String? = null,
    val previousIpMasked: String? = null,
    val failedCount: Int? = null,
    val lockedUntil: Instant? = null,
    val lockLevel: Int? = null,
    val sessionId: String? = null,
    val reason: String? = null,
    val purpose: String? = null,
)

/** `auth.user` types (09 7장): an activated user gets virtual accounts; a withdrawn one is closed. */
enum class UserEventType {
    ACTIVATED,
    WITHDRAWN,
    ;

    val eventType: String get() = "${AuthTopics.USER}.${name.lowercase()}"
}

data class AuthUserPayload(val type: UserEventType, val userId: String)
