#!/bin/sh
# Starts ClickHouse with the admin login `pass_admin` (local value PASS_CLICKHOUSE_PASSWORD). compose's env_file brings
# every local password; the server keeps only its own and drops the rest before it starts.
set -eu
export CLICKHOUSE_USER=pass_admin
export CLICKHOUSE_PASSWORD="$PASS_CLICKHOUSE_PASSWORD"
export CLICKHOUSE_DEFAULT_ACCESS_MANAGEMENT=1
for name in $(env | grep -oE '^(PASS|MYSQL)_[A-Z0-9_]+'); do unset "$name"; done
exec /entrypoint.sh
