#!/bin/bash
# lake-setup (13·14단계, 08 4.2·6·8.2장). Idempotent: every step accepts "already there".
#   1. Kafka topics of Connect ② (control topics of the three sinks, the CDC signal topic)   2. SeaweedFS bucket `lakehouse`
#   3. Polaris catalog `lakehouse` (S3 without STS: clients use their own keys) with namespaces bronze·silver·gold
#   4. principals and grants: connect_analytics creates and writes bronze only (CDC tables are made by the sink),
#   trino reads everything (Trino's own rules limit people further), dbt reads bronze and owns silver·gold,
#   maintenance rewrites and expires files everywhere but cannot create or drop tables   5. bronze ev_* tables.
set -euo pipefail
source /etc/pass-lake/polaris-api.sh

for topic in _connect-analytics.iceberg-control _connect-analytics.iceberg-control-cdc \
  _connect-analytics.iceberg-control-cdc-account _connect-analytics.signal; do
  /kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --create --if-not-exists --topic "$topic" \
    --partitions 1 --replication-factor 1 --config retention.ms=604800000 >/dev/null
  echo "kafka topic $topic ready"
done

code=$(curl -sS -o /tmp/bucket -w '%{http_code}' -X PUT --aws-sigv4 "aws:amz:us-east-1:s3" \
  --user "$PASS_S3_ACCESS_KEY:$PASS_S3_SECRET_KEY" http://seaweedfs:8333/lakehouse)
case $code in 200|409) echo "s3 bucket lakehouse ready ($code)" ;; *) echo "s3 bucket -> $code $(head -c 300 /tmp/bucket)" >&2; exit 1 ;; esac

for i in $(seq 1 60); do curl -fsS http://polaris:8182/q/health/ready >/dev/null 2>&1 && break; sleep 2; done
TOKEN=$(root_token)
[ -n "$TOKEN" ] || { echo "polaris root token failed" >&2; exit 1; }

call POST /api/management/v1/catalogs "{\"catalog\":{\"name\":\"$catalog\",\"type\":\"INTERNAL\",
  \"properties\":{\"default-base-location\":\"s3://lakehouse/\"},
  \"storageConfigInfo\":{\"storageType\":\"S3\",\"allowedLocations\":[\"s3://lakehouse/\"],\"region\":\"us-east-1\",
    \"endpoint\":\"http://seaweedfs:8333\",\"pathStyleAccess\":true,\"stsUnavailable\":true}}}"
for ns in bronze silver gold; do
  call POST "/api/catalog/v1/$catalog/namespaces" "{\"namespace\":[\"$ns\"]}"
done

principal connect_analytics connect-analytics "$PASS_POLARIS_CONNECT_CLIENT_SECRET" lake_writer
principal trino trino "$PASS_POLARIS_TRINO_CLIENT_SECRET" lake_reader
principal dbt dbt "$PASS_POLARIS_DBT_CLIENT_SECRET" lake_transformer
principal maintenance maintenance "$PASS_POLARIS_MAINTENANCE_CLIENT_SECRET" lake_maintainer
catalog_role bronze_writer lake_writer \
  '{"type":"catalog","privilege":"NAMESPACE_LIST"}' \
  '{"type":"namespace","namespace":["bronze"],"privilege":"TABLE_WRITE_DATA"}' \
  '{"type":"namespace","namespace":["bronze"],"privilege":"TABLE_CREATE"}' \
  '{"type":"namespace","namespace":["bronze"],"privilege":"TABLE_WRITE_PROPERTIES"}'
catalog_role lake_reader lake_reader \
  '{"type":"catalog","privilege":"NAMESPACE_LIST"}' '{"type":"catalog","privilege":"NAMESPACE_READ_PROPERTIES"}' \
  '{"type":"catalog","privilege":"TABLE_LIST"}' '{"type":"catalog","privilege":"VIEW_LIST"}' \
  '{"type":"catalog","privilege":"TABLE_READ_DATA"}'
catalog_role silver_gold_owner lake_transformer \
  '{"type":"catalog","privilege":"NAMESPACE_LIST"}' '{"type":"catalog","privilege":"NAMESPACE_READ_PROPERTIES"}' \
  '{"type":"catalog","privilege":"VIEW_LIST"}' \
  '{"type":"namespace","namespace":["bronze"],"privilege":"TABLE_LIST"}' \
  '{"type":"namespace","namespace":["bronze"],"privilege":"TABLE_READ_DATA"}' \
  '{"type":"namespace","namespace":["silver"],"privilege":"TABLE_FULL_METADATA"}' \
  '{"type":"namespace","namespace":["silver"],"privilege":"TABLE_WRITE_DATA"}' \
  '{"type":"namespace","namespace":["gold"],"privilege":"TABLE_FULL_METADATA"}' \
  '{"type":"namespace","namespace":["gold"],"privilege":"TABLE_WRITE_DATA"}'
catalog_role file_maintainer lake_maintainer \
  '{"type":"catalog","privilege":"NAMESPACE_LIST"}' '{"type":"catalog","privilege":"NAMESPACE_READ_PROPERTIES"}' \
  '{"type":"catalog","privilege":"TABLE_LIST"}' '{"type":"catalog","privilege":"VIEW_LIST"}' \
  '{"type":"catalog","privilege":"TABLE_WRITE_DATA"}' \
  '{"type":"catalog","privilege":"TABLE_WRITE_PROPERTIES"}'

source /etc/pass-lake/tables.sh
echo "pass: lake ready"
