-- 19-d 코인 가상 매매 (기획 `코인-가상매매-규칙.md` 6-1, 사용자 채택 2026-12-12; 설계 05 4-2).
-- A reservation keeps the order's symbol and quantity: coin pairs are up to 19 characters and quantities have 8 decimals
-- (C-6). KRW amounts stay DECIMAL(20,4): they are limits counted in won, rounded up at 4 decimals (05 6-7).
ALTER TABLE limit_reservation
  MODIFY symbol          VARCHAR(32)   NOT NULL,
  MODIFY quantity        DECIMAL(30,8) NOT NULL,      -- 0 for a coin market buy by amount (C-2) until its fill
  MODIFY filled_quantity DECIMAL(30,8) NOT NULL DEFAULT 0;
