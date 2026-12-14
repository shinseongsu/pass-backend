package com.pass.market.presentation

import com.pass.market.domain.FeedHealthBook
import com.pass.market.domain.FeedHealthView
import java.time.Clock
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 시세 전체 장애 띠 (결정 B9, 04 6.2): any signed-in user, through the gateway (route `market`). Only status words and
 * times: no reasons, broker addresses, keys or account data. One symbol's STALE stays on that symbol (`state` of a quote).
 */
@RestController
class MarketHealthController(private val book: FeedHealthBook, private val clock: Clock) {
    @GetMapping("/api/v1/market/health")
    fun health(): ResponseEntity<FeedHealthView> = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(book.view(clock.instant()))

    /** The same view for the admin screen (02 6.3 `GET /admin/v1/market`), admin-server only (allow list). */
    @GetMapping("/internal/v1/admin/market/status")
    fun adminStatus(): FeedHealthView = book.view(clock.instant())
}
