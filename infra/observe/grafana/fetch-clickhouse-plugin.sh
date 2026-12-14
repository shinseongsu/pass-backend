#!/bin/sh
# Downloads Grafana's official ClickHouse data source plugin on the host and checks the SHA-256 that grafana.com publishes
# for it (15단계, 08 11.3). Done on the host for the same reason as elasticsearch/fetch-nori.sh: networks that re-sign
# HTTPS are trusted by the host only. Grafana loads it from plugins/ (mounted read-only).
set -eu
cd "$(dirname "$0")"
version=4.25.0
case "$(docker info --format '{{.Architecture}}')" in
  aarch64|arm64) arch=arm64; sha=5846a45343add274e95cf4ed1a6fd66264a05116037a0ad4c85663b621384f8c ;;
  x86_64|amd64) arch=amd64; sha=59864421f486e0a51e0e8831128a60da3b83e94e88ee23b2967fab5198cbc747 ;;
  *) echo "pass: no ClickHouse plugin build for this Docker architecture" >&2; exit 1 ;;
esac
target=plugins/grafana-clickhouse-datasource
if [ -f "plugins/.clickhouse-$version-$arch" ]; then echo "clickhouse plugin ready: $version $arch"; exit 0; fi
mkdir -p plugins
zip=plugins/clickhouse-$version-$arch.zip
curl -fsSL -o "$zip.part" "https://grafana.com/api/plugins/grafana-clickhouse-datasource/versions/$version/download?os=linux&arch=$arch"
actual=$(shasum -a 256 "$zip.part" | cut -d' ' -f1)
if [ "$actual" != "$sha" ]; then rm -f "$zip.part"; echo "clickhouse plugin checksum mismatch" >&2; exit 1; fi
rm -rf "$target" && unzip -q "$zip.part" -d plugins && rm -f "$zip.part"
touch "plugins/.clickhouse-$version-$arch"
echo "clickhouse plugin ready: $version $arch"
