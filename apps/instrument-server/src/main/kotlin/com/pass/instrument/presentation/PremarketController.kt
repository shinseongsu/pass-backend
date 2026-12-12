package com.pass.instrument.presentation

import com.pass.instrument.application.PremarketRuns
import com.pass.instrument.application.ReferenceFailure
import com.pass.instrument.domain.CalendarMarket
import java.time.Clock
import java.time.LocalDate
import org.springframework.beans.factory.ObjectProvider
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Starts the pre-market preparation by hand (03 9.1), e.g. after typing in a holiday. Caller: admin-server
 * (allow list `/internal/v1/admin/` ...). One run per market and day: a second call returns the same workflow ID.
 */
@RestController
class PremarketController(private val runs: ObjectProvider<PremarketRuns>, private val clock: Clock) {
    @PostMapping("/internal/v1/admin/premarket/{market}")
    fun start(@PathVariable market: String, @RequestParam(required = false) date: LocalDate?): Map<String, String> {
        val m = CalendarMarket.of(market) ?: throw ReferenceFailure(400, "MARKET_INVALID", "시장은 DOMESTIC 또는 US입니다.")
        val starter = runs.ifAvailable ?: throw ReferenceFailure(503, "WORKFLOW_DISABLED", "작업 실행기(Temporal)가 꺼져 있습니다.")
        return mapOf("workflowId" to starter.start(m, date ?: LocalDate.now(clock.withZone(m.zone))))
    }
}
