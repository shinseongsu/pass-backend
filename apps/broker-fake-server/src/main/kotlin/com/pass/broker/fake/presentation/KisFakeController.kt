package com.pass.broker.fake.presentation

import com.pass.broker.fake.application.FakeBrokerState
import com.pass.broker.fake.domain.FakeHolding
import com.pass.broker.fake.domain.ScenarioName
import com.pass.core.InvestEnvironment
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** The "KIS imitation" face (06-증권사-연결.md 12-1): same paths, TR IDs, fields and tr_cont paging as KIS paper trading. */
@RestController
class KisFakeController(private val state: FakeBrokerState) {
    @PostMapping(TOKEN_PATH)
    fun token(@RequestBody body: Map<String, String?>): ResponseEntity<Any> {
        state.record(TOKEN_PATH)
        if (body["grant_type"] != "client_credentials" || body["appkey"].isNullOrBlank() || body["appsecret"].isNullOrBlank()) {
            return ResponseEntity.status(403).body(mapOf("error_code" to "FAKE0403", "error_description" to "가짜 증권사: 인증 요청 형식 오류"))
        }
        val expires = LocalDateTime.now(ZoneId.of("Asia/Seoul")).plusDays(1).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        return ResponseEntity.ok(mapOf("access_token" to state.issueToken(), "token_type" to "Bearer",
            "expires_in" to 86400, "access_token_token_expired" to expires))
    }

    /** 실시간-000: body grant_type, appkey, secretkey → approval_key (B18:B22). */
    @PostMapping(APPROVAL_PATH)
    fun approval(@RequestBody body: Map<String, String?>): ResponseEntity<Any> {
        state.record(APPROVAL_PATH)
        if (body["grant_type"] != "client_credentials" || body["appkey"].isNullOrBlank() || body["secretkey"].isNullOrBlank()) {
            return ResponseEntity.status(403).body(mapOf("error_code" to "FAKE0403", "error_description" to "가짜 증권사: 접속키 요청 형식 오류"))
        }
        return ResponseEntity.ok(mapOf("approval_key" to state.issueApproval()))
    }

    @GetMapping(DOMESTIC_BALANCE_PATH)
    fun domesticBalance(@RequestHeader headers: Map<String, String>, @RequestParam query: Map<String, String>): ResponseEntity<Any> =
        balance(DOMESTIC_BALANCE_PATH, DOMESTIC_TR_ID, InvestEnvironment.KR_DEMO, headers, query, "100") { account, page ->
            mapOf("output1" to page.map(KisBalanceBodies::domesticRow), "output2" to listOf(KisBalanceBodies.domesticSummary(account)))
        }

    @GetMapping(OVERSEAS_BALANCE_PATH)
    fun overseasBalance(@RequestHeader headers: Map<String, String>, @RequestParam query: Map<String, String>): ResponseEntity<Any> {
        val exchange = query["OVRS_EXCG_CD"].orEmpty()
        if (exchange !in setOf("NASD", "NYSE", "AMEX") || query["TR_CRCY_CD"] != "USD") {
            state.record(OVERSEAS_BALANCE_PATH)
            return ResponseEntity.ok(KisBalanceBodies.rejected("FAKE0400", "가짜 증권사: 거래소·통화 코드 오류"))
        }
        return balance(OVERSEAS_BALANCE_PATH, OVERSEAS_TR_ID, InvestEnvironment.US_DEMO, headers, query, "200", { it.exchange == exchange }) { _, page ->
            mapOf("output1" to page.map { KisBalanceBodies.overseasRow(it, query["CANO"].orEmpty(), query["ACNT_PRDT_CD"].orEmpty()) },
                "output2" to KisBalanceBodies.overseasSummary(page))
        }
    }

    private fun balance(
        path: String, trId: String, environment: InvestEnvironment, rawHeaders: Map<String, String>, query: Map<String, String>,
        width: String, filter: (FakeHolding) -> Boolean = { true },
        body: (com.pass.broker.fake.domain.FakeAccount, List<FakeHolding>) -> Map<String, Any>,
    ): ResponseEntity<Any> {
        state.record(path)
        val headers = rawHeaders.mapKeys { it.key.lowercase() }
        val scenario = state.take(path)
        if (scenario?.name == ScenarioName.DELAY) Thread.sleep(scenario.delayMs)
        if (scenario?.name == ScenarioName.HTTP_500_NO_BODY) return ResponseEntity.status(500).build()
        val token = headers["authorization"].orEmpty().removePrefix("Bearer ")
        if (!state.isValidToken(token) || headers["appkey"].isNullOrBlank() || headers["appsecret"].isNullOrBlank()) {
            return ResponseEntity.status(500).body(KisBalanceBodies.rejected("FAKE0401", "가짜 증권사: 접근토큰 오류"))
        }
        // Only paper TR IDs are served; a live TR ID here would mean a live call slipped through.
        if (headers["tr_id"] != trId) return ResponseEntity.ok(KisBalanceBodies.rejected("FAKE0402", "가짜 증권사: TR_ID 오류"))
        if (!query["CANO"].orEmpty().matches(Regex("\\d{8}")) || !query["ACNT_PRDT_CD"].orEmpty().matches(Regex("\\d{2}"))) {
            return ResponseEntity.ok(KisBalanceBodies.rejected("FAKE0400", "가짜 증권사: 계좌 형식 오류"))
        }
        if (scenario?.name == ScenarioName.REJECT) return ResponseEntity.ok(KisBalanceBodies.rejected(scenario.msgCd, "가짜 증권사: 거절 흉내"))
        val account = state.account(environment) ?: return ResponseEntity.ok(KisBalanceBodies.rejected("FAKE0404", "가짜 증권사: 계좌 없음"))
        val rows = account.holdings.filter(filter)
        val requested = query["CTX_AREA_NK$width"].orEmpty()
        val offset = if (headers["tr_cont"] == "N") requested.removePrefix(CURSOR_PREFIX).toIntOrNull() ?: 0 else 0
        val page = rows.drop(offset).take(state.pageSize)
        val loop = scenario?.name == ScenarioName.PAGINATION_LOOP
        val next = offset + page.size
        val more = loop || next < rows.size
        val cursor = if (loop) requested.ifBlank { "${CURSOR_PREFIX}0" } else if (more) "$CURSOR_PREFIX$next" else ""
        val response = mapOf("rt_cd" to "0", "msg_cd" to "FAKE0000", "msg1" to "가짜 증권사: 정상 처리",
            "ctx_area_fk$width" to if (more) "fake-fk" else "", "ctx_area_nk$width" to cursor) + body(account, page)
        return ResponseEntity.ok().header("tr_id", trId).header("tr_cont", if (more) "M" else "D").body(response)
    }

    companion object {
        const val TOKEN_PATH = "/oauth2/tokenP"
        const val APPROVAL_PATH = "/oauth2/Approval"
        const val DOMESTIC_BALANCE_PATH = "/uapi/domestic-stock/v1/trading/inquire-balance"
        const val OVERSEAS_BALANCE_PATH = "/uapi/overseas-stock/v1/trading/inquire-balance"
        const val DOMESTIC_TR_ID = "VTTC8434R"
        const val OVERSEAS_TR_ID = "VTTS3012R"
        private const val CURSOR_PREFIX = "fake-"
    }
}
