-- Reference data owned by instrument-server (03-조회-계좌-종목.md 4.2). Times are UTC unless a column says local.
-- Amounts DECIMAL(20,4). The right answer lives here; Redis, Elasticsearch and Kafka hold copies.

CREATE TABLE instrument (
  instrument_id   BIGINT       NOT NULL,           -- internal ID from id_block, never changes
  market          VARCHAR(16)  NOT NULL,           -- DOMESTIC / OVERSEAS
  exchange        VARCHAR(16)  NOT NULL,           -- KRX / NASD / NYSE / AMEX
  symbol          VARCHAR(32)  NOT NULL,
  std_code        VARCHAR(16)  NULL,               -- ISIN
  name_ko         VARCHAR(128) NOT NULL,
  name_en         VARCHAR(128) NULL,
  instrument_type VARCHAR(16)  NOT NULL,           -- STOCK / ETF / ETN
  currency        CHAR(3)      NOT NULL,
  buy_unit_qty    DECIMAL(20,4) NULL,
  sell_unit_qty   DECIMAL(20,4) NULL,
  listed          BOOLEAN      NOT NULL,
  trading_halted  BOOLEAN      NOT NULL DEFAULT 0,
  delisted_on     DATE         NULL,
  source          VARCHAR(16)  NOT NULL,           -- KIS / KIWOOM / MANUAL / FILE
  content_hash    CHAR(64)     NOT NULL,           -- unchanged content is not written or published again
  version         BIGINT       NOT NULL DEFAULT 0,
  created_at      DATETIME(6)  NOT NULL,
  updated_at      DATETIME(6)  NOT NULL,
  PRIMARY KEY (instrument_id),
  UNIQUE KEY uk_symbol (exchange, symbol),
  KEY ix_market (market, listed)
);

-- Hands out blocks of instrument IDs (BIGINT by design, made by the app, not AUTO_INCREMENT).
CREATE TABLE id_block (
  name       VARCHAR(32) NOT NULL,
  next_value BIGINT      NOT NULL,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  PRIMARY KEY (name)
);
INSERT INTO id_block VALUES ('instrument', 1000, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

CREATE TABLE tick_size_rule (
  rule_id         BIGINT        NOT NULL,
  exchange        VARCHAR(16)   NOT NULL,
  instrument_type VARCHAR(16)   NOT NULL,
  price_from      DECIMAL(20,4) NOT NULL,          -- inclusive
  price_to        DECIMAL(20,4) NULL,              -- exclusive, NULL = no upper end
  tick            DECIMAL(20,4) NOT NULL,
  effective_from  DATE          NOT NULL,
  effective_to    DATE          NULL,
  source          VARCHAR(16)   NOT NULL,          -- SEED / MANUAL / KIS_CHECKED
  version         BIGINT        NOT NULL DEFAULT 0,
  created_at      DATETIME(6)   NOT NULL,
  updated_at      DATETIME(6)   NOT NULL,
  PRIMARY KEY (rule_id),
  KEY ix_tick_lookup (exchange, instrument_type, effective_from)
);

CREATE TABLE price_limit_rule (
  rule_id        BIGINT        NOT NULL,
  exchange       VARCHAR(16)   NOT NULL,
  kind           VARCHAR(16)   NOT NULL,           -- PERCENT_OF_BASE / NONE
  rate           DECIMAL(20,4) NULL,
  effective_from DATE          NOT NULL,
  effective_to   DATE          NULL,
  version        BIGINT        NOT NULL DEFAULT 0,
  created_at     DATETIME(6)   NOT NULL,
  updated_at     DATETIME(6)   NOT NULL,
  PRIMARY KEY (rule_id)
);

CREATE TABLE daily_price_limit (
  instrument_id BIGINT        NOT NULL,
  trade_date    DATE          NOT NULL,
  upper_price   DECIMAL(20,4) NULL,
  lower_price   DECIMAL(20,4) NULL,
  tick          DECIMAL(20,4) NULL,
  currency      CHAR(3)       NOT NULL,
  created_at    DATETIME(6)   NOT NULL,
  updated_at    DATETIME(6)   NOT NULL,
  PRIMARY KEY (instrument_id, trade_date)
);

CREATE TABLE trading_day (
  market         VARCHAR(16) NOT NULL,             -- DOMESTIC / US, local date
  trade_date     DATE        NOT NULL,
  business_day   BOOLEAN     NOT NULL,
  trading_day    BOOLEAN     NOT NULL,
  open_day       BOOLEAN     NOT NULL,
  settlement_day BOOLEAN     NOT NULL,
  early_close    BOOLEAN     NOT NULL DEFAULT 0,
  source         VARCHAR(16) NOT NULL,             -- WEEKDAY (generated: weekends only) / MANUAL / KIS
  version        BIGINT      NOT NULL DEFAULT 0,
  created_at     DATETIME(6) NOT NULL,
  updated_at     DATETIME(6) NOT NULL,
  PRIMARY KEY (market, trade_date)
);

CREATE TABLE session_template (
  market          VARCHAR(16) NOT NULL,
  session         VARCHAR(24) NOT NULL,
  time_zone       VARCHAR(32) NOT NULL,
  local_start     TIME        NOT NULL,
  local_end       TIME        NOT NULL,
  early_close_end TIME        NULL,
  effective_from  DATE        NOT NULL,
  created_at      DATETIME(6) NOT NULL,
  updated_at      DATETIME(6) NOT NULL,
  PRIMARY KEY (market, session, effective_from)
);

CREATE TABLE trading_session (
  market     VARCHAR(16) NOT NULL,
  trade_date DATE        NOT NULL,
  session    VARCHAR(24) NOT NULL,
  opens_at   DATETIME(6) NOT NULL,
  closes_at  DATETIME(6) NOT NULL,
  dst        BOOLEAN     NOT NULL,
  version    BIGINT      NOT NULL DEFAULT 0,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  PRIMARY KEY (market, trade_date, session)
);

CREATE TABLE fx_rate (
  pair        CHAR(6)       NOT NULL,
  rate_date   DATE          NOT NULL,
  kind        VARCHAR(16)   NOT NULL,              -- DAILY_CLOSE / INTRADAY
  rate        DECIMAL(20,4) NOT NULL,
  source      VARCHAR(16)   NOT NULL,
  observed_at DATETIME(6)   NOT NULL,
  version     BIGINT        NOT NULL DEFAULT 0,
  created_at  DATETIME(6)   NOT NULL,
  updated_at  DATETIME(6)   NOT NULL,
  PRIMARY KEY (pair, rate_date, kind)
);

CREATE TABLE load_run (
  run_id     CHAR(36)    NOT NULL,
  trade_date DATE        NOT NULL,
  market     VARCHAR(16) NOT NULL,
  step       VARCHAR(32) NOT NULL,
  result     VARCHAR(16) NOT NULL,                 -- OK / SKIPPED / FAILED
  counts     JSON        NULL,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  PRIMARY KEY (run_id, step)
);

-- Standard outbox (01-공통-인프라.md 4.4). Copy into the server's own migrations; do not change the columns:
-- Debezium's Outbox Event Router routes by `topic` and keys messages by `aggregate_id`.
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
