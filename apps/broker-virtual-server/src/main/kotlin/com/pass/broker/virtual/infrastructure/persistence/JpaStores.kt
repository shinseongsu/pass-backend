package com.pass.broker.virtual.infrastructure.persistence

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.BalanceStore
import com.pass.broker.virtual.application.port.ConsumedEvent
import com.pass.broker.virtual.application.port.LedgerStore
import com.pass.broker.virtual.application.port.OrderStore
import com.pass.broker.virtual.application.port.ProcessedEvents
import com.pass.broker.virtual.domain.CashBalance
import com.pass.broker.virtual.domain.LedgerEntry
import com.pass.broker.virtual.domain.Position
import com.pass.broker.virtual.domain.PositionKey
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.broker.virtual.domain.VirtualFill
import com.pass.broker.virtual.domain.VirtualOrder
import com.pass.broker.virtual.domain.VirtualOrderStatus
import com.pass.core.Market
import com.pass.support.persistence.PersistenceClock
import jakarta.persistence.EntityManager
import java.sql.Timestamp
import org.springframework.data.domain.PageRequest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

@Repository
class JpaAccountStore(private val repository: VirtualAccountRepository) : AccountStore {
    override fun ofUser(userId: String) = repository.findByUserIdOrderByOpenedAt(userId)
    override fun find(accountId: String): VirtualAccount? = repository.findById(accountId).orElse(null)
    override fun lock(accountId: String) = repository.lock(accountId)
    override fun save(account: VirtualAccount): VirtualAccount = repository.save(account)
    override fun saveNow(account: VirtualAccount): VirtualAccount = repository.saveAndFlush(account)
}

@Repository
class JpaBalanceStore(private val cash: CashBalanceRepository, private val positions: PositionRepository) : BalanceStore {
    override fun lockCash(accountId: String) = cash.lock(accountId)
    override fun cash(accountId: String): CashBalance? = cash.findById(accountId).orElse(null)
    override fun lockPosition(accountId: String, symbol: String) = positions.lock(PositionKey(accountId, symbol))
    override fun positions(accountId: String) = positions.findByKeyAccountIdOrderByKeySymbol(accountId)
    override fun save(cash: CashBalance): CashBalance = this.cash.save(cash)
    override fun save(position: Position): Position = positions.save(position)
}

@Repository
class JpaOrderStore(private val repository: VirtualOrderRepository, private val entities: EntityManager) : OrderStore {
    override fun insert(order: VirtualOrder): VirtualOrder { entities.persist(order); entities.flush(); return order }
    override fun lock(orderId: String) = repository.lock(orderId)
    override fun find(orderId: String): VirtualOrder? = repository.findById(orderId).orElse(null)
    override fun byRequest(brokerRequestId: String) = repository.findByBrokerRequestId(brokerRequestId)
    override fun save(order: VirtualOrder): VirtualOrder = repository.save(order)
    override fun openIds(market: Market, symbol: String) = repository.openIds(VirtualOrderStatus.ACCEPTED, symbol, market)
    override fun openIdsUpTo(market: Market, lastDate: java.time.LocalDate) = repository.idsUpTo(VirtualOrderStatus.ACCEPTED, market, lastDate)
    override fun openIdsOfAccount(accountId: String) = repository.idsOfAccount(accountId, VirtualOrderStatus.ACCEPTED)
    override fun recent(accountId: String, limit: Int) = repository.findByAccountIdOrderByAcceptedAtDesc(accountId, PageRequest.of(0, limit))
}

@Repository
class JpaLedgerStore(private val entries: LedgerEntryRepository, private val fills: VirtualFillRepository) : LedgerStore {
    override fun append(entry: LedgerEntry) { entries.save(entry) }
    override fun append(fill: VirtualFill) { fills.save(fill) }
}

/** `processed_event` with `INSERT IGNORE` (01 4.4): 0 rows = this group already handled the event. */
@Repository
class JdbcProcessedEvents(private val jdbc: JdbcClient) : ProcessedEvents {
    override fun firstTime(group: String, record: ConsumedEvent): Boolean {
        val now = Timestamp.from(PersistenceClock.now())
        return jdbc.sql(
            """
            INSERT IGNORE INTO processed_event (consumer_group, event_id, event_type, topic, partition_no, offset_no, aggregate_id,
              aggregate_version, created_at, updated_at)
            VALUES (:group, :eventId, :type, :topic, :partition, :offset, :aggregateId, :version, :now, :now)
            """.trimIndent(),
        ).param("group", group).param("eventId", record.eventId).param("type", record.eventType).param("topic", record.topic)
            .param("partition", record.partition).param("offset", record.offset).param("aggregateId", record.aggregateId)
            .param("version", record.aggregateVersion).param("now", now).update() == 1
    }
}
