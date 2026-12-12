package com.pass.support.concurrency

import org.springframework.boot.EnvironmentPostProcessor
import org.springframework.boot.SpringApplication
import org.springframework.core.Ordered
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.MapPropertySource

/**
 * Turns on virtual threads for every server that ships this library (all Spring MVC servers).
 * Spring Boot then runs Tomcat requests, `@Async`/`@Scheduled` tasks and Kafka listener containers on
 * virtual threads. A server's own application.yaml can still override it.
 * Java 25 no longer pins virtual threads inside `synchronized` (JEP 491), so existing locks are safe.
 */
class ConcurrencyDefaults : EnvironmentPostProcessor, Ordered {
    override fun getOrder(): Int = Ordered.LOWEST_PRECEDENCE

    override fun postProcessEnvironment(environment: ConfigurableEnvironment, application: SpringApplication) {
        if (!environment.propertySources.contains(NAME)) environment.propertySources.addLast(MapPropertySource(NAME, DEFAULTS))
    }

    companion object {
        const val NAME = "passConcurrencyDefaults"
        val DEFAULTS: Map<String, Any> = mapOf("spring.threads.virtual.enabled" to "true")
    }
}
