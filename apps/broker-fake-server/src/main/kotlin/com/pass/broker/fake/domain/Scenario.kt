package com.pass.broker.fake.domain

// Failure imitations from 06-증권사-연결.md 12-1. Only the ones that apply to token and balance calls exist yet.
enum class ScenarioName { DELAY, REJECT, HTTP_500_NO_BODY, PAGINATION_LOOP }

data class Scenario(
    val name: ScenarioName,
    val path: String,
    val times: Int = 1,
    val delayMs: Long = 0,
    val msgCd: String = "FAKE0001",
) {
    init {
        require(times > 0) { "times must be positive" }
        require(delayMs in 0..60_000) { "delayMs must be 0..60000" }
        require(msgCd.matches(Regex("[A-Z0-9]{8}"))) { "msgCd must be 8 upper-case letters or digits" }
    }
}
