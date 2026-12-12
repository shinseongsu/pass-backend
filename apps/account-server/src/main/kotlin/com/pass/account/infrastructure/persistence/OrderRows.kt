package com.pass.account.infrastructure.persistence

import com.pass.account.domain.copy.CopyRules
import com.pass.account.domain.copy.ExecutionCopy
import com.pass.account.domain.copy.LedgerCopy
import com.pass.account.domain.copy.OrderCopy
import com.pass.account.domain.copy.OrderLine
import java.sql.ResultSet
import java.sql.Timestamp
import org.springframework.jdbc.core.simple.JdbcClient

/** `order_copy` and `execution_copy` (03 4.1, 7.2). */
internal object OrderRows {
    /**
     * Insert, or replace only when the incoming version is newer (03 7.2 버전 비교). The stored version is read with a row
     * lock first (the caller's transaction): the driver's "rows matched" count cannot tell an unchanged row from an update.
     * The `IF`s repeat the rule inside the statement. `filled_quantity` never goes down (주문시스템 5장).
     */
    fun upsert(jdbc: JdbcClient, o: OrderCopy, now: Timestamp): Boolean {
        val stored = jdbc.sql("SELECT order_version FROM order_copy WHERE user_id = :u AND order_id = :id FOR UPDATE")
            .param("u", o.userId).param("id", o.orderId).query(Long::class.java).optional().orElse(null)
        if (!CopyRules.newer(stored, o.version)) return false
        write(jdbc, o, now)
        return true
    }

    private fun write(jdbc: JdbcClient, o: OrderCopy, now: Timestamp) = jdbc.sql(
        """
        INSERT INTO order_copy (user_id, order_id, account_id, client_order_id, market, exchange, symbol, side, order_type, price,
          quantity, filled_quantity, avg_fill_price, currency, status, reject_code, close_reason, source, order_version, ordered_at,
          changed_at, created_at, updated_at)
        VALUES (:u, :id, :a, :client, :market, :exchange, :symbol, :side, :type, :price, :qty, :filled, :avg, :currency, :status,
          :reject, :close, :source, :version, :at, :at, :now, :now)
        ON DUPLICATE KEY UPDATE
          filled_quantity = IF(VALUES(order_version) > order_version, GREATEST(filled_quantity, VALUES(filled_quantity)), filled_quantity),
          avg_fill_price = IF(VALUES(order_version) > order_version, VALUES(avg_fill_price), avg_fill_price),
          status = IF(VALUES(order_version) > order_version, VALUES(status), status),
          reject_code = IF(VALUES(order_version) > order_version, VALUES(reject_code), reject_code),
          close_reason = IF(VALUES(order_version) > order_version, VALUES(close_reason), close_reason),
          changed_at = IF(VALUES(order_version) > order_version, VALUES(changed_at), changed_at),
          ordered_at = LEAST(ordered_at, VALUES(ordered_at)),
          updated_at = IF(VALUES(order_version) > order_version, VALUES(updated_at), updated_at),
          order_version = GREATEST(order_version, VALUES(order_version))
        """.trimIndent(),
    ).param("u", o.userId).param("id", o.orderId).param("a", o.accountId).param("client", o.clientOrderId.take(64))
        .param("market", o.market).param("exchange", o.exchange).param("symbol", o.symbol).param("side", o.side)
        .param("type", o.orderType).param("price", o.price).param("qty", o.quantity).param("filled", o.filledQuantity)
        .param("avg", o.avgFillPrice).param("currency", o.currency).param("status", o.status).param("reject", o.rejectCode)
        .param("close", o.closeReason).param("source", o.source?.take(64)).param("version", o.version)
        .param("at", Timestamp.from(o.changedAt)).param("now", now).update()

    /** `INSERT IGNORE`: 0 rows = the same fill again (realtime and a redelivery). */
    fun insertFill(jdbc: JdbcClient, e: ExecutionCopy, now: Timestamp): Boolean = jdbc.sql(
        """
        INSERT IGNORE INTO execution_copy (user_id, order_id, execution_no, account_id, market, exchange, symbol, side, quantity, price,
          currency, executed_at, created_at, updated_at)
        VALUES (:u, :order, :no, :a, :market, :exchange, :symbol, :side, :qty, :price, :currency, :at, :now, :now)
        """.trimIndent(),
    ).param("u", e.userId).param("order", e.orderId).param("no", e.executionNo.take(80)).param("a", e.accountId)
        .param("market", e.market).param("exchange", e.exchange).param("symbol", e.symbol).param("side", e.side)
        .param("qty", e.quantity).param("price", e.price).param("currency", e.currency).param("at", Timestamp.from(e.executedAt))
        .param("now", now).update() == 1

    fun recent(jdbc: JdbcClient, userId: String, accountId: String, limit: Int): List<OrderLine> = jdbc.sql(
        """
        SELECT * FROM order_copy WHERE user_id = :u AND account_id = :a ORDER BY ordered_at DESC LIMIT :limit
        """.trimIndent(),
    ).param("u", userId).param("a", accountId).param("limit", limit).query(::line).list()

    fun byIds(jdbc: JdbcClient, userId: String, orderIds: Collection<String>): List<OrderLine> =
        jdbc.sql("SELECT * FROM order_copy WHERE user_id = :u AND order_id IN (:ids)").param("u", userId).param("ids", orderIds)
            .query(::line).list()

    /** 보안 L-28: broker-virtual's closed state wins. `order_version` stays, so a later real trade event still applies. */
    fun setClosed(jdbc: JdbcClient, userId: String, b: OrderLine, now: Timestamp) {
        jdbc.sql(
            """
            UPDATE order_copy SET status = :status, filled_quantity = :filled, avg_fill_price = :avg, reject_code = :reject,
              changed_at = :at, updated_at = :now
            WHERE user_id = :u AND order_id = :id
            """.trimIndent(),
        ).param("status", b.status).param("filled", b.filledQuantity).param("avg", b.averageFillPrice).param("reject", b.rejectCode)
            .param("at", Timestamp.from(b.updatedAt)).param("now", now).param("u", userId).param("id", b.orderId).update()
    }

    /** A closed order the copy never saw (a lost event): inserted at version 0, so any real trade event replaces it. */
    fun insertClosed(jdbc: JdbcClient, userId: String, ledger: LedgerCopy, b: OrderLine, now: Timestamp) {
        jdbc.sql(
            """
            INSERT IGNORE INTO order_copy (user_id, order_id, account_id, client_order_id, market, exchange, symbol, side, order_type, price,
              quantity, filled_quantity, avg_fill_price, currency, status, reject_code, close_reason, source, order_version, ordered_at,
              changed_at, created_at, updated_at)
            VALUES (:u, :id, :a, :client, :market, :exchange, :symbol, :side, :type, :price, :qty, :filled, :avg, :currency, :status,
              :reject, NULL, NULL, 0, :ordered, :at, :now, :now)
            """.trimIndent(),
        ).param("u", userId).param("id", b.orderId).param("a", ledger.accountId).param("client", b.clientOrderId.take(64))
            .param("market", ledger.market).param("exchange", b.exchange).param("symbol", b.symbol).param("side", b.side)
            .param("type", b.orderType).param("price", b.limitPrice).param("qty", b.quantity).param("filled", b.filledQuantity)
            .param("avg", b.averageFillPrice).param("currency", ledger.currency).param("status", b.status).param("reject", b.rejectCode)
            .param("ordered", Timestamp.from(b.acceptedAt)).param("at", Timestamp.from(b.updatedAt)).param("now", now).update()
    }

    private fun line(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = OrderLine(rs.getString("order_id"),
        rs.getString("client_order_id"), rs.getString("symbol"), rs.getString("exchange"), rs.getString("side"),
        rs.getString("order_type"), rs.dec("quantity")!!, rs.dec("price"), rs.getString("status"), rs.getString("reject_code"),
        rs.dec("filled_quantity")!!, rs.dec("avg_fill_price"), rs.getTimestamp("ordered_at").toInstant(),
        rs.getTimestamp("changed_at").toInstant())
}
