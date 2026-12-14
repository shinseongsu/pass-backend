#!/bin/sh
# Downloads the Apache Iceberg Kafka Connect sink on the host and checks the SHA-1 that Confluent Hub publishes for the
# ASF build (08 14장 5). Done on the host for the same reason as elasticsearch/fetch-nori.sh (company proxies re-sign HTTPS).
# Iceberg 1.12.0 ships no packaged sink (only a source build); 1.9.2 is the newest ASF zip (00-기술-버전.md).
set -eu
cd "$(dirname "$0")"
version=$(sed -n 's/^ARG ICEBERG_SINK_VERSION=//p' Dockerfile)
api="https://api.hub.confluent.io/api/plugins/iceberg/iceberg-kafka-connect/versions/$version"
dir="plugins/iceberg-kafka-connect-$version"
if [ ! -d "$dir" ]; then
  mkdir -p plugins
  expected=$(curl -fsSL "$api" | tr ',' '\n' | sed -n 's/.*"sha1":"\([0-9a-f]*\)".*/\1/p' | head -1)
  curl -fsSL -o "plugins/sink.zip.part" "https://hub-downloads.confluent.io/api/plugins/iceberg/iceberg-kafka-connect/versions/$version/iceberg-iceberg-kafka-connect-$version.zip"
  actual=$(shasum -a 1 plugins/sink.zip.part | cut -d' ' -f1)
  if [ -z "$expected" ] || [ "$expected" != "$actual" ]; then rm -f plugins/sink.zip.part; echo "iceberg sink checksum mismatch" >&2; exit 1; fi
  rm -rf plugins/unzip && mkdir plugins/unzip
  unzip -q plugins/sink.zip.part "iceberg-iceberg-kafka-connect-$version/lib/*" -d plugins/unzip
  mv "plugins/unzip/iceberg-iceberg-kafka-connect-$version/lib" "$dir"
  rm -rf plugins/unzip plugins/sink.zip.part
fi
echo "iceberg sink ready: $dir ($(ls "$dir" | wc -l | tr -d ' ') jars)"
