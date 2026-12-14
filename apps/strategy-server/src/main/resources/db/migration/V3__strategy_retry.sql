-- 아키텍처 T-1 (사용자 결정 2026-12-13): a price condition refused for a passing reason tries again at the next session
-- with a new clientOrderId per attempt (co-<id>-<n>). attempt = failed attempts so far; retry_on = the market day from which
-- it may fire again; last_reject_code = why the last attempt did not go through (shown to the user).
ALTER TABLE strategy
  ADD COLUMN attempt INT NOT NULL DEFAULT 0,
  ADD COLUMN retry_on DATE NULL,
  ADD COLUMN last_reject_code VARCHAR(48) NULL;
