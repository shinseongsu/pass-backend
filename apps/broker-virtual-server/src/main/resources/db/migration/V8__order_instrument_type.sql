-- B5 (결정 2026-12-10): 주문에 종목 유형을 저장해 요율을 시장·유형별로 고른다(국내 ETF·ETN 매도세 0, 설계 09 8장 6번).
-- 값은 instrument 주문 규칙의 type(STOCK, ETF, ETN, CRYPTO)을 trade-server가 주문에 실어 보낸 것. NULL = 모름(조회 실패, 이 열
-- 전의 주문) → 그 시장의 기본 유형(STOCK, 코인 CRYPTO) 요율. 이미 있는 줄은 NULL로 두어 이전 요율 그대로다.
ALTER TABLE virtual_order
  ADD COLUMN instrument_type VARCHAR(16) NULL AFTER exchange;
