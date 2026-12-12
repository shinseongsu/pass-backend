package com.pass.support.persistence.sample

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.math.BigDecimal
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.data.jpa.repository.JpaRepository

@Entity
@Table(name = "sample_balance")
class SampleBalance(
    @Id @Column(name = "account_id", length = 36) val accountId: String,
    @Column(name = "owner_id", length = 36) val ownerId: String,
    @Column(precision = 20, scale = 4) var total: BigDecimal,
    @Column(precision = 20, scale = 4) var reserved: BigDecimal,
) : AuditedEntity() {
    @Version
    var version: Long = 0
        protected set
}

interface SampleBalanceRepository : JpaRepository<SampleBalance, String>

@SpringBootApplication
class SamplePersistenceApplication
