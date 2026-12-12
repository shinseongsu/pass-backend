package com.pass.client.kis

import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * KIS realtime TRs this project subscribes to, with the Response Body columns in spec order (the order of `^` fields).
 * 국내주식 실시간체결가 (KRX) 실시간-003 B24:B70 (47 columns), 국내주식 실시간호가 (KRX) 실시간-004 (63 columns).
 * Both are served on the paper WebSocket (B7 모의 TR_ID = same ID). Overseas realtime is not offered on paper.
 */
enum class KisRealtimeTr(val trId: String, val apiId: String, val columns: List<String>) {
    DOMESTIC_TRADE("H0STCNT0", "실시간-003", listOf(
        "MKSC_SHRN_ISCD", "STCK_CNTG_HOUR", "STCK_PRPR", "PRDY_VRSS_SIGN", "PRDY_VRSS", "PRDY_CTRT", "WGHN_AVRG_STCK_PRC",
        "STCK_OPRC", "STCK_HGPR", "STCK_LWPR", "ASKP1", "BIDP1", "CNTG_VOL", "ACML_VOL", "ACML_TR_PBMN", "SELN_CNTG_CSNU",
        "SHNU_CNTG_CSNU", "NTBY_CNTG_CSNU", "CTTR", "SELN_CNTG_SMTN", "SHNU_CNTG_SMTN", "CCLD_DVSN", "SHNU_RATE",
        "PRDY_VOL_VRSS_ACML_VOL_RATE", "OPRC_HOUR", "OPRC_VRSS_PRPR_SIGN", "OPRC_VRSS_PRPR", "HGPR_HOUR", "HGPR_VRSS_PRPR_SIGN",
        "HGPR_VRSS_PRPR", "LWPR_HOUR", "LWPR_VRSS_PRPR_SIGN", "LWPR_VRSS_PRPR", "BSOP_DATE", "NEW_MKOP_CLS_CODE", "TRHT_YN",
        "ASKP_RSQN1", "BIDP_RSQN1", "TOTAL_ASKP_RSQN", "TOTAL_BIDP_RSQN", "VOL_TNRT", "PRDY_SMNS_HOUR_ACML_VOL",
        "PRDY_SMNS_HOUR_ACML_VOL_RATE", "HOUR_CLS_CODE", "MRKT_TRTM_CLS_CODE", "VI_STND_PRC", "MARKET_CLS_CODE",
    )),
    DOMESTIC_ORDERBOOK("H0STASP0", "실시간-004", listOf("MKSC_SHRN_ISCD", "BSOP_HOUR", "HOUR_CLS_CODE") +
        (1..10).map { "ASKP$it" } + (1..10).map { "BIDP$it" } + (1..10).map { "ASKP_RSQN$it" } + (1..10).map { "BIDP_RSQN$it" } +
        listOf("TOTAL_ASKP_RSQN", "TOTAL_BIDP_RSQN", "OVTM_TOTAL_ASKP_RSQN", "OVTM_TOTAL_BIDP_RSQN", "ANTC_CNPR", "ANTC_CNQN",
            "ANTC_VOL", "ANTC_CNTG_VRSS", "ANTC_CNTG_VRSS_SIGN", "ANTC_CNTG_PRDY_CTRT", "ACML_VOL", "TOTAL_ASKP_RSQN_ICDC",
            "TOTAL_BIDP_RSQN_ICDC", "OVTM_TOTAL_ASKP_ICDC", "OVTM_TOTAL_BIDP_ICDC", "STCK_DEAL_CLS_CODE", "MID_PRC",
            "MIDP_TOTAL_RSQN", "MIDP_CLS_CODE", "MARKET_CLS_CODE")),
    ;

    companion object {
        fun of(trId: String): KisRealtimeTr? = entries.find { it.trId == trId }
    }
}

/** What arrived on the socket. Field values are kept as text, empty fields included. */
sealed interface KisWsFrame {
    /** JSON answer to a register / unregister request (B73 "연결 확인"). */
    data class Control(val trId: String, val trKey: String?, val ok: Boolean, val msgCode: String?, val message: String?) : KisWsFrame {
        // Official sample (kis_auth.py system_resp): an unregister answer's msg1 starts with "UNSUB".
        val unsubscribed: Boolean get() = message?.startsWith("UNSUB") == true
    }

    /** `{"header":{"tr_id":"PINGPONG",...}}` without a body. The official sample answers with a pong carrying [raw]. */
    data class PingPong(val raw: String) : KisWsFrame

    /** `암호화|TR_ID|건수|데이터`, split into records by the TR's column count. */
    data class Data(val tr: KisRealtimeTr, val records: List<Map<String, String>>) : KisWsFrame

    /** Dropped frame and why (`UNKNOWN_TR`, `ENCRYPTED`, `FIELD_COUNT`, `MALFORMED`). Never carries the frame text. */
    data class Invalid(val reason: String, val trId: String? = null, val fieldCount: Int? = null) : KisWsFrame
}

object KisRealtimeProtocol {
    /** Register (`tr_type` 1) or unregister (2): 실시간-003 B17:B22 and the B72 request example. */
    fun request(mapper: JsonMapper, approvalKey: String, tr: KisRealtimeTr, trKey: String, register: Boolean): String =
        mapper.writeValueAsString(mapOf(
            "header" to mapOf("approval_key" to approvalKey, "custtype" to "P", "tr_type" to if (register) "1" else "2", "content-type" to "utf-8"),
            "body" to mapOf("input" to mapOf("tr_id" to tr.trId, "tr_key" to trKey)),
        ))

    fun parse(mapper: JsonMapper, text: String): KisWsFrame {
        if (text.isEmpty()) return KisWsFrame.Invalid("MALFORMED")
        return if (text[0] == '0' || text[0] == '1') data(text) else control(mapper, text)
    }

    private fun data(text: String): KisWsFrame {
        val parts = text.split('|', limit = 4)
        if (parts.size < 4) return KisWsFrame.Invalid("MALFORMED")
        val tr = KisRealtimeTr.of(parts[1]) ?: return KisWsFrame.Invalid("UNKNOWN_TR", parts[1].take(12))
        // Quote TRs are sent in clear (B73 `"encrypt": "N"`); only execution notices are encrypted, and we do not take those.
        if (parts[0] == "1") return KisWsFrame.Invalid("ENCRYPTED", tr.trId)
        val count = parts[2].toIntOrNull()?.takeIf { it > 0 } ?: return KisWsFrame.Invalid("MALFORMED", tr.trId)
        // split keeps empty fields, including trailing ones (SKILL.md WebSocket 규칙).
        val fields = parts[3].split('^')
        val width = tr.columns.size
        // Long product: an Int `count * width` can wrap around and pass the check with a huge count (security review 3, S-9).
        if (fields.size.toLong() != count.toLong() * width) return KisWsFrame.Invalid("FIELD_COUNT", tr.trId, fields.size)
        val records = (0 until count).map { n -> tr.columns.zip(fields.subList(n * width, (n + 1) * width)).toMap() }
        return KisWsFrame.Data(tr, records)
    }

    private fun control(mapper: JsonMapper, text: String): KisWsFrame {
        val json: JsonNode = try { mapper.readTree(text) } catch (_: RuntimeException) { return KisWsFrame.Invalid("MALFORMED") }
        val header = json.get("header")?.takeIf { it.isObject } ?: return KisWsFrame.Invalid("MALFORMED")
        val trId = header.text("tr_id")
        val body = json.get("body")?.takeIf { it.isObject }
        if (trId == "PINGPONG" && body == null) return KisWsFrame.PingPong(text)
        if (body == null) return KisWsFrame.Invalid("MALFORMED", trId.take(12))
        return KisWsFrame.Control(trId, header.text("tr_key").ifBlank { null }, body.text("rt_cd") == "0",
            body.text("msg_cd").takeIf { it.matches(Regex("[A-Z0-9]{8}")) }, body.text("msg1").take(80))
    }
}
