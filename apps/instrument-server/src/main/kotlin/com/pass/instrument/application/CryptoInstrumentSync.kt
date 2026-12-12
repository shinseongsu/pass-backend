package com.pass.instrument.application

import com.pass.contracts.internal.broker.CryptoQuotes
import com.pass.instrument.application.port.CryptoPair
import com.pass.instrument.application.port.CryptoPairSource
import com.pass.instrument.application.port.InstrumentStore
import com.pass.instrument.domain.Exchange
import com.pass.instrument.domain.InstrumentData
import com.pass.instrument.domain.InstrumentType
import com.pass.support.logging.field
import java.math.BigDecimal
import java.time.Clock
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

data class CryptoSyncResult(val result: String, val pairs: Int, val delisted: Int, val counts: UpsertCounts?)

/**
 * Upbit KRW pairs as instruments (19-d, 기획 7장): exchange UPBIT, market CRYPTO, type CRYPTO, unit 0.00000001 (C-6),
 * 유의·주의 kept to warn (C-9). A listed pair missing from Upbit's list becomes `listed=false` with today's Seoul date
 * (거래지원 종료 → risk refuses new orders, C-9/C-10). KRW pairs only (C-11). A failed or empty read changes nothing.
 * Only changed rows are written and published (`content_hash`, 03 7.3).
 */
@Service
class CryptoInstrumentSync(
    private val source: CryptoPairSource,
    private val store: InstrumentStore,
    private val instruments: InstrumentService,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger("instrument.crypto")

    fun run(): CryptoSyncResult {
        val pairs = try {
            source.pairs().filter { it.symbol.matches(CryptoQuotes.PAIR) }
        } catch (failure: RuntimeException) {
            log.atWarn().field("event", "instrument.crypto.sync").field("result", "failed").field("errorClass", failure.javaClass.simpleName)
                .log("instrument.crypto.sync")
            return CryptoSyncResult("FAILED", 0, 0, null)
        }
        if (pairs.isEmpty()) {
            log.atWarn().field("event", "instrument.crypto.sync").field("result", "empty").log("instrument.crypto.sync")
            return CryptoSyncResult("EMPTY", 0, 0, null)
        }
        val listed = pairs.mapNotNull(::data)
        val seen = listed.map { it.symbol }.toSet()
        val today = Exchange.UPBIT.today(clock)
        val gone = store.listed(Exchange.UPBIT.name).filter { it.symbol !in seen }.map {
            InstrumentData(Exchange.UPBIT, it.symbol, null, it.nameKo, it.nameEn, InstrumentType.CRYPTO, UNIT, UNIT, listed = false,
                tradingHalted = false, delistedOn = today)
        }
        val counts = (listed + gone).chunked(BATCH).map { instruments.upsert(it, SOURCE) }
            .reduce { a, b -> UpsertCounts(a.added + b.added, a.changed + b.changed, a.unchanged + b.unchanged) }
        log.atInfo().field("event", "instrument.crypto.sync").field("result", "ok").field("pairs", listed.size).field("delisted", gone.size)
            .field("added", counts.added).field("changed", counts.changed).log("instrument.crypto.sync")
        return CryptoSyncResult("OK", listed.size, gone.size, counts)
    }

    /** Null (and skipped) when Upbit's names do not fit the instrument rules. */
    private fun data(pair: CryptoPair): InstrumentData? = runCatching {
        InstrumentData(Exchange.UPBIT, pair.symbol, null, pair.nameKo.trim(), pair.nameEn?.trim()?.ifEmpty { null }, InstrumentType.CRYPTO, UNIT,
            UNIT, listed = true, tradingHalted = false, delistedOn = null, warning = pair.warning, cautions = pair.cautions.sorted())
    }.getOrNull()

    private companion object {
        const val SOURCE = "UPBIT"
        const val BATCH = 1_000
        val UNIT: BigDecimal = BigDecimal("0.00000001")
    }
}
