package com.pass.admin.domain

import java.security.MessageDigest
import java.time.Instant

/**
 * One line of the audit log (02 4.2) before it is chained. [request] and [after] hold allow-listed values as strings only,
 * so the stored JSON reads back exactly as written and the hash can be checked years later. [action], [targetServer] and
 * [targetType] are the stored column texts, not the code's [AdminAction] (아키텍처 Q-3): renaming or removing an action
 * later must not break the chain check of lines kept forever, and the hash covers exactly what the columns say.
 */
data class AuditLine(
    val operationId: String,
    val phase: AuditPhase,
    val action: String,
    val targetServer: String,
    val targetType: String,
    val actorOperatorId: String,
    val targetId: String?,
    val environment: String?,
    val reason: String?,
    val request: Map<String, String>?,
    val after: Map<String, String>?,
    val result: AuditResult,
    val errorCode: String?,
    val stepUp: String?,
    val clientIpMasked: String,
    val traceId: String?,
    /** Microseconds at most (DATETIME(6)), so the stored time hashes the same. */
    val occurredAt: Instant,
)

/** A stored line: its place in the chain and the two hashes. */
data class ChainedLine(val id: Long, val line: AuditLine, val prevHash: String, val rowHash: String)

/**
 * The hash chain (02 4.2 ③): `row_hash = SHA-256(prev_hash + canonical(line))`. The canonical text is JSON with keys in
 * a fixed (sorted) order and every value a string or null, built here without a JSON library so it never changes with one.
 */
object AuditChain {
    const val GENESIS: String = "0000000000000000000000000000000000000000000000000000000000000000"

    fun hash(id: Long, prevHash: String, line: AuditLine): String {
        val digest = MessageDigest.getInstance("SHA-256").digest((prevHash + canonical(id, line)).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun canonical(id: Long, line: AuditLine): String = obj(sortedMapOf<String, Any?>(
        "id" to id.toString(), "operationId" to line.operationId, "phase" to line.phase.name, "action" to line.action,
        "actorOperatorId" to line.actorOperatorId, "targetServer" to line.targetServer, "targetType" to line.targetType,
        "targetId" to line.targetId, "environment" to line.environment, "reason" to line.reason, "request" to line.request,
        "after" to line.after, "result" to line.result.name, "errorCode" to line.errorCode, "stepUp" to line.stepUp,
        "clientIpMasked" to line.clientIpMasked, "traceId" to line.traceId, "occurredAt" to line.occurredAt.toString(),
    ))

    /** The first line that does not follow from the one before (or the head), or null when the whole chain holds. */
    fun firstBreak(lines: Sequence<ChainedLine>, start: Pair<Long, String> = 0L to GENESIS): Long? {
        var (lastId, lastHash) = start
        for (stored in lines) {
            if (stored.id != lastId + 1 || stored.prevHash != lastHash || hash(stored.id, stored.prevHash, stored.line) != stored.rowHash) {
                return stored.id
            }
            lastId = stored.id
            lastHash = stored.rowHash
        }
        return null
    }

    private fun obj(map: Map<String, Any?>): String = map.toSortedMap().entries.joinToString(",", "{", "}") { (key, value) ->
        "${str(key)}:${value(value)}"
    }

    @Suppress("UNCHECKED_CAST")
    private fun value(value: Any?): String = when (value) {
        null -> "null"
        is Map<*, *> -> obj(value as Map<String, Any?>)
        else -> str(value.toString())
    }

    private fun str(text: String): String = buildString {
        append('"')
        text.forEach { c ->
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }
}
