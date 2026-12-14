package com.pass.admin.infrastructure.clients

import com.pass.support.internalapi.InternalApiProperties
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.InternalSecret
import java.time.Duration
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

/**
 * Clients for the broker health board only (아키텍처 Q-1, 02 6.3 "2초, 실패는 UNREACHABLE"): the same targets and signature
 * as [InternalClients], but 2 s to answer and no retry, so one stuck server shows as UNREACHABLE instead of the whole page
 * hitting the gateway's 20 s.
 */
@Component
class HealthClients(
    builder: RestClient.Builder,
    properties: InternalApiProperties,
    secret: InternalSecret,
    mapper: JsonMapper,
    @Value("\${spring.application.name}") caller: String,
) {
    val clients = InternalClients(builder, properties.copy(targets = properties.targets.mapValues { (_, target) ->
        target.copy(connectTimeout = target.connectTimeout.coerceAtMost(TIMEOUT), readTimeout = TIMEOUT, getRetries = 0)
    }), secret, caller, mapper)

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(2)
    }
}
