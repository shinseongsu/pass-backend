package com.pass.broker.virtual.infrastructure.persistence

import com.pass.broker.virtual.domain.CashBalance
import com.pass.broker.virtual.domain.LedgerEntry
import com.pass.broker.virtual.domain.Position
import com.pass.broker.virtual.domain.PositionKey
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.broker.virtual.domain.VirtualFill
import com.pass.broker.virtual.domain.VirtualOrder
import com.pass.broker.virtual.domain.VirtualOrderStatus
import com.pass.core.Market
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface VirtualAccountRepository : JpaRepository<VirtualAccount, String> {
    fun findByUserIdOrderByOpenedAt(userId: String): List<VirtualAccount>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from VirtualAccount a where a.accountId = :accountId")
    fun lock(accountId: String): VirtualAccount?
}

interface CashBalanceRepository : JpaRepository<CashBalance, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CashBalance c where c.accountId = :accountId")
    fun lock(accountId: String): CashBalance?
}

interface PositionRepository : JpaRepository<Position, PositionKey> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Position p where p.key = :key")
    fun lock(key: PositionKey): Position?

    fun findByKeyAccountIdOrderByKeySymbol(accountId: String): List<Position>
}

interface VirtualOrderRepository : JpaRepository<VirtualOrder, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from VirtualOrder o where o.orderId = :orderId")
    fun lock(orderId: String): VirtualOrder?

    fun findByBrokerRequestId(brokerRequestId: String): VirtualOrder?

    @Query(
        "select o.orderId from VirtualOrder o, VirtualAccount a where a.accountId = o.accountId " +
            "and o.status = :status and o.symbol = :symbol and a.market = :market order by o.acceptedAt",
    )
    fun openIds(status: VirtualOrderStatus, symbol: String, market: Market): List<String>

    @Query(
        "select o.orderId from VirtualOrder o, VirtualAccount a where a.accountId = o.accountId " +
            "and o.status = :status and a.market = :market and o.tradeDate <= :lastDate order by o.acceptedAt",
    )
    fun idsUpTo(status: VirtualOrderStatus, market: Market, lastDate: java.time.LocalDate): List<String>

    @Query("select o.orderId from VirtualOrder o where o.accountId = :accountId and o.status = :status")
    fun idsOfAccount(accountId: String, status: VirtualOrderStatus): List<String>

    fun findByAccountIdOrderByAcceptedAtDesc(accountId: String, page: Pageable): List<VirtualOrder>
}

interface LedgerEntryRepository : JpaRepository<LedgerEntry, String>

interface VirtualFillRepository : JpaRepository<VirtualFill, String>
