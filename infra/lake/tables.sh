# bronze ev_* tables (08 4.2): the event envelope as columns, `payload` as the JSON text, plus where Kafka had it.
# Made here (not by the sink) so the types are fixed: occurred_at is a timestamp, versions are numbers.
# The table list must match data/connect/analytics/iceberg-sink-events.json (AnalyticsLoadRulesTests checks it).
ev_fields='[
  {"id":1,"name":"event_id","required":false,"type":"string"},
  {"id":2,"name":"event_type","required":false,"type":"string"},
  {"id":3,"name":"schema_version","required":false,"type":"int"},
  {"id":4,"name":"aggregate_id","required":false,"type":"string"},
  {"id":5,"name":"aggregate_version","required":false,"type":"long"},
  {"id":6,"name":"occurred_at","required":false,"type":"timestamptz"},
  {"id":7,"name":"producer","required":false,"type":"string"},
  {"id":8,"name":"environment","required":false,"type":"string"},
  {"id":9,"name":"trace_id","required":false,"type":"string"},
  {"id":10,"name":"payload","required":false,"type":"string"},
  {"id":11,"name":"_kafka_topic","required":false,"type":"string"},
  {"id":12,"name":"_kafka_partition","required":false,"type":"int"},
  {"id":13,"name":"_kafka_offset","required":false,"type":"long"},
  {"id":14,"name":"_kafka_timestamp","required":false,"type":"timestamptz"}]'

# ev_table NAME PARTITION: PARTITION is day, month (of occurred_at) or none.
ev_table() {
  local spec='{"spec-id":0,"fields":[]}'
  [ "$2" = none ] || spec="{\"spec-id\":0,\"fields\":[{\"source-id\":6,\"field-id\":1000,\"name\":\"occurred_at_$2\",\"transform\":\"$2\"}]}"
  call POST "/api/catalog/v1/$catalog/namespaces/bronze/tables" "{\"name\":\"$1\",
    \"schema\":{\"type\":\"struct\",\"schema-id\":0,\"fields\":$ev_fields},\"partition-spec\":$spec,
    \"properties\":{\"format-version\":\"2\",\"write.parquet.compression-codec\":\"zstd\"}}"
  # 14단계: snapshot expiry (iceberg_maintenance) keeps at least 10 snapshots (08 4.2). Also set on tables made in 13단계.
  call POST "/api/catalog/v1/$catalog/namespaces/bronze/tables/$1" \
    '{"requirements":[],"updates":[{"action":"set-properties","updates":{"history.expire.min-snapshots-to-keep":"10"}}]}'
}

ev_table ev_market_quote day
ev_table ev_broker_execution day
ev_table ev_trade_order_event day
ev_table ev_broker_account month
ev_table ev_broker_health month
ev_table ev_risk_alert month
ev_table ev_admin_audit month
ev_table ev_data_alert month
ev_table ev_corporate_action_schedule none
ev_table ev_corporate_action_applied none
