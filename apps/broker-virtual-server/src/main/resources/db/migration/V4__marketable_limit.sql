-- 사용자 결정 2026-12-09 (기획 제안 P-03): a limit order that could trade the moment it arrived fills at the opposite
-- side's price (never worse than its limit); a limit order that waited fills at its limit. Remembered at acceptance.
ALTER TABLE virtual_order ADD COLUMN marketable_on_entry BOOLEAN NOT NULL DEFAULT FALSE AFTER limit_price;
