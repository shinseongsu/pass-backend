package com.pass.support.persistence

import org.springframework.boot.EnvironmentPostProcessor
import org.springframework.boot.SpringApplication
import org.springframework.core.Ordered
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.MapPropertySource

/**
 * Safe JPA defaults for every server with a schema. A server's own application.yaml can still override them.
 * - The schema is owned by Flyway; Hibernate only checks that entities match it (`validate`), never changes it.
 * - No open-session-in-view: database work stays inside services.
 * - All times are stored as UTC, by JPA and by plain JDBC alike. `hibernate.jdbc.time_zone` covers JPA only; a `Timestamp`
 *   bound through `JdbcClient` goes through MySQL Connector/J, which renders it in the JVM time zone (KST on a developer's
 *   Mac) unless `connectionTimeZone=UTC`. Mixing the two on one column was 9 hours off (found in risk, 2026-12-09 7회차),
 *   so both are defaults here (2026-12-10 8회차). `forceConnectionTimeZoneToSession=false` leaves the session's
 *   `time_zone` alone (the server is UTC already, infra/mysql/my.cnf).
 *
 * Careful with wall-clock `TIME` columns (e.g. "09:00 New York time"): the UTC setting above also converts
 * `LocalTime`, shifting it by the JVM's time zone. Read such columns as text (`TIME_FORMAT`) with plain SQL,
 * as instrument-server does for `session_template`. `DATE` and `DATETIME(6)` are not affected.
 */
class PersistenceDefaults : EnvironmentPostProcessor, Ordered {
    override fun getOrder(): Int = Ordered.LOWEST_PRECEDENCE

    override fun postProcessEnvironment(environment: ConfigurableEnvironment, application: SpringApplication) {
        if (!environment.propertySources.contains(NAME)) environment.propertySources.addLast(MapPropertySource(NAME, DEFAULTS))
    }

    companion object {
        const val NAME = "passPersistenceDefaults"
        val DEFAULTS: Map<String, Any> = mapOf(
            "spring.jpa.hibernate.ddl-auto" to "validate",
            "spring.jpa.open-in-view" to "false",
            "spring.jpa.properties.hibernate.jdbc.time_zone" to "UTC",
            "spring.datasource.hikari.data-source-properties.connectionTimeZone" to "UTC",
            "spring.datasource.hikari.data-source-properties.forceConnectionTimeZoneToSession" to "false",
            "spring.flyway.locations" to "classpath:db/migration",
            "spring.flyway.validate-migration-naming" to "true",
            // Virtual threads remove the request-thread limit, so the pool is the real limit (01 3.5).
            // 10 connections per server (MySQL allows 300), and a caller waits at most 3s for one, then fails
            // fast instead of piling up behind a slow database.
            "spring.datasource.hikari.maximum-pool-size" to "10",
            "spring.datasource.hikari.connection-timeout" to "3000",
        )
    }
}
