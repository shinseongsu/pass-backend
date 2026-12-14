-- strategy-server (07 A4, 11단계 2026-12-13). Times DATETIME(6) UTC, IDs made by the app (UUID v7).
-- Strategies belong to one user; their orders go only to that user's own virtual account (사용자 결정 2026-12-13, F-8).
-- The three kinds share one table (params holds the per-kind settings, checked by the server).
CREATE TABLE strategy (
  id           CHAR(36)     NOT NULL,
  user_id      CHAR(36)     NOT NULL,
  name         VARCHAR(40)  NOT NULL,
  kind         VARCHAR(16)  NOT NULL,   -- PRICE_CONDITION / REGULAR_BUY / RULE
  environment  VARCHAR(16)  NOT NULL,   -- kr-virtual / us-virtual / crypto-virtual only
  market       VARCHAR(16)  NOT NULL,   -- DOMESTIC / OVERSEAS / CRYPTO
  exchange     VARCHAR(8)   NOT NULL,   -- KRX / NASD / NYSE / AMEX / UPBIT (trade's order format)
  symbol       VARCHAR(32)  NOT NULL,
  params       JSON         NOT NULL,
  enabled      BOOLEAN      NOT NULL,
  state        VARCHAR(16)  NOT NULL,   -- ACTIVE / TRIGGERED / DONE
  stop_reason  VARCHAR(32)  NULL,       -- USER / LIMIT_REACHED / RUNAWAY / OPERATOR / EXPIRED / DONE
  next_run_on  DATE         NULL,       -- REGULAR_BUY: next due date in the market's own date
  version      BIGINT       NOT NULL,
  created_at   DATETIME(6)  NOT NULL,
  updated_at   DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_strategy_user_name (user_id, name),
  KEY ix_strategy_enabled (enabled, market, symbol),
  KEY ix_strategy_created (created_at),
  CONSTRAINT ck_strategy_env CHECK (environment IN ('kr-virtual', 'us-virtual', 'crypto-virtual')),
  CONSTRAINT ck_strategy_kind CHECK (kind IN ('PRICE_CONDITION', 'REGULAR_BUY', 'RULE')),
  CONSTRAINT ck_strategy_state CHECK (state IN ('ACTIVE', 'TRIGGERED', 'DONE'))
);

-- One judgement = one row, also when no order was sent (SKIP). Saved before the order: the row ID makes the clientOrderId
-- of a rule strategy, so the same judgement sent again is the same order at trade. Kept one year (사용자 결정 E-6).
CREATE TABLE signal_log (
  id              CHAR(36)     NOT NULL,
  strategy_id     CHAR(36)     NOT NULL,
  user_id         CHAR(36)     NOT NULL,
  kind            VARCHAR(8)   NOT NULL,   -- BUY / SELL / SKIP
  reason          VARCHAR(32)  NOT NULL,
  inputs          JSON         NOT NULL,   -- quote value, source, indicators. No account or holdings
  quote_at        DATETIME(6)  NULL,
  client_order_id VARCHAR(64)  NULL,
  order_id        CHAR(36)     NULL,
  order_result    VARCHAR(16)  NULL,       -- ACCEPTED / PARTIALLY_FILLED / FILLED / CANCELED / REJECTED / UNKNOWN
  reject_code     VARCHAR(48)  NULL,
  order_version   BIGINT       NOT NULL,   -- last trade.order-event aggregateVersion applied (older events are dropped)
  created_at      DATETIME(6)  NOT NULL,
  updated_at      DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_signal_coid (client_order_id),
  KEY ix_signal_strategy_time (strategy_id, created_at),
  KEY ix_signal_user_time (user_id, created_at),
  KEY ix_signal_order (order_id),
  KEY ix_signal_created (created_at)
);
