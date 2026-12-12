#!/bin/bash
# Local Vitess for account-server (03 4.1, 01 부록 A, 사용자 결정 2026-12-09: 로컬도 Vitess).
# vttestserver = one vtcombo process (vtgate + vttablets) and one mysqld holding every shard.
# Keyspaces: `account` (sharded, 2 shards so shard routing is exercised locally, vindex user_id) and `account_meta`
# (unsharded: Flyway history and other tables without a user). The VSchema itself comes from account-server's Flyway
# migrations (`ALTER VSCHEMA`), so the vschema.json files written here only say "sharded".
# --persistent-mode + --data-dir keep data and VSchema changes across restarts (volume `vitess-data`).
# Ports: PORT=15303 → gRPC 15304 (Debezium Vitess connector, Docker network only), vtgate MySQL 15306.
# vttestserver has no MySQL user/password option: any user name logs in locally (03 4.1 "로컬은 권한 확인 못 함").
set -euo pipefail
data=/vt/vtdataroot/pass
ready="$data/.pass-ready"
# A first start that was killed half way leaves a data directory mysqld can never open again ("data files are
# corrupt"). Only a start that reached "ready" below leaves the marker, so anything else is thrown away and rebuilt.
if [ -d "$data" ] && [ ! -f "$ready" ]; then
  echo "pass-vitess: no ready marker, removing unfinished data directory"
  rm -rf "${data:?}"/*
fi
mkdir -p "$data"
rm -vf "$data"/*/mysql.sock "$data"/*/mysql.sock.lock
[ -d /vt/schema ] || /vt/setup_vschema_folder.sh account,account_meta 2,1
/vt/bin/vttestserver \
  --port 15303 \
  --keyspaces account,account_meta \
  --num-shards 2,1 \
  --mysql-bind-host 0.0.0.0 \
  --vtcombo-bind-host 0.0.0.0 \
  --mysql-server-version 8.4.6-Vitess \
  --charset utf8mb4 \
  --foreign-key-mode disallow \
  --enable-direct-ddl \
  --enable-online-ddl=false \
  --vschema-ddl-authorized-users % \
  --persistent-mode \
  --data-dir "$data" \
  --schema-dir /vt/schema/ &
server=$!
# docker stop sends TERM to this shell; pass it on so mysqld shuts down cleanly.
trap 'kill -TERM "$server" 2>/dev/null; wait "$server"' TERM INT
until mysql -h127.0.0.1 -P15306 -uroot -e 'SELECT 1' >/dev/null 2>&1; do
  kill -0 "$server" 2>/dev/null || { wait "$server"; exit 1; }
  sleep 1
done
touch "$ready"
echo "pass-vitess: ready on 15306"
wait "$server"
