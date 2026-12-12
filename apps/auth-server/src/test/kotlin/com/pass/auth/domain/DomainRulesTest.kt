package com.pass.auth.domain

import java.time.Duration
import java.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class DomainRulesTest {
    private val now = Instant.parse("2026-12-08T00:00:00Z")

    @Test
    fun `lock time grows 15 minutes, 1 hour, 6 hours, 24 hours and falls back after a quiet day`() {
        var level = 0
        var until: Instant? = null
        val seen = mutableListOf<Duration>()
        var at = now
        repeat(5) {
            val lock = LockPolicy.next(level, until, at)
            seen += Duration.between(at, lock.until)
            level = lock.level
            until = lock.until
            at = lock.until.plusSeconds(60)
        }
        assertThat(seen.map { it.toMinutes() }).containsExactly(15, 60, 360, 1440, 1440)
        assertThat(level).isEqualTo(4)

        val afterQuietDay = LockPolicy.next(level, until, until!!.plus(Duration.ofHours(25)))
        assertThat(afterQuietDay.level).isEqualTo(1)
        assertThat(Duration.between(until!!.plus(Duration.ofHours(25)), afterQuietDay.until).toMinutes()).isEqualTo(15)
    }

    @Test
    fun `password, email and network rules`() {
        assertThat(PasswordPolicy.violation("short", null)).isEqualTo("TOO_SHORT")
        assertThat(PasswordPolicy.violation("a".repeat(129), null)).isEqualTo("TOO_LONG")
        assertThat(PasswordPolicy.violation("me@example.com", "me@example.com")).isEqualTo("SAME_AS_EMAIL")
        assertThat(PasswordPolicy.violation("correct horse battery", "me@example.com")).isNull()

        assertThat(EmailAddress.normalize("  Me@Example.COM ")).isEqualTo("me@example.com")
        assertThat(EmailAddress.normalize("me@example")).isNull()
        assertThat(EmailAddress.masked("me.long@example.com")).isEqualTo("me***@example.com")

        assertThat(ClientNetwork.maskIp("192.168.0.42")).isEqualTo("192.168.0.x")
        assertThat(ClientNetwork.maskIp("2001:db8:85a3::8a2e:370:7334")).isEqualTo("2001:db8:85a3:x")
        assertThat(ClientNetwork.label("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Version/18.0 Mobile Safari/604.1"))
            .isEqualTo("Safari / iOS")
        assertThat(ClientNetwork.label("Mozilla/5.0 (Windows NT 10.0) Chrome/140 Safari/537 Edg/140")).isEqualTo("Edge / Windows")
        assertThat(ClientNetwork.label("")).isEqualTo("Unknown / Unknown")
    }
}
