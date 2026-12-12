#!/bin/sh
# Starts local infrastructure (01-공통-인프라.md 부록 A): long-running services first, then the one-shot setup jobs.
# `up --wait` would count the setup jobs exiting as a failure, so they run separately and must succeed.
set -eu
cd "$(dirname "$0")"
sh elasticsearch/fetch-nori.sh
compose="docker compose -f docker-compose.yml --profile core --profile search --profile workflow --profile cdc --profile vitess"
$compose up -d --build --wait mysql redis mailpit kafka elasticsearch vitess
# Schemas and server accounts again (idempotent): an existing volume gets grants added after it was first created.
$compose exec -T mysql sh /docker-entrypoint-initdb.d/10-accounts.sh 2>&1 | grep -v "Using a password"
$compose run --rm kafka-init
$compose run --rm elasticsearch-init
# Temporal (workflow profile): account → tables → server → namespace `pass` → web UI on 127.0.0.1:8233.
$compose run --rm temporal-db-init
$compose run --rm temporal-schema
$compose up -d --wait temporal
$compose run --rm temporal-namespace
$compose up -d temporal-ui
# Outbox delivery (cdc profile): Debezium account → Kafka Connect ① on 127.0.0.1:8383 → connector `outbox-delivery`.
$compose run --rm cdc-db-init
$compose up -d --wait connect-outbox
$compose run --rm cdc-register
echo "pass: infrastructure ready"
