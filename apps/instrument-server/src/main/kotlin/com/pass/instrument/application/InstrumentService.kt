package com.pass.instrument.application

import com.pass.contracts.event.InstrumentPayload
import com.pass.instrument.application.port.AfterCommit
import com.pass.instrument.application.port.InstrumentStore
import com.pass.instrument.application.port.ReferenceCache
import com.pass.instrument.application.port.ReferenceEvents
import com.pass.instrument.application.port.SearchHit
import com.pass.instrument.application.port.SearchIndex
import com.pass.instrument.domain.Chosung
import com.pass.instrument.domain.Exchange
import com.pass.instrument.domain.Instrument
import com.pass.instrument.domain.InstrumentData
import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class UpsertCounts(val added: Int, val changed: Int, val unchanged: Int)

data class SearchResult(val hits: List<SearchHit>, val degraded: Boolean)

/**
 * Instruments: write only what changed, publish it, then refresh the search copy and the cache (03 7.3, 8장).
 * Search falls back to a MySQL prefix match when Elasticsearch is down (6.4).
 */
@Service
class InstrumentService(
    private val store: InstrumentStore,
    private val search: SearchIndex,
    private val cache: ReferenceCache,
    private val events: ReferenceEvents,
    private val afterCommit: AfterCommit,
) {
    private val log = LoggerFactory.getLogger("instrument")

    /** One batch in one transaction; callers keep batches to about 1,000 rows (03 8장). */
    @Transactional
    fun upsert(batch: List<InstrumentData>, source: String): UpsertCounts {
        // The same symbol twice in one batch: the last row wins.
        val unique = batch.associateBy { it.exchange to it.symbol }.values
        val existing = unique.associateWith { store.find(it.exchange.name, it.symbol) }
        val ids = store.nextIds(existing.count { it.value == null }).iterator()
        var added = 0
        var changed = 0
        val written = mutableListOf<Instrument>()
        for ((data, found) in existing) {
            val instrument = found ?: Instrument(ids.next(), data.exchange.market, data.exchange.name, data.symbol)
            if (!instrument.apply(data, source, isNew = found == null)) continue
            store.save(instrument)
            events.instrument(instrument.payload(), instrument.version)
            written += instrument
            if (found == null) added++ else changed++
        }
        afterCommit.run {
            written.forEach { cache.evictInstrument(it.exchange, it.symbol) }
            search.index(written)
        }
        return UpsertCounts(added, changed, unique.size - added - changed)
    }

    @Transactional(readOnly = true)
    fun detail(exchange: String, symbol: String): InstrumentPayload {
        val ex = Exchange.of(exchange) ?: throw notFound()
        val key = symbol.trim().uppercase()
        cache.instrument(ex.name, key)?.let { return it }
        val payload = store.find(ex.name, key)?.payload() ?: throw notFound()
        cache.putInstrument(payload)
        return payload
    }

    fun search(query: String, market: String?, limit: Int): SearchResult {
        val q = query.trim().take(MAX_QUERY)
        if (q.isEmpty()) return SearchResult(emptyList(), degraded = false)
        val size = limit.coerceIn(1, MAX_LIMIT)
        return try {
            SearchResult(search.search(q, market, size), degraded = false)
        } catch (failure: RuntimeException) {
            log.atWarn().field("event", "instrument.search.degraded").field("result", "fallback")
                .field("errorClass", failure.javaClass.simpleName).log("instrument.search.degraded")
            // Initial-consonant search needs the search index; the database fallback has no answer for it.
            val hits = if (Chosung.isInitialsOnly(q)) emptyList() else store.prefixSearch(q, market, size).map { it.hit() }
            SearchResult(hits, degraded = true)
        }
    }

    /** Rebuilds the search copy from MySQL (after Elasticsearch lost data or the mapping changed). */
    fun reindex(): Int {
        var after = 0L
        var count = 0
        while (true) {
            val page = store.page(after, PAGE)
            if (page.isEmpty()) return count
            search.index(page)
            count += page.size
            after = page.last().instrumentId
        }
    }

    /** 19-d: the Upbit KRW pairs instrument lists now (market-server only, which decides who may see them, C-13). */
    @Transactional(readOnly = true)
    fun cryptoPairs(): List<InstrumentPayload> = store.listed(Exchange.UPBIT.name).map { it.payload() }

    /**
     * 17단계: listed stocks, ETFs and ETNs of one market (DOMESTIC or OVERSEAS) for insight-server's filing collection
     * (07 C4: the instrument list is the collection target). Coins are never listed here.
     */
    @Transactional(readOnly = true)
    fun listedIn(market: String): List<InstrumentPayload> {
        val exchanges = Exchange.entries.filter { it.market == market.trim().uppercase() && it != Exchange.UPBIT }
        if (exchanges.isEmpty()) throw ReferenceFailure(400, "MARKET_INVALID", "시장은 DOMESTIC, OVERSEAS입니다.")
        return exchanges.flatMap { store.listed(it.name) }.map { it.payload() }
    }

    private fun Instrument.hit() = SearchHit(instrumentId, market, exchange, symbol, nameKo, nameEn, instrumentType, listed)

    private fun notFound() = ReferenceFailure(404, "INSTRUMENT_NOT_FOUND", "종목을 찾을 수 없습니다.")

    private companion object {
        const val MAX_QUERY = 64
        const val MAX_LIMIT = 50
        const val PAGE = 500
    }
}
