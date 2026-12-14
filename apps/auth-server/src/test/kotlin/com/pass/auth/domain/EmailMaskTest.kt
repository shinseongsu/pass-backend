package com.pass.auth.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EmailMaskTest {
    @Test
    fun `two letters and the domain stay, short names keep one letter, nothing stays nothing`() {
        assertEquals("ab***@example.com", EmailMask.mask("abcd@example.com"))
        assertEquals("a***@x.io", EmailMask.mask("ab@x.io"))
        assertEquals("a***@x.io", EmailMask.mask("a@x.io"))
        assertEquals("no***", EmailMask.mask("no-at-sign"))
        assertNull(EmailMask.mask(" "))
        assertNull(EmailMask.mask(null))
    }
}
