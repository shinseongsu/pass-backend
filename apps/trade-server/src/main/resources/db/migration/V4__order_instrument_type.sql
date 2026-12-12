-- B5 (결정 2026-12-10): 주문을 만들 때 instrument 주문 규칙의 종목 유형(STOCK, ETF, ETN, CRYPTO)을 한 번 읽어 저장하고
-- broker-virtual에 함께 보낸다(요율을 시장·유형별로: 국내 ETF·ETN 매도세 0). 다시 보내기(attempt 2)도 같은 값을 쓴다.
-- NULL = 읽지 못함 → broker-virtual이 그 시장의 기본 유형 요율을 쓴다. 이미 있는 줄은 NULL.
ALTER TABLE orders
  ADD COLUMN instrument_type VARCHAR(16) NULL AFTER order_amount;
