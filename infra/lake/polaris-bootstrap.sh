#!/bin/sh
# Creates Polaris's tables in PostgreSQL and the realm POLARIS with the root principal (client id `root`). The root
# principal only runs lake-setup; Connect ② and Trino get their own principals there. Safe to run again.
set -u
export QUARKUS_DATASOURCE_PASSWORD="$PASS_DB_ICEBERG_CATALOG_PASSWORD"
# java directly: run-java.sh echoes the whole command line, secret included, into the log.
out=$(java -XX:MaxRAMPercentage=50 -jar /deployments/polaris-admin-tool.jar bootstrap -r POLARIS -c "POLARIS,root,$PASS_POLARIS_ROOT_CLIENT_SECRET" 2>&1)
code=$?
echo "$out" | grep -v -i "secret" | tail -5
if [ "$code" -ne 0 ] && ! echo "$out" | grep -q -i "already been bootstrapped"; then
  echo "pass: polaris bootstrap failed" >&2; exit 1
fi
echo "pass: polaris realm ready"
