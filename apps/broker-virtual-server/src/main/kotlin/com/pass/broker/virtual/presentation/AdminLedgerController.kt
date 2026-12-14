package com.pass.broker.virtual.presentation

import com.pass.broker.virtual.application.AdminLedgerPage
import com.pass.broker.virtual.application.AdminLedgerQueries
import com.pass.broker.virtual.application.VirtualRequestRefused
import com.pass.broker.virtual.application.port.LedgerSearch
import com.pass.broker.virtual.domain.EntryType
import com.pass.contracts.internal.InternalProblem
import com.pass.support.internalapi.InternalProblems
import java.time.Instant
import java.time.format.DateTimeParseException
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 원장 내역 (02 6.3.1), admin-server only (allow list `/internal/v1/broker/admin/` 아래). The signed user is the operator; the
 * member is [userId], checked against the account's owner. `type` = entry types separated by commas.
 */
@RestController
class AdminLedgerController(private val queries: AdminLedgerQueries) {
    @GetMapping("/internal/v1/broker/admin/accounts/{accountId}/ledger")
    fun ledger(
        @PathVariable accountId: String, @RequestParam userId: String, @RequestParam(required = false) type: String?,
        @RequestParam(required = false) from: String?, @RequestParam(required = false) to: String?,
        @RequestParam(required = false) cursor: String?, @RequestParam(defaultValue = "100") limit: Int,
    ): ResponseEntity<AdminLedgerPage> {
        val types = type.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { name ->
            EntryType.entries.firstOrNull { it.name == name } ?: throw VirtualRequestRefused(400, "TYPE_INVALID")
        }.toSet()
        val search = LedgerSearch(id(accountId), types, instant(from), instant(to), cursor?.takeIf { it.isNotBlank() }?.let(::cursor), limit)
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(queries.page(id(userId), search))
    }

    @ExceptionHandler(VirtualRequestRefused::class)
    fun refused(failure: VirtualRequestRefused): ResponseEntity<InternalProblem> = InternalProblems.response(failure.status, failure.code)

    private fun id(value: String) = value.takeIf(UUID::matches) ?: throw VirtualRequestRefused(400, "ID_INVALID")

    private fun instant(value: String?): Instant? = value?.takeIf { it.isNotBlank() }?.let(::parse)

    private fun parse(value: String): Instant =
        try { Instant.parse(value) } catch (_: DateTimeParseException) { throw VirtualRequestRefused(400, "DATE_INVALID") }

    /** `<occurredAt>_<entryId>` as the page before gave it. */
    private fun cursor(value: String): Pair<Instant, String> {
        val at = value.substringBefore('_', "")
        return parse(at) to id(value.substringAfter('_', ""))
    }

    private companion object {
        val UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
