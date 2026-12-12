package com.pass.auth.application

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * 보안 점검 2026-12-09: 로그인 뒤 이동할 주소(next)는 이 사이트의 경로만 허용한다.
 * 브라우저는 주소의 탭·줄바꿈을 지우고 `\`를 `/`로 읽으므로 `/\t/evil.example`은 `//evil.example`(다른 사이트)이 된다.
 */
class SafeNextTest {
    @Test
    fun `paths on this site are kept`() {
        for (path in listOf("/", "/holdings", "/instruments?q=%EC%82%BC%EC%84%B1&limit=20", "/settings#linked")) {
            assertThat(SocialLoginService.safeNext(path)).isEqualTo(path)
        }
    }

    @Test
    fun `anything a browser could read as another site falls back to the home page`() {
        val tricks = listOf(null, "", "https://evil.example", "//evil.example", "/\\evil.example", "/\t/evil.example",
            "/\n/evil.example", "/\r/evil.example", "/ /evil.example", "/a\\..\\/evil.example", "/" + "a".repeat(600))
        for (next in tricks) assertThat(SocialLoginService.safeNext(next)).describedAs(next.toString()).isEqualTo("/")
    }
}
