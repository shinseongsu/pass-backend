# Helpers for setup.sh: Polaris REST calls (management API and Iceberg REST API) with the root principal's token.
# Each call prints "<method> <path> -> <code>". A code other than 2xx or the allowed one (default 409 = already there)
# stops the setup. Response bodies are printed only on errors (a credentials reset answers with the secret).
polaris=http://polaris:8181
catalog=lakehouse

root_token() {
  curl -fsS -X POST "$polaris/api/catalog/v1/oauth/tokens" -d grant_type=client_credentials -d client_id=root \
    --data-urlencode "client_secret=$PASS_POLARIS_ROOT_CLIENT_SECRET" -d scope=PRINCIPAL_ROLE:ALL \
    | sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p'
}

call() { # call METHOD PATH [BODY] [ALLOWED_CODE]
  local method=$1 path=$2 body=${3:-} allow=${4:-409} code
  code=$(curl -sS -o /tmp/polaris-response -w '%{http_code}' -X "$method" "$polaris$path" \
    -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' ${body:+--data "$body"})
  case $code in
    2??|"$allow") echo "polaris $method $path -> $code" ;;
    *) echo "polaris $method $path -> $code $(head -c 400 /tmp/polaris-response)" >&2; return 1 ;;
  esac
}

# principal NAME CLIENT_ID SECRET PRINCIPAL_ROLE: the principal with a fixed client id and the local secret.
principal() {
  call POST /api/management/v1/principals "{\"principal\":{\"name\":\"$1\"}}"
  call POST "/api/management/v1/principals/$1/reset" "{\"clientId\":\"$2\",\"clientSecret\":\"$3\"}" >/dev/null
  echo "polaris principal $1 (client id $2) ready"
  call POST /api/management/v1/principal-roles "{\"principalRole\":{\"name\":\"$4\"}}"
  call PUT "/api/management/v1/principals/$1/principal-roles" "{\"principalRole\":{\"name\":\"$4\"}}"
}

# catalog_role ROLE PRINCIPAL_ROLE GRANT_JSON...: a catalog role holding the grants, given to the principal role.
catalog_role() {
  local role=$1 principal_role=$2 grant; shift 2
  call POST "/api/management/v1/catalogs/$catalog/catalog-roles" "{\"catalogRole\":{\"name\":\"$role\"}}"
  for grant in "$@"; do
    call PUT "/api/management/v1/catalogs/$catalog/catalog-roles/$role/grants" "{\"grant\":$grant}"
  done
  call PUT "/api/management/v1/principal-roles/$principal_role/catalog-roles/$catalog" "{\"catalogRole\":{\"name\":\"$role\"}}"
}
