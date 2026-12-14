package com.pass.admin.domain

/**
 * The operator actions admin-server carries out (02 6.3 표). [otp]: the operator must type the OTP again (09 16장 위험 조작).
 * Turning the kill switch on is deliberately without OTP: stopping orders must never be slow.
 */
enum class AdminAction(val targetServer: String, val targetType: String, val otp: Boolean) {
    KILL_SWITCH_ON("risk-server", "KILL_SWITCH", false),
    KILL_SWITCH_OFF("risk-server", "KILL_SWITCH", true),
    RISK_LIMIT_UPDATE("risk-server", "LIMIT", true),
    ORDER_RECHECK("trade-server", "ORDER", false),
    LEDGER_CHECK_RUN("broker-virtual-server", "LEDGER", false),
    LEDGER_HOLD_RELEASE("broker-virtual-server", "LEDGER", true),
    INSTRUMENT_RELOAD("instrument-server", "INSTRUMENT", false),
    // 07 A6 관리자 (11단계): turning a user's strategy off lowers risk, so a reason is enough (like the kill switch on).
    STRATEGY_DISABLE("strategy-server", "STRATEGY", false),
    // 07 D7 (16단계): confirming parsed values lets money and shares move in users' accounts → OTP. Holding stops that, and
    // "지금 수집하고 반영" only does what the schedule does: a reason is enough.
    CORPORATE_ACTION_CONFIRM("corporate-action-server", "CORPORATE_ACTION", true),
    CORPORATE_ACTION_HOLD("corporate-action-server", "CORPORATE_ACTION", false),
    CORPORATE_ACTION_RUN("corporate-action-server", "CORPORATE_ACTION", false),
    // 07 C6 (17단계): "지금 수집" and "다시 색인" only read public filings and rebuild copies: a reason is enough.
    INSIGHT_RUN("insight-server", "INSIGHT_SOURCE", false),
    INSIGHT_REINDEX("insight-server", "INSIGHT_INDEX", false),
}

/** REQUESTED·COMPLETED: the two lines of an action. READ: the one line of a customer lookup (02 6.3.1 — nothing changes, no gap). */
enum class AuditPhase { REQUESTED, COMPLETED, READ }

enum class AuditResult { REQUESTED, SUCCEEDED, FAILED, REJECTED, UNKNOWN }
