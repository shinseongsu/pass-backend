-- 계좌 초기화 준비 (결정 B4, 2026-12-10, 09 4.2-1). The reset itself is not built yet (남은작업 3장); these columns let a
-- closed account say why it closed and which round (회차) it was, so a reset can close the old account and open a new one
-- while the old round stays readable.
--  close_reason: WITHDRAWN (탈퇴) or RESET (초기화). NULL while OPEN. Existing CLOSED rows came only from withdrawal.
--  generation:   회차, 1 for the first account of (user, market), +1 per reset.
--  previous_account_id: the account this one replaced by a reset (NULL for the first).
ALTER TABLE virtual_account
  ADD COLUMN close_reason        VARCHAR(16) NULL AFTER closed_at,
  ADD COLUMN generation          INT         NOT NULL DEFAULT 1 AFTER close_reason,
  ADD COLUMN previous_account_id CHAR(36)    NULL AFTER generation;

UPDATE virtual_account SET close_reason = 'WITHDRAWN' WHERE status = 'CLOSED' AND close_reason IS NULL;

-- "하루 1번" per (user, market): the reset will look up the newest account of the pair and its opened_at local date.
CREATE INDEX ix_virtual_account_generation ON virtual_account (user_id, market, generation);
