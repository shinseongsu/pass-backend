-- 19-d 코인 가상 매매 (기획 `코인-가상매매-규칙.md` 6-1, C-6, 사용자 채택 2026-12-12; 설계 03 4.1).
-- The copy holds broker-virtual's and trade's numbers as they are: coin quantities, prices and KRW amounts have 8
-- decimals, so the copy's amount and quantity columns go from DECIMAL(20,4) to DECIMAL(30,8) like broker-virtual's.
-- Widening never changes a stored value. Daily closes (V2) stay DECIMAL(20,4): they are day totals, rounded to 4.
ALTER TABLE account.balance_snapshot
  MODIFY valuation       DECIMAL(30,8) NULL,
  MODIFY purchase_amount DECIMAL(30,8) NULL,
  MODIFY profit          DECIMAL(30,8) NULL,
  MODIFY cash            DECIMAL(30,8) NULL,
  MODIFY total_assets    DECIMAL(30,8) NULL;

ALTER TABLE account.holding
  MODIFY quantity        DECIMAL(30,8) NOT NULL,
  MODIFY available       DECIMAL(30,8) NOT NULL,
  MODIFY average_price   DECIMAL(30,8) NULL,
  MODIFY current_price   DECIMAL(30,8) NULL,
  MODIFY purchase_amount DECIMAL(30,8) NULL,
  MODIFY valuation       DECIMAL(30,8) NULL,
  MODIFY profit          DECIMAL(30,8) NULL;

ALTER TABLE account.order_copy
  MODIFY price           DECIMAL(30,8) NULL,
  MODIFY quantity        DECIMAL(30,8) NOT NULL,      -- 0 for a coin market buy by amount (C-2) until its fill
  MODIFY filled_quantity DECIMAL(30,8) NOT NULL,
  MODIFY avg_fill_price  DECIMAL(30,8) NULL;

ALTER TABLE account.execution_copy
  MODIFY quantity DECIMAL(30,8) NOT NULL,
  MODIFY price    DECIMAL(30,8) NOT NULL;
