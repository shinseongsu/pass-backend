package com.pass.auth.domain

/** Where a login came from, reduced to what may be stored (02-입구-인증-관리.md 4.1, 7.1). */
data class ClientNetwork(val ip: String, val userAgent: String?) {
    /** `192.168.0.x`, or the first three IPv6 groups followed by `:x`. */
    val ipMasked: String get() = maskIp(ip)

    /** `Chrome / macOS`. The full User-Agent is never stored. */
    val userAgentLabel: String get() = label(userAgent.orEmpty())

    companion object {
        fun maskIp(ip: String): String = when {
            ip.contains('.') && !ip.contains(':') -> ip.substringBeforeLast('.') + ".x"
            ip.contains(':') -> ip.split(':').filter { it.isNotEmpty() }.take(3).joinToString(":") + ":x"
            else -> "unknown"
        }

        private val browsers = listOf("Edg/" to "Edge", "OPR/" to "Opera", "SamsungBrowser" to "Samsung Internet",
            "Firefox/" to "Firefox", "Chrome/" to "Chrome", "Safari/" to "Safari", "okhttp" to "Android app", "Expo" to "App")
        private val systems = listOf("iPhone" to "iOS", "iPad" to "iPadOS", "Android" to "Android", "Mac OS X" to "macOS",
            "Windows" to "Windows", "CrOS" to "ChromeOS", "Linux" to "Linux")

        fun label(userAgent: String): String {
            val browser = browsers.firstOrNull { userAgent.contains(it.first) }?.second ?: "Unknown"
            val system = systems.firstOrNull { userAgent.contains(it.first) }?.second ?: "Unknown"
            return "$browser / $system".take(80)
        }
    }
}
