#!/bin/sh
# Tool metadata databases in the lake PostgreSQL (14단계, 08 4.1): `airflow` and `superset`, each with its own login
# that owns only its database. Idempotent: an existing role gets its local password set again.
set -eu
export PGPASSWORD="$PASS_DB_ICEBERG_CATALOG_PASSWORD"
psql="psql -h polaris-db -U polaris -d iceberg_catalog -v ON_ERROR_STOP=1 -q"
# Only Polaris (the owner) may open its catalog database.
$psql -c "REVOKE ALL ON DATABASE iceberg_catalog FROM PUBLIC;"
for tool in airflow superset; do
  case $tool in airflow) password=$PASS_DB_AIRFLOW_PASSWORD ;; superset) password=$PASS_DB_SUPERSET_PASSWORD ;; esac
  $psql <<SQL
SELECT 'CREATE ROLE $tool LOGIN' WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '$tool')\gexec
ALTER ROLE $tool WITH LOGIN PASSWORD '$password';
SELECT 'CREATE DATABASE $tool OWNER $tool' WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = '$tool')\gexec
REVOKE ALL ON DATABASE $tool FROM PUBLIC;
SQL
  echo "pass: postgres database $tool ready"
done
