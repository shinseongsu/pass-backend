package com.pass.broker.fake.presentation

import com.pass.broker.fake.application.FakeBrokerState
import com.pass.broker.fake.domain.ScenarioName
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * KIS current-price imitation (06-증권사-연결.md 12-1): 주식현재가 시세 FHKST01010100, 해외주식 현재체결가 HHDFS00000300.
 * Only the fields KIS documents and broker-kis reads. Prices are made up from the symbol and move a little every
 * minute, so the screen shows changes; they are not real prices. Scenarios on these paths work as for balances.
 */
@RestController
class KisFakeQuoteController(private val state: FakeBrokerState) {
    private val clock: Clock = Clock.systemUTC()

    @GetMapping(DOMESTIC_PATH)
    fun domestic(@RequestHeader headers: Map<String, String>, @RequestParam query: Map<String, String>): ResponseEntity<Any> =
        answer(DOMESTIC_PATH, DOMESTIC_TR_ID, headers) {
            val symbol = query["FID_INPUT_ISCD"].orEmpty()
            if (query["FID_COND_MRKT_DIV_CODE"] != "J" || !symbol.matches(Regex("Q?[0-9A-Z]{6}"))) return@answer null
            val base = base(symbol, 10_000, 200_000, 0)
            val price = move(base, 0)
            mapOf("stck_prpr" to price.toPlainString(), "stck_sdpr" to base.toPlainString(), "stck_oprc" to base.toPlainString(),
                "stck_hgpr" to price.max(base).toPlainString(), "stck_lwpr" to price.min(base).toPlainString(), "acml_vol" to "${minute() * 37 % 900_000}")
        }

    @GetMapping(OVERSEAS_PATH)
    fun overseas(@RequestHeader headers: Map<String, String>, @RequestParam query: Map<String, String>): ResponseEntity<Any> =
        answer(OVERSEAS_PATH, OVERSEAS_TR_ID, headers) {
            val symbol = query["SYMB"].orEmpty()
            if (query["EXCD"] !in setOf("NAS", "NYS", "AMS") || symbol.isBlank()) return@answer null
            val base = base(symbol, 20, 600, 4)
            mapOf("rsym" to "D${query["EXCD"]}$symbol", "zdiv" to "4", "base" to base.toPlainString(),
                "last" to move(base, 4).toPlainString(), "tvol" to "${minute() * 11 % 500_000}")
        }

    private fun answer(path: String, trId: String, rawHeaders: Map<String, String>, output: () -> Map<String, String>?): ResponseEntity<Any> =
        respond(path, trId, rawHeaders) { output()?.let { "output" to it } }

    /** The same checks and scenarios for list answers (`output2`, 18단계 기간별시세). */
    internal fun answerList(path: String, trId: String, rawHeaders: Map<String, String>, rows: () -> List<Map<String, String>>?): ResponseEntity<Any> =
        respond(path, trId, rawHeaders) { rows()?.let { "output2" to it } }

    private fun respond(path: String, trId: String, rawHeaders: Map<String, String>, output: () -> Pair<String, Any>?): ResponseEntity<Any> {
        state.record(path)
        val headers = rawHeaders.mapKeys { it.key.lowercase() }
        val scenario = state.take(path)
        if (scenario?.name == ScenarioName.DELAY) Thread.sleep(scenario.delayMs)
        if (scenario?.name == ScenarioName.HTTP_500_NO_BODY) return ResponseEntity.status(500).build()
        if (!state.isValidToken(headers["authorization"].orEmpty().removePrefix("Bearer ")) || headers["appkey"].isNullOrBlank()) {
            return ResponseEntity.status(500).body(KisBalanceBodies.rejected("FAKE0401", "가짜 증권사: 접근토큰 오류"))
        }
        if (headers["tr_id"] != trId) return ResponseEntity.ok(KisBalanceBodies.rejected("FAKE0402", "가짜 증권사: TR_ID 오류"))
        if (scenario?.name == ScenarioName.REJECT) return ResponseEntity.ok(KisBalanceBodies.rejected(scenario.msgCd, "가짜 증권사: 거절 흉내"))
        val (name, body) = output() ?: return ResponseEntity.ok(KisBalanceBodies.rejected("FAKE0400", "가짜 증권사: 시장·종목 코드 오류"))
        return ResponseEntity.ok().header("tr_id", trId)
            .body(mapOf("rt_cd" to "0", "msg_cd" to "FAKE0000", "msg1" to "가짜 증권사: 정상 처리", name to body))
    }

    internal fun base(symbol: String, low: Int, high: Int, scale: Int): BigDecimal {
        val spread = Math.floorMod(symbol.hashCode(), high - low) + low
        return BigDecimal(spread).setScale(scale, RoundingMode.UNNECESSARY)
    }

    // Up to ±3%, changing once a minute.
    private fun move(base: BigDecimal, scale: Int): BigDecimal {
        val step = Math.floorMod(minute() * 7919L, 61L) - 30
        return base.multiply(BigDecimal.ONE + BigDecimal(step).movePointLeft(3)).setScale(scale, RoundingMode.HALF_UP)
    }

    private fun minute(): Long = clock.millis() / 60_000

    companion object {
        const val DOMESTIC_PATH = "/uapi/domestic-stock/v1/quotations/inquire-price"
        const val OVERSEAS_PATH = "/uapi/overseas-price/v1/quotations/price"
        const val DOMESTIC_TR_ID = "FHKST01010100"
        const val OVERSEAS_TR_ID = "HHDFS00000300"
    }
}
