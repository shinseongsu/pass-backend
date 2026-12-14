package com.pass.insight.infrastructure.mongo

import com.pass.insight.application.port.CollectRun
import com.pass.insight.application.port.FilingStore
import com.pass.insight.domain.CompanyRef
import com.pass.insight.domain.Filing
import com.pass.insight.domain.StockRef
import java.time.Instant
import java.util.Date
import java.util.regex.Pattern
import org.bson.Document
import org.springframework.data.domain.Sort
import org.springframework.data.mongodb.core.MongoTemplate
import org.springframework.data.mongodb.core.aggregation.Aggregation
import org.springframework.data.mongodb.core.index.Index
import org.springframework.data.mongodb.core.query.Criteria
import org.springframework.data.mongodb.core.query.Query
import org.springframework.stereotype.Component

/**
 * Mongo `raw_docs` and `collect_runs` (07 C4). `_id` = docId, so a filing is stored once; `contentHash` is indexed (not
 * unique: two sources may carry the same text). Times are BSON dates (UTC).
 */
@Component
class MongoFilingStore(private val mongo: MongoTemplate) : FilingStore {
    fun ensureIndexes() {
        val docs = mongo.indexOps(DOCS)
        docs.createIndex(Index().on("source", Sort.Direction.ASC).on("publishedAt", Sort.Direction.DESC))
        docs.createIndex(Index().on("symbols.symbol", Sort.Direction.ASC).on("publishedAt", Sort.Direction.DESC))
        docs.createIndex(Index().on("contentHash", Sort.Direction.ASC))
        mongo.indexOps(RUNS).createIndex(Index().on("source", Sort.Direction.ASC).on("startedAt", Sort.Direction.DESC))
    }

    override fun upsert(filing: Filing): Boolean {
        val before = mongo.findById(filing.docId, Document::class.java, DOCS)
        if (before?.getString("contentHash") == filing.contentHash) return false
        mongo.save(document(filing), DOCS)
        return true
    }

    override fun find(docId: String): Filing? = mongo.findById(docId, Document::class.java, DOCS)?.let(::filing)

    override fun recent(symbol: StockRef?, from: Instant?, limit: Int): List<Filing> {
        val criteria = Criteria()
        val parts = buildList {
            symbol?.let { add(Criteria.where("symbols").elemMatch(Criteria.where("market").`is`(it.market).and("symbol").`is`(it.symbol))) }
            from?.let { add(Criteria.where("publishedAt").gte(Date.from(it))) }
        }
        val query = Query(if (parts.isEmpty()) criteria else criteria.andOperator(parts)).with(sort()).limit(limit)
        return mongo.find(query, Document::class.java, DOCS).map(::filing)
    }

    override fun titleLike(words: String, symbol: StockRef?, limit: Int): List<Filing> {
        val title = Criteria.where("title").regex(Pattern.compile(Pattern.quote(words), Pattern.CASE_INSENSITIVE))
        val criteria = symbol?.let { title.and("symbols.symbol").`is`(it.symbol) } ?: title
        return mongo.find(Query(criteria).with(sort()).limit(limit), Document::class.java, DOCS).map(::filing)
    }

    override fun all(batch: Int, each: (List<Filing>) -> Unit) {
        var skip = 0L
        while (true) {
            val page = mongo.find(Query().with(Sort.by("_id")).skip(skip).limit(batch), Document::class.java, DOCS).map(::filing)
            if (page.isEmpty()) return
            each(page)
            skip += page.size
        }
    }

    override fun countsBySymbol(market: String, since: Instant, limit: Int): List<Pair<String, Long>> {
        val aggregation = Aggregation.newAggregation(
            Aggregation.match(Criteria.where("publishedAt").gte(Date.from(since))),
            Aggregation.unwind("symbols"),
            Aggregation.match(Criteria.where("symbols.market").`is`(market)),
            Aggregation.group("symbols.symbol").count().`as`("count"),
            Aggregation.sort(Sort.by(Sort.Order.desc("count"), Sort.Order.asc("_id"))),
            Aggregation.limit(limit.toLong()),
        )
        return mongo.aggregate(aggregation, DOCS, Document::class.java).mappedResults.map { it.getString("_id") to (it.get("count") as Number).toLong() }
    }

    override fun recordRun(run: CollectRun) {
        mongo.insert(Document(mapOf("source" to run.source, "startedAt" to Date.from(run.startedAt), "finishedAt" to Date.from(run.finishedAt),
            "result" to run.result, "fetched" to run.fetched, "inserted" to run.inserted, "error" to run.errorCode, "traceId" to run.traceId)), RUNS)
    }

    override fun lastRuns(): Map<String, CollectRun> = listOf("DART", "EDGAR").mapNotNull { source ->
        mongo.findOne(Query(Criteria.where("source").`is`(source)).with(Sort.by(Sort.Direction.DESC, "startedAt")), Document::class.java, RUNS)
            ?.let { d ->
                source to CollectRun(source, d.getDate("startedAt").toInstant(), d.getDate("finishedAt").toInstant(), d.getString("result"),
                    d.getInteger("fetched", 0), d.getInteger("inserted", 0), d.getString("error"), d.getString("traceId"))
            }
    }.toMap()

    override fun deleteOlderThan(before: Instant): Long =
        mongo.remove(Query(Criteria.where("publishedAt").lt(Date.from(before))), DOCS).deletedCount

    private fun sort() = Sort.by(Sort.Order.desc("publishedAt"), Sort.Order.desc("_id"))

    private fun document(f: Filing) = Document(mapOf(
        "_id" to f.docId, "source" to f.source, "kind" to f.kind, "lang" to f.lang, "title" to f.title, "body" to f.body,
        "symbols" to f.symbols.map { Document(mapOf("market" to it.market, "symbol" to it.symbol)) },
        "company" to f.company?.let { Document(mapOf("key" to it.key, "name" to it.name, "sectorCode" to it.sectorCode, "sectorName" to it.sectorName)) },
        "publishedAt" to Date.from(f.publishedAt), "collectedAt" to Date(), "url" to f.url, "raw" to Document(f.raw), "contentHash" to f.contentHash,
    ))

    @Suppress("UNCHECKED_CAST")
    private fun filing(d: Document): Filing {
        val company = d.get("company", Document::class.java)
        val raw = (d.get("raw", Document::class.java) ?: Document()).mapValues { it.value?.toString() }
        return Filing(d.getString("_id"), d.getString("source"), d.getString("kind"), d.getString("lang"), d.getString("title"),
            d.getString("body").orEmpty(), (d.get("symbols") as List<Document>).map { StockRef(it.getString("market"), it.getString("symbol")) },
            company?.let { CompanyRef(it.getString("key"), it.getString("name"), it.getString("sectorCode"), it.getString("sectorName")) },
            d.getDate("publishedAt").toInstant(), d.getString("url").orEmpty(), raw, d.getString("contentHash").orEmpty())
    }

    private companion object {
        const val DOCS = "raw_docs"
        const val RUNS = "collect_runs"
    }
}
