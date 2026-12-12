package com.pass.contracts.event

import java.time.Instant

/**
 * The wrapper around every Kafka event (_공통규칙.md 3장). Receivers drop duplicates by [eventId]; they also drop
 * old versions by [aggregateVersion], except for events whose version is not a per-aggregate counter
 * (`auth.security`, quotes), which are filtered by [eventId] only.
 */
data class EventEnvelope<P>(
    val eventId: String,
    val eventType: String,
    val schemaVersion: Int,
    val aggregateId: String,
    val aggregateVersion: Long,
    val occurredAt: Instant,
    val producer: String,
    /** Investment environment, or null for events not tied to one (login, security, instruments). */
    val environment: String?,
    val traceId: String?,
    val payload: P,
)
