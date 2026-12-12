-- Operator accounts for the admin screen, fully separate from customers (09-회원-가상계좌.md 16장).
-- No sign-up: rows are created only by the local `create-operator` command.
CREATE TABLE operator_account (
  id               CHAR(36)       NOT NULL,
  login_id         VARCHAR(64)    NOT NULL,
  display_name     VARCHAR(40)    NOT NULL,
  password_hash    VARCHAR(255)   NOT NULL,   -- Argon2id
  totp_secret_enc  VARBINARY(128) NOT NULL,   -- AES-GCM(PASS_AUTH_TOTP_KEY): 12-byte IV + ciphertext + tag
  roles            VARCHAR(64)    NOT NULL,   -- 'ADMIN'
  status           VARCHAR(16)    NOT NULL,   -- ACTIVE, LOCKED, DISABLED
  failed_count     TINYINT        NOT NULL DEFAULT 0,
  last_login_at    DATETIME(6)    NULL,
  version          BIGINT         NOT NULL DEFAULT 0,
  created_at       DATETIME(6)    NOT NULL,
  updated_at       DATETIME(6)    NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_operator_login (login_id)
);
