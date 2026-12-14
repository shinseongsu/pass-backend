-- 16단계, 아키텍처 F-11 (09 4.2-2): dividends and splits reach the virtual ledger through corporate-action-server.
-- A ledger line of a corporate action names it; the same action can never write the same kind of line twice in one account.
ALTER TABLE ledger_entry
  ADD COLUMN action_id CHAR(36) NULL AFTER fill_id,
  ADD UNIQUE KEY uk_ledger_action (action_id, account_id, entry_type),
  ADD KEY ix_ledger_symbol_time (symbol, occurred_at);

-- One account's share of one action: the idempotency key (action_id, account_id). Entitlement (quantity, gross, tax, net) is
-- fixed when the row is made; PAY only moves the money. Kept, never deleted (it is the account's history of rights).
CREATE TABLE corporate_action_entry (
  action_id           CHAR(36)      NOT NULL,
  account_id          CHAR(36)      NOT NULL,
  user_id             CHAR(36)      NOT NULL,
  market              VARCHAR(16)   NOT NULL,
  symbol              VARCHAR(16)   NOT NULL,
  exchange            VARCHAR(8)    NULL,
  action_type         VARCHAR(24)   NOT NULL,            -- CASH_DIVIDEND, SPLIT, REVERSE_SPLIT
  status              VARCHAR(16)   NOT NULL,            -- ENTITLED, PAID, ADJUSTED, SKIPPED
  skip_reason         VARCHAR(32)   NULL,                -- ACCOUNT_CLOSED
  currency            VARCHAR(3)    NOT NULL,
  quantity_before     DECIMAL(20,4) NOT NULL,            -- 권리락 전 보유(배당) / 반영 직전 보유(분할)
  quantity_after      DECIMAL(20,4) NULL,
  cash_per_share      DECIMAL(20,4) NULL,
  gross_amount        DECIMAL(20,4) NULL,
  tax_amount          DECIMAL(20,4) NULL,
  net_amount          DECIMAL(20,4) NULL,
  fraction_cash       DECIMAL(20,4) NULL,
  average_price_after DECIMAL(20,4) NULL,
  pay_date            DATE          NULL,
  paid_at             DATETIME(6)   NULL,
  version             BIGINT        NOT NULL DEFAULT 0,
  created_at          DATETIME(6)   NOT NULL,
  updated_at          DATETIME(6)   NOT NULL,
  PRIMARY KEY (action_id, account_id),
  KEY ix_ca_entry_account (account_id, created_at)
);
