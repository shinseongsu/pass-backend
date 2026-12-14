-- admin-server (02-입구-인증-관리.md 4.2, 12단계). Times DATETIME(6) UTC.
-- Every operator action = two lines (REQUESTED, COMPLETED), never changed or removed (three layers, 02 4.2):
-- ① triggers refuse UPDATE and DELETE ② the app account has rows only (no TRIGGER/ALTER/DROP, 결정 C4)
-- ③ a hash chain: row_hash = SHA-256(prev_hash + the line's canonical text), checked at start and daily.
CREATE TABLE admin_audit_log (
  id                BIGINT       NOT NULL,   -- 1, 2, 3 … in chain order (audit_chain_head.last_id + 1)
  operation_id      CHAR(36)     NOT NULL,   -- one operator action (UUID v7); two lines per action
  phase             VARCHAR(12)  NOT NULL,   -- REQUESTED, COMPLETED
  action            VARCHAR(48)  NOT NULL,   -- KILL_SWITCH_ON, RISK_LIMIT_UPDATE … (02 6.3)
  actor_operator_id CHAR(36)     NOT NULL,   -- operator_account.id (09 16장), never a customer
  target_server     VARCHAR(40)  NOT NULL,
  target_type       VARCHAR(40)  NOT NULL,   -- KILL_SWITCH, LIMIT, ORDER, LEDGER, INSTRUMENT
  target_id         VARCHAR(128) NULL,       -- scope, order ID, account ID … never an account number
  environment       VARCHAR(16)  NULL,
  reason            VARCHAR(200) NULL,       -- the operator's note
  request_json      JSON         NULL,       -- allow-listed request fields, all strings (no OTP)
  after_json        JSON         NULL,       -- the target's answer, summarised, all strings
  result            VARCHAR(12)  NOT NULL,   -- REQUESTED, SUCCEEDED, FAILED, REJECTED, UNKNOWN
  error_code        VARCHAR(48)  NULL,
  step_up           VARCHAR(16)  NULL,       -- OTP when the operator typed it again
  client_ip_masked  VARCHAR(45)  NOT NULL,
  trace_id          VARCHAR(32)  NULL,
  prev_hash         CHAR(64)     NOT NULL,   -- the line before's row_hash (64 zeros before the first)
  row_hash          CHAR(64)     NOT NULL,
  occurred_at       DATETIME(6)  NOT NULL,
  created_at        DATETIME(6)  NOT NULL,
  updated_at        DATETIME(6)  NOT NULL,   -- always created_at
  PRIMARY KEY (id),
  UNIQUE KEY uk_audit_operation_phase (operation_id, phase),
  KEY ix_audit_time (occurred_at),
  KEY ix_audit_target (target_type, target_id),
  KEY ix_audit_trace (trace_id)
);

CREATE TRIGGER admin_audit_log_no_update BEFORE UPDATE ON admin_audit_log FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'admin_audit_log is insert-only';
CREATE TRIGGER admin_audit_log_no_delete BEFORE DELETE ON admin_audit_log FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'admin_audit_log is insert-only';

-- One row: the end of the chain. Writers lock it (FOR UPDATE), so lines are added one at a time and the chain never forks,
-- also with two admin-server processes. Losing it would show as a broken chain, not as a silent gap.
CREATE TABLE audit_chain_head (
  id          TINYINT     NOT NULL,
  last_id     BIGINT      NOT NULL,
  last_hash   CHAR(64)    NOT NULL,
  created_at  DATETIME(6) NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (id)
);
INSERT INTO audit_chain_head (id, last_id, last_hash, created_at, updated_at)
VALUES (1, 0, REPEAT('0', 64), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

-- Standard outbox (01-공통-인프라.md 4.4): `admin.audit` events leave through Debezium Connect ①.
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
