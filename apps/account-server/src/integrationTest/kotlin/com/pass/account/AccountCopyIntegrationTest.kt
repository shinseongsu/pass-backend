package com.pass.account

import com.pass.account.application.AccountFailure
import com.pass.account.application.copy.CopyReader
import com.pass.account.application.copy.CopySync
import com.pass.account.application.daily.DailyQueryService
import com.pass.account.application.daily.DayCloseService
import com.pass.account.application.daily.ProcessedEventCleaner
import com.pass.account.application.daily.RiskSnapshotService
import com.pass.account.application.stream.AccountStreamChannel
import com.pass.account.application.stream.AccountStreamHub
import com.pass.account.application.stream.CopyChanged
import com.pass.account.application.stream.StreamQuote
import org.springframework.context.ApplicationEventPublisher
import com.pass.account.infrastructure.kafka.ExecutionEventListener
import com.pass.account.infrastructure.kafka.OrderEventListener
import com.pass.contracts.ContractExamples
import com.pass.account.domain.copy.OrderLine
import com.pass.contracts.redis.MarketQuoteFields as F
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Import
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.MountableFile

/**
 * 03 12장 통합: the copy on a real Vitess (vttestserver, keyspace `account` with 2 shards + `account_meta`, the same start
 * script as `pnpm infra:up`) and Redis. broker-virtual is the in-memory [FakeLedger]. The contract examples
 * (`trade.order.filled`, `broker.execution.fill`) go through the real listeners (receiving side, 01 3.5).
 */
@Testcontainers
@Import(FakeLedger.Config::class)
@SpringBootTest(properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "pass.account.read-mode=COPY",
    "spring.data.redis.username=", "spring.data.redis.password=", "pass.account.reconcile-interval=1h",
    "pass.internal-api.secret=dGVzdC1vbmx5LWludGVybmFsLWtleS0zMi1ieXRlcyE=",
])
class AccountCopyIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))

        @Container @JvmStatic
        val vitess: GenericContainer<*> = GenericContainer("vitess/vttestserver:v24.0.6-mysql84")
            .withCreateContainerCmdModifier { it.withPlatform("linux/amd64").withEntrypoint("/bin/bash", "/etc/pass-vitess/start.sh") }
            .withCopyFileToContainer(MountableFile.forHostPath(root.resolve("infra/vitess/start.sh")), "/etc/pass-vitess/start.sh")
            .withExposedPorts(15306).waitingFor(Wait.forLogMessage(".*pass-vitess: ready.*", 1))

        @Container @ServiceConnection(name = "redis") @JvmStatic
        val redis: GenericContainer<*> = GenericContainer("redis:8.12.1").withExposedPorts(6379)

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { "jdbc:mysql://${vitess.host}:${vitess.getMappedPort(15306)}/account" }
        }

        const val USER = "01a2a0e0-0000-7000-8000-0000000000b1"
        const val ACCOUNT = "01a2a0e0-0000-7000-8000-00000000a001"
    }

    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var redisTemplate: StringRedisTemplate
    @Autowired lateinit var orders: OrderEventListener
    @Autowired lateinit var executions: ExecutionEventListener
    @Autowired lateinit var reader: CopyReader
    @Autowired lateinit var sync: CopySync
    @Autowired lateinit var fake: FakeLedger

    private fun record(topic: String, json: String) = ConsumerRecord<String, String?>(topic, 0, 0L, "k", json)

    @Test
    fun `flyway keeps its history in account_meta and every copy table is routed by user_id`() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account_meta.flyway_schema_history WHERE success = 1", Int::class.java)).isGreaterThan(0)
        for (table in listOf("ledger", "balance_snapshot", "holding", "order_copy", "execution_copy", "processed_event", "reconcile_run", "daily_account_snapshot")) {
            val vindex = jdbc.queryForList("SHOW VSCHEMA VINDEXES ON account.$table")
            assertThat(vindex).describedAs(table).anySatisfy { assertThat(it.values).contains("user_hash", "user_id") }
        }
    }

    @Test
    fun `the shared order and fill examples become the user's copy once, on one shard, and nobody else can read it`() {
        fake.put(ACCOUNT, USER, holding = "10" to "70000")
        val order = ContractExamples.event("trade.order.filled", 1)
        orders.consume(record("trade.order-event", order))
        orders.consume(record("trade.order-event", order))
        // An older version of the same order never overwrites the newer one (03 7.2).
        orders.consume(record("trade.order-event", order.replace("\"aggregateVersion\": 4", "\"aggregateVersion\": 2")
            .replace("01a2a0e3-5c1d", "01a2a0e3-5c1e").replace("\"status\": \"FILLED\"", "\"status\": \"ACCEPTED\"")))
        val fill = ContractExamples.event("broker.execution.fill", 1)
        executions.consume(record("broker.execution", fill))
        executions.consume(record("broker.execution", fill))

        assertThat(reader.orders(USER, ACCOUNT, 10)).singleElement().satisfies({ assertThat(it.status).isEqualTo("FILLED") })
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account.execution_copy WHERE user_id = ?", Int::class.java, USER)).isEqualTo(1)
        val balance = reader.balance(USER, ACCOUNT)
        assertThat(balance.holdings.single().quantity).isEqualByComparingTo("10")
        assertThat(balance.summary.cash).isEqualByComparingTo("9300000")
        // All of this user's rows sit on one of the two shards (vindex user_id, 03 4.1).
        // Shard targeting (`USE keyspace:shard`) changes the session, so it gets its own connection, never a pooled one.
        val perShard = listOf("-80", "80-").map { shard ->
            java.sql.DriverManager.getConnection("jdbc:mysql://${vitess.host}:${vitess.getMappedPort(15306)}/account", "test", "").use { c ->
                c.createStatement().use { st ->
                    st.execute("USE `account:$shard`")
                    listOf("order_copy", "ledger").sumOf { table ->
                        st.executeQuery("SELECT COUNT(*) FROM $table WHERE user_id = '$USER'").use { it.next(); it.getInt(1) }
                    }
                }
            }
        }
        assertThat(perShard).containsExactlyInAnyOrder(0, 2)
        assertThatThrownBy { reader.balance("01a2a0e0-0000-7000-8000-0000000000b2", ACCOUNT) }
            .isInstanceOfSatisfying(AccountFailure::class.java) { assertThat(it.code).isEqualTo("ACCOUNT_NOT_FOUND") }
    }

    @Test
    fun `a newer live price values the owner's holding only when its source may (KIS yes, Toss no)`() {
        val user = "01a2a0e0-0000-7000-8000-0000000000c1"
        val account = "01a2a0e0-0000-7000-8000-00000000c001"
        fake.put(account, user, holding = "2" to "70000", symbol = "000660")
        reader.accounts(user)
        fun quote(source: String, price: String) = redisTemplate.opsForHash<String, String>().putAll("market:quote:DOMESTIC:000660",
            mapOf(F.PRICE to price, F.STATE to "LIVE", F.SOURCE_ID to source, F.VISIBILITY to "OWNER_ONLY",
                F.TRADED_AT to Instant.now().plusSeconds(5).toString(), F.CHANGE_RATE to "1.5"))
        quote("TOSS", "99999")
        assertThat(reader.balance(user, account).holdings.single().currentPrice).isEqualByComparingTo("70000")
        quote("KIS", "71000")
        val holding = reader.balance(user, account).holdings.single()
        assertThat(holding.currentPrice).isEqualByComparingTo("71000")
        assertThat(holding.valuation).isEqualByComparingTo("142000")
        assertThat(holding.priceStatus).isEqualTo("OWNER_ONLY")
    }

    @Test
    fun `the reconcile job fixes a copy that drifted from broker-virtual and records the run`() {
        val user = "01a2a0e0-0000-7000-8000-0000000000d1"
        val account = "01a2a0e0-0000-7000-8000-00000000d001"
        fake.put(account, user, holding = "1" to "50000", symbol = "035420")
        reader.accounts(user)
        jdbc.update("UPDATE account.ledger SET last_event_at = ? WHERE user_id = ? AND account_id = ?", java.sql.Timestamp.from(Instant.now()), user, account)
        fake.put(account, user, holding = "3" to "50000", symbol = "035420")
        sync.reconcile(1000)
        assertThat(reader.balance(user, account).holdings.single().quantity).isEqualByComparingTo(BigDecimal(3))
        assertThat(jdbc.queryForList("SELECT result FROM account.reconcile_run WHERE user_id = ?", String::class.java, user)).contains("FIXED")
        sync.reconcile(1000)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account.reconcile_run WHERE user_id = ?", Int::class.java, user)).isEqualTo(1)
    }

    @Autowired lateinit var snapshots: RiskSnapshotService
    @Autowired lateinit var dayClose: DayCloseService
    @Autowired lateinit var daily: DailyQueryService
    @Autowired lateinit var cleaner: ProcessedEventCleaner
    @Autowired lateinit var hub: AccountStreamHub
    @Autowired lateinit var events: ApplicationEventPublisher

    @Test
    fun `risk-snapshot gives the owner's totals and positions, the day's base, and 404 to anyone else (9-d)`() {
        val user = "01a2a0e0-0000-7000-8000-0000000000e1"
        val account = "01a2a0e0-0000-7000-8000-00000000e001"
        fake.put(account, user, holding = "10" to "70000")
        val snapshot = snapshots.snapshot(user, account)
        assertThat(snapshot.totalAssets).isEqualByComparingTo("10000000")
        assertThat(snapshot.positions.single().value).isEqualByComparingTo("700000")
        assertThat(snapshot.dailyPnl).isEqualByComparingTo("0")
        assertThat(snapshot.dailyPnlBasis).isEqualTo("FIRST_SNAPSHOT")
        assertThat(snapshot.stale).isFalse()
        assertThatThrownBy { snapshots.snapshot("01a2a0e0-0000-7000-8000-0000000000e2", account) }
            .isInstanceOfSatisfying(AccountFailure::class.java) { assertThat(it.code).isEqualTo("ACCOUNT_NOT_FOUND") }
    }

    @Test
    fun `the close runs once per market and day over every shard, and becomes the next day's base (9-f)`() {
        val users = listOf("01a2a0e0-0000-7000-8000-0000000000f1", "01a2a0e0-0000-7000-8000-0000000000f2", "01a2a0e0-0000-7000-8000-0000000000f3")
        users.forEachIndexed { i, user -> fake.put("01a2a0e0-0000-7000-8000-00000000f00$i", user, holding = "${i + 1}" to "50000"); reader.accounts(user) }
        val wednesday = Instant.parse("2026-12-02T08:00:00Z") // 17:00 Seoul, after 16:00
        assertThat(dayClose.runAt("DOMESTIC", java.time.LocalTime.of(16, 0), 2, wednesday)).isEqualTo("RAN")
        assertThat(dayClose.runAt("DOMESTIC", java.time.LocalTime.of(16, 0), 2, wednesday)).isEqualTo("DONE")
        assertThat(dayClose.runAt("DOMESTIC", java.time.LocalTime.of(16, 0), 2, Instant.parse("2026-12-05T08:00:00Z"))).isEqualTo("NOT_YET")
        val date = java.time.LocalDate.parse("2026-12-02")
        users.forEachIndexed { i, user ->
            val closes = daily.closes(user, "01a2a0e0-0000-7000-8000-00000000f00$i", date, date)
            assertThat(closes).singleElement().satisfies({
                assertThat(it.totalAssets).isEqualByComparingTo("10000000")
                assertThat(it.holdings.single().quantity).isEqualByComparingTo("${i + 1}")
                assertThat(it.realizedPnl).isNull()
            })
        }
        assertThat(jdbc.queryForObject("SELECT status FROM account_meta.eod_run WHERE market = 'DOMESTIC' AND trade_date = '2026-12-02'", String::class.java))
            .isEqualTo("DONE")
        assertThat(jdbc.queryForList("SELECT reason FROM account.reconcile_run WHERE user_id = ?", String::class.java, users[0])).contains("EOD")
        assertThat(snapshots.snapshot(users[0], "01a2a0e0-0000-7000-8000-00000000f000").dailyPnlBasis).isEqualTo("PREVIOUS_CLOSE")
    }

    @Test
    fun `processed events older than the keep time go from both shards in batches, newer ones stay`() {
        val old = java.sql.Timestamp.from(Instant.now().minus(java.time.Duration.ofDays(40)))
        val fresh = java.sql.Timestamp.from(Instant.now())
        val rows = (1..6).map { "01a2a0e0-0000-7000-8000-0000000001%02d".format(it) }
        rows.forEachIndexed { i, user ->
            jdbc.update("INSERT INTO account.processed_event (user_id, consumer_group, event_id, event_type, topic, partition_no, offset_no, " +
                "aggregate_id, aggregate_version, created_at, updated_at) VALUES (?, 'cleanup-test', ?, 't', 't', 0, 0, 'a', 0, ?, ?)",
                user, java.util.UUID.randomUUID().toString(), if (i < 5) old else fresh, if (i < 5) old else fresh)
        }
        cleaner.run(java.time.Duration.ofDays(35), 2)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account.processed_event WHERE consumer_group = 'cleanup-test'", Int::class.java)).isEqualTo(1)
    }

    @Test
    fun `the stream sends the snapshot, a valuation per symbol from an allowed quote, and a new snapshot after a change (9-d)`() {
        val user = "01a2a0e0-0000-7000-8000-000000000201"
        val account = "01a2a0e0-0000-7000-8000-00000000a201"
        fake.put(account, user, holding = "2" to "70000")
        val sent = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Any>>()
        val channel = object : AccountStreamChannel {
            override fun send(event: String, data: Any): Boolean { sent += event to data; return true }
            override fun close() {}
        }
        hub.open(user, account, channel)
        assertThat(sent.map { it.first }).containsExactly("snapshot", "status")
        hub.quote(StreamQuote("DOMESTIC", "005930", BigDecimal(71000), null, shared = false, tradedAt = Instant.now()))
        hub.quote(StreamQuote("DOMESTIC", "005930", BigDecimal(72000), null, shared = false, tradedAt = Instant.now()))
        hub.flush()
        val valuation = sent.filter { it.first == "valuation" }.map { it.second as Map<*, *> }
        assertThat(valuation).singleElement().satisfies({ assertThat(it["valuation"]).isEqualTo("144000"); assertThat(it["priceStatus"]).isEqualTo("OWNER_ONLY") })
        events.publishEvent(CopyChanged(user, account, CopyChanged.Kind.BALANCE))
        assertThat(sent.count { it.first == "snapshot" }).isEqualTo(2)
        hub.disconnected(channel)
        assertThat(hub.count()).isEqualTo(0)
    }

    @Test
    fun `the summary cache answers the next read, is dropped when the copy changes, and never answers another user (9-f)`() {
        val user = "01a2a0e0-0000-7000-8000-000000000301"
        val account = "01a2a0e0-0000-7000-8000-00000000a301"
        fake.put(account, user, holding = "4" to "10000", symbol = "035720")
        reader.accounts(user)
        assertThat(reader.balance(user, account).holdings.single().quantity).isEqualByComparingTo("4")
        val key = "account:summary:$account:DOMESTIC"
        assertThat(redisTemplate.opsForValue().get(key)).contains(user)
        // Served from the cache: same answer.
        assertThat(reader.balance(user, account).holdings.single().quantity).isEqualByComparingTo("4")
        fake.put(account, user, holding = "5" to "10000", symbol = "035720")
        sync.refresh(user, account, com.pass.account.domain.copy.SnapshotSource.EVENT)
        assertThat(redisTemplate.hasKey(key)).isFalse()
        assertThat(reader.balance(user, account).holdings.single().quantity).isEqualByComparingTo("5")
        assertThatThrownBy { reader.balance("01a2a0e0-0000-7000-8000-000000000302", account) }.isInstanceOf(AccountFailure::class.java)
    }

    @Autowired lateinit var store: com.pass.account.application.port.CopyStore

    @Test
    fun `the reconcile sets closed orders to broker-virtual's state even after a forged huge version, and adds lost ones (보안 L-28)`() {
        val user = "01a2a0e0-0000-7000-8000-000000000401"
        val account = "01a2a0e0-0000-7000-8000-00000000a401"
        val (forged, lost, open) = listOf("01a2a0e3-0000-7000-8000-000000000401", "01a2a0e3-0000-7000-8000-000000000402",
            "01a2a0e3-0000-7000-8000-000000000403")
        val at = Instant.parse("2026-12-10T01:00:00Z")
        fun line(id: String, status: String, filled: String) = com.pass.account.domain.copy.OrderLine(id, "c-$id", "005930", "KRX", "BUY",
            "LIMIT", BigDecimal(2), BigDecimal(70000), status, null, BigDecimal(filled), if (filled == "0") null else BigDecimal(70000), at, at.plusSeconds(5))
        fake.put(account, user, holding = "2" to "70000")
        reader.accounts(user)
        // A forged event: version 10^12 would make every real event of this order "stale" (03 7.2).
        store.applyOrder(com.pass.account.domain.copy.OrderCopy(user, forged, account, "c-$forged", "DOMESTIC", "KRX", "005930", "BUY", "LIMIT",
            BigDecimal(70000), BigDecimal(2), BigDecimal.ZERO, null, "KRW", "ACCEPTED", null, null, null, 1_000_000_000_000, at))
        fake.orders(account, listOf(line(open, "ACCEPTED", "0"), line(lost, "CANCELED", "0"), line(forged, "FILLED", "2")))
        jdbc.update("UPDATE account.ledger SET last_event_at = ? WHERE user_id = ? AND account_id = ?", java.sql.Timestamp.from(Instant.now()), user, account)

        sync.reconcile(1000)

        val copied = reader.orders(user, account, 50).associateBy { it.orderId }
        assertThat(copied.keys).containsExactlyInAnyOrder(forged, lost)
        assertThat(copied.getValue(forged).status).isEqualTo("FILLED")
        assertThat(copied.getValue(forged).filledQuantity).isEqualByComparingTo("2")
        assertThat(copied.getValue(lost).status).isEqualTo("CANCELED")
        val run = jdbc.queryForMap("SELECT result, diff_summary FROM account.reconcile_run WHERE user_id = ?", user)
        assertThat(run["result"]).isEqualTo("FIXED")
        assertThat(run["diff_summary"] as String).contains("order.$forged.status", "order.$forged.filledQuantity", "order.$lost.missing")
        // The lost order went in at version 0: the real trade event still applies to it.
        assertThat(jdbc.queryForObject("SELECT order_version FROM account.order_copy WHERE user_id = ? AND order_id = ?", Long::class.java, user, lost)).isEqualTo(0L)
        assertThat(sync.reconcileOne(store.ledger(user, account)!!, "MANUAL")).isEqualTo("MATCHED")
    }

    @Test
    fun `three fixed reconciles in a row count the account as drifting, a matched one resets it (아키텍처 F-7)`() {
        val user = "01a2a0e0-0000-7000-8000-000000000501"
        val account = "01a2a0e0-0000-7000-8000-00000000a501"
        fake.put(account, user, holding = "1" to "1000", symbol = "000660")
        reader.accounts(user)
        val before = store.driftingAccounts(3)
        repeat(3) { n ->
            fake.put(account, user, holding = "${n + 2}" to "1000", symbol = "000660")
            assertThat(sync.reconcileOne(store.ledger(user, account)!!, "MANUAL")).isEqualTo("FIXED")
        }
        assertThat(store.driftingAccounts(3)).isEqualTo(before + 1)
        assertThat(sync.reconcileOne(store.ledger(user, account)!!, "MANUAL")).isEqualTo("MATCHED")
        assertThat(store.driftingAccounts(3)).isEqualTo(before)
    }

    @Autowired lateinit var resets: com.pass.account.infrastructure.kafka.AccountResetListener

    @Test
    fun `a reset moves the copy to the new round once, and the old round leaves the lists and jobs (결정 B4)`() {
        val user = "01a2a0e0-0000-7000-8000-0000000000b9"
        val old = "01a2a0e0-0000-7000-8000-00000000a091"
        val next = "01a2a0e0-0000-7000-8000-00000000a092"
        fake.put(old, user, holding = "3" to "70000")
        assertThat(reader.accounts(user).map { it.accountId }).containsExactly(old)
        fake.put(next, user, holding = "0" to "1")
        val event = ContractExamples.event("broker.account.reset", 1).replace("0000000000b1", "0000000000b9")
            .replace("00000000a001", "00000000a091").replace("00000000a002", "00000000a092")
        resets.consume(record("broker.account", event))
        resets.consume(record("broker.account", event))
        val accounts = reader.accounts(user)
        assertThat(accounts.map { it.accountId }).containsExactly(next)
        assertThat(accounts.single().generation).isEqualTo(2)
        assertThat(jdbc.queryForObject("SELECT close_reason FROM account.ledger WHERE user_id = ? AND account_id = ?", String::class.java, user, old))
            .isEqualTo("RESET")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account.processed_event WHERE user_id = ? AND consumer_group = 'account.broker.account'",
            Int::class.java, user)).isEqualTo(1)
        assertThat(reader.balance(user, next).summary.totalAssets).isEqualByComparingTo("10000000")
        assertThatThrownBy { reader.balance(user, old) }
            .isInstanceOfSatisfying(AccountFailure::class.java) { assertThat(it.code).isEqualTo("ACCOUNT_NOT_FOUND") }
        // The old round is not reconciled again even with an event after its last reconcile.
        store.touched(user, old, java.time.Instant.now())
        assertThat(store.needingReconcile(1000).map { it.accountId }).doesNotContain(old)
        // 관리자 고객 조회 (02 6.3.1): both rounds for the reset history, the balance of the current one only, nobody else's.
        val admin = adminAccounts.accounts(user)
        assertThat(admin.map { it.accountId to it.closeReason }).containsExactly(next to null, old to "RESET")
        assertThat(admin.first().balance!!.totalAssets).isEqualTo("10000000")
        assertThat(admin.last().balance).isNull()
        assertThat(admin.last().holdings).isEmpty()
        assertThat(adminAccounts.accounts("01a2a0e0-0000-7000-8000-0000000000ff")).isEmpty()
    }

    @Autowired lateinit var adminAccounts: com.pass.account.application.AdminAccountQueries

    @Autowired lateinit var orphans: com.pass.account.application.copy.OrphanOrderSweep

    @Test
    fun `old open copy lines broker-virtual does not have are removed, closed ones fixed, open and recent ones kept (결정 C3)`() {
        val user = "01a2a0e0-0000-7000-8000-0000000000c3"
        val account = "01a2a0e0-0000-7000-8000-00000000ac03"
        fake.put(account, user, holding = "1" to "70000")
        reader.accounts(user)
        val old = java.time.Instant.now().minus(java.time.Duration.ofHours(3)).toString()
        fun open(orderId: String, at: String = old) = orders.consume(record("trade.order-event", ContractExamples.event("trade.order.filled", 1)
            .replace("01a2a0e0-0000-7000-8000-0000000000b1", user).replace("01a2a0e0-0000-7000-8000-00000000a001", account)
            .replace("01a2a0e1-0000-7000-8000-000000000001", orderId).replace("01a2a0e3-5c1d-7a10-8a3b-1c2d3e4f5a6b", orderId)
            .replace("\"status\": \"FILLED\"", "\"status\": \"ACCEPTED\"").replace("\"occurredAt\": \"2026-12-09T01:00:01.223456Z\"", "\"occurredAt\": \"$at\"")))
        val forged = "01a2a0e1-0000-7000-8000-0000000c3f01"
        val resting = "01a2a0e1-0000-7000-8000-0000000c3a02"
        val canceled = "01a2a0e1-0000-7000-8000-0000000c3c03"
        val fresh = "01a2a0e1-0000-7000-8000-0000000c3d04"
        listOf(forged, resting, canceled).forEach { open(it) }
        open(fresh, java.time.Instant.now().toString())
        val line = { id: String, status: String -> OrderLine(id, "c", "005930", "KRX", "BUY", "LIMIT", java.math.BigDecimal.ONE,
            java.math.BigDecimal("70000"), status, null, java.math.BigDecimal.ZERO, null, java.time.Instant.now(), java.time.Instant.now()) }
        fake.orders(account, listOf(line(resting, "ACCEPTED"), line(canceled, "CANCELED")))

        val result = orphans.run(java.time.Duration.ofHours(1), 100)
        assertThat(result.removed).isEqualTo(1)
        assertThat(result.fixed).isEqualTo(1)
        fun status(id: String) = jdbc.queryForList("SELECT status FROM account.order_copy WHERE user_id = ? AND order_id = ?", String::class.java, user, id)
        assertThat(status(forged)).isEmpty()
        assertThat(status(resting)).containsExactly("ACCEPTED")
        assertThat(status(canceled)).containsExactly("CANCELED")
        assertThat(status(fresh)).containsExactly("ACCEPTED")
        assertThat(fake.asked).doesNotContain(fresh)
        // The kept line was asked about now, so the next run starts with lines asked about longer ago.
        assertThat(jdbc.queryForObject("SELECT checked_at IS NOT NULL FROM account.order_copy WHERE user_id = ? AND order_id = ?",
            Boolean::class.java, user, resting)).isTrue()
    }
}
