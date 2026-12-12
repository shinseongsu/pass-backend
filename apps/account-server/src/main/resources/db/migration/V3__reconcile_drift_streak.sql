-- 사본 대사 연속 차이 (10단계, 아키텍처 F-7 "사본 대사 3번 연속 차이 알림"). FIXED runs in a row per account; MATCHED resets
-- it, FAILED (broker-virtual could not be read) leaves it. The job publishes how many accounts reached 3 as the gauge
-- pass_account_reconcile_drifting_accounts, and Grafana alerts on it (08 11.4).
ALTER TABLE account.ledger ADD COLUMN drift_streak INT NOT NULL DEFAULT 0;
