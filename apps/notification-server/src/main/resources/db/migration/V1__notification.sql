-- notification-server (07 B4, 10단계). Times DATETIME(6) UTC, IDs made by the app (UUID v7).
-- One row per message and channel = the send record and the duplicate filter: the unique key (dedupe_key, channel)
-- makes the same event never send twice, so the design's processed_message table is not needed.
-- Templates live in code for now (domain/Messages.kt); a template table comes with the admin screens (12단계).
CREATE TABLE notification_delivery (
  id              CHAR(36)      NOT NULL,
  dedupe_key      VARCHAR(160)  NOT NULL,   -- exec:<orderId>:<executionNo> / order:<orderId>:<status> / risk:<eventId> / health:<key>:<version> / grafana:<fingerprint>:<status>:<startsAt>
  channel         VARCHAR(16)   NOT NULL,   -- INBOX (the user's list in the app) / SLACK / LOG (operators)
  audience        VARCHAR(16)   NOT NULL,   -- USER / OPERATOR
  user_id         CHAR(36)      NULL,       -- USER only
  template_code   VARCHAR(64)   NOT NULL,
  severity        VARCHAR(8)    NOT NULL,   -- INFO / WARN / CRIT
  rendered        VARCHAR(2000) NOT NULL,   -- the sent text, after the account-number check (07 B7)
  status          VARCHAR(16)   NOT NULL,   -- PENDING / SENT / FAILED (retryable, next_attempt_at) / DEAD (gave up)
  attempts        INT           NOT NULL DEFAULT 0,
  next_attempt_at DATETIME(6)   NULL,
  last_error      VARCHAR(255)  NULL,       -- a short class (HTTP_429, TIMEOUT), never a response body
  event_id        CHAR(36)      NULL,
  topic           VARCHAR(128)  NULL,
  occurred_at     DATETIME(6)   NOT NULL,
  sent_at         DATETIME(6)   NULL,
  trace_id        VARCHAR(64)   NULL,
  version         BIGINT        NOT NULL DEFAULT 0,
  created_at      DATETIME(6)   NOT NULL,
  updated_at      DATETIME(6)   NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_delivery (dedupe_key, channel),
  KEY ix_delivery_user (user_id, created_at),
  KEY ix_delivery_retry (status, next_attempt_at),
  KEY ix_delivery_created (created_at)
);

-- Last broker.health status per `<broker>:<environment>:<component>` (07 B7: 상태 바뀔 때만, aggregateVersion 비교).
CREATE TABLE broker_health_state (
  health_key        VARCHAR(128) NOT NULL,
  status            VARCHAR(16)  NOT NULL,
  aggregate_version BIGINT       NOT NULL,
  version           BIGINT       NOT NULL DEFAULT 0,
  created_at        DATETIME(6)  NOT NULL,
  updated_at        DATETIME(6)  NOT NULL,
  PRIMARY KEY (health_key)
);
