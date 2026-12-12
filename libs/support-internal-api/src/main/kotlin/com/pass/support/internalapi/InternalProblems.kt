package com.pass.support.internalapi

import com.pass.contracts.internal.InternalProblem
import com.pass.support.logging.TraceIds
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity

/** Builds the shared internal error body. Only fixed sentences go into `detail`. */
object InternalProblems {
    val MEDIA_TYPE: MediaType = MediaType.parseMediaType(InternalProblem.MEDIA_TYPE)

    fun of(status: Int, code: String, detail: String? = null, brokerCode: String? = null): InternalProblem =
        InternalProblem(
            title = HttpStatus.resolve(status)?.reasonPhrase ?: "Error",
            status = status, detail = detail, code = code, traceId = TraceIds.current(),
            brokerCode = brokerCode?.takeIf { it.matches(Regex("[A-Z0-9]{8}")) },
        )

    fun response(status: Int, code: String, detail: String? = null, brokerCode: String? = null): ResponseEntity<InternalProblem> =
        ResponseEntity.status(status).contentType(MEDIA_TYPE).body(of(status, code, detail, brokerCode))
}
