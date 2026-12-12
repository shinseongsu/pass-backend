-- 사용자 결정 2026-12-09: KRX 애프터마켓 (03 4.2 세션, 13-1).
-- KRX 공지(KIND 기타시장안내 2026-11-05, 수능일 거래시간 임시 변경)의 "변경 전" 표 = 평상시 시간:
--   정규시장 09:00~15:30, 장 개시 전 시간외 종가 08:30~08:40, 장 종료 후 시간외 종가 15:40~16:00,
--   장 종료 후 시간외 접속매매(애프터마켓) 16:00~20:00 (ETF·ETN·상장형 수익증권 제외), 대량매매 15:40~20:00.
-- 16:00~18:00 시간외 단일가(10분 단위)는 2026-09-14 애프터마켓 시작과 함께 없어졌다(실시간 접속매매로 바뀜).
-- Templates get an end date (exclusive) so a session can stop from a given day.
ALTER TABLE session_template ADD COLUMN effective_to DATE NULL AFTER effective_from;

UPDATE session_template SET effective_to = '2026-09-14', updated_at = UTC_TIMESTAMP(6)
 WHERE market = 'DOMESTIC' AND session = 'SINGLE_PRICE';

INSERT INTO session_template (market, session, time_zone, local_start, local_end, early_close_end, effective_from, created_at, updated_at) VALUES
 ('DOMESTIC', 'AFTER', 'Asia/Seoul', '16:00', '20:00', NULL, '2026-09-14', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

-- Days already generated from 2026-09-14 on: drop the old single-price session, add the after-market one.
-- Korea has no daylight saving, so 16:00~20:00 KST is always 07:00~11:00 UTC.
DELETE FROM trading_session WHERE market = 'DOMESTIC' AND session = 'SINGLE_PRICE' AND trade_date >= '2026-09-14';
INSERT IGNORE INTO trading_session (market, trade_date, session, opens_at, closes_at, dst, version, created_at, updated_at)
SELECT 'DOMESTIC', d.trade_date, 'AFTER', TIMESTAMP(d.trade_date, '07:00:00'), TIMESTAMP(d.trade_date, '11:00:00'), FALSE, 0,
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
  FROM trading_day d
 WHERE d.market = 'DOMESTIC' AND d.trading_day = TRUE AND d.trade_date >= '2026-09-14';
