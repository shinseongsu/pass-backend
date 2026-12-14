#!/bin/sh
# `pnpm infra:data` (14단계): Airflow (LocalExecutor) next to a running lake. `pnpm infra:data superset` also starts
# Superset (사용자 결정: 필요할 때만). Order: metadata databases → Airflow tables → scheduler, DAG processor, web.
set -eu
cd "$(dirname "$0")/.."
compose="docker compose -f docker-compose.yml --profile core --profile lake --profile data"
$compose ps --status running --services | grep -qx trino || { echo "pass: start the lake first (pnpm infra:lake)" >&2; exit 1; }
$compose run --rm lake-meta-init
$compose build airflow-init
$compose run --rm airflow-init
$compose up -d --wait airflow-api-server airflow-scheduler airflow-dag-processor
if [ "${1:-}" = "superset" ]; then
  $compose build superset-init
  $compose run --rm superset-init
  $compose up -d --wait superset
  $compose run --rm superset-setup
  echo "pass: Superset http://127.0.0.1:18088 (admin, password PASS_SUPERSET_ADMIN_PASSWORD in infra/compose.local.env)"
fi
echo "pass: Airflow http://127.0.0.1:18083 (admin, password PASS_AIRFLOW_ADMIN_PASSWORD in infra/compose.local.env)"
