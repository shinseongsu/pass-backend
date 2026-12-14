package com.pass.corporateaction.presentation

import com.pass.contracts.internal.InternalProblem
import com.pass.corporateaction.application.AdminActions
import com.pass.corporateaction.application.CaRefusal
import com.pass.support.internalapi.InternalProblems
import java.time.LocalDate
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class ConfirmBody(val payDate: LocalDate? = null)

data class HoldBody(val reason: String = "")

/** 관리자 (07 D7): admin-server only (application.yaml). admin-server writes the audit lines and asks for the OTP. */
@RestController
@RequestMapping("/internal/v1/admin/corporate-actions")
class AdminCorporateActionController(private val admin: AdminActions) {
    @GetMapping
    fun list(@RequestParam(defaultValue = "100") limit: Int) = admin.overview(limit)

    @PostMapping("/{id}/confirm")
    fun confirm(@PathVariable id: String, @RequestBody(required = false) body: ConfirmBody?) = admin.confirm(id, body?.payDate)

    @PostMapping("/{id}/hold")
    fun hold(@PathVariable id: String, @RequestBody body: HoldBody) = admin.hold(id, body.reason)

    @PostMapping("/run")
    fun run() = admin.run()

    @ExceptionHandler(CaRefusal::class)
    fun refused(failure: CaRefusal): ResponseEntity<InternalProblem> = InternalProblems.response(failure.status, failure.code)

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(): ResponseEntity<InternalProblem> = InternalProblems.response(400, "INVALID_REQUEST")
}
