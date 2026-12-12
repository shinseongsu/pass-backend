package com.pass.contracts

import com.pass.contracts.redis.OwnAccountQuoteUse
import kotlin.test.Test
import kotlin.test.assertEquals

/** 사용자 결정 2026-12-09: 본인 잔고·체결 계산에 KIS는 켬, 토스·KRX는 끔, 모르는 출처는 끔. SHARED는 언제나 됨. */
class OwnAccountQuoteUseTests {
    private val defaults = OwnAccountQuoteUse.DEFAULTS

    @Test
    fun `KIS owner-only prices may value the owner's own account, Toss and KRX may not`() {
        assertEquals(true, OwnAccountQuoteUse.allows("KIS", "OWNER_ONLY", defaults))
        assertEquals(false, OwnAccountQuoteUse.allows("TOSS", "OWNER_ONLY", defaults))
        assertEquals(false, OwnAccountQuoteUse.allows("KRX", "OWNER_ONLY", defaults))
    }

    @Test
    fun `Upbit and Bithumb prices may value and fill the owner's own coin account (사용자 결정 2026-12-11)`() {
        assertEquals(true, OwnAccountQuoteUse.allows("UPBIT", "OWNER_ONLY", defaults))
        assertEquals(true, OwnAccountQuoteUse.allows("BITHUMB", "OWNER_ONLY", defaults))
    }

    @Test
    fun `unknown or missing source or visibility counts as not allowed, SHARED is always allowed`() {
        assertEquals(false, OwnAccountQuoteUse.allows("KIWOOM", "OWNER_ONLY", defaults))
        assertEquals(false, OwnAccountQuoteUse.allows(null, "OWNER_ONLY", defaults))
        assertEquals(false, OwnAccountQuoteUse.allows("TOSS", null, defaults))
        assertEquals(true, OwnAccountQuoteUse.allows(null, "SHARED", defaults))
    }

    @Test
    fun `a server setting can switch a source off`() {
        assertEquals(false, OwnAccountQuoteUse.allows("KIS", "OWNER_ONLY", defaults + ("KIS" to false)))
    }
}
