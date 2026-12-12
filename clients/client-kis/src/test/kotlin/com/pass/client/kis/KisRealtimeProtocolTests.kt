package com.pass.client.kis

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper

class KisRealtimeProtocolTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()

    // Spec example (실시간-003 B73) values for the first 46 columns, plus MARKET_CLS_CODE (B70) which the example lacks.
    private val tradeFields = ("005930^093354^71900^5^-100^-0.14^72023.83^72100^72400^71700^71900^71800^1^3052507^219853241700^" +
        "5105^6937^1832^84.90^1366314^1159996^1^0.39^20.28^090020^5^-200^090820^5^-500^092619^2^200^20230612^20^N^65945^216924^" +
        "1118750^2199206^0.05^2424142^125.92^0^^72100^2").split('^')

    @Test
    fun `column lists match the spec workbook`() {
        assertEquals(47, KisRealtimeTr.DOMESTIC_TRADE.columns.size)
        assertEquals(63, KisRealtimeTr.DOMESTIC_ORDERBOOK.columns.size)
        assertEquals(47, tradeFields.size)
    }

    @Test
    fun `subscribe request follows the B72 example`() {
        val json = mapper.readTree(KisRealtimeProtocol.request(mapper, "approval", KisRealtimeTr.DOMESTIC_TRADE, "005930", true))
        assertEquals("approval", json["header"]["approval_key"].asString())
        assertEquals("P", json["header"]["custtype"].asString())
        assertEquals("1", json["header"]["tr_type"].asString())
        assertEquals("utf-8", json["header"]["content-type"].asString())
        assertEquals("H0STCNT0", json["body"]["input"]["tr_id"].asString())
        assertEquals("005930", json["body"]["input"]["tr_key"].asString())
        val off = mapper.readTree(KisRealtimeProtocol.request(mapper, "approval", KisRealtimeTr.DOMESTIC_ORDERBOOK, "005930", false))
        assertEquals("2", off["header"]["tr_type"].asString())
    }

    @Test
    fun `multi-record frames split by column count and keep empty fields`() {
        val two = (tradeFields + tradeFields).joinToString("^")
        val frame = assertIs<KisWsFrame.Data>(KisRealtimeProtocol.parse(mapper, "0|H0STCNT0|002|$two"))
        assertEquals(2, frame.records.size)
        assertEquals("", frame.records[1]["MRKT_TRTM_CLS_CODE"])
        val tick = KisRealtimeRecords.trade(frame.records[0])!!
        assertEquals(BigDecimal("71900"), tick.price)
        assertEquals(BigDecimal("-100"), tick.change)
        assertEquals(BigDecimal("-0.14"), tick.changeRate)
        assertEquals(BigDecimal("3052507"), tick.accumulatedVolume)
        // 2023-06-12 09:33:54 in Seoul.
        assertEquals(Instant.parse("2023-06-12T00:33:54Z"), tick.tradedAt)
    }

    @Test
    fun `the sign comes from PRDY_VRSS_SIGN`() {
        val rising = tradeFields.toMutableList().also { it[3] = "2"; it[4] = "100"; it[5] = "0.14" }
        val tick = KisRealtimeRecords.trade(KisRealtimeTr.DOMESTIC_TRADE.columns.zip(rising).toMap())!!
        assertEquals(BigDecimal("100"), tick.change)
        val flat = tradeFields.toMutableList().also { it[3] = "3"; it[4] = "0" }
        assertEquals(BigDecimal.ZERO, KisRealtimeRecords.trade(KisRealtimeTr.DOMESTIC_TRADE.columns.zip(flat).toMap())!!.change)
    }

    @Test
    fun `wrong widths, unknown TRs and encrypted frames are dropped`() {
        // The B73 example itself has 46 fields; the layout has 47. Follow the layout and report the mismatch.
        val legacy = tradeFields.dropLast(1).joinToString("^")
        assertEquals(KisWsFrame.Invalid("FIELD_COUNT", "H0STCNT0", 46), KisRealtimeProtocol.parse(mapper, "0|H0STCNT0|001|$legacy"))
        assertEquals("UNKNOWN_TR", (KisRealtimeProtocol.parse(mapper, "0|H0STCNI9|001|x") as KisWsFrame.Invalid).reason)
        assertEquals("ENCRYPTED", (KisRealtimeProtocol.parse(mapper, "1|H0STCNT0|001|abc") as KisWsFrame.Invalid).reason)
        assertEquals("MALFORMED", (KisRealtimeProtocol.parse(mapper, "0|H0STCNT0") as KisWsFrame.Invalid).reason)
    }

    @Test
    fun `a record count that overflows the width check is dropped without allocating`() {
        // 1736263375 * 47 wraps to 1 in Int arithmetic; 2113396606 * 63 wraps to 2. A tiny frame must not reach the record split.
        assertEquals(KisWsFrame.Invalid("FIELD_COUNT", "H0STCNT0", 1), KisRealtimeProtocol.parse(mapper, "0|H0STCNT0|1736263375|x"))
        assertEquals(KisWsFrame.Invalid("FIELD_COUNT", "H0STASP0", 2), KisRealtimeProtocol.parse(mapper, "0|H0STASP0|2113396606|x^y"))
    }

    @Test
    fun `control answers and PINGPONG`() {
        val ok = KisRealtimeProtocol.parse(mapper, """{"header":{"tr_id":"H0STCNT0","tr_key":"005930","encrypt":"N"},
            "body":{"rt_cd":"0","msg_cd":"OPSP0000","msg1":"SUBSCRIBE SUCCESS","output":{"iv":"x","key":"y"}}}""")
        assertEquals(KisWsFrame.Control("H0STCNT0", "005930", true, "OPSP0000", "SUBSCRIBE SUCCESS"), ok)
        val ping = """{"header":{"tr_id":"PINGPONG","datetime":"20261209093000"}}"""
        assertEquals(KisWsFrame.PingPong(ping), KisRealtimeProtocol.parse(mapper, ping))
        val unsub = KisRealtimeProtocol.parse(mapper, """{"header":{"tr_id":"H0STCNT0","tr_key":"005930"},"body":{"rt_cd":"0","msg1":"UNSUBSCRIBE SUCCESS"}}""")
        assertTrue((unsub as KisWsFrame.Control).unsubscribed)
    }

    @Test
    fun `order book levels keep the best first`() {
        val columns = KisRealtimeTr.DOMESTIC_ORDERBOOK.columns
        val values = columns.map { name ->
            when {
                name == "MKSC_SHRN_ISCD" -> "005930"
                name == "BSOP_HOUR" -> "093000"
                name.startsWith("ASKP_RSQN") -> "10"
                name.startsWith("BIDP_RSQN") -> "20"
                name.startsWith("ASKP") -> (71000 + name.removePrefix("ASKP").toInt() * 100).toString()
                name.startsWith("BIDP") -> (71000 - name.removePrefix("BIDP").toInt() * 100).toString()
                else -> ""
            }
        }
        val frame = assertIs<KisWsFrame.Data>(KisRealtimeProtocol.parse(mapper, "0|H0STASP0|001|${values.joinToString("^")}"))
        val book = KisRealtimeRecords.orderBook(frame.records.single(), LocalDate.parse("2026-12-09"))!!
        assertEquals(BigDecimal("71100"), book.asks.first().price)
        assertEquals(BigDecimal("70900"), book.bids.first().price)
        assertEquals(10, book.asks.size)
        assertEquals(Instant.parse("2026-12-09T00:30:00Z"), book.bookedAt)
        assertNull(KisRealtimeRecords.orderBook(frame.records.single() + ("BSOP_HOUR" to "x"), LocalDate.parse("2026-12-09")))
    }
}
