#!/bin/sh
# Debezium account for Connect ① (01-공통-인프라.md 4.3): replication rights plus SELECT on the outbox tables only.
# Runs on every `pnpm infra:up` (idempotent). A table-level grant needs the table to exist, so each server's outbox is
# granted once its Flyway has run; before that Debezium learns the new table from the binlog DDL anyway.
set -eu
root="mysql -hmysql -uroot -p$MYSQL_ROOT_PASSWORD"
$root <<SQL
CREATE USER IF NOT EXISTS 'debezium_outbox'@'%' IDENTIFIED BY '${PASS_DB_DEBEZIUM_OUTBOX_PASSWORD}';
GRANT REPLICATION SLAVE, REPLICATION CLIENT, RELOAD, SHOW DATABASES ON *.* TO 'debezium_outbox'@'%';
SQL
for schema in $OUTBOX_SCHEMAS; do
  exists=$($root -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$schema' AND table_name='outbox'")
  if [ "$exists" = "1" ]; then
    $root -e "GRANT SELECT ON \`$schema\`.outbox TO 'debezium_outbox'@'%';"
    echo "pass: debezium_outbox may read $schema.outbox"
  else
    echo "pass: $schema.outbox not created yet (start the server once, then run pnpm infra:up again)"
  fi
done
$root -e "FLUSH PRIVILEGES;"
