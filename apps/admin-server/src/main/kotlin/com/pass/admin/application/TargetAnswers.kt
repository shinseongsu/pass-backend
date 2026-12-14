package com.pass.admin.application

import com.pass.admin.application.port.TargetFailure
import com.pass.admin.domain.AuditResult

/** How a target's answer becomes an audit line and a screen message (02 6.3 5번). */
object TargetAnswers {
    private val messages = mapOf(
        "VERSION_CHANGED" to "그사이 상태가 바뀌었어요. 다시 읽은 뒤 시도해 주세요.",
        "LEDGER_STILL_MISMATCHED" to "원장이 아직 맞지 않아 보류를 풀지 않았어요.",
        "ORDER_NOT_FOUND" to "주문을 찾을 수 없어요.",
        "ACCOUNT_NOT_FOUND" to "열린 계좌를 찾을 수 없어요.",
        "SCOPE_NOT_FOUND" to "그 범위의 긴급 정지가 없어요.",
        "LIMIT_KEY_UNKNOWN" to "모르는 한도 이름이에요.",
        "LIMIT_SCOPE_INVALID" to "범위는 GLOBAL, MARKET:시장, USER:사용자ID 중 하나예요.",
        "LIMIT_VALUE_INVALID" to "한도 값을 확인해 주세요. 횟수·시간은 1 이상 정수, 금액·비율은 0 이상(소수 4자리까지)이에요.",
        "REASON_REQUIRED" to "사유를 1~200자로 적어 주세요.",
    )

    /** The audit result and the refusal shown to the operator. Nothing is ever sent again. */
    fun refusal(failure: TargetFailure): Pair<AuditResult, AdminRefusal> = when (failure.kind) {
        TargetFailure.Kind.REJECTED -> AuditResult.REJECTED to AdminRefusal(failure.status ?: 400, failure.code ?: "TARGET_REJECTED",
            messages[failure.code] ?: "대상 서버가 요청을 거절했어요.")
        TargetFailure.Kind.NOT_SENT -> AuditResult.FAILED to AdminRefusal(503, "TARGET_UNREACHABLE", "대상 서버에 연결하지 못했어요. 작업은 일어나지 않았어요.")
        TargetFailure.Kind.FAILED -> AuditResult.FAILED to AdminRefusal(502, "TARGET_FAILED", "대상 서버에서 오류가 났어요. 상태를 다시 확인해 주세요.")
        TargetFailure.Kind.UNKNOWN -> AuditResult.UNKNOWN to AdminRefusal(504, "RESULT_UNKNOWN", "대상 서버의 답을 받지 못했어요. 대상 서버에서 상태를 확인하세요.")
    }

    /** Top-level plain values of an answer as strings for `after_json` (nested lists and objects are left out). */
    fun summary(answer: Map<String, Any?>): Map<String, String> = answer.entries.asSequence()
        .filter { (_, value) -> value is String || value is Number || value is Boolean }
        .take(MAX_FIELDS).associate { (key, value) -> key.take(MAX_KEY) to value.toString().take(MAX_VALUE) }

    private const val MAX_FIELDS = 20
    private const val MAX_KEY = 40
    private const val MAX_VALUE = 200
}
