-- 권리 일정 (07 D5, 16단계). One row per action; version = the event aggregateVersion.
CREATE TABLE corporate_action (
  id               CHAR(36)       NOT NULL,
  market           VARCHAR(16)    NOT NULL,
  symbol           VARCHAR(16)    NOT NULL,
  action_type      VARCHAR(24)    NOT NULL,            -- CASH_DIVIDEND, SPLIT, REVERSE_SPLIT
  source           VARCHAR(16)    NOT NULL,            -- DART, EDGAR
  source_api_id    VARCHAR(32)    NOT NULL,
  source_doc_key   VARCHAR(64)    NULL,                -- DART rcept_no, EDGAR accessionNumber
  source_key       VARCHAR(128)   NOT NULL,
  title            VARCHAR(200)   NULL,
  record_date      DATE           NULL,
  ex_date          DATE           NULL,
  ex_date_source   VARCHAR(24)    NULL,                -- SOURCE, CALCULATED, CALCULATED_WEEKDAYS
  effective_date   DATE           NULL,
  pay_date         DATE           NULL,
  trading_halt     VARCHAR(64)    NULL,
  ratio_from       DECIMAL(20,10) NULL,
  ratio_to         DECIMAL(20,10) NULL,
  cash_per_share   DECIMAL(20,4)  NULL,
  currency         VARCHAR(3)     NULL,
  confirmed        BOOLEAN        NOT NULL DEFAULT FALSE,
  held             BOOLEAN        NOT NULL DEFAULT FALSE,
  hold_reason      VARCHAR(200)   NULL,
  status           VARCHAR(16)    NOT NULL,            -- SCHEDULED, ENTITLED, PAID, ADJUSTED, CANCELED
  accounts         INT            NOT NULL DEFAULT 0,  -- accounts reached by the last step
  last_error       VARCHAR(64)    NULL,
  raw              JSON           NOT NULL,
  version          BIGINT         NOT NULL DEFAULT 1,
  created_at       DATETIME(6)    NOT NULL,
  updated_at       DATETIME(6)    NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_ca_source (source, source_key),
  KEY ix_ca_symbol (market, symbol, ex_date),
  KEY ix_ca_status (status, ex_date)
);

-- 수집 기록 (07 D11): one row per source per run.
CREATE TABLE collect_run (
  id          CHAR(36)    NOT NULL,
  source      VARCHAR(16) NOT NULL,
  started_at  DATETIME(6) NOT NULL,
  finished_at DATETIME(6) NOT NULL,
  result      VARCHAR(16) NOT NULL,                    -- OK, SKIPPED, FAILED
  fetched     INT         NOT NULL,
  upserted    INT         NOT NULL,
  error_code  VARCHAR(32) NULL,
  created_at  DATETIME(6) NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_collect_run_source (source, started_at)
);

-- Standard outbox (01-공통-인프라.md 4.4).
CREATE TABLE outbox (
  id                 CHAR(36)     NOT NULL,
  aggregate_type     VARCHAR(64)  NOT NULL,
  aggregate_id       VARCHAR(64)  NOT NULL,
  topic              VARCHAR(128) NOT NULL,
  type               VARCHAR(128) NOT NULL,
  payload            JSON         NOT NULL,
  trace_id           CHAR(32)     NULL,
  tracingspancontext VARCHAR(512) NULL,
  created_at         DATETIME(6)  NOT NULL,
  updated_at         DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  KEY idx_outbox_created_at (created_at)
);
