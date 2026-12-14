package com.pass.trade.infrastructure.persistence

import com.pass.trade.application.port.AdminOrderReads
import com.pass.trade.application.port.OrderEventLine
import com.pass.trade.application.port.OrderFillLine
import com.pass.trade.application.port.OrderSearch
import com.pass.trade.domain.QTradeOrder
import com.pass.trade.domain.TradeOrder
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper

/**
 * Operators' order search (02 6.3.1): optional conditions with QueryDSL, newest first by the UUID v7 order ID (the cursor).
 * `order_event` and `order_fill` have no entity (insert-only rows written with JdbcClient), so they are read the same way.
 */
@Repository
class QueryAdminOrderReads(private val queries: JPAQueryFactory, private val jdbc: JdbcClient, private val mapper: JsonMapper) : AdminOrderReads {
    private val order = QTradeOrder.tradeOrder

    override fun search(criteria: OrderSearch): List<TradeOrder> {
        val conditions = listOfNotNull(
            criteria.userId?.let(order.userId::eq),
            criteria.accountId?.let(order.accountId::eq),
            criteria.symbol?.let(order.symbol::eq),
            criteria.status?.let(order.status::eq),
            criteria.from?.let(order.createdAt::goe),
            criteria.to?.let(order.createdAt::lt),
            criteria.after?.let(order.id::lt),
        )
        return queries.selectFrom(order).where(*conditions.toTypedArray<BooleanExpression>()).orderBy(order.id.desc())
            .limit(criteria.limit.toLong()).fetch()
    }

    override fun events(orderId: String): List<OrderEventLine> = jdbc.sql(
        "SELECT version, event_type, from_status, to_status, cause, detail, trace_id, created_at FROM order_event WHERE order_id = :id ORDER BY version",
    ).param("id", orderId).query { rs, _ ->
        val detail = runCatching { mapper.readTree(rs.getString("detail")) }.getOrNull()
        fun text(key: String) = detail?.get(key)?.takeIf { it.isString }?.asString()
        OrderEventLine(rs.getLong("version"), rs.getString("event_type"), rs.getString("from_status"), rs.getString("to_status"),
            rs.getString("cause"), text("rejectKind"), text("rejectCode"), text("attention"), rs.getString("trace_id"),
            rs.getTimestamp("created_at").toInstant())
    }.list()

    override fun fills(orderId: String): List<OrderFillLine> = jdbc.sql(
        "SELECT execution_no, quantity, price, executed_at FROM order_fill WHERE order_id = :id ORDER BY executed_at, execution_no",
    ).param("id", orderId).query { rs, _ ->
        OrderFillLine(rs.getString("execution_no"), rs.getBigDecimal("quantity"), rs.getBigDecimal("price"), rs.getTimestamp("executed_at").toInstant())
    }.list()
}
