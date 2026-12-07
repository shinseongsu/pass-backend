package com.pass.account

import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.time.Instant

@Service
class KisAccountService(private val transport: KisTransport, private val audit: AccountLog) {
    private class Token(val value: String, val expires: Instant)
    private val tokens = mutableMapOf<String, Token>()

    @Synchronized
    private fun token(env: InvestEnvironment, credentials: Credentials, requestId: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest((env.domain + credentials.appKey + credentials.appSecret).toByteArray()).joinToString("") { "%02x".format(it) }
        tokens[hash]?.takeIf { it.expires.isAfter(Instant.now().plusSeconds(60)) }?.let { return it.value }
        audit.event(requestId, env, "token.request", "started")
        val node = transport.exchange(env.domain, "/oauth2/tokenP", emptyMap(), emptyMap(), mapOf(
            "grant_type" to "client_credentials", "appkey" to credentials.appKey, "appsecret" to credentials.appSecret)).body
        val value = node.text("access_token")
        val seconds = node.text("expires_in").toLongOrNull()
        if (value.isBlank() || seconds == null || seconds <= 0) throw AccountFailure("AUTHENTICATION_FAILED", "선택한 환경의 인증에 실패했습니다. 서버의 앱 키와 시크릿 설정을 확인해 주세요.", 502)
        tokens[hash] = Token(value, Instant.now().plusSeconds(seconds))
        audit.event(requestId, env, "token.response", "success")
        return value
    }

    // kis-docs: 주식잔고조회 B6:B12/G30:G40; 해외주식 잔고 B6:B12/G30:G35.
    fun query(env: InvestEnvironment, credentials: Credentials, requestId: String): AccountSnapshot {
        val accessToken = token(env, credentials, requestId)
        val holdings = mutableListOf<Holding>()
        var summaryNode: JsonNode? = null
        // Unlike live NASD (US-wide), paper NASD is NASDAQ only. Query all 3 US exchanges.
        val exchanges = if (!env.us) listOf("") else if (env.live) listOf("NASD") else listOf("NASD", "NYSE", "AMEX")
        for (exchange in exchanges) {
            var fk = ""; var nk = ""; var continuation = ""
            val seen = mutableSetOf<String>()
            var finished = false
            for (page in 1..100) {
                val params = mutableMapOf("CANO" to credentials.account, "ACNT_PRDT_CD" to credentials.product)
                if (env.us) params.putAll(mapOf("OVRS_EXCG_CD" to exchange, "TR_CRCY_CD" to "USD", "CTX_AREA_FK200" to fk, "CTX_AREA_NK200" to nk))
                else params.putAll(mapOf("AFHR_FLPR_YN" to "N", "OFL_YN" to "", "INQR_DVSN" to "01", "UNPR_DVSN" to "01", "FUND_STTL_ICLD_YN" to "N", "FNCG_AMT_AUTO_RDPT_YN" to "N", "PRCS_DVSN" to "01", "CTX_AREA_FK100" to fk, "CTX_AREA_NK100" to nk))
                audit.event(requestId, env, "balance.request", "started", page)
                val reply = transport.exchange(env.domain, env.path, mapOf("authorization" to "Bearer $accessToken", "appkey" to credentials.appKey, "appsecret" to credentials.appSecret, "tr_id" to env.trId, "tr_cont" to continuation, "custtype" to "P"), params)
                val json = reply.body
                if (json.text("rt_cd") != "0") {
                    // kis-docs: both balance APIs expose the broker response code as msg_cd.
                    audit.event(requestId, env, "balance.response", "failed", page, "BROKER_REJECTED", json.text("msg_cd"))
                    throw AccountFailure("BROKER_REJECTED", "증권사에서 계좌 조회를 거절했습니다. 선택한 투자 환경과 서버의 계좌 설정을 확인해 주세요.")
                }
                val rows = json.get("output1")
                if (rows == null || !rows.isArray) throw AccountFailure("INVALID_RESPONSE", "계좌 조회 응답의 종목 목록을 확인할 수 없습니다.")
                if (!env.us && summaryNode == null) {
                    val s = json.get("output2")
                    summaryNode = if (s?.isArray == true) s.firstOrNull() else s?.takeIf { it.isObject }
                    if (summaryNode == null) throw AccountFailure("INVALID_RESPONSE", "계좌 요약 정보를 확인할 수 없습니다.")
                }
                rows.forEach { row ->
                    val quantity = row.number(if (env.us) "ovrs_cblc_qty" else "hldg_qty")
                    val symbol = row.text(if (env.us) "ovrs_pdno" else "pdno")
                    if (symbol.isNotBlank() && quantity == null) throw AccountFailure("INVALID_RESPONSE", "보유수량을 확인할 수 없습니다.")
                    if (symbol.isNotBlank() && quantity != null && BigDecimal(quantity) > BigDecimal.ZERO) {
                        holdings += Holding("${env.id}-${holdings.size}", symbol, row.text(if (env.us) "ovrs_item_name" else "prdt_name"), if (env.us) row.text("ovrs_excg_cd") else "KRX", env.currency, quantity,
                            row.number("ord_psbl_qty") ?: throw AccountFailure("INVALID_RESPONSE", "주문가능수량을 확인할 수 없습니다."), row.number("pchs_avg_pric"), row.number(if (env.us) "now_pric2" else "prpr"), row.number(if (env.us) "frcr_pchs_amt1" else "pchs_amt"), row.number(if (env.us) "ovrs_stck_evlu_amt" else "evlu_amt"), row.number(if (env.us) "frcr_evlu_pfls_amt" else "evlu_pfls_amt"), row.number("evlu_pfls_rt"), if (env.us) null else row.number("fltt_rt"))
                    }
                }
                audit.event(requestId, env, "balance.response", "success", page)
                if (reply.continuation !in setOf("F", "M")) { finished = true; break }
                val width = if (env.us) "200" else "100"
                fk = json.text("ctx_area_fk$width"); nk = json.text("ctx_area_nk$width")
                if ((fk.isBlank() && nk.isBlank()) || !seen.add("$fk|$nk")) throw AccountFailure("PAGINATION_FAILED", "전체 잔고를 불러오지 못했습니다. 잠시 후 다시 조회해 주세요.")
                continuation = "N"
                Thread.sleep(500)
            }
            if (!finished) throw AccountFailure("PAGINATION_LIMIT", "조회 결과가 많아 전체 잔고를 확인하지 못했습니다.")
        }
        val valuation = if (env.us) sum(holdings.map { it.valuation }) else summaryNode?.number("evlu_amt_smtl_amt")
        val purchase = if (env.us) sum(holdings.map { it.purchaseAmount }) else summaryNode?.number("pchs_amt_smtl_amt")
        val profit = if (env.us) sum(holdings.map { it.profit }) else summaryNode?.number("evlu_pfls_smtl_amt")
        val rate = if (purchase != null && profit != null && BigDecimal(purchase) > BigDecimal.ZERO) BigDecimal(profit).multiply(BigDecimal(100)).divide(BigDecimal(purchase), 4, RoundingMode.HALF_UP).toPlainString() else null
        val notices = if (env.us) listOf("미국 계좌의 금액은 USD 기준입니다. 원화 환산 수익률과 다를 수 있습니다.", "미국 주간거래 종목의 현재가·평가손익은 주간시세와 다를 수 있습니다.", "이 잔고 API는 달러 예수금을 제공하지 않아 예수금과 계좌 총자산을 표시하지 않습니다.") else listOf("현재가와 등락률은 KRX 기준입니다. 평가손익은 실현손익과 다를 수 있습니다.")
        return AccountSnapshot(env.id, env.currency, Instant.now().toString(), AccountSummary(valuation, purchase, profit, rate, summaryNode?.number("dnca_tot_amt"), summaryNode?.number("tot_evlu_amt")), holdings, notices)
    }
}

private fun JsonNode.text(key: String): String = get(key)?.asText()?.trim().orEmpty()
private fun JsonNode.number(key: String): String? = text(key).takeIf { it.isNotBlank() }?.toBigDecimalOrNull()?.toPlainString()
private fun sum(values: List<String?>): String? = if (values.any { it == null }) null else values.fold(BigDecimal.ZERO) { result, value -> result + BigDecimal(value!!) }.toPlainString()
