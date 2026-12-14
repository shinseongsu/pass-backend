#!/bin/sh
# Prometheus JMX exporter agent for Connect ② (14단계, 08 11.1·11.2: CDC lag `debezium_metrics_MilliSecondsBehindSource`,
# connector status). Downloaded on the host like the sink (company proxies re-sign HTTPS) and checked against the
# SHA-256 the release publishes. Maven Central stops at 1.0.1; newer releases are on GitHub only.
set -eu
cd "$(dirname "$0")"
version=$(sed -n 's/^ARG JMX_EXPORTER_VERSION=//p' Dockerfile)
jar="plugins/jmx_prometheus_javaagent-$version.jar"
if [ ! -f "$jar" ]; then
  mkdir -p plugins
  base="https://github.com/prometheus/jmx_exporter/releases/download/$version/jmx_prometheus_javaagent-$version.jar"
  curl -fsSL -o "$jar.part" "$base"
  expected=$(curl -fsSL "$base.sha256" | cut -d' ' -f1)
  actual=$(shasum -a 256 "$jar.part" | cut -d' ' -f1)
  if [ -z "$expected" ] || [ "$expected" != "$actual" ]; then rm -f "$jar.part"; echo "jmx exporter checksum mismatch" >&2; exit 1; fi
  mv "$jar.part" "$jar"
fi
echo "jmx exporter ready: $jar"
