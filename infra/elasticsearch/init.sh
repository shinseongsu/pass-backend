#!/bin/sh
# One role and one user per server, each limited to its own indices (01-공통-인프라.md 부록 C).
# Passwords come from the environment (compose.local.env locally); none are written here.
set -eu
es="http://elasticsearch:9200"
auth="elastic:${ELASTIC_PASSWORD}"
until curl -fsS -u "$auth" "$es/_cluster/health?wait_for_status=yellow&timeout=5s" >/dev/null; do sleep 2; done
curl -fsS -u "$auth" -X PUT "$es/_security/role/instrument_app" -H 'Content-Type: application/json' \
  -d '{"cluster":["monitor"],"indices":[{"names":["instrument","instrument-*"],"privileges":["all"]}]}' >/dev/null
printf '{"password":"%s","roles":["instrument_app"]}' "$PASS_ELASTIC_INSTRUMENT_PASSWORD" |
  curl -fsS -u "$auth" -X PUT "$es/_security/user/instrument_app" -H 'Content-Type: application/json' -d @- >/dev/null
# insight-server (17단계, 07 C4): the filing search copy `insight-docs` (alias) and its versions `insight-docs-v*`.
curl -fsS -u "$auth" -X PUT "$es/_security/role/insight_app" -H 'Content-Type: application/json' \
  -d '{"cluster":["monitor"],"indices":[{"names":["insight-docs","insight-docs-*"],"privileges":["all"]}]}' >/dev/null
printf '{"password":"%s","roles":["insight_app"]}' "$PASS_ELASTIC_INSIGHT_PASSWORD" |
  curl -fsS -u "$auth" -X PUT "$es/_security/user/insight_app" -H 'Content-Type: application/json' -d @- >/dev/null
echo "pass: elasticsearch users ready"
