#!/bin/sh
# `pnpm infra:rt` (15단계, 08 4.3·7.3): ClickHouse tables and logins, then the Flink session cluster and its five jobs.
# Needs the core profile (Kafka). The job jar is built on the host first (Gradle, Java 21 target). `--replace` cancels the
# running jobs and submits the new jar.
set -eu
cd "$(dirname "$0")/.."
compose="docker compose -f docker-compose.yml --profile core --profile rt"
$compose ps --status running --services | grep -qx kafka || { echo "pass: kafka is not running. Start it first (pnpm infra:up)." >&2; exit 1; }
../gradlew -p .. -q --console=plain :data:flink-jobs:fatJar
$compose up -d --wait clickhouse
$compose run --rm clickhouse-init
$compose up -d --wait flink-jobmanager flink-taskmanager
replace=0
[ "${1:-}" = "--replace" ] && replace=1
$compose run --rm -e PASS_FLINK_REPLACE=$replace flink-submit
echo "pass: rt ready — Flink http://127.0.0.1:18081, ClickHouse http://127.0.0.1:8123"
