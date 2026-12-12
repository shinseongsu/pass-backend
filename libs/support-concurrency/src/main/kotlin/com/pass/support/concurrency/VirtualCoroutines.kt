package com.pass.support.concurrency

import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.slf4j.MDCContext
import org.springframework.core.PropagationContextElement

/**
 * Coroutines for Spring MVC servers (사용자 결정 2026-12-09, 01-공통-인프라.md 3.6).
 *
 * - Every coroutine runs on its own virtual thread, so blocking JDBC, RestClient or Redis calls inside it are fine.
 * - [context] carries MDC (`traceId`, `userId`) with [MDCContext] and the current Micrometer observation with
 *   [PropagationContextElement], so logs and outgoing `traceparent` keep the request's trace ID.
 * - Controllers stay plain (blocking) functions; they already run on a virtual thread. Use [runBlocking] inside
 *   a service only to call several sources at the same time. Keep `@Transactional` on blocking service methods:
 *   a transaction is bound to one thread and does not follow a coroutine to another one.
 */
object VirtualCoroutines {
    /** One new virtual thread per task. Named so thread dumps and logs show where work ran. */
    val dispatcher: CoroutineDispatcher =
        Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("pass-co-", 0).factory()).asCoroutineDispatcher()

    /** The dispatcher plus the caller's MDC and observation. Capture it on the calling thread. */
    fun context(): CoroutineContext = dispatcher + MDCContext() + PropagationContextElement()

    /** Runs [block] on virtual threads and waits for it. Cheap when the caller is itself a virtual thread. */
    fun <T> runBlocking(block: suspend CoroutineScope.() -> T): T = kotlinx.coroutines.runBlocking(context(), block)
}
