#!/bin/sh
# Creates the topics in topics.yaml (and one .dlq per topic) on the local broker. Safe to run again.
set -eu
bootstrap="${KAFKA_BOOTSTRAP:-kafka:29092}"
bin=/opt/kafka/bin
days() { echo $(( ${1%d} * 86400000 )); }
create() {
  name="$1"; partitions="$2"; shift 2
  "$bin/kafka-topics.sh" --bootstrap-server "$bootstrap" --create --if-not-exists \
    --topic "$name" --partitions "$partitions" --replication-factor 1 "$@" >/dev/null
  echo "topic ok: $name"
}
grep -E '^- \{' /etc/kafka-topics/topics.yaml | while IFS= read -r line; do
  name=$(echo "$line" | sed -E 's/.*name: ([^,]+),.*/\1/')
  partitions=$(echo "$line" | sed -E 's/.*partitions: ([0-9]+),.*/\1/')
  cleanup=$(echo "$line" | sed -E 's/.*cleanup: ([a-z]+),.*/\1/')
  retention=$(echo "$line" | sed -E 's/.*retention: "?([^"}]+)"?\}.*/\1/')
  if [ "$cleanup" = compact ]; then
    # Compacted topics clean up quickly so a restarted reader sees only the latest value per key.
    create "$name" "$partitions" --config cleanup.policy=compact --config min.cleanable.dirty.ratio=0.1 --config segment.ms=3600000
  else
    create "$name" "$partitions" --config cleanup.policy=delete --config retention.ms="$(days "$retention")"
  fi
  # Dead-letter topic: one partition, 30 days (01 7.2, 7.4).
  create "$name.dlq" 1 --config cleanup.policy=delete --config retention.ms="$(days 30d)"
done
echo "pass: topics ready"
