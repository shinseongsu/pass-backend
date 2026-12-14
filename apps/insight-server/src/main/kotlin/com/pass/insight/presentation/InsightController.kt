package com.pass.insight.presentation

import com.pass.insight.application.DocumentDetail
import com.pass.insight.application.DocumentList
import com.pass.insight.application.GraphAnswer
import com.pass.insight.application.InsightFailure
import com.pass.insight.application.InsightQueries
import com.pass.insight.application.InsightViews
import com.pass.insight.application.RankingAnswer
import com.pass.support.logging.ErrorBodies
import java.time.LocalDate
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

/**
 * 공시·검색·관계·순위 (07 C6), through the gateway only (signed users). Public disclosures: the same answer for every user,
 * nothing about accounts. `ask` and `signals` are not made (AI 보류).
 */
@RestController
@RequestMapping("/api/v1/insight")
class InsightController(private val queries: InsightQueries, private val views: InsightViews) {
    @GetMapping("/documents")
    fun documents(@RequestParam(required = false) market: String?, @RequestParam(required = false) symbol: String?,
                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
                  @RequestParam(required = false) limit: Int?): DocumentList = queries.documents(market, symbol, from, limit)

    @GetMapping("/documents/{docId}")
    fun document(@PathVariable docId: String): DocumentDetail = queries.document(docId)

    @GetMapping("/search")
    fun search(@RequestParam(required = false) q: String?, @RequestParam(required = false) market: String?,
               @RequestParam(required = false) symbol: String?,
               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
               @RequestParam(required = false) limit: Int?): DocumentList = queries.search(q, market, symbol, from, limit)

    @GetMapping("/graph/{market}/{symbol}")
    fun graph(@PathVariable market: String, @PathVariable symbol: String): GraphAnswer = views.graph(market, symbol)

    @GetMapping("/rankings/{code}")
    fun ranking(@PathVariable code: String, @RequestParam(required = false) market: String?): RankingAnswer = views.ranking(code, market)
}

@org.springframework.web.bind.annotation.RestControllerAdvice
class InsightErrors {
    @ExceptionHandler(InsightFailure::class)
    fun failed(failure: InsightFailure): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(failure.status).body(ErrorBodies.of(failure.code, failure.message))

    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun badParameter(): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(400).body(ErrorBodies.of("INVALID_REQUEST", "요청 값을 읽을 수 없어요."))
}
