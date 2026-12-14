-- Observation tables (15단계, 08 4.3·11장). TTL 30 days.
CREATE DATABASE IF NOT EXISTS obs;
-- Server logs and spans (ClickStack, 08 11.6). The OpenTelemetry Collector creates its tables here itself
-- (otel_logs 14 days, otel_traces 3 days — infra/observe/otel-collector.yaml).
CREATE DATABASE IF NOT EXISTS otel;

-- Delivery delay per minute (job pipeline-latency): outbox topics = Kafka time − event occurredAt, CDC topics = Kafka
-- time − source.ts_ms. Milliseconds.
CREATE TABLE IF NOT EXISTS obs.pipeline_latency_1m (
  pipeline LowCardinality(String), source String, minute DateTime('UTC'),
  events UInt32, p50_ms Float64, p95_ms Float64, max_ms Float64, version UInt64
) ENGINE = ReplacingMergeTree(version)
PARTITION BY toYYYYMMDD(minute)
ORDER BY (pipeline, source, minute)
TTL minute + INTERVAL 30 DAY DELETE;

-- Every data.alert as it was sent (Grafana "열린 알림"). Read straight from Kafka by ClickHouse (no processing needed).
CREATE TABLE IF NOT EXISTS obs.data_alert (
  occurred_at DateTime64(3, 'UTC'), event_id String, alert_type LowCardinality(String),
  severity LowCardinality(String), state LowCardinality(String), dedupe_key String, version UInt64,
  message String, observed_value String, threshold String, unit LowCardinality(String), producer LowCardinality(String)
) ENGINE = MergeTree
PARTITION BY toYYYYMMDD(occurred_at)
ORDER BY (occurred_at, dedupe_key)
TTL toDateTime(occurred_at) + INTERVAL 30 DAY DELETE;

CREATE TABLE IF NOT EXISTS obs.data_alert_queue (raw String) ENGINE = Kafka
SETTINGS kafka_broker_list = 'kafka:29092', kafka_topic_list = 'data.alert', kafka_group_name = 'clickhouse-data-alert',
  kafka_format = 'JSONAsString', kafka_num_consumers = 1, kafka_handle_error_mode = 'stream';

CREATE MATERIALIZED VIEW IF NOT EXISTS obs.data_alert_mv TO obs.data_alert AS
SELECT parseDateTime64BestEffort(JSONExtractString(raw, 'occurredAt'), 3) AS occurred_at,
  JSONExtractString(raw, 'eventId') AS event_id,
  JSONExtractString(raw, 'payload', 'alertType') AS alert_type,
  JSONExtractString(raw, 'payload', 'severity') AS severity,
  JSONExtractString(raw, 'payload', 'state') AS state,
  JSONExtractString(raw, 'payload', 'dedupeKey') AS dedupe_key,
  JSONExtractUInt(raw, 'aggregateVersion') AS version,
  JSONExtractString(raw, 'payload', 'message') AS message,
  JSONExtractString(raw, 'payload', 'observed', 'value') AS observed_value,
  JSONExtractString(raw, 'payload', 'observed', 'threshold') AS threshold,
  JSONExtractString(raw, 'payload', 'observed', 'unit') AS unit,
  JSONExtractString(raw, 'producer') AS producer
FROM obs.data_alert_queue
WHERE length(_error) = 0 AND JSONExtractString(raw, 'eventId') != '';
