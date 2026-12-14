#!/bin/bash
# Starts one Airflow part (api-server, scheduler, dag-processor, or `db migrate`) — 14단계, 08 9.1.
# compose's env_file brings every local password of infra/compose.local.env. This keeps the three Airflow needs, builds
# its settings from them, then removes every other PASS_* and MySQL value, so a DAG task cannot read them.
set -euo pipefail
db_password=$PASS_DB_AIRFLOW_PASSWORD
admin_password=$PASS_AIRFLOW_ADMIN_PASSWORD
jwt_secret=$PASS_AIRFLOW_JWT_SECRET
for name in $(compgen -e | grep -E '^(PASS_|MYSQL_)'); do unset "$name"; done

export AIRFLOW__DATABASE__SQL_ALCHEMY_CONN="postgresql+psycopg2://airflow:${db_password}@polaris-db:5432/airflow"
export AIRFLOW__API_AUTH__JWT_SECRET="$jwt_secret"
# Simple auth manager: one admin whose password is the local value. Written before start, so Airflow never
# generates (and prints) one of its own.
passwords=/tmp/airflow-passwords.json
printf '{"admin": "%s"}' "$admin_password" > "$passwords"
chmod 600 "$passwords"
export AIRFLOW__CORE__SIMPLE_AUTH_MANAGER_PASSWORDS_FILE="$passwords"
unset db_password admin_password jwt_secret

if [ "${1:-}" = "db" ]; then
  exec airflow db migrate
fi
exec airflow "$@"
