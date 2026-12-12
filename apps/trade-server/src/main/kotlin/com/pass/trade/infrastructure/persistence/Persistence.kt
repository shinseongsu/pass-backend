package com.pass.trade.infrastructure.persistence

import com.pass.core.OrderStatus
import com.pass.core.UuidV7
import com.pass.support.persistence.PersistenceClock
import com.pass.trade.application.port.ConsumedEvent
import com.pass.trade.application.port.FillStore
import com.pass.trade.application.port.OrderStore
import com.pass.trade.application.port.ProcessedEvents
import com.pass.trade.domain.TradeOrder
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import org.springframework.data.domain.PageRequest
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

interface TradeOrderRepository : JpaRepository<TradeOrder, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from TradeOrder o where o.id = :id")
    fun lock(id: String): TradeOrder?

    fun findByUserIdAndClientOrderId(userId: String, clientOrderId: String): TradeOrder?

    @Query("select o.id from TradeOrder o where o.status = :status and o.updatedAt < :before order by o.updatedAt")
    fun idsIn(status: OrderStatus, before: Instant, page: PageRequest): List<String>
}

@Repository
class JpaOrderStore(private val repository: TradeOrderRepository, private val entities: EntityManager) : OrderStore {
    override fun insert(order: TradeOrder) { entities.persist(order); entities.flush() }
    override fun lock(orderId: String) = repository.lock(orderId)
    override fun find(orderId: String): TradeOrder? = repository.findById(orderId).orElse(null)
    override fun byClientOrderId(userId: String, clientOrderId: String) = repository.findByUserIdAndClientOrderId(userId, clientOrderId)
    override fun idsIn(status: OrderStatus, before: Instant, limit: Int) = repository.idsIn(status, before, PageRequest.of(0, limit))
}

/** `order_fill` with `INSERT IGNORE` on `(order_id, execution_no)`: 0 rows = the same fill again. */
@Repository
class JdbcFillStore(private val jdbc: JdbcClient) : FillStore {
    override fun addIfNew(order: TradeOrder, executionNo: String, quantity: BigDecimal, price: BigDecimal, executedAt: Instant): Boolean {
        val now = Timestamp.from(PersistenceClock.now())
        return jdbc.sql(
            """
            INSERT IGNORE INTO order_fill (id, order_id, execution_no, quantity, price, currency, executed_at, origin, created_at, updated_at)
            VALUES (:id, :orderId, :executionNo, :quantity, :price, :currency, :executedAt, 'REALTIME', :now, :now)
            """.trimIndent(),
        ).param("id", UuidV7.next().toString()).param("orderId", order.id).param("executionNo", executionNo.take(80))
            .param("quantity", quantity).param("price", price).param("currency", order.currency)
            .param("executedAt", Timestamp.from(executedAt)).param("now", now).update() == 1
    }
}

/** `processed_event` with `INSERT IGNORE` (01 4.4). */
@Repository
class JdbcProcessedEvents(private val jdbc: JdbcClient) : ProcessedEvents {
    override fun firstTime(group: String, event: ConsumedEvent): Boolean {
        val now = Timestamp.from(PersistenceClock.now())
        return jdbc.sql(
            """
            INSERT IGNORE INTO processed_event (consumer_group, event_id, event_type, topic, partition_no, offset_no, aggregate_id,
              aggregate_version, created_at, updated_at)
            VALUES (:group, :eventId, :type, :topic, :partition, :offset, :aggregateId, :version, :now, :now)
            """.trimIndent(),
        ).param("group", group).param("eventId", event.eventId).param("type", event.eventType).param("topic", event.topic)
            .param("partition", event.partition).param("offset", event.offset).param("aggregateId", event.aggregateId)
            .param("version", event.aggregateVersion).param("now", now).update() == 1
    }
}
