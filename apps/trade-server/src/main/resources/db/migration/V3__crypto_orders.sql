-- 19-d 코인 가상 매매 (기획 `코인-가상매매-규칙.md`, 사용자 채택 2026-12-12; 설계 05 4-1).
-- C-6: quantities and prices keep 8 decimals → DECIMAL(30,8) (same 22 digits before the point, stock values unchanged).
-- 6-1: coin pairs are up to 19 characters → symbol VARCHAR(32), like account and instrument.
-- C-2: a crypto market buy names the KRW to spend (`order_amount`); its quantity is 0 until the fill sets it.
ALTER TABLE orders
  MODIFY symbol          VARCHAR(32)   NOT NULL,
  MODIFY exchange_code   VARCHAR(10)   NOT NULL,              -- KRX, NASD, NYSE, AMEX, UPBIT
  MODIFY quantity        DECIMAL(30,8) NOT NULL,
  MODIFY price           DECIMAL(30,8) NULL,
  MODIFY filled_quantity DECIMAL(30,8) NOT NULL DEFAULT 0,
  MODIFY avg_fill_price  DECIMAL(30,8) NULL,
  ADD COLUMN order_amount DECIMAL(30,8) NULL AFTER price;    -- 코인 시장가 매수의 원화 금액 (그 밖의 주문은 NULL)

ALTER TABLE order_fill
  MODIFY quantity DECIMAL(30,8) NOT NULL,
  MODIFY price    DECIMAL(30,8) NOT NULL;
