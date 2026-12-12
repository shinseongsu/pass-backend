package com.pass.contracts.redis

/**
 * 출처마다 "본인 잔고·체결 계산에 써도 됨" (사용자 결정 2026-12-09, 아키텍처 점검 G-1, 보안 S-23; 04 2-1).
 *
 * `visibility=SHARED` 값은 누구에게 보여도 되므로 언제나 쓴다. `OWNER_ONLY` 값은 출처 설정이 켜진 출처(KIS, 업비트·빗썸)일 때만
 * 계좌 주인 본인의 체결가·현재가·평가금액에 쓴다(업비트·빗썸은 사용자 결정 2026-12-11, 19-d). 토스·KRX는 약관상 제3자 제공 금지라 끔. 목록에 없는 출처, `sourceId`가
 * 없는 값도 끔(모르면 쓰지 않는다). market-server가 키 주인 요청으로 Redis에 남긴 토스 값(`QuoteService`)이 잔고·체결로
 * 새지 않게 broker-virtual·account가 이 규칙으로 거른다.
 */
object OwnAccountQuoteUse {
    /** 기본값. 서버 설정 `own-account-quote-sources`가 없으면 이것을 쓴다. */
    val DEFAULTS: Map<String, Boolean> = mapOf("KIS" to true, "TOSS" to false, "KRX" to false, "UPBIT" to true, "BITHUMB" to true)

    fun allows(sourceId: String?, visibility: String?, settings: Map<String, Boolean>): Boolean =
        visibility == QuoteVisibility.SHARED.name || (sourceId != null && settings[sourceId] == true)
}
