-- Starting rules (03-조회-계좌-종목.md 4.2, 14장 확인 필요 4). Marked SEED: the user checks them against the exchange
-- rules and replaces them with MANUAL rows; the current-price TRs will check them daily once enabled.

-- KRX stocks: unified KOSPI/KOSDAQ tick table effective 2023-01-25. ETF/ETN: 5 KRW at every price.
INSERT INTO tick_size_rule (rule_id, exchange, instrument_type, price_from, price_to, tick, effective_from, source, created_at, updated_at) VALUES
 (1, 'KRX', 'STOCK',      0,   2000,    1, '2023-01-25', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (2, 'KRX', 'STOCK',   2000,   5000,    5, '2023-01-25', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (3, 'KRX', 'STOCK',   5000,  20000,   10, '2023-01-25', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (4, 'KRX', 'STOCK',  20000,  50000,   50, '2023-01-25', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (5, 'KRX', 'STOCK',  50000, 200000,  100, '2023-01-25', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (6, 'KRX', 'STOCK', 200000, 500000,  500, '2023-01-25', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (7, 'KRX', 'STOCK', 500000,   NULL, 1000, '2023-01-25', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (8, 'KRX', 'ETF',        0,   NULL,    5, '2023-01-25', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (9, 'KRX', 'ETN',        0,   NULL,    5, '2023-01-25', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

-- US listed stocks (Reg NMS sub-penny rule): 0.0001 below 1 USD, 0.01 from 1 USD. Same table for every US exchange.
INSERT INTO tick_size_rule (rule_id, exchange, instrument_type, price_from, price_to, tick, effective_from, source, created_at, updated_at) VALUES
 (101, 'NASD', 'STOCK', 0, 1, 0.0001, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (102, 'NASD', 'STOCK', 1, NULL, 0.01, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (103, 'NASD', 'ETF', 0, 1, 0.0001, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (104, 'NASD', 'ETF', 1, NULL, 0.01, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (105, 'NYSE', 'STOCK', 0, 1, 0.0001, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (106, 'NYSE', 'STOCK', 1, NULL, 0.01, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (107, 'NYSE', 'ETF', 0, 1, 0.0001, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (108, 'NYSE', 'ETF', 1, NULL, 0.01, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (109, 'AMEX', 'STOCK', 0, 1, 0.0001, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (110, 'AMEX', 'STOCK', 1, NULL, 0.01, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (111, 'AMEX', 'ETF', 0, 1, 0.0001, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (112, 'AMEX', 'ETF', 1, NULL, 0.01, '2005-01-01', 'SEED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

INSERT INTO price_limit_rule (rule_id, exchange, kind, rate, effective_from, created_at, updated_at) VALUES
 (1, 'KRX',  'PERCENT_OF_BASE', 30, '2015-06-15', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (2, 'NASD', 'NONE', NULL, '2005-01-01', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (3, 'NYSE', 'NONE', NULL, '2005-01-01', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 (4, 'AMEX', 'NONE', NULL, '2005-01-01', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

-- Sessions in local time; the time zone rules turn them into UTC per day, daylight saving included (4.2).
-- US DAY (overnight/daytime session through KIS) is not added: its hours are not confirmed (14장).
INSERT INTO session_template (market, session, time_zone, local_start, local_end, early_close_end, effective_from, created_at, updated_at) VALUES
 ('DOMESTIC', 'PRE_OFF_HOURS',  'Asia/Seoul',       '08:30', '08:40', NULL,    '2000-01-01', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 ('DOMESTIC', 'REGULAR',        'Asia/Seoul',       '09:00', '15:30', NULL,    '2000-01-01', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 ('DOMESTIC', 'POST_OFF_HOURS', 'Asia/Seoul',       '15:40', '16:00', NULL,    '2000-01-01', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 ('DOMESTIC', 'SINGLE_PRICE',   'Asia/Seoul',       '16:00', '18:00', NULL,    '2000-01-01', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 ('US',       'PRE',            'America/New_York', '04:00', '09:30', NULL,    '2000-01-01', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 ('US',       'REGULAR',        'America/New_York', '09:30', '16:00', '13:00', '2000-01-01', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
 ('US',       'AFTER',          'America/New_York', '16:00', '20:00', NULL,    '2000-01-01', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
