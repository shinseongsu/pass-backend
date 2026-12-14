package com.pass.corporateaction.application

import com.pass.core.Market
import com.pass.corporateaction.application.port.ActionStore
import com.pass.corporateaction.application.port.CollectRun
import com.pass.corporateaction.application.port.DartSource
import com.pass.corporateaction.application.port.EdgarSource
import com.pass.corporateaction.application.port.SourceStop
import com.pass.corporateaction.application.port.VirtualLedger
import com.pass.corporateaction.domain.DartFilings
import com.pass.corporateaction.domain.EdgarFilings
import com.pass.corporateaction.domain.FilingText
import java.time.Clock
import java.time.LocalDate
import org.springframework.stereotype.Service

/**
 * 일정 수집 (07 D9 `ca-collect`): the symbols held in virtual accounts (broker-virtual) → DART filings for domestic ones,
 * EDGAR 8-K exhibits for US ones → [ActionWriter]. A source without its key or User-Agent is skipped (`SKIPPED`), never
 * called. One `collect_run` row per source. A symbol that fails is logged and the run goes on; [SourceStop] ends the source.
 */
@Service
class CollectService(
    private val dart: DartSource,
    private val edgar: EdgarSource,
    private val ledger: VirtualLedger,
    private val writer: ActionWriter,
    private val store: ActionStore,
    private val settings: CaSettings,
    private val log: CaLog,
    private val clock: Clock,
) {
    data class Summary(val source: String, val result: String, val fetched: Int, val upserted: Int, val errorCode: String?)

    fun collect(): List<Summary> = listOf(run("DART", dart.enabled, Market.DOMESTIC, ::collectDart),
        run("EDGAR", edgar.enabled, Market.OVERSEAS, ::collectEdgar))

    private fun run(source: String, enabled: Boolean, market: Market, work: (List<String>, LocalDate, IntArray) -> Unit): Summary {
        val started = clock.instant()
        val counts = IntArray(2)
        var result = "OK"
        var code: String? = null
        if (!enabled) result = "SKIPPED" else try {
            val symbols = (ledger.heldSymbols(market) + settings.extraSymbols[market.name].orEmpty()).distinct()
            work(symbols, LocalDate.now(clock.withZone(market.zone)).minusDays(settings.lookbackDays), counts)
        } catch (stop: SourceStop) {
            result = "FAILED"; code = stop.code
        } catch (failure: RuntimeException) {
            result = "FAILED"; code = failure.javaClass.simpleName.take(32)
        }
        store.recordRun(CollectRun(source, started, clock.instant(), result, counts[0], counts[1], code))
        log.info("ca.collect.run", "source" to source, "result" to result, "fetched" to counts[0], "upserted" to counts[1], "errorCode" to code)
        return Summary(source, result, counts[0], counts[1], code)
    }

    private fun collectDart(symbols: List<String>, since: LocalDate, counts: IntArray) {
        if (symbols.isEmpty()) return
        val codes = dart.corpCodes()
        val today = LocalDate.now(clock.withZone(Market.DOMESTIC.zone))
        symbols.forEach { symbol ->
            val corp = codes[symbol] ?: return@forEach
            perSymbol(symbol) {
                dart.list(corp, since, today).forEach { item ->
                    val type = DartFilings.kindOf(item.reportName) ?: return@forEach
                    counts[0]++
                    val draft = DartFilings.draft(type, symbol, item.receiptNo, item.reportName, FilingText.rows(dart.document(item.receiptNo)))
                    if (item.remark?.contains("철") == true) writer.cancel(draft.source, draft.sourceKey)
                    else if (writer.upsert(draft)) counts[1]++
                }
            }
        }
    }

    private fun collectEdgar(symbols: List<String>, since: LocalDate, counts: IntArray) {
        if (symbols.isEmpty()) return
        val ciks = edgar.ciks()
        symbols.forEach { symbol ->
            val cik = ciks[symbol.replace('.', '-')] ?: ciks[symbol] ?: return@forEach
            perSymbol(symbol) {
                edgar.eightKs(cik, since).filter { f -> ITEMS.any { f.items.contains(it) } }.forEach { filing ->
                    val text = edgar.exhibit991(cik, filing.accession) ?: return@forEach
                    counts[0]++
                    EdgarFilings.drafts(symbol, filing.accession, "8-K ${filing.filingDate}", text).forEach { if (writer.upsert(it)) counts[1]++ }
                }
            }
        }
    }

    private fun perSymbol(symbol: String, work: () -> Unit) = try { work() } catch (stop: SourceStop) { throw stop } catch (failure: RuntimeException) {
        log.warn("ca.collect.symbol-failed", "symbol" to symbol, "errorClass" to failure.javaClass.simpleName)
    }

    private companion object {
        /** 8-K items that carry dividend or split news (7.01 공정공시, 8.01 기타, 3.03 주주 권리 변경, 5.03 정관 변경). */
        val ITEMS = listOf("7.01", "8.01", "3.03", "5.03")
    }
}
