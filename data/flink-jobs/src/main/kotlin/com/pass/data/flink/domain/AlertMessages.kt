package com.pass.data.flink.domain

import java.util.Locale

/** The operator text of each alert (08 7.1 `message`). Short, Korean, with the number that crossed the line. */
object AlertMessages {
    private fun pct(rate: Double) = String.format(Locale.ROOT, "%.0f%%", rate * 100)
    private fun sec(millis: Double) = String.format(Locale.ROOT, "%.1f초", millis / 1000)

    fun brokerDrop(broker: String, failed: Int, total: Int, rate: Double) =
        "$broker 증권사 주문 실패 급증: 최근 1분 ${total}건 중 ${failed}건 실패 (${pct(rate)}, 기준 ${pct(Thresholds.BROKER_FAILURE_RATE)})"

    fun brokerBack(broker: String) = "$broker 증권사 주문 실패가 기준 아래로 돌아옴"

    fun rejectBurst(broker: String, rejected: Int, total: Int, kind: String?) =
        "$broker 주문 거절 급증: 최근 1분 ${total}건 중 ${rejected}건 거절 (주로 ${kind ?: "사유 없음"}, 기준 ${pct(Thresholds.REJECT_RATE)})"

    fun rejectCalm(broker: String) = "$broker 주문 거절이 기준 아래로 줄어듦"

    fun unknownBurst(broker: String, count: Int) = "$broker 결과 모름 주문 급증: 10분 안에 ${count}건 (기준 ${Thresholds.UNKNOWN_COUNT}건)"

    fun unknownCalm(broker: String) = "$broker 결과 모름 주문이 기준 아래로 줄어듦"

    fun strategyBurst(strategy: String, count: Int) = "전략 $strategy 주문 폭주: 1분 안에 ${count}건 (기준 ${Thresholds.STRATEGY_COUNT}건)"

    fun strategyCalm(strategy: String) = "전략 $strategy 주문 수가 기준 아래로 줄어듦"

    fun quoteStale(market: String, broker: String, seconds: Long) = "$market 시세($broker)가 ${seconds}초째 들어오지 않음"

    fun quoteBack(market: String, broker: String) = "$market 시세($broker)가 다시 들어옴"

    fun quoteJump(market: String, symbol: String, rate: Double) = "$market $symbol 시세가 1분 안에 ${pct(rate)} 움직임 (기준 ${pct(Thresholds.JUMP_RATE)})"

    fun quoteCalm(market: String, symbol: String) = "$market $symbol 시세 급변이 10분째 없음"

    fun fillWithoutOrder(orderId: String, executionNo: String) = "체결($orderId #$executionNo) 뒤 30초 안에 주문 상태가 바뀌지 않음"

    fun fillMatched(orderId: String) = "주문 $orderId 의 체결이 주문 상태에 반영됨"

    fun outboxSlow(topic: String, p95: Double) = "$topic 전달 지연 p95 ${sec(p95)} (기준 ${sec(Thresholds.OUTBOX_P95)})"

    fun cdcSlow(topic: String, p95: Double) = "분석 적재 지연 $topic p95 ${sec(p95)} (기준 ${sec(Thresholds.CDC_P95)}, ${Thresholds.CDC_MINUTES}분 연속)"

    fun latencyBack(topic: String) = "$topic 전달 지연이 기준 아래로 돌아옴"
}
