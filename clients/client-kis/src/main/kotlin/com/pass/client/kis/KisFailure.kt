package com.pass.client.kis

/** Why a KIS call failed. `detail` is a fixed, user-safe sentence; KIS's own message text is never kept. */
enum class KisErrorKind(val detail: String) {
    CONFIGURATION_REQUIRED("선택한 환경의 계좌 연결이 아직 설정되지 않았습니다. 서버 설정을 확인한 후 다시 조회해 주세요."),
    CONFIGURATION_INVALID("계좌 연결 설정의 형식이 올바르지 않습니다. 서버 설정을 확인해 주세요."),
    AUTHENTICATION_FAILED("선택한 환경의 인증에 실패했습니다. 서버의 앱 키와 시크릿 설정을 확인해 주세요."),
    BROKER_REJECTED("증권사에서 계좌 조회를 거절했습니다. 선택한 투자 환경과 서버의 계좌 설정을 확인해 주세요."),
    INVALID_RESPONSE("증권사 응답을 확인할 수 없습니다. 잠시 후 다시 조회해 주세요."),
    PAGINATION_FAILED("전체 잔고를 불러오지 못했습니다. 잠시 후 다시 조회해 주세요."),
    PAGINATION_LIMIT("조회 결과가 많아 전체 잔고를 확인하지 못했습니다."),
    UPSTREAM_UNREACHABLE("증권사 서버에 연결하지 못했습니다. 잠시 후 다시 조회해 주세요."),
    UPSTREAM_HTTP_ERROR("증권사 서버에서 조회 요청을 처리하지 못했습니다."),
    RATE_LIMITED("조회 요청이 많습니다. 잠시 후 다시 조회해 주세요."),
    // A current price of 0 or blank: KIS knows no price for this code. Which msg_cd KIS gives for an unknown code is
    // not in kis-docs (확인 필요), so only the empty price is read as "no such symbol".
    INVALID_SYMBOL("시세를 찾을 수 없는 종목입니다."),
}

class KisFailure(
    val kind: KisErrorKind,
    val detail: String = kind.detail,
    brokerCode: String? = null,
) : RuntimeException(detail) {
    /** KIS msg_cd, kept only when it has the documented 8-character shape. */
    val brokerCode: String? = brokerCode?.takeIf { it.matches(Regex("[A-Z0-9]{8}")) }
}
