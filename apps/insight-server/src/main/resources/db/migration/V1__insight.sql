-- insight-server (07 C4, 17단계 2026-12-14). The MySQL part is small: sources, the stock ↔ company map, ranking settings.
-- Filings live in MongoDB (원문), search rows in Elasticsearch, relations in Neo4j — all rebuilt from Mongo and these.
-- `summary` (AI 요약) is not made: AI is on hold (사용자 결정). `watch_symbol` is not made: the target is instrument's list.
CREATE TABLE source_config (
  code              VARCHAR(16)   NOT NULL,          -- DART, EDGAR
  enabled           BOOLEAN       NOT NULL,
  poll_interval_sec INT           NOT NULL,
  cursor_value      VARCHAR(32)   NULL,              -- DART: last rcept_no seen; EDGAR: the filing date to read from
  paused_until      DATE          NULL,              -- DART 020 (오늘 한도), key problems, EDGAR 403: not before this day (Seoul)
  last_run_at       DATETIME(6)   NULL,
  last_result       VARCHAR(16)   NULL,              -- OK, FAILED, SKIPPED (no key / User-Agent), OFF, PAUSED
  last_error        VARCHAR(48)   NULL,              -- DART_020, EDGAR_403, an exception class … never a message with a URL
  updated_at        DATETIME(6)   NOT NULL,
  PRIMARY KEY (code)
);

CREATE TABLE issuer_map (
  market         VARCHAR(16)  NOT NULL,
  symbol         VARCHAR(16)  NOT NULL,
  dart_corp_code CHAR(8)      NULL,                  -- corpCode.xml
  sec_cik        CHAR(10)     NULL,                  -- company_tickers.json, zero-padded
  company_name   VARCHAR(200) NULL,                  -- company.json corp_name / submissions name
  sector_code    VARCHAR(24)  NULL,                  -- KSIC:<induty_code> (DART) / SIC:<sic> (EDGAR)
  sector_name    VARCHAR(200) NULL,                  -- EDGAR sicDescription; DART gives the code only
  checked_on     DATE         NULL,
  updated_at     DATETIME(6)  NOT NULL,
  PRIMARY KEY (market, symbol)
);

CREATE TABLE ranking_config (
  code        VARCHAR(16) NOT NULL,                  -- DISCLOSURES; VOLUME·CHANGE_UP stay off (시세 재배포 규칙, 07 C9)
  window_sec  BIGINT      NOT NULL,
  top_n       INT         NOT NULL,
  enabled     BOOLEAN     NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (code)
);

INSERT INTO source_config (code, enabled, poll_interval_sec, updated_at) VALUES
  ('DART', TRUE, 600, UTC_TIMESTAMP(6)),
  ('EDGAR', TRUE, 1800, UTC_TIMESTAMP(6));
INSERT INTO ranking_config (code, window_sec, top_n, enabled, updated_at) VALUES
  ('DISCLOSURES', 604800, 10, TRUE, UTC_TIMESTAMP(6)),
  ('VOLUME', 300, 20, FALSE, UTC_TIMESTAMP(6)),
  ('CHANGE_UP', 300, 20, FALSE, UTC_TIMESTAMP(6));
