-- Sample table shaped like broker_virtual.cash_balance (09-회원-가상계좌.md 4.2), used only to prove the stack.
CREATE TABLE sample_balance (
  account_id CHAR(36)      NOT NULL,
  owner_id   CHAR(36)      NOT NULL,
  total      DECIMAL(20,4) NOT NULL,
  reserved   DECIMAL(20,4) NOT NULL,
  version    BIGINT        NOT NULL DEFAULT 0,
  created_at DATETIME(6)   NOT NULL,
  updated_at DATETIME(6)   NOT NULL,
  PRIMARY KEY (account_id),
  KEY ix_sample_balance_owner (owner_id),
  CONSTRAINT ck_sample_balance CHECK (reserved >= 0 AND total >= reserved)
);
