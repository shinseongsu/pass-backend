-- 백테스트 (07 A15-6, 18단계 2026-12-13). One run of one strategy over past bars, the user's own (others get 404).
-- params is the setting as run, so the result still matches after the strategy changes or is deleted.
CREATE TABLE backtest (
  id            CHAR(36)     NOT NULL,
  user_id       CHAR(36)     NOT NULL,
  strategy_id   CHAR(36)     NULL,       -- a saved strategy; NULL for a draft run before creating it
  strategy_name VARCHAR(40)  NULL,
  kind          VARCHAR(16)  NOT NULL,   -- PRICE_CONDITION / REGULAR_BUY / RULE
  market        VARCHAR(16)  NOT NULL,   -- DOMESTIC / OVERSEAS / CRYPTO
  exchange      VARCHAR(8)   NOT NULL,
  symbol        VARCHAR(32)  NOT NULL,
  params        JSON         NOT NULL,
  bar_interval  VARCHAR(4)   NOT NULL,   -- 1d / 1m
  from_date     DATE         NOT NULL,
  to_date       DATE         NOT NULL,
  status        VARCHAR(12)  NOT NULL,   -- QUEUED / RUNNING / DONE / FAILED
  error_code    VARCHAR(32)  NULL,       -- NO_BARS / BARS_UNAVAILABLE / TERMS_UNAVAILABLE / INTERRUPTED / INTERNAL_ERROR
  result        JSON         NULL,
  finished_at   DATETIME(6)  NULL,
  created_at    DATETIME(6)  NOT NULL,
  updated_at    DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  KEY ix_backtest_user_time (user_id, created_at),
  KEY ix_backtest_status (status),
  CONSTRAINT ck_backtest_interval CHECK (bar_interval IN ('1d', '1m')),
  CONSTRAINT ck_backtest_status CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED'))
);
