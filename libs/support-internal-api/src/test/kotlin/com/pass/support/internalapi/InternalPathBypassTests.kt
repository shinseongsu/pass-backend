package com.pass.support.internalapi

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.json.JsonMapper

/**
 * 보안 점검 2026-12-09: 경로를 인코딩(`%61`)하거나 `;`·`./`를 넣어도 서명 확인을 건너뛰지 못한다.
 * Spring MVC는 이런 경로를 해석해 같은 컨트롤러로 보내므로, 필터도 해석된 경로로 판단해야 한다.
 */
class InternalPathBypassTests {
    @RestController
    class Probe {
        @GetMapping("/api/account") fun account() = "ok"
        @GetMapping("/internal/v1/broker/accounts") fun accounts() = "ok"
    }

    private val properties = InternalApiProperties(protectedPathPrefixes = listOf("/internal/", "/api/"),
        allowedCallers = listOf(InternalApiProperties.CallerRule("/api/**", listOf("gateway"))))
    private val filter = InternalAuthFilter(InternalSecret(ByteArray(32)), properties, JsonMapper(), null)
    private val mvc = MockMvcBuilders.standaloneSetup(Probe()).addFilter<StandaloneMockMvcBuilder>(filter).build()

    @Test
    fun `encoded, matrix and dot paths are still guarded`() {
        val tricks = listOf("/%61pi/account", "/api;x=1/account", "/%69nternal/v1/broker/accounts",
            "/internal;a/v1/broker/accounts", "/api/./account")
        for (path in tricks) {
            val status = mvc.perform(get(URI.create(path))).andReturn().response.status
            assertEquals(401, status, path)
        }
    }

    @Test
    fun `ordinary paths outside the prefixes are not guarded`() {
        assertEquals(404, mvc.perform(get(URI.create("/public"))).andReturn().response.status)
    }
}
