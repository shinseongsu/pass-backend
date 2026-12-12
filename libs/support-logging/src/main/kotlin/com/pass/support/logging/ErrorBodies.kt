package com.pass.support.logging

/**
 * The one screen error body every server returns (02-입구-인증-관리.md 6장): `code`, `message`, `traceId`, and `requestId`
 * with the same value while screens move from `requestId` to `traceId` (아키텍처 점검 B-5). Never put exception text here.
 */
object ErrorBodies {
    fun of(code: String, message: String, extra: Map<String, Any?> = emptyMap(), traceId: String = TraceIds.current()): Map<String, Any?> =
        mapOf("code" to code, "message" to message, "traceId" to traceId, "requestId" to traceId) + extra
}
