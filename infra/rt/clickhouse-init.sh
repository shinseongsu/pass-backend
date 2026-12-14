#!/bin/sh
# Runs once per `pnpm infra:rt` / `pnpm infra:observe` (idempotent, 15단계, 08 4.3): the tables in data/clickhouse in
# file order, then one login per use with only what it needs. Passwords are local values from compose.local.env; they go
# to ClickHouse on standard input, never on a command line, and ClickHouse hides them in its own logs.
set -eu
export CLICKHOUSE_USER=pass_admin
export CLICKHOUSE_PASSWORD="$PASS_CLICKHOUSE_PASSWORD"
ch() { clickhouse-client --host clickhouse --multiquery; }
for file in /etc/pass-clickhouse/sql/V*.sql; do
  echo "pass: clickhouse $(basename "$file")"
  ch < "$file"
done

user() {  # name, password: creates the login or resets its password
  printf "CREATE USER IF NOT EXISTS %s IDENTIFIED WITH sha256_password BY '%s';\n" "$1" "$2"
  printf "ALTER USER %s IDENTIFIED WITH sha256_password BY '%s';\n" "$1" "$2"
}
{
  echo "CREATE SETTINGS PROFILE IF NOT EXISTS pass_reader SETTINGS max_memory_usage = 402653184, max_execution_time = 30;"
  user rt_writer "$PASS_CLICKHOUSE_WRITER_PASSWORD"
  user rt_reader "$PASS_CLICKHOUSE_READER_PASSWORD"
  user otel_writer "$PASS_CLICKHOUSE_OTEL_PASSWORD"
  user hyperdx_reader "$PASS_CLICKHOUSE_HYPERDX_PASSWORD"
  echo "ALTER USER rt_reader SETTINGS PROFILE pass_reader; ALTER USER hyperdx_reader SETTINGS PROFILE pass_reader;"
  # Flink jobs: write the real-time tables only.
  for table in rt.market_bar_1m rt.execution_fill rt.order_quality rt.broker_quality_1m obs.pipeline_latency_1m; do
    echo "GRANT INSERT, SELECT ON $table TO rt_writer;"
  done
  # Grafana: totals, broker answers, delays, alerts. Bars without their prices (08 4.2-1: quotes are not shown to others).
  for table in rt.trading_today rt.broker_quality_1m rt.order_quality obs.pipeline_latency_1m obs.data_alert; do
    echo "GRANT SELECT ON $table TO rt_reader;"
  done
  echo "GRANT SELECT(market, symbol, bar_start, tick_count, source, visibility, version) ON rt.market_bar_1m TO rt_reader;"
  # OpenTelemetry Collector: makes and fills its own log and span tables in `otel`. HyperDX reads them.
  echo "GRANT CREATE DATABASE, CREATE TABLE, CREATE VIEW, INSERT, SELECT ON otel.* TO otel_writer;"
  echo "GRANT SELECT ON otel.* TO hyperdx_reader;"
} | ch
echo "pass: clickhouse ready"
