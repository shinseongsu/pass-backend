#!/bin/sh
# Runs the SQL on standard input in ClickHouse as `pass_admin` and prints tab-separated rows (15단계 checks, check_rt.py).
# The admin password stays inside the one-shot container (read from compose.local.env there), never on this command line.
cd "$(dirname "$0")/.."
exec docker compose -f docker-compose.yml --profile rt run --rm -T --no-deps --entrypoint sh clickhouse-init -c \
  'CLICKHOUSE_USER=pass_admin CLICKHOUSE_PASSWORD="$PASS_CLICKHOUSE_PASSWORD" exec clickhouse-client --host clickhouse --multiquery --format TSV'
