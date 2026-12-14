package com.pass.core

/** 업무 계층 (서버구성_아키텍처.md 2-1장). */
enum class SystemTier {
    /** 채널계: 입구, 로그인, 주문을 만드는 쪽. */
    CHANNEL,

    /** 계정계: 원장·주문·한도·기준 정보 등 정답 기록. */
    CORE_LEDGER,

    /** 시세계: 실시간 시세 수신·배포. */
    MARKET_DATA,

    /** 대외계: 증권사·외부 발송 등 바깥 기관 연결. */
    EXTERNAL,

    /** 정보계: 분석·검색. 사본으로만 일함. */
    INFORMATION,

    /** 운영계: 운영자 조작과 감시. */
    OPERATIONS,
}

enum class ServerName(val id: String, val tier: SystemTier) {
    GATEWAY("gateway", SystemTier.CHANNEL),
    // The same gateway program started as the stream and the admin entrance (사용자 결정 2026-12-14, 02 6.1.0).
    GATEWAY_STREAM("gateway-stream", SystemTier.CHANNEL),
    GATEWAY_ADMIN("gateway-admin", SystemTier.CHANNEL),
    AUTH("auth-server", SystemTier.CHANNEL),
    STRATEGY("strategy-server", SystemTier.CHANNEL),
    BROKER_VIRTUAL("broker-virtual-server", SystemTier.CORE_LEDGER),
    TRADE("trade-server", SystemTier.CORE_LEDGER),
    RISK("risk-server", SystemTier.CORE_LEDGER),
    ACCOUNT("account-server", SystemTier.CORE_LEDGER),
    INSTRUMENT("instrument-server", SystemTier.CORE_LEDGER),
    CORPORATE_ACTION("corporate-action-server", SystemTier.CORE_LEDGER),
    MARKET("market-server", SystemTier.MARKET_DATA),
    BROKER_KIS("broker-kis-server", SystemTier.EXTERNAL),
    BROKER_KIWOOM("broker-kiwoom-server", SystemTier.EXTERNAL),
    BROKER_FAKE("broker-fake-server", SystemTier.EXTERNAL),
    // Toss Securities, read-only quotes for comparison and key owners (06 6-13, 2026-12-09).
    BROKER_TOSS("broker-toss-server", SystemTier.EXTERNAL),
    // Crypto exchanges, public quotes only (06 6-14, 2026-12-11).
    BROKER_UPBIT("broker-upbit-server", SystemTier.EXTERNAL),
    BROKER_BITHUMB("broker-bithumb-server", SystemTier.EXTERNAL),
    NOTIFICATION("notification-server", SystemTier.EXTERNAL),
    INSIGHT("insight-server", SystemTier.INFORMATION),
    ADMIN("admin-server", SystemTier.OPERATIONS),
    ;

    companion object {
        fun fromId(value: String?): ServerName? = entries.find { it.id == value }
    }
}
