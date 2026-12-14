package com.pass.account.infrastructure.persistence

import com.pass.account.application.port.AdminCopyReads
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

/** Every `ledger` row of one user (03 4.1), reset rounds included. `user_id` is in the WHERE: one shard (vindex). */
@Repository
class JdbcAdminCopyReads(private val jdbc: JdbcClient) : AdminCopyReads {
    override fun accountIds(userId: String): List<String> =
        jdbc.sql("SELECT account_id FROM ledger WHERE user_id = :u ORDER BY market, generation DESC").param("u", userId)
            .query { rs, _ -> rs.getString(1) }.list()
}
