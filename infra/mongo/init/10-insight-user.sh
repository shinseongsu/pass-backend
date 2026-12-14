#!/bin/sh
# Runs once on a new volume (mongo image entrypoint): the insight-server account, readWrite on database `insight` only
# (01-공통-인프라.md 부록 C). The password comes from the environment (compose.local.env locally); none is written here.
set -eu
mongosh --quiet -u root -p "$MONGO_INITDB_ROOT_PASSWORD" --authenticationDatabase admin admin <<JS
db.getSiblingDB("insight").createUser({ user: "insight_app", pwd: "$PASS_MONGO_INSIGHT_PASSWORD", roles: [{ role: "readWrite", db: "insight" }] });
JS
echo "pass: mongo insight_app ready"
