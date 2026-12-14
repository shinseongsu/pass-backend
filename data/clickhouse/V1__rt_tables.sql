-- Real-time tables (15단계, 08 4.3). Flink writes them over HTTP with at-least-once delivery, so every table is a
-- ReplacingMergeTree(version): a row written again after a restart replaces the older one at merge time and readers
-- use FINAL. All TTL 30 days (08 14장). No e-mail, IP or token anywhere; users and accounts are internal UUIDs (4.2-2).
CREATE DATABASE IF NOT EXISTS rt;

-- 1-minute bars from market.quote (job market-bar-1m). Prices stay here for operators; Grafana's reader gets only the
-- non-price columns (clickhouse-init.sh grants), because quotes may not be shown to other users (08 4.2-1).
CREATE TABLE IF NOT EXISTS rt.market_bar_1m (
  market LowCardinality(String), symbol String, bar_start DateTime64(3, 'UTC'),
  open Decimal(38, 8), high Decimal(38, 8), low Decimal(38, 8), close Decimal(38, 8),
  volume Decimal(38, 8), tick_count UInt32,
  source LowCardinality(String), visibility LowCardinality(String), version UInt64
) ENGINE = ReplacingMergeTree(version)
PARTITION BY toYYYYMMDD(bar_start)
ORDER BY (market, symbol, bar_start)
TTL toDateTime(bar_start) + INTERVAL 30 DAY DELETE;

-- One row per fill of broker.execution (job today-pnl). Key = (order, execution number), so a fill read twice stays one
-- row. amount = quantity × price exactly (crypto quantities have 8 decimals, prices 8: 16 decimals).
CREATE TABLE IF NOT EXISTS rt.execution_fill (
  trading_date Date, order_id String, execution_no String,
  account_id String, broker LowCardinality(String), market LowCardinality(String),
  exchange LowCardinality(String), symbol String, side LowCardinality(String), currency LowCardinality(String),
  quantity Decimal(38, 8), price Decimal(38, 8), amount Decimal(38, 16), fee Decimal(38, 8), tax Decimal(38, 8),
  filled_at DateTime64(6, 'UTC'), event_id String, version UInt64
) ENGINE = ReplacingMergeTree(version)
PARTITION BY toYYYYMM(trading_date)
ORDER BY (trading_date, order_id, execution_no)
TTL trading_date + INTERVAL 30 DAY DELETE;

-- 오늘 손익 화면의 원천 (08 7.3 today-pnl): today's buys, sells, fees and taxes per account and symbol. Realized profit
-- needs the cost of shares bought on earlier days, which only the ledger knows; it is not computed here (08 7.3).
CREATE VIEW IF NOT EXISTS rt.pnl_today AS
SELECT trading_date, account_id, market, symbol, currency,
  count() AS fills,
  sumIf(quantity, side = 'BUY') AS buy_quantity, sumIf(amount, side = 'BUY') AS buy_amount,
  sumIf(quantity, side = 'SELL') AS sell_quantity, sumIf(amount, side = 'SELL') AS sell_amount,
  sum(fee) AS fee, sum(tax) AS tax,
  sumIf(f.amount, f.side = 'SELL') - sumIf(f.amount, f.side = 'BUY') - sum(f.fee) - sum(f.tax) AS net_cash,
  max(filled_at) AS last_fill_at
FROM rt.execution_fill AS f FINAL
GROUP BY trading_date, account_id, market, symbol, currency;

-- Totals over every account (Grafana "실시간 통계"): counts and sums only, no account and no price (4.2-1). The view
-- runs as its definer, so the Grafana reader needs no grant on the fill rows.
CREATE VIEW IF NOT EXISTS rt.trading_today DEFINER = pass_admin SQL SECURITY DEFINER AS
SELECT trading_date, market, currency,
  count() AS fills, uniqExact(order_id) AS orders_filled, uniqExact(account_id) AS accounts_traded,
  countIf(side = 'BUY') AS buy_fills, countIf(side = 'SELL') AS sell_fills,
  sumIf(amount, side = 'BUY') AS buy_amount, sumIf(amount, side = 'SELL') AS sell_amount,
  sum(fee) AS fee, sum(tax) AS tax
FROM rt.execution_fill FINAL
GROUP BY trading_date, market, currency;

-- One row per order with the times of its steps (job broker-quality). version = the order's aggregateVersion.
CREATE TABLE IF NOT EXISTS rt.order_quality (
  trading_date Date, order_id String, broker LowCardinality(String), market LowCardinality(String),
  source LowCardinality(String), status LowCardinality(String), reject_kind LowCardinality(String),
  created_at DateTime64(3, 'UTC'), sent_at Nullable(DateTime64(3, 'UTC')), accepted_at Nullable(DateTime64(3, 'UTC')),
  first_fill_at Nullable(DateTime64(3, 'UTC')), closed_at Nullable(DateTime64(3, 'UTC')),
  accept_ms Nullable(UInt32), ever_unknown UInt8, version UInt64
) ENGINE = ReplacingMergeTree(version)
PARTITION BY toYYYYMM(trading_date)
ORDER BY (trading_date, order_id)
TTL trading_date + INTERVAL 30 DAY DELETE;

-- Broker answers per minute (job broker-quality). failed = NOT_SENT, BROKER_REJECTED, RATE_LIMITED and UNKNOWN: the
-- broker side did not take the order. Risk and kill-switch refusals are counted apart (refused).
CREATE TABLE IF NOT EXISTS rt.broker_quality_1m (
  broker LowCardinality(String), minute DateTime('UTC'),
  decided UInt32, accepted UInt32, failed UInt32, unknown UInt32, refused UInt32, filled UInt32,
  accept_ms_p95 Nullable(Float64), version UInt64
) ENGINE = ReplacingMergeTree(version)
PARTITION BY toYYYYMMDD(minute)
ORDER BY (broker, minute)
TTL minute + INTERVAL 30 DAY DELETE;
