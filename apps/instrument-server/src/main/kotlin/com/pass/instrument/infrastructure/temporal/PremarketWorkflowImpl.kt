package com.pass.instrument.infrastructure.temporal

import io.temporal.activity.ActivityOptions
import io.temporal.common.RetryOptions
import io.temporal.failure.ActivityFailure
import io.temporal.workflow.Workflow
import java.time.Duration

/**
 * Runs the steps of 03 9.1 in order. Steps owned by servers that do not exist yet are recorded as NOT_BUILT instead of
 * being faked, so the result shows exactly what was prepared. Deterministic: no clock or I/O outside activities.
 */
class PremarketWorkflowImpl : PremarketWorkflow {
    private val retry = RetryOptions.newBuilder().setInitialInterval(Duration.ofSeconds(2)).setMaximumAttempts(5).build()
    private val activities = Workflow.newActivityStub(PremarketActivities::class.java,
        ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofMinutes(2)).setRetryOptions(retry).build())

    override fun prepare(input: PremarketInput): PremarketResult {
        val date = input.tradeDate.ifBlank { activities.today(input.market) }
        val steps = mutableListOf<PremarketStep>()
        fun record(step: Int, name: String, status: String, detail: String? = null) = steps.add(PremarketStep(step, name, status, detail))
        val day = try {
            activities.checkDay(input.market, date, input.traceId)
        } catch (_: ActivityFailure) {
            // 03 9.1 step 1: retried and still failing → "달력 없음"; risk keeps refusing orders without a calendar.
            record(1, "거래일 확인", "FAILED", "CALENDAR_UNAVAILABLE")
            return PremarketResult(input.market, date, false, steps)
        }
        record(1, "거래일 확인", "DONE", if (day.calendarFound) null else "CALENDAR_GENERATED")
        if (!day.tradingDay) {
            record(2, "휴장 알림", "NOT_BUILT", "HOLIDAY; notification-server (10단계)")
            return PremarketResult(input.market, date, false, steps)
        }
        record(3, "세션 계산", "DONE", "sessions=${day.sessions}")
        record(4, "종목 정보 불러오기", "NOT_BUILT", "자동 출처 없음: 파일·수동 입력만 (03 13-2)")
        record(5, "상·하한가·호가 단위 확인", "NOT_BUILT", "보유·관심 종목 목록이 아직 없음 (account 9단계)")
        record(6, "환율 갱신", "NOT_BUILT", "자동 환율 출처 없음: 수동 입력만")
        try {
            record(7, "검색 색인 갱신", "DONE", "count=${activities.refreshSearch(input.traceId)}")
        } catch (_: ActivityFailure) {
            record(7, "검색 색인 갱신", "FAILED", "SEARCH_UNAVAILABLE; MySQL 대체 검색으로 계속")
        }
        record(8, "증권사 연결·토큰 확인", "NOT_BUILT", "broker 워커 (06 9장)")
        record(9, "하루 한도 집계 초기화", "NOT_BUILT", "risk-server (8단계)")
        record(10, "관심 종목 미리 구독", "NOT_BUILT", "account watchlist (9단계), market prep 구독 API")
        record(11, "계좌 시작 대사", "NOT_BUILT", "account (9단계)")
        record(12, "준비 완료 알림", "NOT_BUILT", "notification-server (10단계)")
        Workflow.getLogger(PremarketWorkflowImpl::class.java).info("premarket.prepared market={} date={}", input.market, date)
        return PremarketResult(input.market, date, true, steps)
    }
}
