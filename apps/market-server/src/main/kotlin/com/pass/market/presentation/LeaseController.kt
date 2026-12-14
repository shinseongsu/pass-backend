package com.pass.market.presentation

import com.pass.contracts.internal.market.LeaseMode
import com.pass.contracts.internal.market.SubscriptionLeaseRequest
import com.pass.contracts.internal.market.SubscriptionLeaseResponse
import com.pass.market.application.MarketLog
import com.pass.market.application.QuoteUnavailable
import com.pass.market.application.SubscriptionManager
import com.pass.market.domain.Channel
import com.pass.market.domain.Feed
import com.pass.market.domain.Holder
import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SymbolKey
import java.time.Duration
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 구독 임대 (04 6.3): a server keeps symbols alive for itself, not for a screen. Only `strategy` holders for now (`prep`
 * comes with the pre-market preparation). The list is replaced whole; market drops it when the lease is not renewed.
 * Strategy-held feeds go first when the broker's 40 registrations run out (04 6.4).
 */
@RestController
@RequestMapping("/internal/v1/market/subscriptions/{holderType}/{holderId}")
class LeaseController(private val subscriptions: SubscriptionManager, private val log: MarketLog) {
    @PutMapping
    fun put(@PathVariable holderType: String, @PathVariable holderId: String, @RequestBody body: SubscriptionLeaseRequest): SubscriptionLeaseResponse {
        val holder = holder(holderType, holderId)
        if (body.symbols.size > MAX_SYMBOLS) throw QuoteUnavailable("TOO_MANY_SYMBOLS", 400, "임대 종목은 ${MAX_SYMBOLS}개까지입니다.")
        if (body.leaseSeconds !in 10..600) throw QuoteUnavailable("INVALID_LEASE", 400, "임대 시간은 10~600초입니다.")
        val feeds = body.symbols.flatMap { item ->
            val key = SymbolKey.of(item.market, item.symbol) ?: throw QuoteUnavailable("INVALID_SYMBOL", 400, "종목 코드를 확인해 주세요.")
            item.channels.map { name ->
                val channel = Channel.entries.find { it.name == name } ?: throw QuoteUnavailable("INVALID_CHANNEL", 400, "채널은 QUOTE, ORDERBOOK입니다.")
                if (key.market == QuoteMarket.CRYPTO && channel != Channel.QUOTE) throw QuoteUnavailable("REALTIME_NOT_SUPPORTED", 400, "가상자산은 QUOTE만 됩니다.")
                Feed(key, channel)
            }
        }.distinct()
        val modes = subscriptions.lease(holder, feeds, Duration.ofSeconds(body.leaseSeconds))
        log.lease(holderType, holder.id, feeds.size)
        return SubscriptionLeaseResponse(modes.map(::view))
    }

    @DeleteMapping
    fun delete(@PathVariable holderType: String, @PathVariable holderId: String): SubscriptionLeaseResponse {
        subscriptions.lease(holder(holderType, holderId), emptyList(), Duration.ZERO)
        return SubscriptionLeaseResponse(emptyList())
    }

    @GetMapping
    fun get(@PathVariable holderType: String, @PathVariable holderId: String): SubscriptionLeaseResponse =
        SubscriptionLeaseResponse(subscriptions.leased(holder(holderType, holderId)).map { view(it to subscriptions.mode(it)) })

    private fun view(entry: Pair<Feed, String>) =
        LeaseMode(entry.first.key.market.name, entry.first.key.id.substringAfter(':'), entry.first.channel.name, entry.second)

    private fun holder(type: String, id: String): Holder {
        if (type != "strategy") throw QuoteUnavailable("INVALID_HOLDER", 400, "보유자 종류는 strategy만 됩니다.")
        if (!id.matches(Regex("[a-z0-9\\-]{1,64}"))) throw QuoteUnavailable("INVALID_HOLDER", 400, "보유자 이름이 올바르지 않습니다.")
        return Holder(Holder.Type.STRATEGY, id)
    }

    private companion object {
        const val MAX_SYMBOLS = 200
    }
}
