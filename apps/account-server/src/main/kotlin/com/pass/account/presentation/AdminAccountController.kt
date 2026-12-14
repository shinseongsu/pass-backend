package com.pass.account.presentation

import com.pass.account.application.AdminAccountQueries
import com.pass.support.internalapi.InternalProblems
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 관리자 고객 조회 (02 6.3.1): a member's virtual accounts from the copy, admin-server only (allow list `/internal/v1/admin/` 아래).
 * The signed user is the operator; the member is [userId] (the shard key, so only that member's rows are read).
 */
@RestController
class AdminAccountController(private val queries: AdminAccountQueries) {
    @GetMapping("/internal/v1/admin/accounts")
    fun accounts(@RequestParam userId: String): ResponseEntity<*> {
        if (!UUID.matches(userId)) return InternalProblems.response(400, "ID_INVALID")
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(mapOf("userId" to userId, "accounts" to queries.accounts(userId)))
    }

    private companion object {
        val UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
