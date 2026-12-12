-- trade schema (05-매매-주문-한도.md 4-1), virtual accounts first (8-d). Amounts DECIMAL(20,4), times UTC DATETIME(6).
-- Not yet: unmatched_execution (broker-virtual always sends orderId), broker_switch_offer (키움 전환), reservation_order (해외
-- 예약 주문), reconciliation_* (증권사 대사). They come with those features.

CREATE TABLE orders (
  id                CHAR(36)      NOT NULL,              -- UUID v7, order ID (= broker-virtual order ID)
  client_order_id   VARCHAR(64)   NOT NULL,              -- made by the screen; unique per user
  request_hash      CHAR(64)      NOT NULL,              -- SHA-256 of the order fields (same key, other content = 409)
  kind              VARCHAR(10)   NOT NULL,              -- NEW (CANCEL·AMEND rows: not in the first version, 05 6-5)
  parent_order_id   CHAR(36)      NULL,
  user_id           CHAR(36)      NOT NULL,
  account_id        CHAR(36)      NOT NULL,
  environment       VARCHAR(16)   NOT NULL,              -- kr-virtual, us-virtual only
  market            VARCHAR(10)   NOT NULL,              -- DOMESTIC, OVERSEAS
  broker            VARCHAR(10)   NOT NULL,              -- VIRTUAL
  symbol            VARCHAR(20)   NOT NULL,
  exchange_code     VARCHAR(10)   NOT NULL,              -- KRX, NASD, NYSE, AMEX
  side              VARCHAR(4)    NOT NULL,
  order_type        VARCHAR(10)   NOT NULL,              -- LIMIT, MARKET
  quantity          DECIMAL(20,4) NOT NULL,
  price             DECIMAL(20,4) NULL,                  -- NULL for MARKET
  currency          CHAR(3)       NOT NULL,
  status            VARCHAR(20)   NOT NULL,
  reject_kind       VARCHAR(20)   NULL,
  reject_code       VARCHAR(40)   NULL,
  close_reason      VARCHAR(20)   NULL,                  -- USER_CANCEL, ACCOUNT_CLOSED, EXPIRED
  filled_quantity   DECIMAL(20,4) NOT NULL DEFAULT 0,
  avg_fill_price    DECIMAL(20,4) NULL,
  broker_order_no   VARCHAR(64)   NULL,                  -- broker-virtual: the order ID itself
  send_attempts     INT           NOT NULL DEFAULT 0,    -- at most 2 (05 6-3 NOT_SENT once more)
  ever_unknown      BOOLEAN       NOT NULL DEFAULT FALSE,
  source            VARCHAR(64)   NOT NULL,              -- manual, strategy:<name>
  trace_id          VARCHAR(64)   NULL,
  version           BIGINT        NOT NULL,              -- +1 per order_event row = aggregateVersion
  sending_at        DATETIME(6)   NULL,
  created_at        DATETIME(6)   NOT NULL,
  updated_at        DATETIME(6)   NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_client_order (user_id, client_order_id),
  KEY ix_status_updated (status, updated_at),
  KEY ix_account_date (account_id, created_at),
  KEY ix_user_date (user_id, created_at)
);

CREATE TABLE order_event (            -- insert only: every state change and notice, one row per version
  id          CHAR(36)    NOT NULL,   -- = Kafka eventId
  order_id    CHAR(36)    NOT NULL,
  version     BIGINT      NOT NULL,
  event_type  VARCHAR(60) NOT NULL,
  from_status VARCHAR(20) NULL,
  to_status   VARCHAR(20) NOT NULL,
  cause       VARCHAR(40) NOT NULL,   -- API, BROKER_RESPONSE, EXECUTION, RECOVERY, CONFIRM, MANUAL
  detail      JSON        NOT NULL,
  trace_id    VARCHAR(64) NULL,
  created_at  DATETIME(6) NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_order_version (order_id, version)
);

CREATE TABLE order_fill (
  id           CHAR(36)      NOT NULL,
  order_id     CHAR(36)      NOT NULL,
  execution_no VARCHAR(80)   NOT NULL,
  quantity     DECIMAL(20,4) NOT NULL,
  price        DECIMAL(20,4) NOT NULL,
  currency     CHAR(3)       NOT NULL,
  executed_at  DATETIME(6)   NOT NULL,
  origin       VARCHAR(10)   NOT NULL,   -- REALTIME, BACKFILL, RECONCILE
  created_at   DATETIME(6)   NOT NULL,
  updated_at   DATETIME(6)   NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_order_execution (order_id, execution_no)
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
