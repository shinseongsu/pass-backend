package com.pass.account.application

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Numbers operators are alerted on (10단계, 아키텍처 F-7; 08 11.4 Grafana → notification). Kept here as plain counters so the
 * jobs need no metrics library; infrastructure registers them as `pass_account_*` gauges and counters.
 */
class AccountAlarms {
    /** Accounts whose copy needed fixing [DRIFT_STREAK] reconciles in a row (events keep getting lost for them). */
    val driftingAccounts = AtomicInteger()

    /** Accounts the end-of-day run could not reconcile (broker-virtual unreadable), since start. */
    val eodFailedAccounts = AtomicLong()

    companion object {
        const val DRIFT_STREAK = 3
    }
}
