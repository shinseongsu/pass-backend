-- 9-d (2026-12-09 7회차): checks 11·12 (05 6-7). account-server's risk-snapshot (03 6.3) converted to KRW, one row per account,
-- replaced when risk asks account again (at most once a minute per account, during a check). Not an audit table.
CREATE TABLE account_snapshot (
  account_id       CHAR(36)      NOT NULL,
  user_id          CHAR(36)      NOT NULL,
  total_asset_krw  DECIMAL(20,4) NOT NULL,
  daily_pnl_krw    DECIMAL(20,4) NULL,       -- null: account had no base to measure the day from
  positions        JSON          NOT NULL,   -- {"<symbol>": "<value KRW>"}
  stale            BOOLEAN       NOT NULL,   -- account said its copy could not follow broker-virtual
  as_of            DATETIME(6)   NOT NULL,   -- when account answered
  created_at       DATETIME(6)   NOT NULL,
  updated_at       DATETIME(6)   NOT NULL,
  PRIMARY KEY (account_id)
);
