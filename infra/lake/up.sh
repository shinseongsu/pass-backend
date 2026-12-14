#!/bin/sh
# `pnpm infra:lake` (13·14단계): starts the lake profile next to a running core profile (Kafka, MySQL) and Vitess.
# Order: sink plugin (host download + checksum) → SeaweedFS, catalog DB → Polaris realm → Polaris → setup → CDC account
# → Connect ②, Trino → connectors (two Iceberg sinks, CDC of MySQL and of the Vitess keyspace `account`).
set -eu
cd "$(dirname "$0")/.."
sh lake/connect/fetch-iceberg-sink.sh
sh lake/connect/fetch-jmx-exporter.sh
compose="docker compose -f docker-compose.yml --profile core --profile vitess --profile lake"
running=$($compose ps --status running --services)
for service in kafka mysql vitess; do
  echo "$running" | grep -qx "$service" || { echo "pass: $service is not running. Start it first (pnpm infra:up)." >&2; exit 1; }
done
$compose up -d --wait seaweedfs polaris-db
$compose run --rm polaris-bootstrap
$compose up -d --wait polaris
$compose run --rm lake-setup
$compose run --rm lake-cdc-db-init
$compose up -d --build --wait connect-analytics trino
$compose run --rm lake-register
echo "pass: lake ready — Trino http://127.0.0.1:${PASS_TRINO_HOST_PORT:-18080} (user pass_admin), Polaris http://127.0.0.1:8181"
