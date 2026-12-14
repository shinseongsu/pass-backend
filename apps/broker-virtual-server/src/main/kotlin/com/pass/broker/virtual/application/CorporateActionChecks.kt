package com.pass.broker.virtual.application

import com.pass.contracts.internal.broker.CorporateActionApplyRequest
import com.pass.contracts.internal.broker.CorporateActionApplyRequest.Steps

/**
 * What an apply request must carry (09 6.2). Anything else is `400 INVALID_REQUEST` (a bug in the caller), never a partial
 * change. Stocks only: coins have no dividends or splits in this service.
 */
object CorporateActionChecks {
    private val ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val SYMBOL = Regex("[A-Z0-9.\\-]{1,16}")

    fun check(request: CorporateActionApplyRequest, settings: CorporateActionSettings) {
        fun refuse(): Nothing = throw VirtualRequestRefused(400, "INVALID_REQUEST")
        if (!request.actionId.matches(ID) || !request.symbol.matches(SYMBOL)) refuse()
        if (request.market !in CorporateActionSettings.MARKETS) throw VirtualRequestRefused(400, "MARKET_NOT_SUPPORTED")
        when (request.step) {
            Steps.ENTITLE -> {
                if (request.actionType != "CASH_DIVIDEND" || request.cutoff == null) refuse()
                if ((request.cashPerShare?.signum() ?: 0) <= 0 || request.currency != request.market.currency.name) refuse()
            }
            Steps.PAY -> if (request.actionType != "CASH_DIVIDEND") refuse()
            Steps.ADJUST -> {
                if (request.actionType != "SPLIT" && request.actionType != "REVERSE_SPLIT") refuse()
                if ((request.ratioFrom?.signum() ?: 0) <= 0 || (request.ratioTo?.signum() ?: 0) <= 0) refuse()
            }
            else -> refuse()
        }
        check(settings.shareScale >= 0)
    }
}
