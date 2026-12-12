-- Customer accounts with email + password (09-회원-가상계좌.md 4.1, 02-입구-인증-관리.md 4.1).
-- Social identities (stage 5-1) and operator accounts (stage 5-2) come in later migrations.
-- All times are UTC. IDs are UUID v7 made by the application.

CREATE TABLE app_user (
  id                        CHAR(36)     NOT NULL,
  status                    VARCHAR(16)  NOT NULL,  -- PENDING_EMAIL, ACTIVE, LOCKED, WITHDRAWN
  roles                     VARCHAR(64)  NOT NULL,  -- 'USER' only; operators are separate accounts (09 16장)
  display_name              VARCHAR(40)  NOT NULL,
  contact_email             VARCHAR(254) NULL,
  contact_email_verified_at DATETIME(6)  NULL,
  lock_level                TINYINT      NOT NULL DEFAULT 0,
  locked_until              DATETIME(6)  NULL,
  withdrawn_at              DATETIME(6)  NULL,
  version                   BIGINT       NOT NULL DEFAULT 0,
  created_at                DATETIME(6)  NOT NULL,
  updated_at                DATETIME(6)  NOT NULL,
  PRIMARY KEY (id)
);

CREATE TABLE local_credential (
  user_id             CHAR(36)     NOT NULL,
  login_email         VARCHAR(254) NOT NULL,        -- lower-cased
  password_hash       VARCHAR(255) NOT NULL,        -- Argon2id
  email_verified_at   DATETIME(6)  NULL,            -- no login before the address is confirmed
  password_changed_at DATETIME(6)  NOT NULL,
  created_at          DATETIME(6)  NOT NULL,
  updated_at          DATETIME(6)  NOT NULL,
  PRIMARY KEY (user_id),
  UNIQUE KEY uk_local_credential_email (login_email)
);

CREATE TABLE email_token (
  id          CHAR(36)    NOT NULL,
  user_id     CHAR(36)    NOT NULL,
  purpose     VARCHAR(20) NOT NULL,                 -- VERIFY_EMAIL, RESET_PASSWORD
  token_hash  CHAR(64)    NOT NULL,                 -- SHA-256 of the link token; the token itself is not stored
  expires_at  DATETIME(6) NOT NULL,
  used_at     DATETIME(6) NULL,
  created_at  DATETIME(6) NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_email_token_hash (token_hash),
  KEY ix_email_token_user (user_id, purpose)
);

CREATE TABLE terms_agreement (                      -- legal record: never deleted
  user_id     CHAR(36)    NOT NULL,
  terms_code  VARCHAR(32) NOT NULL,                 -- SERVICE, PRIVACY, MARKETING
  version     VARCHAR(16) NOT NULL,
  agreed      BOOLEAN     NOT NULL,
  decided_at  DATETIME(6) NOT NULL,
  created_at  DATETIME(6) NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (user_id, terms_code, version)
);

CREATE TABLE user_device (
  id               CHAR(36)    NOT NULL,
  user_id          CHAR(36)    NOT NULL,
  device_key_hash  CHAR(64)    NOT NULL,            -- SHA-256 of the pass_did cookie
  user_agent_label VARCHAR(80) NOT NULL,            -- e.g. 'Chrome / macOS'
  first_ip_masked  VARCHAR(45) NOT NULL,
  last_ip_masked   VARCHAR(45) NOT NULL,
  first_seen_at    DATETIME(6) NOT NULL,
  last_seen_at     DATETIME(6) NOT NULL,
  trusted          BOOLEAN     NOT NULL DEFAULT FALSE,
  revoked_at       DATETIME(6) NULL,
  created_at       DATETIME(6) NOT NULL,
  updated_at       DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_device_key (user_id, device_key_hash),
  KEY ix_user_device_last_seen (user_id, last_seen_at)
);

CREATE TABLE security_event (                       -- append-only (the outbox is cleaned after 7 days)
  id          CHAR(36)    NOT NULL,                 -- same as the event ID
  user_id     CHAR(36)    NULL,                     -- NULL when the login named no account
  type        VARCHAR(40) NOT NULL,
  detail      JSON        NOT NULL,                 -- the auth.security payload
  trace_id    VARCHAR(32) NOT NULL,
  occurred_at DATETIME(6) NOT NULL,
  created_at  DATETIME(6) NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_security_event_user_time (user_id, occurred_at)
);

-- Standard outbox (01-공통-인프라.md 4.4). Rows are only collected until Kafka arrives in stage 6.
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
