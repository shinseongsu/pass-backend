-- Virtual accounts (09-회원-가상계좌.md 4.2). Every cash or quantity change is one ledger_entry row, and the balance
-- tables always equal their sum. Amounts DECIMAL(20,4), times UTC DATETIME(6). IDs are UUID v7 made by the app.

CREATE TABLE virtual_account (
  account_id  CHAR(36)    NOT NULL,
  user_id     CHAR(36)    NOT NULL,
  market      VARCHAR(16) NOT NULL,                    -- DOMESTIC, OVERSEAS
  currency    VARCHAR(3)  NOT NULL,                    -- KRW, USD (VARCHAR: Hibernate checks enums against VARCHAR)
  status      VARCHAR(16) NOT NULL,                    -- OPEN, CLOSED
  opened_at   DATETIME(6) NOT NULL,
  closed_at   DATETIME(6) NULL,
  version     BIGINT      NOT NULL DEFAULT 0,
  created_at  DATETIME(6) NOT NULL,
  updated_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (account_id),
  KEY ix_virtual_account_user (user_id, market, status)
);

CREATE TABLE cash_balance (
  account_id  CHAR(36)      NOT NULL,
  total       DECIMAL(20,4) NOT NULL,                  -- 예수금 전체
  reserved    DECIMAL(20,4) NOT NULL,                  -- 미체결 매수가 잡아 둔 금액. 주문 가능 = total - reserved
  version     BIGINT        NOT NULL DEFAULT 0,
  created_at  DATETIME(6)   NOT NULL,
  updated_at  DATETIME(6)   NOT NULL,
  PRIMARY KEY (account_id),
  CONSTRAINT ck_cash_nonnegative CHECK (reserved >= 0 AND total >= reserved)
);

CREATE TABLE position (
  account_id        CHAR(36)      NOT NULL,
  symbol            VARCHAR(16)   NOT NULL,
  exchange          VARCHAR(8)    NOT NULL,            -- KRX, NASD, NYSE, AMEX
  quantity          DECIMAL(20,4) NOT NULL,
  reserved_quantity DECIMAL(20,4) NOT NULL,            -- 미체결 매도가 잡아 둔 수량
  average_price     DECIMAL(20,4) NOT NULL,            -- 체결가만의 이동평균 (수수료 포함 여부는 기획 제안 P-13 검토 대기)
  version           BIGINT        NOT NULL DEFAULT 0,
  created_at        DATETIME(6)   NOT NULL,
  updated_at        DATETIME(6)   NOT NULL,
  PRIMARY KEY (account_id, symbol),
  CONSTRAINT ck_position_nonnegative CHECK (reserved_quantity >= 0 AND quantity >= reserved_quantity)
);

CREATE TABLE ledger_entry (                           -- 추가만 한다. 고치거나 지우지 않는다
  entry_id       CHAR(36)      NOT NULL,
  account_id     CHAR(36)      NOT NULL,
  entry_type     VARCHAR(20)   NOT NULL,               -- OPENING_DEPOSIT, BUY_FILL, SELL_FILL, FEE, TAX, RESERVE, RELEASE, CLOSE
  cash_delta     DECIMAL(20,4) NOT NULL,               -- total 변화
  reserved_delta DECIMAL(20,4) NOT NULL,               -- reserved 변화
  symbol         VARCHAR(16)   NULL,
  quantity_delta DECIMAL(20,4) NULL,                   -- 보유 수량 변화 (체결)
  reserved_quantity_delta DECIMAL(20,4) NULL,          -- 매도 대기 수량 변화 (RESERVE·RELEASE·SELL_FILL)
  price          DECIMAL(20,4) NULL,
  order_id       CHAR(36)      NULL,
  fill_id        CHAR(36)      NULL,
  cash_after     DECIMAL(20,4) NOT NULL,               -- 이 줄 적용 뒤 total (대사용)
  occurred_at    DATETIME(6)   NOT NULL,
  trace_id       CHAR(32)      NULL,
  created_at     DATETIME(6)   NOT NULL,
  updated_at     DATETIME(6)   NOT NULL,
  PRIMARY KEY (entry_id),
  KEY ix_ledger_account_time (account_id, occurred_at),
  UNIQUE KEY uk_ledger_fill (fill_id, entry_type)      -- 같은 체결을 두 번 반영하지 않음
);

CREATE TABLE virtual_order (
  order_id          CHAR(36)      NOT NULL,            -- trade-server의 orderId
  broker_request_id VARCHAR(64)   NOT NULL,            -- '<orderId>:<attempt>' 멱등 키 (06 6-1)
  client_order_id   VARCHAR(64)   NOT NULL,
  request_hash      CHAR(64)      NOT NULL,            -- 같은 키에 다른 내용이면 409
  account_id        CHAR(36)      NOT NULL,
  side              VARCHAR(4)    NOT NULL,            -- BUY, SELL
  order_type        VARCHAR(8)    NOT NULL,            -- MARKET, LIMIT
  symbol            VARCHAR(16)   NOT NULL,
  exchange          VARCHAR(8)    NOT NULL,
  quantity          DECIMAL(20,4) NOT NULL,
  limit_price       DECIMAL(20,4) NULL,
  filled_quantity   DECIMAL(20,4) NOT NULL,
  average_fill_price DECIMAL(20,4) NULL,
  status            VARCHAR(20)   NOT NULL,            -- ACCEPTED, FILLED, CANCELED, REJECTED (부분 체결은 1차 없음)
  reject_code       VARCHAR(32)   NULL,
  reserved_cash     DECIMAL(20,4) NOT NULL,            -- 이 주문이 잡고 있는 금액 (매수)
  reserved_quantity DECIMAL(20,4) NOT NULL,            -- 이 주문이 잡고 있는 수량 (매도)
  trade_date        DATE          NOT NULL,            -- 시장 기준 날짜 (장 마감 미체결 정리 기준)
  accepted_at       DATETIME(6)   NOT NULL,
  version           BIGINT        NOT NULL,            -- 상태 변화마다 +1 = broker.execution aggregateVersion
  trace_id          CHAR(32)      NULL,
  created_at        DATETIME(6)   NOT NULL,
  updated_at        DATETIME(6)   NOT NULL,
  PRIMARY KEY (order_id),
  UNIQUE KEY uk_virtual_order_request (broker_request_id),
  KEY ix_virtual_order_open (status, symbol),
  KEY ix_virtual_order_account (account_id, accepted_at)
);

CREATE TABLE virtual_fill (
  fill_id        CHAR(36)      NOT NULL,
  order_id       CHAR(36)      NOT NULL,
  execution_no   INT           NOT NULL,               -- 주문 안에서 1부터
  quantity       DECIMAL(20,4) NOT NULL,
  price          DECIMAL(20,4) NOT NULL,
  fee            DECIMAL(20,4) NOT NULL,
  tax            DECIMAL(20,4) NOT NULL,
  quote_event_id CHAR(36)      NOT NULL,               -- 이 체결을 일으킨 market.quote 이벤트
  filled_at      DATETIME(6)   NOT NULL,
  created_at     DATETIME(6)   NOT NULL,
  updated_at     DATETIME(6)   NOT NULL,
  PRIMARY KEY (fill_id),
  UNIQUE KEY uk_virtual_fill_order_no (order_id, execution_no)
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
