-- 원장 대사 (09 9장, 8-e). Once a day per market, every open account's balances are compared with the sum of its ledger
-- lines. A mismatch is never fixed automatically: the account's new orders stop (order_hold) and the run is recorded.
ALTER TABLE virtual_account ADD COLUMN order_hold VARCHAR(32) NULL;  -- LEDGER_MISMATCH; cleared by an operator (12단계)

CREATE TABLE ledger_check (
  id          CHAR(36)    NOT NULL,
  account_id  CHAR(36)    NOT NULL,
  market      VARCHAR(16) NOT NULL,
  result      VARCHAR(16) NOT NULL,          -- MATCH, MISMATCH
  detail      JSON        NOT NULL,          -- which totals differ (amounts only, no personal data)
  checked_at  DATETIME(6) NOT NULL,
  created_at  DATETIME(6) NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_ledger_check_account (account_id, checked_at),
  KEY ix_ledger_check_result (result, checked_at)
);
