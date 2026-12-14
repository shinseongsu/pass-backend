#!/bin/sh
# `pnpm infra:observe` (10·15단계, 08 11장): Prometheus, Grafana (+ ClickHouse plugin), Jaeger, and the ClickStack log path:
# ClickHouse (tables and logins), OpenTelemetry Collector on 127.0.0.1:4317/4318, HyperDX on 127.0.0.1:18086.
set -eu
cd "$(dirname "$0")/.."
sh observe/grafana/fetch-clickhouse-plugin.sh
compose="docker compose -f docker-compose.yml --profile observe"
$compose up -d --wait clickhouse
$compose run --rm clickhouse-init
$compose up -d prometheus jaeger grafana otel-collector
$compose up -d --wait hyperdx
$compose run --rm hyperdx-setup
echo "pass: observe ready — Grafana http://127.0.0.1:3001, HyperDX http://127.0.0.1:18086 (operator@pass.local), Jaeger http://127.0.0.1:16686"
