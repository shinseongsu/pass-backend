#!/bin/sh
# Temporal's two schemas and its account (01-공통-인프라.md 4.2: `temporal`, `temporal_visibility`, account `temporal`).
# Runs every `pnpm infra:up` and is idempotent, because the MySQL init scripts only run when the data volume is new.
set -eu
mysql -hmysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CREATE DATABASE IF NOT EXISTS temporal;
CREATE DATABASE IF NOT EXISTS temporal_visibility;
CREATE USER IF NOT EXISTS 'temporal'@'%' IDENTIFIED BY '${PASS_DB_TEMPORAL_PASSWORD}';
GRANT ALL PRIVILEGES ON temporal.* TO 'temporal'@'%';
GRANT ALL PRIVILEGES ON temporal_visibility.* TO 'temporal'@'%';
FLUSH PRIVILEGES;
SQL
echo "pass: temporal schemas and account ready"
