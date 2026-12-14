package com.pass.instrument.presentation

import com.pass.contracts.event.CalendarPayload
import com.pass.contracts.event.FxPayload
import com.pass.contracts.event.InstrumentPayload
import com.pass.contracts.internal.instrument.InstrumentOrderRules
import com.pass.instrument.application.CalendarService
import com.pass.instrument.application.FxService
import com.pass.instrument.application.InstrumentService
import com.pass.instrument.application.MarketNow
import com.pass.instrument.application.ReferenceFailure
import com.pass.instrument.application.TickAnswer
import com.pass.instrument.application.TickService
import com.pass.instrument.application.UpsertCounts
import com.pass.instrument.domain.CalendarMarket
import com.pass.instrument.domain.DayFlags
import com.pass.instrument.domain.Exchange
import com.pass.instrument.domain.InstrumentData
import com.pass.instrument.domain.InstrumentType
import java.math.BigDecimal
import java.time.LocalDate
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class DayRequest(val tradingDay: Boolean = false, val businessDay: Boolean? = null, val openDay: Boolean? = null,
                      val settlementDay: Boolean? = null, val earlyClose: Boolean = false)

data class FxRequest(val rate: BigDecimal = BigDecimal.ZERO, val kind: String = "DAILY_CLOSE")

data class InstrumentRequest(val stdCode: String? = null, val nameKo: String = "", val nameEn: String? = null, val type: String = "STOCK",
                             val buyUnitQty: BigDecimal? = null, val sellUnitQty: BigDecimal? = null, val listed: Boolean = true,
                             val tradingHalted: Boolean = false, val delistedOn: LocalDate? = null)

/** Internal and admin API (03 6.5). Callers are limited by `pass.internal-api.allowed-callers`. */
@RestController
class InternalReferenceController(
    private val instruments: InstrumentService,
    private val calendar: CalendarService,
    private val fx: FxService,
    private val ticks: TickService,
) {
    @GetMapping("/internal/v1/instruments/tick")
    fun tick(@RequestParam exchange: String, @RequestParam(defaultValue = "STOCK") type: String, @RequestParam price: BigDecimal): TickAnswer =
        ticks.tick(exchange, type.uppercase(), price)

    /**
     * What an order check needs about one instrument (05 6-7 3번·5번): listed, halted, tick bands of the exchange's local
     * date (C-11). 404 INSTRUMENT_NOT_FOUND when unknown. Caller: risk-server (allow list: instruments paths).
     */
    @GetMapping("/internal/v1/instruments/{exchange}/{symbol}/order-rules")
    fun orderRules(@PathVariable exchange: String, @PathVariable symbol: String): InstrumentOrderRules {
        val instrument = instruments.detail(exchange, symbol)
        return InstrumentOrderRules(instrument.exchange, instrument.symbol, instrument.market, instrument.type, instrument.currency,
            instrument.listed, instrument.tradingHalted, ticks.bands(instrument.exchange, instrument.type), instrument.warning, instrument.cautions)
    }

    /**
     * One instrument as published in `instrument.updated` (contracts `InstrumentPayload`). Caller: notification-server for the
     * name in user messages (결정 A4) — allowed on this one path only. 404 INSTRUMENT_NOT_FOUND when unknown.
     */
    @GetMapping("/internal/v1/instruments/{exchange}/{symbol}")
    fun instrument(@PathVariable exchange: String, @PathVariable symbol: String): InstrumentPayload = instruments.detail(exchange, symbol)

    /** Latest rate for servers that convert amounts (risk: overseas orders in KRW, 05 6-7 14번). 404 FX_NOT_FOUND when none. */
    @GetMapping("/internal/v1/fx/latest")
    fun fxLatest(@RequestParam(defaultValue = "USDKRW") pair: String): FxPayload = fx.latest(pair)

    /** 19-d C-3: `CRYPTO` has no calendar: always a trading day, session `CONTINUOUS`, no close and no next open. */
    @GetMapping("/internal/v1/calendar/now")
    fun now(@RequestParam market: String): MarketNow =
        if (market.trim().uppercase() == "CRYPTO") calendar.continuousNow() else calendar.now(market(market))

    /**
     * 거래일 목록 (16단계, 07 D4 배당락일 계산): only the days known to the calendar, `tradingDay` true or false. Caller:
     * corporate-action-server. Days missing here are unknown (the caller falls back to weekdays and says so).
     */
    @GetMapping("/internal/v1/calendar/days")
    fun days(@RequestParam market: String, @RequestParam from: LocalDate, @RequestParam to: LocalDate): Map<String, Any> =
        mapOf("days" to calendar.range(market(market), from, to).map { (_, p) -> mapOf("tradeDate" to p.tradeDate, "tradingDay" to p.tradingDay) })

    /**
     * 19-d: Upbit KRW pairs listed now (names, 유의·주의). Caller: market-server only, which shows them only to users allowed
     * to see Upbit data (C-13). Order rules of one pair stay on `/{exchange}/{symbol}/order-rules`.
     */
    /** 17단계 (07 C4): listed stocks of a market for insight-server's filing collection. Caller: insight-server only. */
    @GetMapping("/internal/v1/instruments/listed")
    fun listed(@RequestParam market: String): Map<String, Any> = mapOf("instruments" to instruments.listedIn(market))

    @GetMapping("/internal/v1/instruments/crypto-pairs")
    fun cryptoPairs(): Map<String, Any> = mapOf("pairs" to instruments.cryptoPairs())

    /** Holidays and early closes that no source gives us (03 14장). Sessions are recomputed for the day. */
    @PutMapping("/internal/v1/admin/calendar/{market}/{date}")
    fun setDay(@PathVariable market: String, @PathVariable date: LocalDate, @RequestBody body: DayRequest): CalendarPayload =
        calendar.set(market(market), date, DayFlags(body.businessDay ?: body.tradingDay, body.tradingDay, body.openDay ?: body.tradingDay,
            body.settlementDay ?: body.tradingDay, body.earlyClose && body.tradingDay))

    @PutMapping("/internal/v1/admin/fx/{pair}/{date}")
    fun setFx(@PathVariable pair: String, @PathVariable date: LocalDate, @RequestBody body: FxRequest): FxPayload =
        fx.set(pair, date, body.kind.uppercase(), body.rate, "MANUAL")

    @PutMapping("/internal/v1/admin/instruments/{exchange}/{symbol}")
    fun setInstrument(@PathVariable exchange: String, @PathVariable symbol: String, @RequestBody body: InstrumentRequest): UpsertCounts {
        val ex = Exchange.of(exchange) ?: throw ReferenceFailure(400, "EXCHANGE_UNKNOWN", "알 수 없는 거래소입니다.")
        val type = InstrumentType.entries.firstOrNull { it.name == body.type.uppercase() }
            ?: throw ReferenceFailure(400, "TYPE_INVALID", "종목 유형은 STOCK, ETF, ETN입니다.")
        val data = try {
            InstrumentData(ex, symbol.uppercase(), body.stdCode?.uppercase(), body.nameKo, body.nameEn, type, body.buyUnitQty, body.sellUnitQty,
                body.listed, body.tradingHalted, body.delistedOn)
        } catch (failure: IllegalArgumentException) {
            throw ReferenceFailure(400, "INSTRUMENT_INVALID", failure.message ?: "입력값을 확인해 주세요.")
        }
        return instruments.upsert(listOf(data), "MANUAL")
    }

    private fun market(value: String) = CalendarMarket.of(value) ?: throw ReferenceFailure(400, "MARKET_INVALID", "시장은 DOMESTIC 또는 US입니다.")
}
