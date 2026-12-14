#!/bin/sh
# Runs once per `pnpm infra:observe` (15단계): registers the local operator login of HyperDX the first time, which also
# creates the ClickHouse connection and the Logs/Traces sources (DEFAULT_* in hyperdx-start.sh). Later runs see the team
# and do nothing. The password is the local value PASS_HYPERDX_ADMIN_PASSWORD; it goes in the request body only.
set -eu
api=http://hyperdx:18086/api
for _ in $(seq 1 60); do curl -fsS "$api/installation" >/dev/null 2>&1 && break; sleep 2; done
if curl -fsS "$api/installation" | grep -q '"isTeamExisting":true'; then echo "pass: hyperdx login exists"; exit 0; fi
body=$(printf '{"email":"operator@pass.local","password":"%s","confirmPassword":"%s"}' "$PASS_HYPERDX_ADMIN_PASSWORD" "$PASS_HYPERDX_ADMIN_PASSWORD")
code=$(printf '%s' "$body" | curl -sS -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' --data-binary @- "$api/register/password")
[ "$code" = 200 ] || { echo "pass: hyperdx registration answered $code" >&2; exit 1; }
echo "pass: hyperdx login operator@pass.local made (password: PASS_HYPERDX_ADMIN_PASSWORD in infra/compose.local.env)"
