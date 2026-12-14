package com.pass.insight.presentation

import com.pass.insight.application.AdminInsight
import com.pass.insight.application.RunSummary
import com.pass.insight.application.SourceView
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 07 C6 관리자: admin-server only (allow list). The operator's audit lines are written by admin-server. */
@RestController
@RequestMapping("/internal/v1/admin/insight")
class AdminInsightController(private val admin: AdminInsight) {
    @GetMapping("/sources")
    fun sources(): Map<String, List<SourceView>> = mapOf("sources" to admin.sources())

    @PostMapping("/sources/{code}/run")
    fun run(@PathVariable code: String): RunSummary = admin.run(code)

    @PostMapping("/reindex")
    fun reindex(): Map<String, Int> = admin.reindex()
}
