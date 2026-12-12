package com.pass.market.presentation

import com.pass.market.application.OrderBookService
import com.pass.market.application.CryptoPairService
import com.pass.market.application.QuoteService
import com.pass.market.application.QuoteUnavailable
import com.pass.market.application.QuoteView
import com.pass.market.application.QuoteViews
import com.pass.market.domain.SymbolKey
import com.pass.support.internalapi.InternalAuthFilter
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Screen API through the gateway (04-시세.md 6.2). The user ID comes from the signed gateway call. */
@RestController
@RequestMapping("/api/v1/market")
class QuoteController(private val quotes: QuoteService, private val orderBooks: OrderBookService, private val pairs: CryptoPairService) {
    /**
     * 19-d: Upbit KRW pairs (names, 유의·주의) for the coin screen. Only for users who may see the Upbit source (C-13,
     * 업비트 약관 제5조); others get 503 `NO_SHAREABLE_SOURCE` and order by code.
     */
    @GetMapping("/crypto/pairs")
    fun cryptoPairs(request: HttpServletRequest): Map<String, Any?> = mapOf("attribution" to "업비트", "pairs" to pairs.list(user(request)).map {
        mapOf("symbol" to it.symbol, "nameKo" to it.nameKo, "nameEn" to it.nameEn, "warning" to it.warning, "cautions" to it.cautions)
    })

    @GetMapping("/quotes/{market}/{symbol}")
    fun quote(@PathVariable market: String, @PathVariable symbol: String, request: HttpServletRequest): Map<String, Any?> {
        val key = SymbolKey.of(market, symbol) ?: throw QuoteUnavailable("INVALID_SYMBOL", 400, "종목 코드를 확인해 주세요.")
        return body(quotes.quote(key, user(request)))
    }

    /** `keys=DOMESTIC:005930,OVERSEAS:NAS.AAPL`, at most [MAX_KEYS]. Each symbol answers on its own. */
    @GetMapping("/quotes")
    fun quotes(@RequestParam keys: String, request: HttpServletRequest): Map<String, Any?> {
        val ids = keys.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (ids.isEmpty() || ids.size > MAX_KEYS) throw QuoteUnavailable("TOO_MANY_SYMBOLS", 400, "종목은 1~${MAX_KEYS}개까지 한 번에 볼 수 있습니다.")
        val parsed = ids.map { it to SymbolKey.parse(it) }
        val found = quotes.quotes(parsed.mapNotNull { it.second }, user(request)).iterator()
        val items = parsed.map { (id, key) ->
            if (key == null) return@map mapOf("key" to id, "error" to "INVALID_SYMBOL")
            found.next().fold({ body(it) }, { mapOf("key" to id, "error" to ((it as? QuoteUnavailable)?.code ?: "QUOTE_UNAVAILABLE")) })
        }
        return mapOf("items" to items)
    }

    /** Order book over REST (04 6.2). Crypto pairs only for now (06 6-14); stocks answer `ORDERBOOK_UNAVAILABLE`. */
    @GetMapping("/orderbooks/{market}/{symbol}")
    fun orderBook(@PathVariable market: String, @PathVariable symbol: String, request: HttpServletRequest): Map<String, Any?> {
        val key = SymbolKey.of(market, symbol) ?: throw QuoteUnavailable("INVALID_SYMBOL", 400, "종목 코드를 확인해 주세요.")
        val view = orderBooks.orderBook(key, user(request))
        return QuoteViews.of(view.book) + mapOf("attribution" to view.attribution, "ageMillis" to view.ageMillis, "cached" to view.cached)
    }

    /** The source order for this user, each source's attribution and markets (화면의 출처 안내). */
    @GetMapping("/sources")
    fun sources(request: HttpServletRequest): Map<String, Any?> = mapOf("sources" to quotes.plan(user(request)).map {
        mapOf("id" to it.id, "priority" to it.priority, "attribution" to it.attribution, "markets" to it.markets.map { m -> m.name }.sorted())
    })

    private fun user(request: HttpServletRequest) = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?

    private fun body(view: QuoteView): Map<String, Any?> = QuoteViews.of(view.quote) +
        mapOf("attribution" to view.attribution, "ageMillis" to view.ageMillis, "cached" to view.cached)

    private companion object {
        // KIS paper calls are 1s apart in broker-kis-server; 10 cold symbols already take ~10s.
        const val MAX_KEYS = 10
    }
}
