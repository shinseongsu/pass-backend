-- 9-f (2026-12-09 7회차): 장 마감 확정 사본 (03 4.1, 9.3) and the end-of-day run record.
-- daily_account_snapshot: one row per account, trade date and revision, added only (never UPDATE/DELETE). Vitess does not
-- take CREATE TRIGGER through vtgate, so the "add only" rule is the code's (DailyStore has no update), not a trigger as in
-- the MySQL schemas (아키텍처 E-2). No cash_d1/d2: virtual accounts settle at once (03 0장).
CREATE TABLE account.daily_account_snapshot (
  user_id                CHAR(36)      NOT NULL,
  account_id             CHAR(36)      NOT NULL,
  trade_date             DATE          NOT NULL,   -- market local date
  revision               INT           NOT NULL,
  market                 VARCHAR(16)   NOT NULL,
  environment            VARCHAR(16)   NOT NULL,
  currency               CHAR(3)       NOT NULL,
  as_of                  DATETIME(6)   NOT NULL,   -- broker-virtual balance time the close is built from
  cash                   DECIMAL(20,4) NULL,       -- orderable cash
  purchase_amount        DECIMAL(20,4) NULL,
  valuation              DECIMAL(20,4) NULL,
  total_assets           DECIMAL(20,4) NULL,
  realized_pnl           DECIMAL(20,4) NULL,       -- derived from yesterday's close (DailyRules), null without it
  realized_pnl_estimated BOOLEAN       NOT NULL,
  unrealized_pnl         DECIMAL(20,4) NULL,
  fx_rate                DECIMAL(20,6) NULL,       -- KRW per unit, non-KRW accounts only
  holdings               JSON          NOT NULL,   -- [{exchange, symbol, quantity, averagePrice, closePrice, valuation, unrealizedPnl}]
  trace_id               VARCHAR(64)   NULL,
  created_at             DATETIME(6)   NOT NULL,
  updated_at             DATETIME(6)   NOT NULL,
  PRIMARY KEY (user_id, account_id, trade_date, revision)
);

ALTER VSCHEMA ON account.daily_account_snapshot ADD VINDEX user_hash(user_id);

-- One end-of-day run per market and trade date (unsharded keyspace: a global row, not a user's).
CREATE TABLE account_meta.eod_run (
  market      VARCHAR(16) NOT NULL,
  trade_date  DATE        NOT NULL,
  status      VARCHAR(16) NOT NULL,   -- RUNNING / DONE / HOLIDAY
  accounts    INT         NOT NULL,
  failed      INT         NOT NULL,
  created_at  DATETIME(6) NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (market, trade_date)
);
