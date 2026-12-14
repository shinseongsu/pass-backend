package com.pass.support.logging

import org.springframework.boot.json.JsonWriter
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer

// Last line of defence before a structured log line is written (01-공통-인프라.md 11.3).
// Code should still log only allow-listed keys; this catches anything that slips through.
class SensitiveValueMasking : StructuredLoggingJsonMembersCustomizer<Any> {
    override fun customize(members: JsonWriter.Members<Any>) {
        members.applyingValueProcessor(object : JsonWriter.ValueProcessor<Any?> {
            override fun processValue(path: JsonWriter.MemberPath, value: Any?): Any? = LogMasking.mask(path.name(), value)
        })
    }
}

object LogMasking {
    const val MASK = "***"

    private val blockedNames = setOf(
        "authorization", "appkey", "appsecret", "secretkey", "access_token", "approval_key", "cookie", "set-cookie",
        "x-pass-signature", "password", "cano", "acnt_prdt_cd", "accountno",
        // Login (02-입구-인증-관리.md 11장): passwords, link tokens and login cookies.
        "token", "currentpassword", "newpassword", "refreshtoken", "pass_at", "pass_rt", "pass_did", "x-step-up-token",
        // 15단계 (08 4.2-2): personal data never reaches the log store either.
        "email", "phone", "ipaddress", "useragent",
    )

    // Identifiers, logger metadata and our own request paths that legitimately look like long tokens.
    // Paths are logged without query strings by every caller, so they carry IDs (e.g. accountId) but no secrets.
    private val exemptNames = setOf(
        "traceid", "spanid", "trace.id", "span.id", "eventid", "@timestamp", "logger", "log.logger", "name",
        "process.thread.name", "service.name", "uri", "target", "route", "method",
    )

    private val shapes = listOf(
        Regex("Bearer\\s+\\S+"),
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}"),
        Regex("(?<!\\d)\\d{8}-\\d{2}(?!\\d)"),
        Regex("(?<!\\d)\\d{10}(?!\\d)"),
        Regex("[A-Za-z0-9+/]{32,}={0,2}"),
    )

    fun mask(name: String?, value: Any?): Any? {
        val key = name?.lowercase()
        if (key != null && key in blockedNames) return MASK
        if (value !is CharSequence || key in exemptNames) return value
        return shapes.fold(value.toString()) { text, shape -> shape.replace(text, MASK) }
    }
}
