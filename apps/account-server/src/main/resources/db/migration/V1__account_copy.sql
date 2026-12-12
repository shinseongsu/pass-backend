-- account-server per-user copy (03 4.1, 9단계, 2026-12-09). Runs through vtgate:
--   * Flyway's own history table lives in the unsharded keyspace `account_meta` (Flyway's default schema). A sharded
--     keyspace refuses any table missing from its VSchema, Flyway's table included (00 9장).
--   * Copy tables live in the sharded keyspace `account`, all routed by the owner: vindex `user_hash` = xxhash(user_id).
--     One user's accounts, orders and fills sit on one shard, so every screen query and every event update is a
--     single-shard statement (03 4.1 "왜 user_id인가").
-- No AUTO_INCREMENT, no foreign keys (Vitess), money and quantities DECIMAL(20,4), times DATETIME(6) UTC.

CREATE TABLE account.ledger (
  user_id            CHAR(36)      NOT NULL,
  account_id         CHAR(36)      NOT NULL,
  market             VARCHAR(16)   NOT NULL,   -- DOMESTIC / OVERSEAS
  broker             VARCHAR(16)   NOT NULL,   -- VIRTUAL
  environment        VARCHAR(16)   NOT NULL,   -- kr-virtual / us-virtual
  currency           CHAR(3)       NOT NULL,
  status             VARCHAR(16)   NOT NULL,   -- ACTIVE / STALE
  snapshot_at        DATETIME(6)   NULL,       -- broker-virtual's asOf of the copy now held
  last_event_at      DATETIME(6)   NULL,       -- last order or fill event applied
  last_reconciled_at DATETIME(6)   NULL,
  version            BIGINT        NOT NULL DEFAULT 0,
  created_at         DATETIME(6)   NOT NULL,
  updated_at         DATETIME(6)   NOT NULL,
  PRIMARY KEY (user_id, account_id),
  KEY ix_ledger_account (account_id),
  KEY ix_ledger_work (status, last_event_at)
);

-- broker-virtual balance answers (the copy's base). Append only; the newest one per account is the copy.
CREATE TABLE account.balance_snapshot (
  user_id         CHAR(36)      NOT NULL,
  account_id      CHAR(36)      NOT NULL,
  snapshot_id     CHAR(36)      NOT NULL,
  as_of           DATETIME(6)   NOT NULL,
  currency        CHAR(3)       NOT NULL,
  valuation       DECIMAL(20,4) NULL,
  purchase_amount DECIMAL(20,4) NULL,
  profit          DECIMAL(20,4) NULL,
  cash            DECIMAL(20,4) NULL,        -- orderable cash (BalanceSummary.cash)
  total_assets    DECIMAL(20,4) NULL,
  holding_count   INT           NOT NULL,
  source          VARCHAR(16)   NOT NULL,    -- BOOTSTRAP / EVENT / RECONCILE
  trace_id        VARCHAR(64)   NULL,
  created_at      DATETIME(6)   NOT NULL,
  updated_at      DATETIME(6)   NOT NULL,
  PRIMARY KEY (user_id, account_id, snapshot_id),
  KEY ix_snapshot_latest (user_id, account_id, as_of)
);

-- Holdings of the newest snapshot (replaced with it).
CREATE TABLE account.holding (
  user_id           CHAR(36)      NOT NULL,
  account_id        CHAR(36)      NOT NULL,
  row_no            INT           NOT NULL,
  symbol            VARCHAR(32)   NOT NULL,
  name              VARCHAR(128)  NOT NULL,
  exchange          VARCHAR(16)   NOT NULL,
  currency          CHAR(3)       NOT NULL,
  quantity          DECIMAL(20,4) NOT NULL,
  available         DECIMAL(20,4) NOT NULL,
  average_price     DECIMAL(20,4) NULL,
  current_price     DECIMAL(20,4) NULL,
  purchase_amount   DECIMAL(20,4) NULL,
  valuation         DECIMAL(20,4) NULL,
  profit            DECIMAL(20,4) NULL,
  profit_rate       DECIMAL(20,4) NULL,
  price_status      VARCHAR(16)   NULL,      -- NO_QUOTE / OWNER_ONLY (03 0장, 04 2-1)
  snapshot_id       CHAR(36)      NOT NULL,
  created_at        DATETIME(6)   NOT NULL,
  updated_at        DATETIME(6)   NOT NULL,
  PRIMARY KEY (user_id, account_id, row_no)
);

-- trade orders (trade.order-event). order_version = aggregateVersion; an older event never overwrites a newer one.
CREATE TABLE account.order_copy (
  user_id          CHAR(36)      NOT NULL,
  order_id         CHAR(36)      NOT NULL,
  account_id       CHAR(36)      NOT NULL,
  client_order_id  VARCHAR(64)   NOT NULL,
  market           VARCHAR(16)   NOT NULL,
  exchange         VARCHAR(16)   NULL,
  symbol           VARCHAR(32)   NOT NULL,
  side             VARCHAR(8)    NOT NULL,
  order_type       VARCHAR(16)   NOT NULL,
  price            DECIMAL(20,4) NULL,
  quantity         DECIMAL(20,4) NOT NULL,
  filled_quantity  DECIMAL(20,4) NOT NULL,
  avg_fill_price   DECIMAL(20,4) NULL,
  currency         CHAR(3)       NOT NULL,
  status           VARCHAR(20)   NOT NULL,   -- trade status (_공통규칙 2장)
  reject_code      VARCHAR(64)   NULL,
  close_reason     VARCHAR(32)   NULL,
  source           VARCHAR(64)   NULL,
  order_version    BIGINT        NOT NULL,
  ordered_at       DATETIME(6)   NOT NULL,   -- occurredAt of the first event seen
  changed_at       DATETIME(6)   NOT NULL,   -- occurredAt of the applied event
  created_at       DATETIME(6)   NOT NULL,
  updated_at       DATETIME(6)   NOT NULL,
  PRIMARY KEY (user_id, order_id),
  KEY ix_order_recent (user_id, account_id, ordered_at)
);

-- Fills (broker.execution FILL). The key drops the same fill sent twice.
CREATE TABLE account.execution_copy (
  user_id       CHAR(36)      NOT NULL,
  order_id      CHAR(36)      NOT NULL,
  execution_no  VARCHAR(80)   NOT NULL,
  account_id    CHAR(36)      NOT NULL,
  market        VARCHAR(16)   NOT NULL,
  exchange      VARCHAR(16)   NOT NULL,
  symbol        VARCHAR(32)   NOT NULL,
  side          VARCHAR(8)    NOT NULL,
  quantity      DECIMAL(20,4) NOT NULL,
  price         DECIMAL(20,4) NOT NULL,
  currency      CHAR(3)       NOT NULL,
  executed_at   DATETIME(6)   NOT NULL,
  created_at    DATETIME(6)   NOT NULL,
  updated_at    DATETIME(6)   NOT NULL,
  PRIMARY KEY (user_id, order_id, execution_no),
  KEY ix_exec_recent (user_id, account_id, executed_at)
);

-- Events already applied (01 4.4 shape + user_id for routing). Kept 35 days.
CREATE TABLE account.processed_event (
  user_id           CHAR(36)     NOT NULL,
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
  PRIMARY KEY (user_id, consumer_group, event_id),
  KEY idx_processed_event_created_at (created_at)
);

-- Reconciliation runs (03 9.2): copy vs broker-virtual balance.
CREATE TABLE account.reconcile_run (
  user_id      CHAR(36)     NOT NULL,
  account_id   CHAR(36)     NOT NULL,
  run_id       CHAR(36)     NOT NULL,
  reason       VARCHAR(32)  NOT NULL,      -- SCHEDULED / STALE / MANUAL
  result       VARCHAR(16)  NOT NULL,      -- MATCHED / FIXED / FAILED
  diff_count   INT          NOT NULL,
  diff_summary VARCHAR(1000) NULL,         -- symbol and field names only (no account numbers)
  created_at   DATETIME(6)  NOT NULL,
  updated_at   DATETIME(6)  NOT NULL,
  PRIMARY KEY (user_id, account_id, run_id),
  KEY ix_run_time (user_id, account_id, created_at)
);

ALTER VSCHEMA ON account.ledger ADD VINDEX user_hash(user_id) USING xxhash;
ALTER VSCHEMA ON account.balance_snapshot ADD VINDEX user_hash(user_id);
ALTER VSCHEMA ON account.holding ADD VINDEX user_hash(user_id);
ALTER VSCHEMA ON account.order_copy ADD VINDEX user_hash(user_id);
ALTER VSCHEMA ON account.execution_copy ADD VINDEX user_hash(user_id);
ALTER VSCHEMA ON account.processed_event ADD VINDEX user_hash(user_id);
ALTER VSCHEMA ON account.reconcile_run ADD VINDEX user_hash(user_id);
