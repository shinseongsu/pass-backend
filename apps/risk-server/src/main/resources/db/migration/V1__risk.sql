-- risk schema (05-매매-주문-한도.md 4-2). 8-c: limits, kill switch, daily usage, reservations, decisions, outbox.
-- account_snapshot and risk_observation (checks 11~13, automatic kill switch) come with those checks later.
-- Amounts DECIMAL(20,4), times UTC DATETIME(6). IDs are UUID v7 made by the app.

-- Operator and per-user overrides (scope GLOBAL, MARKET:<market>, USER:<userId>). Defaults are settings (pass.risk.default-limits,
-- 임시값 until the owner decides, 05 14장 8번). Written by the admin API in stage 12; read on every check.
CREATE TABLE risk_limit (
  id          CHAR(36)      NOT NULL,
  scope       VARCHAR(64)   NOT NULL,
  limit_key   VARCHAR(40)   NOT NULL,
  limit_value DECIMAL(20,4) NOT NULL,
  currency    CHAR(3)       NULL,
  enabled     BOOLEAN       NOT NULL,
  version     BIGINT        NOT NULL DEFAULT 0,
  created_at  DATETIME(6)   NOT NULL,
  updated_at  DATETIME(6)   NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_scope_key (scope, limit_key)
);

CREATE TABLE kill_switch (                 -- one row per scope; the truth (05 6-9)
  scope        VARCHAR(20)  NOT NULL,      -- GLOBAL, STRATEGIES
  state        VARCHAR(3)   NOT NULL,      -- ON, OFF
  trigger_kind VARCHAR(30)  NOT NULL,
  reason       VARCHAR(200) NOT NULL,
  version      BIGINT       NOT NULL,
  changed_at   DATETIME(6)  NOT NULL,
  created_at   DATETIME(6)  NOT NULL,
  updated_at   DATETIME(6)  NOT NULL,
  PRIMARY KEY (scope)
);

CREATE TABLE kill_switch_history (         -- insert only
  id           CHAR(36)     NOT NULL,
  scope        VARCHAR(20)  NOT NULL,
  state        VARCHAR(3)   NOT NULL,
  trigger_kind VARCHAR(30)  NOT NULL,
  reason       VARCHAR(200) NOT NULL,
  version      BIGINT       NOT NULL,
  trace_id     VARCHAR(64)  NULL,
  created_at   DATETIME(6)  NOT NULL,
  updated_at   DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  KEY ix_kill_switch_history_scope (scope, version)
);

INSERT INTO kill_switch (scope, state, trigger_kind, reason, version, changed_at, created_at, updated_at) VALUES
  ('GLOBAL', 'OFF', 'MANUAL', 'initial', 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
  ('STRATEGIES', 'OFF', 'MANUAL', 'initial', 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

CREATE TABLE daily_usage (                 -- per account, market trade date and scope; locked by every check (05 6-8)
  account_id          CHAR(36)      NOT NULL,
  trade_date          DATE          NOT NULL,
  scope               VARCHAR(64)   NOT NULL,  -- ALL or STRATEGY:<name>
  user_id             CHAR(36)      NOT NULL,
  order_count         INT           NOT NULL DEFAULT 0,
  reserved_amount_krw DECIMAL(20,4) NOT NULL DEFAULT 0,  -- buys not yet filled or released
  filled_amount_krw   DECIMAL(20,4) NOT NULL DEFAULT 0,  -- buys filled
  version             BIGINT        NOT NULL DEFAULT 0,
  created_at          DATETIME(6)   NOT NULL,
  updated_at          DATETIME(6)   NOT NULL,
  PRIMARY KEY (account_id, trade_date, scope),
  KEY ix_daily_usage_user (user_id, trade_date)
);

CREATE TABLE limit_reservation (
  order_id           CHAR(36)      NOT NULL,     -- one reservation per order
  user_id            CHAR(36)      NOT NULL,
  account_id         CHAR(36)      NOT NULL,
  trade_date         DATE          NOT NULL,
  scopes             VARCHAR(200)  NOT NULL,     -- daily_usage scopes counted, comma separated
  symbol             VARCHAR(20)   NOT NULL,
  side               VARCHAR(4)    NOT NULL,
  amount_krw         DECIMAL(20,4) NOT NULL,     -- reserved amount (KRW)
  quantity           DECIMAL(20,4) NOT NULL,
  filled_quantity    DECIMAL(20,4) NOT NULL DEFAULT 0,
  filled_amount_krw  DECIMAL(20,4) NOT NULL DEFAULT 0,
  fx_rate            DECIMAL(20,8) NULL,
  status             VARCHAR(20)   NOT NULL,     -- ACTIVE, CONFIRMED, RELEASED, PARTIAL_RELEASED
  last_order_version BIGINT        NOT NULL DEFAULT 0,
  created_at         DATETIME(6)   NOT NULL,
  updated_at         DATETIME(6)   NOT NULL,
  PRIMARY KEY (order_id),
  KEY ix_reservation_account_status (account_id, status),
  KEY ix_reservation_date_status (trade_date, status)
);

CREATE TABLE risk_check (                  -- every decision, insert only
  id          CHAR(36)    NOT NULL,
  order_id    CHAR(36)    NOT NULL,
  user_id     CHAR(36)    NOT NULL,
  decision    VARCHAR(10) NOT NULL,
  reject_code VARCHAR(40) NULL,
  amount_krw  DECIMAL(20,4) NULL,
  inputs      JSON        NOT NULL,          -- quote price and times, limits used (never shown to the user)
  trace_id    VARCHAR(64) NULL,
  created_at  DATETIME(6) NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_risk_check_order (order_id, created_at)
);

-- Standard outbox and processed_event (01-공통-인프라.md 4.4).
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

CREATE TABLE processed_event (
  consumer_group    VARCHAR(100) NOT NULL,
  event_id          CHAR(36)     NOT NULL,
  event_type        VARCHAR(128) NOT NULL,
  topic             VARCHAR(128) NOT NULL,
  partition_no      INT          NOT NULL,
  offset_no         BIGINT       NOT NULL,
  aggregate_id      VARCHAR(64)  NOT NULL,
  aggregate_version BIGINT       NOT NULL,
  created_at        DATETIME(6)  NOT NULL,
  updated_at        DATETIME(6)  NOT NULL,
  PRIMARY KEY (consumer_group, event_id),
  KEY idx_processed_event_created_at (created_at)
);
