package com.pass.account.infrastructure.broker

import com.pass.account.application.VirtualAccountService
import com.pass.account.application.copy.CopyLog
import com.pass.account.application.copy.CopyReader
import com.pass.account.application.copy.CopySync
import com.pass.account.application.port.VirtualLedgerSource
import com.pass.account.application.stream.AccountStreamHub
import com.pass.account.infrastructure.AccountProperties
import com.pass.support.internalapi.InternalClients
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

@Configuration
class VirtualAccountConfiguration {
    @Bean
    fun brokerVirtualSource(clients: InternalClients) = BrokerVirtualSource(clients.forTarget("broker-virtual-server"))

    @Bean
    fun virtualLedgerSource(direct: BrokerVirtualSource): VirtualLedgerSource = BrokerVirtualLedger(direct)

    @Bean
    fun virtualAccountService(direct: BrokerVirtualSource, copy: CopyReader, properties: AccountProperties, log: CopyLog, sync: CopySync) =
        VirtualAccountService(direct, copy, properties.readMode, log, sync)

    @Bean
    fun accountStreamHub(accounts: VirtualAccountService, clock: Clock, log: CopyLog) = AccountStreamHub(accounts, clock, log)
}

/** Account SSE timers (03 6.2): valuations once a second, heartbeat every 15 s. */
@Component
class AccountStreamTimers(private val hub: AccountStreamHub) {
    @Scheduled(fixedDelay = 1_000)
    fun flush() = hub.flush()

    @Scheduled(fixedDelay = 15_000, initialDelay = 15_000)
    fun heartbeat() = hub.heartbeat()
}
