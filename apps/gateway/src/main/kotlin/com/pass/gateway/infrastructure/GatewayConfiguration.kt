package com.pass.gateway.infrastructure

import com.pass.gateway.application.GatewaySettings
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

@Configuration
@EnableConfigurationProperties(GatewaySettings::class)
class GatewayConfiguration
