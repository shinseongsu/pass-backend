package com.pass.support.logging

import org.slf4j.MDC
import org.slf4j.spi.LoggingEventBuilder

/**
 * The only way project code adds a structured log field.
 * Spring Boot's JSON log writer rejects a field name that is also in MDC (e.g. `traceId`) with
 * "Duplicate nested pairs", and Logback then drops the whole line without any visible error.
 * This skips null values and keys MDC already provides, so a log line can never be lost that way.
 * The generated architecture test forbids calling `addKeyValue` directly outside this package.
 */
fun LoggingEventBuilder.field(key: String, value: Any?): LoggingEventBuilder =
    if (value == null || MDC.get(key) != null) this else addKeyValue(key, value)
