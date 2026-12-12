-- 19-d 코인 가상 매매 (기획 `코인-가상매매-규칙.md`, 사용자 채택 2026-12-12; 설계 09 4.2·4.2-2).
-- C-6: coin quantities, prices and KRW amounts keep 8 decimals (Upbit FAQ: the 9th is cut). Every amount and quantity column
--      goes from DECIMAL(20,4) to DECIMAL(30,8): the same 22 digits before the point plus 4, so stock values are unchanged.
-- 6-1: a coin pair is up to 19 characters (`KRW-` + 15, contracts `CryptoQuotes.PAIR`); symbols go to VARCHAR(32) like
--      account and instrument.
-- C-2: a crypto market buy names the KRW to spend (`order_amount`, Upbit `ord_type=price`); its `quantity` is 0 until the fill.
-- Widening never changes a stored value. ledger_entry and virtual_fill keep their insert-only triggers (ALTER is not UPDATE).

ALTER TABLE cash_balance
  MODIFY total    DECIMAL(30,8) NOT NULL,
  MODIFY reserved DECIMAL(30,8) NOT NULL;

ALTER TABLE position
  MODIFY symbol            VARCHAR(32)   NOT NULL,
  MODIFY quantity          DECIMAL(30,8) NOT NULL,
  MODIFY reserved_quantity DECIMAL(30,8) NOT NULL,
  MODIFY average_price     DECIMAL(30,8) NOT NULL;

ALTER TABLE ledger_entry
  MODIFY cash_delta              DECIMAL(30,8) NOT NULL,
  MODIFY reserved_delta          DECIMAL(30,8) NOT NULL,
  MODIFY symbol                  VARCHAR(32)   NULL,
  MODIFY quantity_delta          DECIMAL(30,8) NULL,
  MODIFY reserved_quantity_delta DECIMAL(30,8) NULL,
  MODIFY price                   DECIMAL(30,8) NULL,
  MODIFY cash_after              DECIMAL(30,8) NOT NULL;

ALTER TABLE virtual_order
  MODIFY symbol             VARCHAR(32)   NOT NULL,
  MODIFY quantity           DECIMAL(30,8) NOT NULL,
  MODIFY limit_price        DECIMAL(30,8) NULL,
  MODIFY filled_quantity    DECIMAL(30,8) NOT NULL,
  MODIFY average_fill_price DECIMAL(30,8) NULL,
  MODIFY reserved_cash      DECIMAL(30,8) NOT NULL,
  MODIFY reserved_quantity  DECIMAL(30,8) NOT NULL,
  ADD COLUMN order_amount   DECIMAL(30,8) NULL AFTER limit_price;   -- 코인 시장가 매수의 원화 금액 (그 밖의 주문은 NULL)

ALTER TABLE virtual_fill
  MODIFY quantity DECIMAL(30,8) NOT NULL,
  MODIFY price    DECIMAL(30,8) NOT NULL,
  MODIFY fee      DECIMAL(30,8) NOT NULL,
  MODIFY tax      DECIMAL(30,8) NOT NULL;
