#!/bin/sh
# Downloads the official nori plugin on the host and checks Elastic's published SHA-512 before the image build.
# Done on the host because networks that re-sign HTTPS (company proxies) are often trusted by the host only.
set -eu
cd "$(dirname "$0")"
version=$(sed -n 's/^ARG ES_VERSION=//p' Dockerfile)
file="analysis-nori-$version.zip"
url="https://artifacts.elastic.co/downloads/elasticsearch-plugins/analysis-nori/$file"
mkdir -p plugins
if [ ! -f "plugins/$file" ]; then
  curl -fsSL -o "plugins/$file.part" "$url"
  expected=$(curl -fsSL "$url.sha512" | cut -d' ' -f1)
  actual=$(shasum -a 512 "plugins/$file.part" | cut -d' ' -f1)
  if [ "$expected" != "$actual" ]; then rm -f "plugins/$file.part"; echo "nori checksum mismatch" >&2; exit 1; fi
  mv "plugins/$file.part" "plugins/$file"
fi
echo "nori plugin ready: $file"
