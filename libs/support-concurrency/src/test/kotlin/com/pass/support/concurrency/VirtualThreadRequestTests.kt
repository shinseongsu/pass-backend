package com.pass.support.concurrency

import io.micrometer.tracing.Tracer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.core.task.AsyncTaskExecutor
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.client.RestClient

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["pass.env.enabled=false", "server.address=127.0.0.1"],
)
class VirtualThreadRequestTests {
    @SpringBootApplication
    class ProbeApp {
        @RestController
        class Probe(private val tracer: Tracer) {
            @GetMapping("/probe")
            fun probe(): Map<String, Any?> {
                MDC.put("userId", "user-1")
                val outer = MDC.get("traceId")
                val children = VirtualCoroutines.runBlocking {
                    (1..4).map {
                        async {
                            // Resume on another virtual thread after delay: MDC and the span must come back.
                            delay(5L * it)
                            Child(Thread.currentThread().isVirtual, MDC.get("traceId"), MDC.get("userId"),
                                tracer.currentSpan()?.context()?.traceId())
                        }
                    }.awaitAll()
                }
                MDC.remove("userId")
                return mapOf("requestVirtual" to Thread.currentThread().isVirtual, "traceId" to outer, "children" to children)
            }
        }
    }

    data class Child(val virtual: Boolean, val traceId: String?, val userId: String?, val spanTraceId: String?)

    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var applicationTaskExecutor: AsyncTaskExecutor

    @Suppress("UNCHECKED_CAST")
    @Test
    fun `requests run on virtual threads and coroutines keep the trace ID`() {
        val body = RestClient.create("http://127.0.0.1:$port").get().uri("/probe").retrieve().body(Map::class.java)!!
        assertEquals(true, body["requestVirtual"], "Tomcat request thread must be virtual")
        val traceId = assertNotNull(body["traceId"] as String?)
        assertTrue(Regex("[0-9a-f]{32}").matches(traceId))
        val children = body["children"] as List<Map<String, Any?>>
        assertEquals(4, children.size)
        children.forEach {
            assertEquals(true, it["virtual"])
            assertEquals(traceId, it["traceId"], "MDC traceId must follow the coroutine")
            assertEquals("user-1", it["userId"])
            assertEquals(traceId, it["spanTraceId"], "the current span must follow the coroutine (traceparent)")
        }
    }

    @Test
    fun `async and scheduled tasks run on virtual threads too`() {
        val virtual = applicationTaskExecutor.submit<Boolean> { Thread.currentThread().isVirtual }.get()
        assertTrue(virtual)
    }
}
