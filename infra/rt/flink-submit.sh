#!/bin/sh
# Submits the five jobs of data/flink-jobs (08 7.3) to the session cluster, skipping those already running, so running
# `pnpm infra:rt` again is safe. A job restarted this way resumes from its committed Kafka offsets (group data-flink-<job>).
set -eu
jar=/opt/pass/jobs/flink-jobs-all.jar
[ -f "$jar" ] || { echo "pass: $jar is missing (./gradlew :data:flink-jobs:shadowJar)" >&2; exit 1; }
rest=http://flink-jobmanager:8081
# `pnpm infra:rt --replace` after changing the jobs: cancel the running ones first. Their state starts empty again; the
# Kafka offsets come from the groups' last commit and the alert versions are times, so nothing is counted twice.
if [ "${PASS_FLINK_REPLACE:-}" = "1" ]; then
  for id in $(curl -fsS "$rest/jobs/overview" | tr '{' '\n' | grep '"state":"RUNNING"' | grep '"name":"pass-' | grep -oE '"jid":"[0-9a-f]+"' | cut -d'"' -f4); do
    flink cancel -m flink-jobmanager:8081 "$id" >/dev/null && echo "pass: flink cancelled $id"
  done
  sleep 3
fi
running=$(curl -fsS "$rest/jobs/overview" | tr '{' '\n' | grep '"state":"RUNNING"' | grep -oE '"name":"[^"]+"' || true)
for job in market-bar-1m today-pnl broker-quality pipeline-latency anomaly; do
  if echo "$running" | grep -q "\"name\":\"pass-$job\""; then echo "pass: flink $job already running"; continue; fi
  flink run -d -m flink-jobmanager:8081 -c com.pass.data.flink.presentation.JobMainKt "$jar" "$job" | grep -E "JobID|Job has been submitted" || exit 1
done
