package com.pass.instrument.application

import com.pass.instrument.domain.Exchange
import com.pass.instrument.domain.InstrumentData
import com.pass.instrument.domain.InstrumentType
import java.io.Reader
import java.math.BigDecimal
import org.springframework.stereotype.Service

data class ImportReport(val added: Int, val changed: Int, val unchanged: Int, val rejected: List<String>)

/**
 * Loads instruments from a CSV file (사용자 결정 1: hand entry and file loading while live keys are off).
 * Header: `exchange,symbol,std_code,name_ko,name_en,type,buy_unit_qty,sell_unit_qty,listed`.
 * Bad lines are reported and skipped; good lines are written in batches of 1,000 (03 8장).
 */
@Service
class ImportService(private val instruments: InstrumentService) {
    fun importCsv(reader: Reader, source: String = "FILE"): ImportReport {
        val rejected = mutableListOf<String>()
        val batch = mutableListOf<InstrumentData>()
        var added = 0
        var changed = 0
        var unchanged = 0
        fun flush() {
            if (batch.isEmpty()) return
            val counts = instruments.upsert(batch, source)
            added += counts.added; changed += counts.changed; unchanged += counts.unchanged
            batch.clear()
        }
        reader.buffered().useLines { lines ->
            var header: List<String>? = null
            lines.forEachIndexed { index, raw ->
                if (raw.isBlank() || raw.startsWith("#")) return@forEachIndexed
                val fields = Csv.split(raw)
                if (header == null) {
                    header = fields.map { it.trim().lowercase() }
                    require(header!!.containsAll(REQUIRED)) { "CSV header must contain ${REQUIRED.joinToString(",")}" }
                    return@forEachIndexed
                }
                val row = header!!.zip(fields).toMap()
                runCatching { parse(row) }
                    .onSuccess { batch += it; if (batch.size >= BATCH) flush() }
                    .onFailure { rejected += "line ${index + 1}: ${it.message}" }
            }
        }
        flush()
        return ImportReport(added, changed, unchanged, rejected)
    }

    private fun parse(row: Map<String, String>): InstrumentData {
        fun text(name: String) = row[name]?.trim()?.ifEmpty { null }
        fun number(name: String) = text(name)?.let { BigDecimal(it) }
        val exchange = Exchange.of(text("exchange") ?: "") ?: throw IllegalArgumentException("unknown exchange '${row["exchange"]}'")
        val type = text("type")?.uppercase()?.let { value -> InstrumentType.entries.firstOrNull { it.name == value } }
            ?: throw IllegalArgumentException("type must be STOCK, ETF or ETN")
        val listed = when (text("listed")?.lowercase()) { null, "true", "y", "1" -> true; "false", "n", "0" -> false
            else -> throw IllegalArgumentException("listed must be true or false") }
        return InstrumentData(exchange, (text("symbol") ?: "").uppercase(), text("std_code")?.uppercase(),
            text("name_ko") ?: throw IllegalArgumentException("name_ko is required"), text("name_en"), type,
            number("buy_unit_qty"), number("sell_unit_qty"), listed, tradingHalted = false, delistedOn = null)
    }

    private companion object {
        const val BATCH = 1_000
        val REQUIRED = listOf("exchange", "symbol", "name_ko", "type")
    }
}

/** A small RFC 4180 line splitter: commas, double-quoted fields, doubled quotes inside quotes. */
internal object Csv {
    fun split(line: String): List<String> {
        val fields = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { current.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { fields += current.toString(); current.clear() }
                else -> current.append(c)
            }
            i++
        }
        fields += current.toString()
        return fields
    }
}
