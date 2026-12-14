#!/bin/bash
# Superset parts (14단계, 08 6장): `init` (metadata tables, admin user, roles), `server` (web on 8088), `setup`
# (Trino connection as the user `superset` + one dashboard, setup.py). Like data/airflow/run.sh this keeps only the
# values Superset needs and removes every other local password from the environment.
set -euo pipefail
db_password=$PASS_DB_SUPERSET_PASSWORD
admin_password=$PASS_SUPERSET_ADMIN_PASSWORD
export SUPERSET_SECRET_KEY=$PASS_SUPERSET_SECRET_KEY
for name in $(compgen -e | grep -E '^(PASS_|MYSQL_)'); do unset "$name"; done
export SUPERSET_DATABASE_URI="postgresql+psycopg2://superset:${db_password}@polaris-db:5432/superset"
unset db_password

case "${1:-server}" in
  init)
    superset db upgrade
    superset init
    # The admin user is made in Python so its password never appears as a command argument (visible in `ps`).
    ADMIN_PASSWORD=$admin_password python - <<'PY'
import os
from superset.app import create_app

app = create_app()
with app.app_context():
    sm = app.appbuilder.sm
    if sm.find_user(username="admin") is None:
        sm.add_user("admin", "pass", "admin", "admin@pass.local", sm.find_role("Admin"), password=os.environ["ADMIN_PASSWORD"])
        print("pass: superset admin created")
    else:
        print("pass: superset admin exists")
PY
    ;;
  setup)
    SUPERSET_ADMIN_PASSWORD=$admin_password exec python /opt/pass/setup.py ;;
  *)
    unset admin_password
    exec /usr/bin/run-server.sh ;;
esac
