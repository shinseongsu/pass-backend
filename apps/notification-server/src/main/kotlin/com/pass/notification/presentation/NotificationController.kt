package com.pass.notification.presentation

import com.pass.notification.application.port.DeliveryStore
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.logging.ErrorBodies
import jakarta.servlet.http.HttpServletRequest
import java.time.Instant
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** One message in the user's list (07 B6 `GET /api/v1/notifications`). The text is the one the user was sent. */
data class NotificationView(val id: String, val templateCode: String, val severity: String, val message: String, val createdAt: Instant)

data class NotificationsResponse(val notifications: List<NotificationView>)

/**
 * The signed-in user's own notifications (USER audience, INBOX). The user is the gateway's signed `X-Pass-User-Id`, never a
 * parameter, so nobody can read another user's list. Operator messages never appear here.
 */
@RestController
@RequestMapping("/api/v1/notifications")
class NotificationController(private val store: DeliveryStore) {
    @GetMapping
    fun list(
        request: HttpServletRequest,
        @RequestParam(required = false) from: Instant?,
        @RequestParam(required = false) to: Instant?,
        @RequestParam(defaultValue = "50") limit: Int,
    ): ResponseEntity<Any> {
        val user = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?
            ?: return ResponseEntity.status(401).body(ErrorBodies.of("LOGIN_REQUIRED", "로그인이 필요합니다."))
        val rows = store.inbox(user, from, to, limit.coerceIn(1, MAX))
        return ResponseEntity.ok(NotificationsResponse(rows.map { NotificationView(it.id, it.templateCode, it.severity, it.text, it.createdAt) }))
    }

    private companion object {
        const val MAX = 100
    }
}
