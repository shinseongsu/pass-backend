# Elasticsearch with the official Korean analyzer (nori) for instrument search (03-조회-계좌-종목.md 4.3).
# The plugin zip is fetched and checksum-checked on the host first (fetch-nori.sh, run by `pnpm infra:up`).
ARG ES_VERSION=9.5.7
FROM elasticsearch:${ES_VERSION}
ARG ES_VERSION
COPY plugins/analysis-nori-${ES_VERSION}.zip /tmp/analysis-nori.zip
RUN bin/elasticsearch-plugin install --batch file:///tmp/analysis-nori.zip
