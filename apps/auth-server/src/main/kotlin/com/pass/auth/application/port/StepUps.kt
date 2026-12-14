package com.pass.auth.application.port

import java.time.Duration

/** What a one-time step-up token allows (02 5장 `auth:stepup:{tokenHash}`): one [purpose] on one [target] for one user. */
data class StepUpGrant(val userId: String = "", val sessionId: String = "", val purpose: String = "", val target: String = "")

/** One-time step-up tokens in Redis, by token hash only. [take] reads and deletes at once (GETDEL): one use. */
interface StepUpTokens {
    fun save(tokenHash: String, grant: StepUpGrant, ttl: Duration)
    fun take(tokenHash: String): StepUpGrant?
}
