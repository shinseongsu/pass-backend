#!/bin/sh
# Creates or upgrades Temporal's tables with temporalio/admin-tools (00-기술-버전.md: auto-setup is retired).
set -eu
tool="temporal-sql-tool --plugin mysql8 --ep mysql -p 3306 -u temporal --pw $PASS_DB_TEMPORAL_PASSWORD"
schema=/etc/temporal/schema/mysql/v8
for db in temporal temporal_visibility; do
  dir=$schema/temporal/versioned
  [ "$db" = temporal_visibility ] && dir=$schema/visibility/versioned
  # setup-schema -v 0.0 only creates the version table; it fails harmlessly when it already exists.
  $tool --db "$db" setup-schema -v 0.0 >/dev/null 2>&1 || true
  $tool --db "$db" update-schema -d "$dir"
done
echo "pass: temporal tables up to date"
