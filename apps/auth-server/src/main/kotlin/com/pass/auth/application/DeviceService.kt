package com.pass.auth.application

import com.pass.auth.application.port.Devices
import com.pass.auth.application.port.EventLog
import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.OpaqueToken
import com.pass.auth.domain.UserDevice
import com.pass.contracts.event.AuthSecurityPayload
import com.pass.contracts.event.SecurityEventType
import com.pass.core.UuidV7
import java.time.Instant
import org.slf4j.event.Level
import org.springframework.stereotype.Service

/** The device that logged in. [deviceKey] is the raw `pass_did` cookie value to (re)set. */
data class DeviceLogin(val deviceId: String, val deviceKey: String, val isNew: Boolean)

/**
 * New-device detection (02-입구-인증-관리.md 6.2): login is allowed and an event is raised (user decision: notify only).
 * A browser shared by two people keeps one cookie and gets one device row per user.
 */
@Service
class DeviceService(private val devices: Devices, private val events: EventLog) {
    fun recognise(userId: String, rawKey: String?, client: ClientNetwork, now: Instant): DeviceLogin {
        val key = rawKey?.takeIf { it.length in KEY_LENGTHS } ?: OpaqueToken.generate(KEY_BYTES)
        val hash = OpaqueToken.hash(key)
        val known = devices.find(userId, hash)
        if (known != null) {
            val previous = known.seen(client.ipMasked, now)
            devices.save(known)
            if (previous != null) {
                events.security(AuthSecurityPayload(SecurityEventType.NEW_NETWORK_LOGIN, userId, SecurityEventType.NEW_NETWORK_LOGIN.severity,
                    client.ipMasked, deviceId = known.id, previousIpMasked = previous), now)
            }
            return DeviceLogin(known.id, key, isNew = false)
        }
        val device = devices.save(UserDevice(UuidV7.next().toString(), userId, hash, client.userAgentLabel, client.ipMasked, now))
        events.security(AuthSecurityPayload(SecurityEventType.NEW_DEVICE_LOGIN, userId, SecurityEventType.NEW_DEVICE_LOGIN.severity,
            client.ipMasked, deviceId = device.id, userAgentLabel = device.userAgentLabel), now)
        AuthLog.event("auth.device.new", "ok", Level.INFO, "userId" to userId, "deviceId" to device.id)
        return DeviceLogin(device.id, key, isNew = true)
    }

    private companion object {
        /** 128-bit keys (02 6.2 `pass_did`); base64url without padding is 22 characters. */
        const val KEY_BYTES = 16
        val KEY_LENGTHS = 22..64
    }
}
