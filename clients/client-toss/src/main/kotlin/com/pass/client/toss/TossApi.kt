package com.pass.client.toss

/**
 * The only Toss calls this project may make (toss-docs, REST v1.2.32 copy; 06 6-13 허용 경로). Read-only by the user's
 * rule: `POST /oauth2/token` (issueOAuth2Token, #/paths/~1oauth2~1token/post) is the one POST, for authentication.
 * `GET /api/v1/prices` (getPrices): `symbols` up to 200, comma separated; answer `result[]` of
 * `symbol`, `timestamp` (nullable), `lastPrice` (decimal string), `currency` (PriceResponse).
 */
enum class TossEndpoint(val method: String, val path: String, val operationId: String, val rateGroup: String) {
    TOKEN("POST", "/oauth2/token", "issueOAuth2Token", "AUTH"),
    PRICES("GET", "/api/v1/prices", "getPrices", "MARKET_DATA"),
}

enum class TossErrorKind(val detail: String) {
    CONFIGURATION_REQUIRED("토스증권 연결이 아직 설정되지 않았습니다."),
    AUTHENTICATION_FAILED("토스증권 인증에 실패했습니다. 서버 설정을 확인해 주세요."),
    RATE_LIMITED("토스증권 호출 한도에 걸렸습니다. 잠시 후 다시 시도해 주세요."),
    UPSTREAM_UNREACHABLE("토스증권 서버에 연결하지 못했습니다."),
    UPSTREAM_HTTP_ERROR("토스증권 서버가 요청을 처리하지 못했습니다."),
    INVALID_RESPONSE("토스증권 응답을 확인할 수 없습니다."),
    INVALID_SYMBOL("시세를 찾을 수 없는 종목입니다."),
}

/** [code] is Toss's `error.code` (e.g. `rate-limit-exceeded`), kept only when it has the documented kebab-case shape. */
class TossFailure(val kind: TossErrorKind, code: String? = null, val retryAfterSeconds: Long? = null) : RuntimeException(kind.detail) {
    val code: String? = code?.takeIf { it.matches(Regex("[a-z0-9\\-]{1,48}")) }
}

class TossCredentials(val clientId: String, val clientSecret: String) {
    override fun toString(): String = "TossCredentials(***)"
}
