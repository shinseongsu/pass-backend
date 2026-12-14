package com.pass.admin.presentation

import com.pass.admin.application.AdminRefusal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity

/** Shared checks of the customer lookups (02 6.3.1): dates are Seoul days, IDs are UUIDs, answers are never cached. */
object ReadRequests {
    private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    private val EMAIL_PART = Regex("^[a-z0-9._+@-]{2,254}$")
    private val SYMBOL = Regex("^[A-Z0-9.-]{1,32}$")
    val ORDER_STATUSES = setOf("CREATED", "SENDING", "ACCEPTED", "PARTIALLY_FILLED", "FILLED", "CANCELED", "REJECTED", "UNKNOWN")
    val LEDGER_TYPES = setOf("OPENING_DEPOSIT", "BUY_FILL", "SELL_FILL", "FEE", "TAX", "RESERVE", "RELEASE", "CLOSE", "DIVIDEND", "SPLIT_ADJUST")

    fun fresh(body: Map<String, Any?>): ResponseEntity<Map<String, Any?>> = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body)

    fun date(value: String?, code: String = "DATE_INVALID"): LocalDate? = value?.takeIf { it.isNotBlank() }?.let {
        try { LocalDate.parse(it) } catch (_: DateTimeParseException) { throw AdminRefusal.invalid(code) }
    }

    /** The first moment of a Seoul day. */
    fun start(day: LocalDate): Instant = day.atStartOfDay(SEOUL).toInstant()

    /** The first moment after a Seoul day (end dates are inclusive on the screen). */
    fun end(day: LocalDate): Instant = day.plusDays(1).atStartOfDay(SEOUL).toInstant()

    fun today(clock: java.time.Clock): LocalDate = LocalDate.now(clock.withZone(SEOUL))

    fun optionalId(value: String?): String? = value?.takeIf { it.isNotBlank() }?.let(Operators::id)

    fun emailPart(value: String?): String? = value?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        ?.also { if (!EMAIL_PART.matches(it)) throw AdminRefusal.invalid("EMAIL_INVALID") }

    fun symbol(value: String?): String? = value?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        ?.also { if (!SYMBOL.matches(it)) throw AdminRefusal.invalid("SYMBOL_INVALID") }

    fun oneOfOrNull(value: String?, allowed: Set<String>, code: String): String? =
        value?.takeIf { it.isNotBlank() }?.let { Operators.oneOf(it, allowed, code) }

    /** `BUY_FILL,FEE` → the same list after checking every name. */
    fun types(value: String?): String? = value?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }
        ?.onEach { Operators.oneOf(it, LEDGER_TYPES, "TYPE_INVALID") }?.joinToString(",")

    /** The ledger's cursor `<ISO time>_<UUID>`, passed on as it came after a shape check. */
    fun ledgerCursor(value: String?): String? = value?.takeIf { it.isNotBlank() }?.also {
        val at = it.substringBefore('_', "")
        try { Instant.parse(at) } catch (_: DateTimeParseException) { throw AdminRefusal.invalid("CURSOR_INVALID") }
        Operators.id(it.substringAfter('_', ""))
    }

    @Suppress("UNCHECKED_CAST")
    fun rows(body: Map<String, Any?>, key: String): List<Map<String, Any?>> = (body[key] as? List<Map<String, Any?>>).orEmpty()
}
