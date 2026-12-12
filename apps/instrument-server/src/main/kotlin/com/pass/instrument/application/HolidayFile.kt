package com.pass.instrument.application

import com.pass.instrument.domain.CalendarMarket
import com.pass.instrument.domain.DayFlags
import java.io.Reader
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** One line of a holiday file: a day that is not a normal trading day, or a correction back to one. */
data class HolidayEntry(val market: CalendarMarket, val date: LocalDate, val status: HolidayStatus, val note: String?) {
    fun flags(): DayFlags = when (status) {
        HolidayStatus.CLOSED -> DayFlags.CLOSED
        HolidayStatus.OPEN -> DayFlags(businessDay = true, tradingDay = true, openDay = true, settlementDay = true, earlyClose = false)
        HolidayStatus.EARLY_CLOSE -> DayFlags(businessDay = true, tradingDay = true, openDay = true, settlementDay = true, earlyClose = true)
    }
}

/** CLOSED = market holiday, EARLY_CLOSE = US half day (regular session ends early), OPEN = undo a wrong entry. */
enum class HolidayStatus { CLOSED, EARLY_CLOSE, OPEN }

data class HolidayFileResult(val entries: List<HolidayEntry>, val rejected: List<String>)

/**
 * Reads the holiday file of `pnpm instrument:command import-holidays --file=...` (03-조회-계좌-종목.md 13-2).
 * Header `market,date,status,note`; `#` lines and blank lines are skipped. Example:
 * ```
 * market,date,status,note
 * DOMESTIC,2026-12-31,CLOSED,연말 휴장일
 * US,2026-11-27,EARLY_CLOSE,추수감사절 다음 날
 * ```
 */
object HolidayFile {
    private val required = listOf("market", "date", "status")

    fun read(reader: Reader): HolidayFileResult {
        val entries = mutableListOf<HolidayEntry>()
        val rejected = mutableListOf<String>()
        val seen = mutableMapOf<Pair<CalendarMarket, LocalDate>, Int>()
        var header: List<String>? = null
        reader.buffered().useLines { lines ->
            lines.forEachIndexed { index, raw ->
                val line = raw.removePrefix("﻿")
                if (line.isBlank() || line.startsWith("#")) return@forEachIndexed
                val fields = Csv.split(line).map { it.trim() }
                if (header == null) {
                    header = fields.map { it.lowercase() }
                    require(header!!.containsAll(required)) { "header must contain ${required.joinToString(",")}" }
                    return@forEachIndexed
                }
                val lineNo = index + 1
                runCatching { parse(header!!.zip(fields).toMap()) }
                    .onSuccess { entry ->
                        val first = seen.putIfAbsent(entry.market to entry.date, lineNo)
                        if (first != null) rejected += "line $lineNo: ${entry.market} ${entry.date} is already on line $first"
                        else entries += entry
                    }
                    .onFailure { rejected += "line $lineNo: ${it.message}" }
            }
        }
        requireNotNull(header) { "the file is empty" }
        return HolidayFileResult(entries, rejected)
    }

    private fun parse(row: Map<String, String>): HolidayEntry {
        val market = CalendarMarket.of(row["market"].orEmpty()) ?: throw IllegalArgumentException("market must be DOMESTIC or US")
        val date = try { LocalDate.parse(row["date"].orEmpty()) } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("date must look like 2026-12-31")
        }
        val status = HolidayStatus.entries.firstOrNull { it.name == row["status"].orEmpty().uppercase() }
            ?: throw IllegalArgumentException("status must be CLOSED, EARLY_CLOSE or OPEN")
        require(status != HolidayStatus.EARLY_CLOSE || market == CalendarMarket.US) { "EARLY_CLOSE is for US only" }
        require(status == HolidayStatus.CLOSED || date.dayOfWeek.value <= 5) { "$date is a weekend; only CLOSED is allowed" }
        return HolidayEntry(market, date, status, row["note"]?.ifBlank { null })
    }
}
