package com.pass.admin.application

import org.springframework.boot.context.properties.ConfigurationProperties

/** `pass.admin.*`: [links] = 운영 도구 주소 (02 6.3 `GET /admin/v1/links`), name → URL, shown as they are. */
@ConfigurationProperties("pass.admin")
data class AdminProperties(val links: Map<String, String> = emptyMap())
