package com.pass.support.internalapi

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

@AutoConfiguration
@EnableConfigurationProperties(InternalApiProperties::class)
class InternalApiAutoConfiguration {
    @Bean
    fun internalSecret(properties: InternalApiProperties): InternalSecret = InternalSecret.resolve(properties.secret)

    @Bean
    fun internalClients(
        // Reactive apps (the gateway) have no RestClient.Builder bean; a plain builder is enough there.
        builder: ObjectProvider<RestClient.Builder>,
        properties: InternalApiProperties,
        secret: InternalSecret,
        @Value("\${spring.application.name}") caller: String,
        mapper: JsonMapper,
    ): InternalClients = InternalClients(builder.getIfAvailable { RestClient.builder() }, properties, secret, caller, mapper)

    /**
     * Servlet servers only. Kept in a nested class guarded by the class name, so reactive apps (the gateway),
     * which have no servlet API, never load the filter class.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = ["jakarta.servlet.Filter"])
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    class ServletGuard {
        @Bean
        fun internalAuthFilter(
            secret: InternalSecret,
            properties: InternalApiProperties,
            mapper: JsonMapper,
            meters: ObjectProvider<MeterRegistry>,
        ): FilterRegistrationBean<InternalAuthFilter> =
            FilterRegistrationBean(InternalAuthFilter(secret, properties, mapper, meters.ifAvailable)).apply {
                // After the tracing filter, so rejections are logged with the request's traceId.
                // Which paths are guarded is decided by `pass.internal-api.protected-path-prefixes`.
                order = Ordered.HIGHEST_PRECEDENCE + 10
                addUrlPatterns("/*")
            }
    }
}
