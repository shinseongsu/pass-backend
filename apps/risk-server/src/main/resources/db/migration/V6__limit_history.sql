-- 12단계 (02 6.3, 05 6-9): operators change `risk_limit` through admin-server. Every change leaves one insert-only line.
-- `changed_by` is the operator ID (admin signs it as the user); `reason` is the operator's own note.
CREATE TABLE risk_limit_history (
  id           CHAR(36)      NOT NULL,
  scope        VARCHAR(64)   NOT NULL,
  limit_key    VARCHAR(40)   NOT NULL,
  before_value DECIMAL(20,4) NULL,       -- NULL = no override before (the setting's default applied)
  after_value  DECIMAL(20,4) NULL,       -- NULL = override turned off
  changed_by   VARCHAR(40)   NOT NULL,
  reason       VARCHAR(200)  NOT NULL,
  trace_id     VARCHAR(64)   NULL,
  created_at   DATETIME(6)   NOT NULL,
  updated_at   DATETIME(6)   NOT NULL,
  PRIMARY KEY (id),
  KEY ix_limit_history_scope (scope, limit_key, created_at)
);

CREATE TRIGGER risk_limit_history_no_update BEFORE UPDATE ON risk_limit_history FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'risk_limit_history is insert-only';
CREATE TRIGGER risk_limit_history_no_delete BEFORE DELETE ON risk_limit_history FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'risk_limit_history is insert-only';
