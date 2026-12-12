package com.pass.support.persistence

import jakarta.persistence.Column
import jakarta.persistence.MappedSuperclass
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Every table has `created_at` and `updated_at` (`DATETIME(6)`, UTC) (_공통규칙.md 2장).
 * IDs are made by the application (UUID v7), never by the database, so they are not handled here.
 */
@MappedSuperclass
abstract class AuditedEntity {
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.EPOCH
        protected set

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.EPOCH
        protected set

    @PrePersist
    protected fun markCreated() {
        val now = PersistenceClock.now()
        createdAt = now
        updatedAt = now
    }

    @PreUpdate
    protected fun markUpdated() {
        updatedAt = PersistenceClock.now()
    }
}

/** Microsecond UTC time, matching `DATETIME(6)`. Tests may swap the clock. */
object PersistenceClock {
    @Volatile var clock: Clock = Clock.systemUTC()

    fun now(): Instant = clock.instant().truncatedTo(ChronoUnit.MICROS)
}
