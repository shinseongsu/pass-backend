#!/bin/sh
# Creates or updates the connectors of Connect ② (08 8.2). PUT .../config is idempotent.
#   13단계: iceberg-sink-events (domain events → bronze ev_*)
#   14단계: the sources cdc-mysql and cdc-vitess-account first (they create the cdc.* topics), then the sinks
#   iceberg-sink-cdc (MySQL schemas) and iceberg-sink-cdc-account (Vitess: its change events carry no database name,
#   so the keyspace is written into the table pattern) → bronze cdc_<schema>__<table>, append only. The topic patterns
#   are checked again every 30 s, so tables added later are picked up.
# Secrets stay `${env:...}` references; Connect resolves them from its own environment (allowlist in compose.yml).
set -eu
url="http://connect-analytics:8083"
connectors="iceberg-sink-events cdc-mysql cdc-vitess-account iceberg-sink-cdc iceberg-sink-cdc-account"
i=0
until curl -fsS "$url/connectors" >/dev/null 2>&1; do
  i=$((i + 1)); [ "$i" -gt 90 ] && { echo "pass: Kafka Connect ② did not start"; exit 1; }
  sleep 2
done
for name in $connectors; do
  curl -fsS -X PUT -H "Content-Type: application/json" --data @"/etc/pass-lake/connectors/$name.json" \
    "$url/connectors/$name/config" >/dev/null
done
sleep 8
for name in $connectors; do
  curl -fsS "$url/connectors/$name/status"
  echo
done
echo "pass: Connect ② connectors registered"
