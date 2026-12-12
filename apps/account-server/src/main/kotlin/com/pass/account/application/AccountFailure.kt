package com.pass.account.application

enum class AccountError(val message: String) {
    INVALID_ENVIRONMENT("올바른 투자 환경을 선택해 주세요."),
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
    INTERNAL_ERROR("계좌를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요."),
    ACCOUNT_NOT_FOUND("계좌를 찾을 수 없습니다."),
    LOGIN_REQUIRED("로그인이 필요합니다."),
    ACCOUNT_NOT_READY("계좌 정보를 아직 준비하는 중입니다. 잠시 후 다시 조회해 주세요."),
    INVALID_RANGE("조회 기간은 시작일이 종료일보다 앞이고 366일 이내여야 합니다."),

    // 계좌 초기화 (결정 B4): 409 answers the screen shows as they are.
    RESET_MARKET_OPEN("장이 끝난 뒤 초기화할 수 있어요."),
    RESET_ALREADY_TODAY("이 계좌는 오늘 이미 초기화했어요. 내일 다시 할 수 있어요."),
    ACCOUNT_CLOSED("이미 닫힌 계좌예요. 계좌를 다시 불러와 주세요."),
    ;

    /** True for a refusal of the reset itself (409): nothing changed. */
    val resetRefusal: Boolean get() = this == RESET_MARKET_OPEN || this == RESET_ALREADY_TODAY || this == ACCOUNT_CLOSED
}

class AccountFailure(
    val error: AccountError,
    override val message: String = error.message,
    brokerCode: String? = null,
) : RuntimeException(message) {
    val code: String get() = error.name
    val brokerCode: String? = brokerCode?.takeIf { it.matches(Regex("[A-Z0-9]{8}")) }
}
