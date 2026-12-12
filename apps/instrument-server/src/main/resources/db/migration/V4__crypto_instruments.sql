-- 19-d 코인 가상 매매 (기획 `코인-가상매매-규칙.md` 1-1·7장, 사용자 채택 2026-12-12; 설계 03 4.2).
-- Upbit KRW market pairs live here as exchange UPBIT, market CRYPTO, type CRYPTO, filled from Upbit's pair list
-- (`GET /v1/market/all?is_details=true` through broker-upbit-server, every 10 minutes).
-- C-6: coin quantities and prices have 8 decimals → unit quantities and tick columns go to DECIMAL(30,8).
-- C-9: Upbit 유의 (`market_event.warning`) and 주의 kinds (`market_event.caution`) are kept to warn on screen; they never halt.
ALTER TABLE instrument
  MODIFY buy_unit_qty  DECIMAL(30,8) NULL,
  MODIFY sell_unit_qty DECIMAL(30,8) NULL,
  ADD COLUMN warning  BOOLEAN      NOT NULL DEFAULT 0 AFTER delisted_on,   -- 유의 종목
  ADD COLUMN cautions VARCHAR(255) NULL AFTER warning;                     -- 주의 종류, 쉼표로 (PRICE_FLUCTUATIONS,...)

ALTER TABLE tick_size_rule
  MODIFY price_from DECIMAL(30,8) NOT NULL,
  MODIFY price_to   DECIMAL(30,8) NULL,
  MODIFY tick       DECIMAL(30,8) NOT NULL;

-- Upbit KRW market price units after the 2025-07-31 change (docs/krw-market-info 23~41줄, changelog krw_tick_unit_change_250731;
-- 기획 1-1). KRW-USDT·KRW-USDC 1,000~10,000원 구간 0.5원 예외가 아직 있는지는 확인 못함(기획 9장 4번): the table is used as is.
INSERT INTO tick_size_rule (rule_id, exchange, instrument_type, price_from, price_to, tick, effective_from, source, created_at, updated_at) VALUES
 (201, 'UPBIT', 'CRYPTO', 0, 0.00001, 0.00000001, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (202, 'UPBIT', 'CRYPTO', 0.00001, 0.0001, 0.0000001, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (203, 'UPBIT', 'CRYPTO', 0.0001, 0.001, 0.000001, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (204, 'UPBIT', 'CRYPTO', 0.001, 0.01, 0.00001, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (205, 'UPBIT', 'CRYPTO', 0.01, 0.1, 0.0001, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (206, 'UPBIT', 'CRYPTO', 0.1, 1, 0.001, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (207, 'UPBIT', 'CRYPTO', 1, 10, 0.01, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (208, 'UPBIT', 'CRYPTO', 10, 100, 0.1, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (209, 'UPBIT', 'CRYPTO', 100, 1000, 1, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (210, 'UPBIT', 'CRYPTO', 1000, 5000, 1, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (211, 'UPBIT', 'CRYPTO', 5000, 10000, 5, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (212, 'UPBIT', 'CRYPTO', 10000, 50000, 10, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (213, 'UPBIT', 'CRYPTO', 50000, 100000, 50, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (214, 'UPBIT', 'CRYPTO', 100000, 500000, 100, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (215, 'UPBIT', 'CRYPTO', 500000, 1000000, 500, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (216, 'UPBIT', 'CRYPTO', 1000000, 2000000, 1000, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (217, 'UPBIT', 'CRYPTO', 2000000, NULL, 1000, '2025-07-31', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

-- No price limits on Upbit (기획 1-3: no upper or lower limit rule in the documents).
INSERT INTO price_limit_rule (rule_id, exchange, kind, rate, effective_from, created_at, updated_at) VALUES
 (201, 'UPBIT', 'NONE', NULL, '2025-07-31', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
