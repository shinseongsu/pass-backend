package com.pass.broker.fake.presentation

import com.pass.broker.fake.application.FakeOidc
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.HtmlUtils
import org.springframework.web.util.UriComponentsBuilder

/** The fake-oidc paths: authorize page, token and key endpoints shaped like the real providers' (see FakeOidc). */
@RestController
@RequestMapping("/fake-oidc")
class FakeOidcController(private val oidc: FakeOidc) {
    /** A tiny page to pick who logs in, then back to the app like a real provider. */
    @GetMapping("/authorize", produces = [MediaType.TEXT_HTML_VALUE])
    fun authorize(request: HttpServletRequest): String {
        val hidden = listOf("client_id", "redirect_uri", "state", "nonce", "code_challenge")
            .joinToString("") { name -> """<input type="hidden" name="$name" value="${HtmlUtils.htmlEscape(request.getParameter(name).orEmpty())}">""" }
        return """<!doctype html><meta charset="utf-8"><title>가짜 소셜 로그인</title>
            <body style="font-family:sans-serif;max-width:360px;margin:64px auto">
            <h1 style="font-size:20px">가짜 소셜 로그인 (로컬 전용)</h1>
            <p style="color:#697482;font-size:13px">실제 제공자 앱을 등록하기 전에 화면 흐름을 확인하는 용도입니다.</p>
            <form method="post" action="/fake-oidc/approve">$hidden
            <label>사용자 ID <input name="subject" value="fake-user-1" style="width:100%;padding:8px"></label>
            <p><button style="padding:8px 16px">로그인 허용</button> <button name="deny" value="1" style="padding:8px 16px">취소</button></p>
            </form></body>"""
    }

    @PostMapping("/approve")
    fun approve(
        @RequestParam("client_id") clientId: String, @RequestParam("redirect_uri") redirectUri: String,
        @RequestParam state: String, @RequestParam nonce: String, @RequestParam("code_challenge", required = false) challenge: String?,
        @RequestParam subject: String, @RequestParam(required = false) deny: String?,
    ): ResponseEntity<Void> {
        val back = UriComponentsBuilder.fromUriString(redirectUri).queryParam("state", state)
        if (deny != null) back.queryParam("error", "access_denied")
        else back.queryParam("code", oidc.approve(FakeOidc.Grant(clientId, subject.take(64), subject.take(40), nonce, challenge?.ifBlank { null })))
        return ResponseEntity.status(HttpStatus.FOUND).header("Location", back.encode().build().toUriString()).build()
    }

    @PostMapping("/token", consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE])
    fun token(@RequestParam code: String, @RequestParam("client_id") clientId: String,
              @RequestParam("code_verifier", required = false) verifier: String?, request: HttpServletRequest): ResponseEntity<Map<String, String>> {
        val issuer = "http://${request.serverName}:${request.serverPort}/fake-oidc"
        val idToken = oidc.exchange(code, clientId, verifier, issuer)
            ?: return ResponseEntity.badRequest().body(mapOf("error" to "invalid_grant"))
        return ResponseEntity.ok(mapOf("access_token" to "fake-access", "token_type" to "bearer", "id_token" to idToken))
    }

    @GetMapping("/jwks")
    fun jwks() = oidc.jwks()
}
