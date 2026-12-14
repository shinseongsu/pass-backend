package com.pass.insight.domain

/**
 * 랭킹 (07 C9 다시 정함, 17단계). Only rankings made of insight's own data: [DISCLOSURES] = filings per stock in the
 * window. Price rankings (거래량·등락률) need quotes shown to other users, which the 시세 재배포 rule does not allow yet
 * (04 2-1), and the 1-minute bars of the data platform (13~15단계) — they are listed so the API can say why they are off.
 */
enum class RankingCode(val available: Boolean) {
    DISCLOSURES(true),
    VOLUME(false),
    CHANGE_UP(false),
    ;

    companion object {
        fun of(value: String): RankingCode? = entries.firstOrNull { it.name == value.trim().uppercase() }
    }
}

data class RankingRow(val rank: Int, val market: String, val symbol: String, val name: String?, val count: Long)
