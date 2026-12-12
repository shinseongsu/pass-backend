package com.pass.client.kis

import com.pass.core.InvestEnvironment
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import tools.jackson.databind.json.JsonMapper

/** Security review round 3 (S-10): asking to connect again while a retry is planned must wait for that retry. */
class KisRealtimeSessionTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val approvals = AtomicInteger()
    private val transport = object : KisTransport {
        override fun exchange(environment: InvestEnvironment, endpoint: KisEndpoint, headers: Map<String, String>, query: Map<String, String>, body: Map<String, String>?): KisReply {
            approvals.incrementAndGet()
            return KisReply(mapper.readTree("""{"approval_key":"key"}"""), "")
        }
    }
    private val listener = object : KisRealtimeListener {
        override fun connected() = Unit
        override fun disconnected(reason: String) = Unit
        override fun frame(frame: KisWsFrame) = Unit
    }

    @Test
    fun `repeated connect requests during backoff do not open new sockets or ask for new keys`() {
        // A local socket that accepts and closes at once: every WebSocket handshake fails.
        ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { server ->
            val accepts = AtomicInteger()
            thread(isDaemon = true) {
                while (!server.isClosed) runCatching { server.accept().use { accepts.incrementAndGet() } }
            }
            val urls = KisWebSocketUrls("ws://127.0.0.1:${server.localPort}/tryitout")
            val credentials = KisCredentials("app", "secret", "00000000", "01")
            KisRealtimeSession(InvestEnvironment.KR_DEMO, { credentials }, KisApprovalKeyProvider(transport, KisLog()), urls, mapper,
                KisLog(), listener).use { session ->
                assertFalse(session.ensureConnected())
                val firstTry = accepts.get()
                // The first retry is planned 0.8~1.2 s later; these calls all come before it.
                repeat(8) { assertFalse(session.ensureConnected()) }
                assertEquals(firstTry, accepts.get())
            }
            assertEquals(1, approvals.get())
        }
    }
}
