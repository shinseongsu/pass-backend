package com.pass.gateway.application

import com.pass.gateway.domain.MigrationMode
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import org.springframework.stereotype.Service

/**
 * Skeleton of "the gateway picks the old or the new server" (서버구성_아키텍처.md 18장, 02 6.1.5).
 * Modes start from configuration; switching from the admin screen and response comparison come later (stages 9, 12).
 */
@Service
class RouteModeService(settings: GatewaySettings) {
    private val routes = settings.migration.routes.associateBy { it.id }
    private val modes = ConcurrentHashMap(routes.mapValues { it.value.mode })

    fun mode(routeId: String): MigrationMode? = modes[routeId]

    /** The upstream base URL that should answer, or null when the route is not a migration route. */
    fun target(routeId: String): URI? {
        val route = routes[routeId] ?: return null
        return if (modes[routeId] == MigrationMode.CANDIDATE) route.candidate else route.legacy
    }

    fun switch(routeId: String, mode: MigrationMode) {
        require(routeId in routes) { "unknown migration route $routeId" }
        modes[routeId] = mode
    }
}
