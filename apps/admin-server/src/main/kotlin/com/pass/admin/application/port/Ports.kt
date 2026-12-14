package com.pass.admin.application.port

import com.pass.admin.domain.AuditLine
import com.pass.admin.domain.ChainedLine
import java.time.Instant

/** `admin_audit_log` (02 4.2). [append] runs in the caller's transaction, locks the chain head and adds one line. */
interface AuditStore {
    fun append(line: AuditLine): ChainedLine
    /** Newest first, at most [limit]. */
    fun recent(from: Instant?, to: Instant?, action: String?, limit: Int): List<ChainedLine>
    /** Every line in chain order, read in pages (for the chain check). */
    fun inOrder(): Sequence<ChainedLine>
    /** The head row: last ID and hash. */
    fun head(): Pair<Long, String>
    /** REQUESTED lines older than [before] whose operation has no COMPLETED line (아키텍처 Q-2). */
    fun incomplete(before: Instant): Long
}

/** `admin.audit` through the outbox, in the caller's transaction (02 7.2). */
interface AuditEvents {
    fun written(line: ChainedLine)
}

/** auth-server: the operator typed this OTP again (02 6.3). Throws [com.pass.admin.application.AdminRefusal] when not. */
fun interface OtpCheck {
    fun confirm(otp: String)
}

/**
 * A failed call to another server, already sorted (01 6.3): [Kind.REJECTED] = it answered 4xx (with its [code]),
 * [Kind.NOT_SENT] = it certainly did not get it, [Kind.FAILED] = 5xx, [Kind.UNKNOWN] = no complete answer.
 */
class TargetFailure(val kind: Kind, val target: String, val status: Int?, val code: String?) : RuntimeException("$target $kind", null, false, false) {
    enum class Kind { REJECTED, NOT_SENT, FAILED, UNKNOWN }
}

/** Calls to each server's admin API (02 6.3 오른쪽 열). Answers pass through as plain maps; they are shown, not interpreted. */
interface AdminTargets {
    fun killSwitch(): Any
    fun killSwitchOn(scope: String, reason: String): Map<String, Any?>
    fun killSwitchRelease(scope: String, reason: String, expectedVersion: Long): Map<String, Any?>
    fun limits(): Any
    fun changeLimit(scope: String, limitKey: String, value: String?, reason: String): Map<String, Any?>
    fun unknownOrders(): Map<String, Any?>
    fun recheck(orderId: String): Map<String, Any?>
    fun ledgerHolds(): Any
    fun ledgerCheck(market: String): Map<String, Any?>
    fun releaseHold(accountId: String): Map<String, Any?>
    fun premarket(market: String): Map<String, Any?>
    fun marketStatus(): Any
    /** Each broker server's health, `UNREACHABLE` for one that does not answer. Never throws. */
    fun brokerHealth(): List<Map<String, Any?>>
    fun kisBalance(environment: String): Any
    /** strategy-server (07 A6 관리자): every user's strategies and recent runs, and turning one off. */
    fun strategies(): Any
    fun strategyRuns(): Any
    fun disableStrategy(strategyId: String): Map<String, Any?>
    /** corporate-action-server (07 D7): the list with source state, confirm (optional pay date), hold, collect-and-apply now. */
    fun corporateActions(): Any
    fun confirmCorporateAction(actionId: String, payDate: String?): Map<String, Any?>
    fun holdCorporateAction(actionId: String, reason: String): Map<String, Any?>
    fun runCorporateActions(): Map<String, Any?>
    /** insight-server (07 C6, 17단계): sources (configured or not, last run), collect one now, rebuild search and graph. */
    fun insightSources(): Any
    fun runInsightSource(code: String): Map<String, Any?>
    fun reindexInsight(): Map<String, Any?>
}

/**
 * 고객 조회 (02 6.3.1): each owner server's read-only admin API. Answers pass through as plain maps (shown, not interpreted);
 * failures are [TargetFailure] like [AdminTargets]. The operator travels as the signed user, the member as a parameter.
 */
interface CustomerLookups {
    /** auth, POST: the email fragment stays out of every address (logs, traces). */
    fun searchMembers(conditions: Map<String, Any?>): Map<String, Any?>
    fun member(userId: String): Map<String, Any?>
    fun memberEmail(userId: String): Map<String, Any?>
    fun accounts(userId: String): Map<String, Any?>
    fun ledger(userId: String, accountId: String, query: Map<String, String?>): Map<String, Any?>
    fun orders(query: Map<String, String?>): Map<String, Any?>
    fun order(orderId: String, userId: String?): Map<String, Any?>
}

/** The operator's roles for [com.pass.admin.domain.ReadPolicy]. Today every operator is `ADMIN` (one role, 09 16장). */
fun interface OperatorRoles {
    fun of(operatorId: String): Set<String>
}
