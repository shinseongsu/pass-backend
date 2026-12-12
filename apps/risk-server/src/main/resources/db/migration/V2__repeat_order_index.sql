-- 05 6-7 13번 (같은 종목·방향·수량 반복): counted from approved reservations of the account in the last minute.
CREATE INDEX ix_reservation_repeat ON limit_reservation (account_id, symbol, created_at);
