-- 가짜 사본 줄 정리 (결정 C3, 보안 L-30, 03 13-3 COPY 전환 조건 ⑤). An open copy line older than `orphan-after` is asked
-- about one by one at broker-virtual; `checked_at` = when that was last done, so each sweep takes the lines asked about
-- longest ago first (a long-resting real order does not keep the same lines at the front forever).
ALTER TABLE account.order_copy ADD COLUMN checked_at DATETIME(6) NULL;
