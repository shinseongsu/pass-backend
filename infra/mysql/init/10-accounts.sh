#!/bin/sh
# One schema and one account per server (01-공통-인프라.md 4.2, 09-회원-가상계좌.md).
# Each account gets its own schema only; other schemas are not even readable.
# Passwords come from the environment (compose.local.env locally); none are written here.
# Safe to run again: `pnpm infra:up` re-runs it on an existing database so new grants reach old local volumes.
# TRIGGER: Flyway scripts make audit tables insert-only with triggers (아키텍처 점검 E-2) — now only the migrator has it.
set -eu

create() {
  schema="$1"; password="$2"; migrator="$3"
  # App account: rows only (결정 C4, 보안 S-22) — it cannot TRUNCATE, DROP or remove the insert-only triggers.
  # Migrator account `<schema>_migrator`: Flyway only (tables, indexes, triggers, seed rows). A volume made before this
  # split keeps the old triggers' DEFINER (`<schema>_app`); they still refuse UPDATE/DELETE (privilege error instead of
  # the trigger's own message). REVOKE runs every time so old local volumes lose the DDL rights too.
  mysql -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CREATE DATABASE IF NOT EXISTS \`${schema}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
CREATE USER IF NOT EXISTS '${schema}_app'@'%' IDENTIFIED BY '${password}';
GRANT SELECT, INSERT, UPDATE, DELETE ON \`${schema}\`.* TO '${schema}_app'@'%';
REVOKE IF EXISTS CREATE, ALTER, INDEX, DROP, REFERENCES, TRIGGER ON \`${schema}\`.* FROM '${schema}_app'@'%';
CREATE USER IF NOT EXISTS '${schema}_migrator'@'%' IDENTIFIED BY '${migrator}';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, DROP, REFERENCES, TRIGGER ON \`${schema}\`.* TO '${schema}_migrator'@'%';
SQL
}

create auth             "$PASS_DB_AUTH_PASSWORD"             "$PASS_DB_AUTH_MIGRATOR_PASSWORD"
create admin            "$PASS_DB_ADMIN_PASSWORD"            "$PASS_DB_ADMIN_MIGRATOR_PASSWORD"
create instrument       "$PASS_DB_INSTRUMENT_PASSWORD"       "$PASS_DB_INSTRUMENT_MIGRATOR_PASSWORD"
create trade            "$PASS_DB_TRADE_PASSWORD"            "$PASS_DB_TRADE_MIGRATOR_PASSWORD"
create risk             "$PASS_DB_RISK_PASSWORD"             "$PASS_DB_RISK_MIGRATOR_PASSWORD"
create strategy         "$PASS_DB_STRATEGY_PASSWORD"         "$PASS_DB_STRATEGY_MIGRATOR_PASSWORD"
create notification     "$PASS_DB_NOTIFICATION_PASSWORD"     "$PASS_DB_NOTIFICATION_MIGRATOR_PASSWORD"
create corporate_action "$PASS_DB_CORPORATE_ACTION_PASSWORD" "$PASS_DB_CORPORATE_ACTION_MIGRATOR_PASSWORD"
create insight          "$PASS_DB_INSIGHT_PASSWORD"          "$PASS_DB_INSIGHT_MIGRATOR_PASSWORD"
create broker_virtual   "$PASS_DB_BROKER_VIRTUAL_PASSWORD"   "$PASS_DB_BROKER_VIRTUAL_MIGRATOR_PASSWORD"
# Same as my.cnf, for a server started before that line existed (takes effect at once, kept across restarts).
mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "SET PERSIST log_bin_trust_function_creators = ON; FLUSH PRIVILEGES;"
echo "pass: schemas and accounts created"
