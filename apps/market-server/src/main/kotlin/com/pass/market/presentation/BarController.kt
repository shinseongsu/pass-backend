package com.pass.market.presentation

import com.pass.contracts.internal.market.MarketBars
import com.pass.market.application.BarService
import com.pass.market.application.QuoteUnavailable
import com.pass.market.domain.SymbolKey
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.logging.field
import jakarta.servlet.http.HttpServletRequest
import java.time.LocalDate
import java.time.format.DateTimeParseException
import org.slf4j.LoggerFactory
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 04 6.3 과거 봉 (18단계 백테스트): strategy-server only (application.yaml), signed with the user the result is for. */
@RestController
@RequestMapping("/internal/v1/market/bars")
class BarController(private val bars: BarService) {
    private val log = LoggerFactory.getLogger("market")

    @GetMapping("/{market}/{symbol}")
    fun bars(@PathVariable market: String, @PathVariable symbol: String, @RequestParam interval: String, @RequestParam from: String,
             @RequestParam to: String, request: HttpServletRequest): MarketBars {
        val key = SymbolKey.of(market, symbol) ?: throw QuoteUnavailable("INVALID_SYMBOL", 400, "종목 코드를 확인해 주세요.")
        val (start, end) = try { LocalDate.parse(from) to LocalDate.parse(to) } catch (_: DateTimeParseException) {
            throw QuoteUnavailable("INVALID_RANGE", 400, "기간을 확인해 주세요.")
        }
        val answer = bars.bars(key, interval, start, end)
        log.atInfo().field("event", "quote.bars.served").field("result", "ok").field("symbol", key.id).field("interval", interval)
            .field("source", answer.source).field("count", answer.bars.size)
            .field("userId", request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?).log("quote.bars.served")
        return answer
    }
}
