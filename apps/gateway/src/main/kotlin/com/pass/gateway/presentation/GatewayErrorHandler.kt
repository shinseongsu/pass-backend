package com.pass.gateway.presentation

import com.pass.support.logging.field
import java.net.ConnectException
import org.slf4j.LoggerFactory
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.server.ServerWebExchange
import reactor.core.publisher.Mono

/** Turns routing failures into the shared JSON error, without exception text (02 6장). */
@Component
@Order(-2)
class GatewayErrorHandler : ErrorWebExceptionHandler {
    private val log = LoggerFactory.getLogger("gateway.audit")

    override fun handle(exchange: ServerWebExchange, ex: Throwable): Mono<Void> {
        val causes = generateSequence(ex) { it.cause }.toList()
        val status = (ex as? ResponseStatusException)?.statusCode?.value()
        val (httpStatus, code, message) = when {
            status == 404 -> Triple(HttpStatus.NOT_FOUND, "NOT_FOUND", "요청한 주소를 찾을 수 없습니다.")
            status == 504 -> Triple(HttpStatus.GATEWAY_TIMEOUT, "GATEWAY_TIMEOUT", "서버 응답이 늦어 요청을 끝내지 못했습니다. 잠시 후 다시 시도해 주세요.")
            causes.any { it is ConnectException } ->
                Triple(HttpStatus.BAD_GATEWAY, "UPSTREAM_UNAVAILABLE", "서버에 연결하지 못했습니다. 잠시 후 다시 시도해 주세요.")
            else -> Triple(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.")
        }
        if (httpStatus != HttpStatus.NOT_FOUND) {
            log.atWarn().field("event", "gateway.request.failed").field("result", "failed")
                .field("errorClass", code).field("httpStatus", httpStatus.value())
                .field("target", exchange.request.path.value()).log("gateway.request.failed")
        }
        return GatewayErrors.write(exchange, httpStatus, code, message)
    }
}
