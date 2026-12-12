package com.pass.instrument.application

import com.pass.contracts.event.FxPayload
import com.pass.instrument.application.port.AfterCommit
import com.pass.instrument.application.port.FxStore
import com.pass.instrument.application.port.ReferenceCache
import com.pass.instrument.application.port.ReferenceEvents
import com.pass.instrument.domain.FxRate
import com.pass.instrument.domain.FxRateId
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Exchange rates: typed in by hand for now (03 14장: the KIS code for USD/KRW is not confirmed). */
@Service
class FxService(
    private val store: FxStore,
    private val cache: ReferenceCache,
    private val events: ReferenceEvents,
    private val afterCommit: AfterCommit,
    private val clock: Clock,
) {
    @Transactional
    fun set(pair: String, date: LocalDate, kind: String, rate: BigDecimal, source: String): FxPayload {
        val key = pair.trim().uppercase()
        if (!key.matches(PAIR)) throw ReferenceFailure(400, "PAIR_INVALID", "통화 쌍은 USDKRW처럼 6자로 적어 주세요.")
        if (kind !in KINDS) throw ReferenceFailure(400, "KIND_INVALID", "종류는 DAILY_CLOSE 또는 INTRADAY입니다.")
        if (rate.signum() <= 0) throw ReferenceFailure(400, "RATE_INVALID", "환율은 0보다 커야 합니다.")
        val found = store.find(key, date, kind)
        val fx = found ?: FxRate(FxRateId(key, date, kind))
        if (fx.set(rate, source, clock.instant(), isNew = found == null)) {
            store.save(fx)
            events.fx(fx.payload(), fx.version)
            afterCommit.run { cache.evictFx(key) }
        }
        return fx.payload()
    }

    @Transactional(readOnly = true)
    fun latest(pair: String): FxPayload {
        val key = pair.trim().uppercase()
        cache.fx(key)?.let { return it }
        val payload = store.latest(key)?.payload() ?: throw ReferenceFailure(404, "FX_NOT_FOUND", "환율 정보가 아직 없습니다.")
        cache.putFx(payload)
        return payload
    }

    private companion object {
        val PAIR = Regex("[A-Z]{6}")
        val KINDS = setOf("DAILY_CLOSE", "INTRADAY")
    }
}
