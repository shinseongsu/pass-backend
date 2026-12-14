#!/bin/sh
# Starts a Flink JobManager or TaskManager (15단계). compose's env_file brings every local password; the jobs need only
# the ClickHouse writer login, so everything else is dropped before Flink starts.
set -eu
writer_password="${PASS_CLICKHOUSE_WRITER_PASSWORD:-}"
for name in $(env | grep -oE '^(PASS|MYSQL)_[A-Z0-9_]+' | grep -vE '^PASS_(KAFKA_BOOTSTRAP|CLICKHOUSE_URL)$'); do unset "$name"; done
export PASS_CLICKHOUSE_WRITER_PASSWORD="$writer_password"
unset writer_password
exec /docker-entrypoint.sh "$@"
