package com.pass.instrument.domain

import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * Exchanges this service knows (03-조회-계좌-종목.md 4.2). The market, currency and time zone follow from the exchange.
 * "Today" for a rule is the exchange's local date (아키텍처 C-11): 00:00~09:00 KST is already the next KRX day in UTC terms.
 */
enum class Exchange(val market: String, val currency: String, val zone: ZoneId) {
    KRX("DOMESTIC", "KRW", ZoneId.of("Asia/Seoul")),
    NASD("OVERSEAS", "USD", ZoneId.of("America/New_York")),
    NYSE("OVERSEAS", "USD", ZoneId.of("America/New_York")),
    AMEX("OVERSEAS", "USD", ZoneId.of("America/New_York")),

    /** 19-d: Upbit KRW market pairs (C-11). Days in Seoul (C-7). Filled from Upbit's pair list, never by hand files. */
    UPBIT("CRYPTO", "KRW", ZoneId.of("Asia/Seoul"));

    fun today(clock: Clock): LocalDate = LocalDate.now(clock.withZone(zone))

    companion object {
        fun of(value: String): Exchange? = entries.firstOrNull { it.name == value.trim().uppercase() }
    }
}

/** CRYPTO: a crypto asset pair (19-d, 기획 7장). */
enum class InstrumentType { STOCK, ETF, ETN, CRYPTO }

/** The content of one instrument, as loaded or typed in. Its hash decides whether anything changed (7.3). */
data class InstrumentData(
    val exchange: Exchange,
    val symbol: String,
    val stdCode: String?,
    val nameKo: String,
    val nameEn: String?,
    val type: InstrumentType,
    val buyUnitQty: BigDecimal?,
    val sellUnitQty: BigDecimal?,
    val listed: Boolean,
    val tradingHalted: Boolean,
    val delistedOn: LocalDate?,
    /** 19-d C-9: Upbit 유의 종목; [cautions] the 주의 kinds that are on. Warnings only, never a trading halt. */
    val warning: Boolean = false,
    val cautions: List<String> = emptyList(),
) {
    init {
        require(symbol.matches(SYMBOL)) { "symbol must be 1-32 letters, digits, '.', '-' (got '$symbol')" }
        require(nameKo.isNotBlank() && nameKo.length <= 128) { "nameKo must be 1-128 characters" }
        require(nameEn == null || nameEn.length <= 128) { "nameEn must be at most 128 characters" }
        require(stdCode == null || stdCode.matches(ISIN)) { "stdCode must be a 12-character ISIN" }
    }

    val contentHash: String
        get() = listOf(exchange, symbol, stdCode, nameKo, nameEn, type, buyUnitQty?.stripTrailingZeros()?.toPlainString(),
            sellUnitQty?.stripTrailingZeros()?.toPlainString(), listed, tradingHalted, delistedOn)
            // Warnings join only when there are any, so every stock keeps the hash it had before 19-d.
            .plus(if (warning || cautions.isNotEmpty()) listOf(warning, cautions.sorted().joinToString(",")) else emptyList())
            .joinToString("\u001f") { it?.toString() ?: "" }
            .let { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }

    private companion object {
        val SYMBOL = Regex("[A-Z0-9.\\-]{1,32}")
        val ISIN = Regex("[A-Z]{2}[A-Z0-9]{9}[0-9]")
    }
}
