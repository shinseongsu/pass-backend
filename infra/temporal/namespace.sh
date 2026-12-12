#!/bin/sh
# Registers the one namespace `pass` with 7 days of history (01-공통-인프라.md 9장). Already there is fine.
set -eu
tries=0
until temporal operator cluster health --address temporal:7233 2>/dev/null | grep -q SERVING; do
  tries=$((tries + 1))
  if [ "$tries" -ge 60 ]; then echo "pass: temporal did not become ready"; exit 1; fi
  sleep 2
done
if temporal operator namespace describe --address temporal:7233 --namespace pass >/dev/null 2>&1; then
  echo "pass: temporal namespace exists"
else
  temporal operator namespace create --address temporal:7233 --namespace pass --retention 7d
  echo "pass: temporal namespace created"
fi
