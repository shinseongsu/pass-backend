package com.pass.admin.application

/** A request admin-server refuses or could not carry out, with the status and the screen's Korean sentence (02 6.3). */
class AdminRefusal(val status: Int, val code: String, override val message: String) : RuntimeException(message, null, false, false) {
    companion object {
        fun otpRequired() = AdminRefusal(428, "STEP_UP_REQUIRED", "이 작업은 OTP 번호를 다시 입력해야 해요.")
        fun otpInvalid() = AdminRefusal(403, "STEP_UP_INVALID", "OTP 번호가 맞지 않아요.")
        fun locked() = AdminRefusal(423, "ACCOUNT_LOCKED", "OTP 실패가 많아 운영자 계정이 잠겼어요. 서버에서 잠금을 풀어야 해요.")
        fun reason() = AdminRefusal(400, "REASON_REQUIRED", "사유를 1~200자로 적어 주세요.")
        fun invalid(code: String) = AdminRefusal(400, code, "요청 값을 확인해 주세요.")
        fun auditUnavailable() = AdminRefusal(503, "AUDIT_UNAVAILABLE", "감사 기록을 남길 수 없어 작업하지 않았어요.")
        fun authUnavailable() = AdminRefusal(503, "AUTH_UNAVAILABLE", "OTP를 확인할 수 없어 작업하지 않았어요.")
        fun readNotAllowed() = AdminRefusal(403, "READ_NOT_ALLOWED", "이 운영자 역할로는 볼 수 없는 정보예요.")
        fun readAuditUnavailable() = AdminRefusal(503, "AUDIT_UNAVAILABLE", "조회 기록을 남길 수 없어 보여 드리지 않았어요.")
    }
}
