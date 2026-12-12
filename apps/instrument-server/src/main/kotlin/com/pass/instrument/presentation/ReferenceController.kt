package com.pass.instrument.presentation

import com.pass.contracts.event.FxPayload
import com.pass.contracts.event.TickBand
import com.pass.instrument.application.CalendarService
import com.pass.instrument.application.FxService
import com.pass.instrument.application.InstrumentService
import com.pass.instrument.application.MarketNow
import com.pass.instrument.application.PriceLimitView
import com.pass.instrument.application.ReferenceFailure
import com.pass.instrument.application.TickService
import com.pass.instrument.application.port.SearchHit
import com.pass.instrument.domain.CalendarMarket
import com.pass.contracts.event.InstrumentPayload
import java.time.LocalDate
import java.time.LocalDateTime
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class InstrumentDetail(val instrument: InstrumentPayload, val tickBands: List<TickBand>, val priceLimit: PriceLimitView?)

data class SessionView(val session: String, val opensAt: String, val closesAt: String, val opensAtLocal: LocalDateTime, val closesAtLocal: LocalDateTime)

data class CalendarDayView(val market: String, val tradeDate: LocalDate, val tradingDay: Boolean, val openDay: Boolean, val settlementDay: Boolean,
                           val earlyClose: Boolean, val source: String, val dst: Boolean, val sessions: List<SessionView>)

/** Screens' reference-data API through the gateway (03-조회-계좌-종목.md 6.4). Login is checked by the gateway. */
@RestController
class ReferenceController(
    private val instruments: InstrumentService,
    private val calendar: CalendarService,
    private val fx: FxService,
    private val ticks: TickService,
) {
    @GetMapping("/api/v1/instruments/search")
    fun search(@RequestParam q: String, @RequestParam(required = false) market: String?,
               @RequestParam(defaultValue = "20") limit: Int): ResponseEntity<List<SearchHit>> {
        val result = instruments.search(q, market?.uppercase()?.takeIf { it in MARKETS }, limit)
        val response = ResponseEntity.ok()
        if (result.degraded) response.header("X-Search-Degraded", "true")
        return response.body(result.hits)
    }

    @GetMapping("/api/v1/instruments/{exchange}/{symbol}")
    fun detail(@PathVariable exchange: String, @PathVariable symbol: String): InstrumentDetail {
        val instrument = instruments.detail(exchange, symbol)
        // 19-d C-13: coin names are Upbit data; the public API does not show them (market-server gates the coin list).
        if (instrument.market == "CRYPTO") throw ReferenceFailure(404, "INSTRUMENT_NOT_FOUND", "종목을 찾을 수 없습니다.")
        return InstrumentDetail(instrument, ticks.bands(instrument.exchange, instrument.type), ticks.priceLimit(instrument.exchange))
    }

    @GetMapping("/api/v1/calendar")
    fun calendar(@RequestParam market: String, @RequestParam from: LocalDate, @RequestParam to: LocalDate): List<CalendarDayView> {
        val m = CalendarMarket.of(market) ?: throw ReferenceFailure(400, "MARKET_INVALID", "시장은 DOMESTIC 또는 US입니다.")
        return calendar.range(m, from, to).map { (day, payload) ->
            CalendarDayView(payload.market, payload.tradeDate, payload.tradingDay, payload.openDay, payload.settlementDay, payload.earlyClose,
                day.source, payload.dst, payload.sessions.map {
                    SessionView(it.session, it.opensAt.toString(), it.closesAt.toString(),
                        LocalDateTime.ofInstant(it.opensAt, m.zone), LocalDateTime.ofInstant(it.closesAt, m.zone))
                })
        }
    }

    /** 장 상태 한 줄 (결정 A8): session now, regular close, next open, closing auction start. Same body as the internal one. */
    @GetMapping("/api/v1/calendar/now")
    fun now(@RequestParam market: String): MarketNow = if (market.trim().uppercase() == "CRYPTO") calendar.continuousNow()
        else calendar.now(CalendarMarket.of(market) ?: throw ReferenceFailure(400, "MARKET_INVALID", "시장은 DOMESTIC, US 또는 CRYPTO입니다."))

    @GetMapping("/api/v1/fx/latest")
    fun fxLatest(@RequestParam(defaultValue = "USDKRW") pair: String): FxPayload = fx.latest(pair)

    private companion object {
        val MARKETS = setOf("DOMESTIC", "OVERSEAS")
    }
}
