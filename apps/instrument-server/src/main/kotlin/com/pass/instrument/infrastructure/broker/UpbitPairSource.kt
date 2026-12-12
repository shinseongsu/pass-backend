package com.pass.instrument.infrastructure.broker

import com.pass.contracts.internal.broker.CryptoMarketList
import com.pass.instrument.application.CryptoInstrumentSync
import com.pass.instrument.application.port.CryptoPair
import com.pass.instrument.application.port.CryptoPairSource
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** broker-upbit-server `GET /internal/v1/broker/markets/CRYPTO` (06 6-14, contracts `CryptoMarketList`). */
class UpbitPairSource(private val broker: InternalClient) : CryptoPairSource {
    override fun pairs(): List<CryptoPair> = broker.get<CryptoMarketList>("/internal/v1/broker/markets/CRYPTO").markets
        .map { CryptoPair(it.symbol, it.nameKo, it.nameEn, it.warning, it.cautions) }
}

/**
 * Upbit pair list every 10 minutes, first 20 s after start (기획 7장). `pass.instrument.crypto-sync.enabled=false` turns
 * it off (tests, or a machine that must not reach Upbit).
 */
@Component
@ConditionalOnProperty("pass.instrument.crypto-sync.enabled", havingValue = "true", matchIfMissing = true)
class CryptoSyncSchedule(private val sync: CryptoInstrumentSync) {
    @Scheduled(fixedDelayString = "\${pass.instrument.crypto-sync.interval:10m}", initialDelayString = "\${pass.instrument.crypto-sync.first-delay:20s}")
    fun run() {
        sync.run()
    }
}
