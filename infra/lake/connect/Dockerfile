# Kafka Connect ② (analytics, 08 8.2·8.3): the same Debezium image as Connect ① plus the Iceberg sink plugin.
# The plugin jars are fetched and checksum-checked on the host first (fetch-iceberg-sink.sh, fetch-jmx-exporter.sh,
# run by `pnpm infra:lake`).
ARG ICEBERG_SINK_VERSION=1.9.2
ARG JMX_EXPORTER_VERSION=1.7.0
FROM quay.io/debezium/connect:3.8.0.Beta1
ARG ICEBERG_SINK_VERSION
ARG JMX_EXPORTER_VERSION
COPY plugins/iceberg-kafka-connect-${ICEBERG_SINK_VERSION}/ /kafka/connect/iceberg-kafka-connect/
# 14단계: metrics for Prometheus (CDC lag, connector status), see jmx-exporter.yml and compose KAFKA_OPTS.
COPY plugins/jmx_prometheus_javaagent-${JMX_EXPORTER_VERSION}.jar /kafka/jmx/jmx_prometheus_javaagent.jar
COPY jmx-exporter.yml /kafka/jmx/jmx-exporter.yml
