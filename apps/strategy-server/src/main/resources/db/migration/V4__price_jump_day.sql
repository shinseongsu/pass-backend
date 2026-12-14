-- 권리락일 처리 (07 A7 "권리락일", 17단계 2026-12-14): the first day of new prices after a split or reverse split, from
-- `corporate-action.schedule` (priceJumpExpected = true). On that day rule strategies of the symbol rest and drop their
-- bars; price conditions made before that day are finished (stop_reason CORPORATE_ACTION) because their prices are old.
-- Market information only: no user, account or holding. version = the event's aggregateVersion (older events are dropped).
CREATE TABLE price_jump_day (
  action_id    CHAR(36)     NOT NULL,
  market       VARCHAR(16)  NOT NULL,   -- DOMESTIC / OVERSEAS
  symbol       VARCHAR(32)  NOT NULL,
  action_type  VARCHAR(24)  NOT NULL,   -- SPLIT / REVERSE_SPLIT / CASH_DIVIDEND
  jump_on      DATE         NOT NULL,   -- splits: effectiveDate (else exDate); dividends: exDate (the market's own date)
  canceled     BOOLEAN      NOT NULL,   -- the filing was withdrawn (status CANCELED)
  version      BIGINT       NOT NULL,
  settled_at   DATETIME(6)  NULL,       -- when the old price conditions of the symbol were finished
  created_at   DATETIME(6)  NOT NULL,
  updated_at   DATETIME(6)  NOT NULL,
  PRIMARY KEY (action_id),
  KEY ix_price_jump_day (jump_on, market, symbol)
);
