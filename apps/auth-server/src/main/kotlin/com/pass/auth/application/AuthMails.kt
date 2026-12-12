package com.pass.auth.application

import com.pass.auth.application.port.OutgoingMail
import java.net.URLEncoder
import org.springframework.stereotype.Component

/** Mail texts. Links carry the one-time token; nothing else secret is ever mailed. */
@Component
class AuthMails(private val settings: AuthSettings) {
    fun verify(to: String, token: String) = OutgoingMail(
        to, "[pass] 이메일 주소를 확인해 주세요",
        """
        |pass 가입을 마치려면 아래 링크를 눌러 이메일 주소를 확인해 주세요. 링크는 24시간 동안 한 번만 쓸 수 있습니다.
        |
        |${link("/verify-email", token)}
        |
        |직접 가입하지 않았다면 이 메일을 무시해 주세요. 확인하지 않으면 계정은 만들어지지 않습니다.
        """.trimMargin(),
    )

    fun alreadyRegistered(to: String) = OutgoingMail(
        to, "[pass] 이미 가입된 이메일입니다",
        """
        |이 이메일 주소로 가입 요청이 있었지만, 이미 가입된 주소입니다.
        |비밀번호가 기억나지 않으면 아래에서 다시 설정할 수 있습니다.
        |
        |${settings.webBaseUrl}/reset-password
        |
        |직접 요청하지 않았다면 이 메일을 무시해 주세요. 계정에는 아무 변화가 없습니다.
        """.trimMargin(),
    )

    fun reset(to: String, token: String) = OutgoingMail(
        to, "[pass] 비밀번호 재설정",
        """
        |아래 링크에서 새 비밀번호를 정해 주세요. 링크는 30분 동안 한 번만 쓸 수 있습니다.
        |
        |${link("/reset-password", token)}
        |
        |직접 요청하지 않았다면 이 메일을 무시해 주세요. 비밀번호는 바뀌지 않습니다.
        """.trimMargin(),
    )

    private fun link(path: String, token: String) =
        "${settings.webBaseUrl}$path?token=${URLEncoder.encode(token, Charsets.UTF_8)}"
}
