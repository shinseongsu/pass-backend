-- 계좌 초기화 (결정 B4, 03 4.1·09 4.2-1). broker-virtual closes the old account (`RESET`) and opens the next round; the copy
-- follows `broker.account.reset`. The old round's rows stay (history); reads, the reconcile job and the day close skip it.
--  generation:   회차 from broker-virtual (1 for the first account of user + market).
--  opened_at:    when this round opened (broker-virtual `openedAt`); NULL for rows copied before this column.
--  close_reason: RESET once the account was replaced; NULL while it is the user's account for the market.
ALTER TABLE account.ledger
  ADD COLUMN generation   INT         NOT NULL DEFAULT 1,
  ADD COLUMN opened_at    DATETIME(6) NULL,
  ADD COLUMN close_reason VARCHAR(16) NULL;
