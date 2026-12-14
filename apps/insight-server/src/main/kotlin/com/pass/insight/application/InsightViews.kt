package com.pass.insight.application

import com.pass.contracts.event.CorporateActionSchedulePayload
import com.pass.insight.application.port.FilingStore
import com.pass.insight.application.port.Graph
import com.pass.insight.application.port.GraphAction
import com.pass.insight.application.port.GraphView
import com.pass.insight.application.port.InsightTables
import com.pass.insight.application.port.ResultCache
import com.pass.insight.domain.RankingCode
import com.pass.insight.domain.RankingRow
import com.pass.insight.domain.StockRef
import java.time.Clock
import java.time.Instant
import org.springframework.stereotype.Service
import tools.jackson.databind.json.JsonMapper

/** [available] false: Neo4j did not answer; the screen shows the filing list without relations (07 C10). */
data class GraphAnswer(val available: Boolean, val view: GraphView?)

/** `scope = LISTED_FILINGS`: counted over collected filings of instrument's listed stocks (not a market-wide price ranking). */
data class RankingAnswer(val code: String, val market: String, val scope: String, val windowDays: Long, val items: List<RankingRow>, val asOf: Instant)

/**
 * 관계 (07 C4 Neo4j), 랭킹 (07 C9, 17단계 다시 정함), 권리 일정 → 그래프 (07 C7). Rankings are filing counts per stock in
 * the window; price rankings stay off (시세 재배포 규칙, data platform) and answer 409 with the reason.
 */
@Service
class InsightViews(
    private val graph: Graph,
    private val store: FilingStore,
    private val tables: InsightTables,
    private val directory: StockDirectory,
    private val cache: ResultCache,
    private val settings: InsightSettings,
    private val mapper: JsonMapper,
    private val log: InsightLog,
    private val clock: Clock,
) {
    fun graph(market: String, symbol: String): GraphAnswer {
        val stock = InsightQueries.stock(market, symbol)!!
        val view = try { graph.view(stock, peers = 8, documents = 10) } catch (failure: RuntimeException) {
            log.warn("insight.graph.unavailable", "errorClass" to failure.javaClass.simpleName)
            return GraphAnswer(false, null)
        }
        return GraphAnswer(true, view ?: throw InsightFailure(404, "STOCK_NOT_FOUND", "이 종목의 공시 정보가 아직 없어요."))
    }

    fun ranking(code: String, market: String?): RankingAnswer {
        val ranking = RankingCode.of(code) ?: throw InsightFailure(404, "RANKING_UNKNOWN", "없는 순위예요.")
        if (!ranking.available) throw InsightFailure(409, "RANKING_UNAVAILABLE", "시세 순위는 아직 보여 드릴 수 없어요.")
        val setting = tables.ranking(ranking.name)?.takeIf { it.enabled } ?: throw InsightFailure(409, "RANKING_OFF", "이 순위는 꺼져 있어요.")
        val m = market?.trim()?.uppercase() ?: "DOMESTIC"
        if (m !in setOf("DOMESTIC", "OVERSEAS")) throw InsightFailure(400, "MARKET_INVALID", "시장은 DOMESTIC, OVERSEAS예요.")
        val key = "insight:ranking:${ranking.name}:$m"
        cache.get(key)?.let { return mapper.readValue(it, RankingAnswer::class.java) }
        val now = clock.instant()
        val counts = store.countsBySymbol(m, now.minusSeconds(setting.windowSec), setting.topN)
        val answer = RankingAnswer(ranking.name, m, "LISTED_FILINGS", setting.windowSec / 86_400,
            counts.mapIndexed { i, (symbol, count) -> RankingRow(i + 1, m, symbol, directory.name(m, symbol), count) }, now)
        cache.put(key, mapper.writeValueAsString(answer), settings.rankingCacheSeconds)
        return answer
    }

    /** `corporate-action.schedule` (07 C7): MERGE the action onto its stock; an older version changes nothing. */
    fun onSchedule(payload: CorporateActionSchedulePayload, version: Long) {
        val ratio = payload.ratio?.let { "${it.from.stripTrailingZeros().toPlainString()}:${it.to.stripTrailingZeros().toPlainString()}" }
        graph.corporateAction(GraphAction(payload.actionId, version, StockRef(payload.market, payload.symbol), payload.actionType, payload.status,
            payload.recordDate, payload.exDate, payload.effectiveDate, payload.payDate, ratio, payload.cashPerShare?.toPlainString(), payload.currency))
        log.info("insight.graph.action", "actionId" to payload.actionId, "symbol" to payload.symbol, "version" to version)
    }
}
