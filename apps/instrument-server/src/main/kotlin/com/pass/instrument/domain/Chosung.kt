package com.pass.instrument.domain

/** Korean initial consonants, so `ㅅㅅㅈㅈ` finds 삼성전자 (03-조회-계좌-종목.md 4.3, 사용자 결정 8). */
object Chosung {
    private const val FIRST = 0xAC00
    private const val LAST = 0xD7A3
    private const val PER_INITIAL = 21 * 28
    private const val INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"

    /** Initials of Hangul syllables; other characters (letters, digits) are kept, spaces dropped. */
    fun of(text: String): String = buildString {
        for (char in text) {
            when {
                char.code in FIRST..LAST -> append(INITIALS[(char.code - FIRST) / PER_INITIAL])
                char.isWhitespace() -> Unit
                else -> append(char.lowercaseChar())
            }
        }
    }

    /** True when the query is made of initial consonants only, e.g. `ㅅㅅㅈ`. */
    fun isInitialsOnly(query: String): Boolean = query.isNotBlank() && query.filterNot { it.isWhitespace() }.all { it in INITIALS }
}
