#!/bin/sh
# Creates or updates the outbox connector (08-데이터-관측.md 8.1). PUT .../config is idempotent.
# The DB password stays a `${env:...}` reference; Connect resolves it from its own environment.
set -eu
url="http://connect-outbox:8083"
i=0
until curl -fsS "$url/connectors" >/dev/null 2>&1; do
  i=$((i + 1)); [ "$i" -gt 60 ] && { echo "pass: Kafka Connect did not start"; exit 1; }
  sleep 2
done
curl -fsS -X PUT -H "Content-Type: application/json" --data @/etc/pass-cdc/outbox-connector.json "$url/connectors/outbox-delivery/config" >/dev/null
sleep 3
curl -fsS "$url/connectors/outbox-delivery/status"
echo
echo "pass: outbox connector registered"
