#!/bin/sh
# Debezium account for Connect ② (14단계, 01 4.3, 08 4.1·8.2): replication rights plus SELECT on exactly the tables the
# connector captures (`table.include.list` of data/connect/analytics/cdc-mysql.json) — never auth, broker_kis or
# broker_kiwoom (AnalyticsCdcRulesTests). Idempotent; a table that is not created yet is granted on the next run.
set -eu
export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"
root="mysql -hmysql -uroot"
$root <<SQL
CREATE USER IF NOT EXISTS 'debezium_analytics'@'%' IDENTIFIED BY '${PASS_DB_DEBEZIUM_ANALYTICS_PASSWORD}';
ALTER USER 'debezium_analytics'@'%' IDENTIFIED BY '${PASS_DB_DEBEZIUM_ANALYTICS_PASSWORD}';
GRANT REPLICATION SLAVE, REPLICATION CLIENT, RELOAD, SHOW DATABASES, LOCK TABLES ON *.* TO 'debezium_analytics'@'%';
SQL
tables=$(sed -n 's/.*"table.include.list": "\([^"]*\)".*/\1/p' /etc/pass-lake/connectors/cdc-mysql.json | tr ',' ' ')
[ -n "$tables" ] || { echo "pass: no table.include.list in cdc-mysql.json" >&2; exit 1; }
for t in $tables; do
  schema=${t%%.*}; table=${t#*.}
  exists=$($root -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$schema' AND table_name='$table'")
  if [ "$exists" = "1" ]; then
    $root -e "GRANT SELECT ON \`$schema\`.\`$table\` TO 'debezium_analytics'@'%';"
  else
    echo "pass: $t not created yet (start its server once, then run pnpm infra:lake again)"
  fi
done
$root -e "FLUSH PRIVILEGES;"
echo "pass: debezium_analytics may read $(echo "$tables" | wc -w | tr -d ' ') tables"
