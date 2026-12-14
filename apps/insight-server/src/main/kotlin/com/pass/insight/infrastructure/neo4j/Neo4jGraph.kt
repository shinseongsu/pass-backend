package com.pass.insight.infrastructure.neo4j

import com.pass.insight.application.port.Graph
import com.pass.insight.application.port.GraphAction
import com.pass.insight.application.port.GraphDocument
import com.pass.insight.application.port.GraphStock
import com.pass.insight.application.port.GraphView
import com.pass.insight.application.port.ListedStock
import com.pass.insight.domain.CompanyRef
import com.pass.insight.domain.Filing
import com.pass.insight.domain.StockRef
import java.time.ZoneOffset
import org.neo4j.driver.Driver
import org.neo4j.driver.Record
import org.neo4j.driver.Value

/**
 * Neo4j (07 C4 그래프): `(:Company)-[:LISTED_AS]->(:Stock)`, `(:Document)-[:ABOUT]->(:Company)`, `(:Stock)-[:IN_SECTOR]->(:Sector)`,
 * `(:CorporateAction)-[:FOR]->(:Stock)`. Every write is MERGE on a unique key (Community edition: single-property keys,
 * so a stock's key is `DOMESTIC:005930`). The graph is a copy: Mongo, MySQL and the schedule topic rebuild it.
 */
class Neo4jGraph(private val driver: Driver) : Graph {
    fun ensureConstraints() {
        listOf("Stock" to "key", "Company" to "companyKey", "Document" to "docId", "Sector" to "code", "CorporateAction" to "actionId").forEach { (label, key) ->
            run("CREATE CONSTRAINT ${label.lowercase()}_$key IF NOT EXISTS FOR (n:$label) REQUIRE n.$key IS UNIQUE")
        }
    }

    override fun stocks(stocks: List<ListedStock>) {
        if (stocks.isEmpty()) return
        run("UNWIND \$rows AS r MERGE (s:Stock {key: r.key}) SET s.market = r.market, s.symbol = r.symbol, s.name = r.name, s.exchange = r.exchange",
            "rows" to stocks.map { mapOf("key" to StockRef(it.market, it.symbol).key(), "market" to it.market, "symbol" to it.symbol, "name" to it.nameKo,
                "exchange" to it.exchange) })
    }

    override fun company(stock: StockRef, company: CompanyRef) {
        run("""MERGE (s:Stock {key: ${'$'}key}) ON CREATE SET s.market = ${'$'}market, s.symbol = ${'$'}symbol
               MERGE (c:Company {companyKey: ${'$'}company}) SET c.name = ${'$'}name MERGE (c)-[:LISTED_AS]->(s)""",
            "key" to stock.key(), "market" to stock.market, "symbol" to stock.symbol, "company" to company.key, "name" to company.name)
        val sector = company.sectorCode ?: return
        run("""MATCH (s:Stock {key: ${'$'}key}) OPTIONAL MATCH (s)-[old:IN_SECTOR]->(o:Sector) WHERE o.code <> ${'$'}code DELETE old
               WITH DISTINCT s MERGE (x:Sector {code: ${'$'}code}) SET x.name = coalesce(${'$'}sectorName, x.name) MERGE (s)-[:IN_SECTOR]->(x)""",
            "key" to stock.key(), "code" to sector, "sectorName" to company.sectorName)
    }

    override fun filing(filing: Filing) {
        run("""MERGE (d:Document {docId: ${'$'}docId}) SET d.kind = ${'$'}kind, d.source = ${'$'}source, d.title = ${'$'}title, d.url = ${'$'}url,
               d.publishedAt = ${'$'}at""", "docId" to filing.docId, "kind" to filing.kind, "source" to filing.source, "title" to filing.title,
            "url" to filing.url, "at" to filing.publishedAt.atOffset(ZoneOffset.UTC))
        filing.symbols.forEach { stock ->
            val company = filing.company
            if (company == null) run("""MATCH (d:Document {docId: ${'$'}docId}) MERGE (s:Stock {key: ${'$'}key})
                ON CREATE SET s.market = ${'$'}market, s.symbol = ${'$'}symbol MERGE (d)-[:MENTIONS]->(s)""",
                "docId" to filing.docId, "key" to stock.key(), "market" to stock.market, "symbol" to stock.symbol)
            else run("""MATCH (d:Document {docId: ${'$'}docId}) MERGE (c:Company {companyKey: ${'$'}company}) ON CREATE SET c.name = ${'$'}name
                MERGE (s:Stock {key: ${'$'}key}) ON CREATE SET s.market = ${'$'}market, s.symbol = ${'$'}symbol
                MERGE (c)-[:LISTED_AS]->(s) MERGE (d)-[:ABOUT]->(c)""", "docId" to filing.docId, "company" to company.key, "name" to company.name,
                "key" to stock.key(), "market" to stock.market, "symbol" to stock.symbol)
        }
    }

    override fun corporateAction(action: GraphAction) {
        run("""MERGE (s:Stock {key: ${'$'}key}) ON CREATE SET s.market = ${'$'}market, s.symbol = ${'$'}symbol
               MERGE (a:CorporateAction {actionId: ${'$'}id}) WITH s, a WHERE a.version IS NULL OR a.version < ${'$'}version
               SET a.version = ${'$'}version, a.type = ${'$'}type, a.status = ${'$'}status, a.recordDate = ${'$'}recordDate, a.exDate = ${'$'}exDate,
                   a.effectiveDate = ${'$'}effectiveDate, a.payDate = ${'$'}payDate, a.ratio = ${'$'}ratio, a.cashPerShare = ${'$'}cash,
                   a.currency = ${'$'}currency
               MERGE (a)-[:FOR]->(s)""",
            "key" to action.stock.key(), "market" to action.stock.market, "symbol" to action.stock.symbol, "id" to action.actionId,
            "version" to action.version, "type" to action.type, "status" to action.status, "recordDate" to action.recordDate, "exDate" to action.exDate,
            "effectiveDate" to action.effectiveDate, "payDate" to action.payDate, "ratio" to action.ratio, "cash" to action.cashPerShare,
            "currency" to action.currency)
    }

    override fun view(stock: StockRef, peers: Int, documents: Int): GraphView? {
        val key = "key" to stock.key()
        val head = run("""MATCH (s:Stock {key: ${'$'}key}) OPTIONAL MATCH (c:Company)-[:LISTED_AS]->(s) OPTIONAL MATCH (s)-[:IN_SECTOR]->(x:Sector)
            RETURN s.market AS market, s.symbol AS symbol, s.name AS name, s.exchange AS exchange, c.companyKey AS company, c.name AS companyName,
                   x.code AS sector, x.name AS sectorName LIMIT 1""", key).firstOrNull() ?: return null
        val company = head.get("company").takeUnless(Value::isNull)?.let {
            CompanyRef(it.asString(), head.get("companyName").asString(""), text(head, "sector"), text(head, "sectorName"))
        }
        val peerRows = run("""MATCH (s:Stock {key: ${'$'}key})-[:IN_SECTOR]->(:Sector)<-[:IN_SECTOR]-(p:Stock) WHERE p <> s
            RETURN p.market AS market, p.symbol AS symbol, p.name AS name, p.exchange AS exchange ORDER BY p.symbol LIMIT ${'$'}n""", key, "n" to peers)
        val docs = run("""MATCH (s:Stock {key: ${'$'}key}) MATCH (d:Document) WHERE (d)-[:ABOUT]->(:Company)-[:LISTED_AS]->(s) OR (d)-[:MENTIONS]->(s)
            RETURN d.docId AS docId, d.title AS title, d.publishedAt AS at, d.url AS url, s.symbol AS symbol
            ORDER BY d.publishedAt DESC, d.docId DESC LIMIT ${'$'}n""", key, "n" to documents)
        val peerDocs = run("""MATCH (s:Stock {key: ${'$'}key})-[:IN_SECTOR]->(:Sector)<-[:IN_SECTOR]-(p:Stock) WHERE p <> s
            MATCH (d:Document)-[:ABOUT]->(:Company)-[:LISTED_AS]->(p) WHERE d.publishedAt >= datetime() - duration('P7D')
            RETURN d.docId AS docId, d.title AS title, d.publishedAt AS at, d.url AS url, p.symbol AS symbol
            ORDER BY d.publishedAt DESC, d.docId DESC LIMIT ${'$'}n""", key, "n" to documents)
        val actions = run("""MATCH (a:CorporateAction)-[:FOR]->(s:Stock {key: ${'$'}key}) WHERE a.status <> 'CANCELED' RETURN a
            ORDER BY coalesce(a.effectiveDate, a.exDate, a.recordDate) DESC LIMIT 10""", key)
        return GraphView(GraphStock(head.get("market").asString(), head.get("symbol").asString(), text(head, "name"), text(head, "exchange")), company,
            peerRows.map { GraphStock(it.get("market").asString(), it.get("symbol").asString(), text(it, "name"), text(it, "exchange")) },
            docs.map(::document), peerDocs.map(::document), actions.map { action(stock, it.get("a")) })
    }

    override fun deleteDocumentsOlderThan(before: java.time.Instant) {
        run("MATCH (d:Document) WHERE d.publishedAt < \$before DETACH DELETE d", "before" to before.atOffset(ZoneOffset.UTC))
    }

    private fun document(r: Record) = GraphDocument(r.get("docId").asString(), r.get("title").asString(""),
        r.get("at").asOffsetDateTime().toInstant(), text(r, "symbol"), text(r, "url"))

    private fun action(stock: StockRef, a: Value) = GraphAction(a.get("actionId").asString(), a.get("version").asLong(0), stock,
        a.get("type").asString(""), a.get("status").asString(""), date(a, "recordDate"), date(a, "exDate"), date(a, "effectiveDate"),
        date(a, "payDate"), a.get("ratio").takeUnless(Value::isNull)?.asString(), a.get("cashPerShare").takeUnless(Value::isNull)?.asString(),
        a.get("currency").takeUnless(Value::isNull)?.asString())

    private fun date(a: Value, name: String) = a.get(name).takeUnless(Value::isNull)?.asLocalDate()

    private fun text(r: Record, name: String) = r.get(name).takeUnless(Value::isNull)?.asString()

    private fun run(cypher: String, vararg params: Pair<String, Any?>): List<Record> =
        driver.executableQuery(cypher).withParameters(mapOf(*params)).execute().records()
}
