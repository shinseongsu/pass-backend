package com.pass.client.kis

import com.pass.core.InvestEnvironment
import tools.jackson.databind.JsonNode

/** Every successful KIS balance page in request order. KIS field names stay inside the broker server. */
class KisBalancePages(val environment: InvestEnvironment, val pages: List<JsonNode>)

/**
 * Domestic and overseas balance with KIS continuation paging (tr_cont F/M → next page with tr_cont N).
 * Repeated or empty cursors fail rather than return incomplete data; 100 pages per exchange at most.
 */
class KisBalanceClient(
    private val transport: KisTransport,
    private val tokens: KisTokenProvider,
    private val log: KisLog,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    fun fetch(environment: InvestEnvironment, credentials: KisCredentials): KisBalancePages {
        val token = tokens.accessToken(environment, credentials)
        val endpoint = KisEndpoint.balance(environment)
        val trId = endpoint.trId(environment) ?: throw KisFailure(KisErrorKind.CONFIGURATION_REQUIRED)
        val pages = mutableListOf<JsonNode>()
        // kis-docs: overseas G32. Paper NASD covers NASDAQ only; fetch all three exchanges.
        val exchanges = if (environment.us) listOf("NASD", "NYSE", "AMEX") else listOf("")
        for (exchange in exchanges) {
            var fk = ""
            var nk = ""
            var continuation = ""
            val seen = mutableSetOf<String>()
            var finished = false
            for (page in 1..MAX_PAGES) {
                log.call(environment, endpoint, "balance.request", "started", page)
                val reply = exchangeWithLedgerRetry(environment, endpoint, page, mapOf(
                    "authorization" to "Bearer $token", "appkey" to credentials.appKey, "appsecret" to credentials.appSecret,
                    "tr_id" to trId, "tr_cont" to continuation, "custtype" to "P",
                ), parameters(environment, credentials, exchange, fk, nk))
                val json = reply.body
                if (json.text("rt_cd") != "0") {
                    val failure = KisFailure(KisErrorKind.BROKER_REJECTED, brokerCode = json.text("msg_cd"))
                    log.call(environment, endpoint, "balance.response", "failed", page, failure.kind.name, failure.brokerCode)
                    throw failure
                }
                pages.add(json) // JsonNode is Iterable, so `+=` would add its children
                log.call(environment, endpoint, "balance.response", "success", page)
                if (reply.continuation !in setOf("F", "M")) {
                    finished = true
                    break
                }
                val width = if (environment.us) "200" else "100"
                fk = json.text("ctx_area_fk$width")
                nk = json.text("ctx_area_nk$width")
                if ((fk.isBlank() && nk.isBlank()) || !seen.add("$fk|$nk")) throw KisFailure(KisErrorKind.PAGINATION_FAILED)
                continuation = "N"
            }
            if (!finished) throw KisFailure(KisErrorKind.PAGINATION_LIMIT)
        }
        return KisBalancePages(environment, pages)
    }

    /**
     * kis-docs 주식잔고조회 B14 (개요 2): this API is capped at 120 TPS across all KIS customers, and KIS asks callers to
     * retry when it answers EGW00215 ("원장에서 허용 가능한 초당 거래건수를 초과"). That is KIS-wide congestion, not our
     * own quota (a different message), so the read is retried a little later. Only this documented case; never orders.
     */
    private fun exchangeWithLedgerRetry(
        environment: InvestEnvironment, endpoint: KisEndpoint, page: Int, headers: Map<String, String>, query: Map<String, String>,
    ): KisReply {
        var attempt = 0
        while (true) {
            // KIS reports EGW00215 either as an HTTP error or inside a normal body (rt_cd != 0).
            var busyReply: KisReply? = null
            try {
                val reply = transport.exchange(environment, endpoint, headers, query)
                if (reply.body.text("rt_cd") == "0" || reply.body.text("msg_cd") != LEDGER_BUSY) return reply
                busyReply = reply
            } catch (failure: KisFailure) {
                if (failure.brokerCode != LEDGER_BUSY || !retryable(endpoint, attempt)) throw failure
            }
            // Giving up: hand back the rejected body so the caller logs and fails exactly as before.
            if (busyReply != null && !retryable(endpoint, attempt)) return busyReply
            attempt++
            log.call(environment, endpoint, "balance.retry", "retry", page, KisErrorKind.RATE_LIMITED.name, LEDGER_BUSY)
            sleep(LEDGER_BACKOFF_MS * attempt)
        }
    }

    private fun retryable(endpoint: KisEndpoint, attempt: Int) = endpoint == KisEndpoint.DOMESTIC_BALANCE && attempt < LEDGER_RETRIES

    // kis-docs: 주식잔고조회 B30:G40; 해외주식 잔고 B30:G35.
    private fun parameters(env: InvestEnvironment, credentials: KisCredentials, exchange: String, fk: String, nk: String): Map<String, String> {
        val account = mapOf("CANO" to credentials.account, "ACNT_PRDT_CD" to credentials.product)
        return account + if (env.us) {
            mapOf("OVRS_EXCG_CD" to exchange, "TR_CRCY_CD" to "USD", "CTX_AREA_FK200" to fk, "CTX_AREA_NK200" to nk)
        } else {
            mapOf(
                "AFHR_FLPR_YN" to "N", "OFL_YN" to "", "INQR_DVSN" to "01", "UNPR_DVSN" to "01",
                "FUND_STTL_ICLD_YN" to "N", "FNCG_AMT_AUTO_RDPT_YN" to "N", "PRCS_DVSN" to "01",
                "CTX_AREA_FK100" to fk, "CTX_AREA_NK100" to nk,
            )
        }
    }

    private companion object {
        const val MAX_PAGES = 100
        const val LEDGER_BUSY = "EGW00215"
        const val LEDGER_RETRIES = 2
        const val LEDGER_BACKOFF_MS = 500L
    }
}
