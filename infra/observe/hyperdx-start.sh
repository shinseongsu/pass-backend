#!/bin/sh
# Starts HyperDX (ClickStack UI, 15단계, 08 11.6) reading the server logs and spans in ClickHouse `otel` as the read-only
# login hyperdx_reader. compose's env_file brings every local password; this keeps the two HyperDX needs and drops the rest.
set -eu
reader_password="$PASS_CLICKHOUSE_HYPERDX_PASSWORD"
export EXPRESS_SESSION_SECRET="$PASS_HYPERDX_SESSION_SECRET"
for name in $(env | grep -oE '^(PASS|MYSQL)_[A-Z0-9_]+'); do unset "$name"; done
# Used only when the first operator registers (infra/observe/hyperdx-setup.sh): one connection, a logs and a traces source.
export DEFAULT_CONNECTIONS="[{\"name\":\"pass ClickHouse\",\"host\":\"http://clickhouse:8123\",\"username\":\"hyperdx_reader\",\"password\":\"$reader_password\"}]"
unset reader_password
logs='{"from":{"databaseName":"otel","tableName":"otel_logs"},"kind":"log","name":"Logs","connection":"pass ClickHouse",
"timestampValueExpression":"Timestamp","displayedTimestampValueExpression":"Timestamp","implicitColumnExpression":"Body",
"serviceNameExpression":"ServiceName","bodyExpression":"Body","eventAttributesExpression":"LogAttributes",
"resourceAttributesExpression":"ResourceAttributes","defaultTableSelectExpression":"Timestamp,ServiceName,SeverityText,Body",
"severityTextExpression":"SeverityText","traceIdExpression":"TraceId","spanIdExpression":"SpanId","traceSourceId":"Traces"}'
traces='{"from":{"databaseName":"otel","tableName":"otel_traces"},"kind":"trace","name":"Traces","connection":"pass ClickHouse",
"timestampValueExpression":"Timestamp","displayedTimestampValueExpression":"Timestamp","implicitColumnExpression":"SpanName",
"serviceNameExpression":"ServiceName","eventAttributesExpression":"SpanAttributes","resourceAttributesExpression":"ResourceAttributes",
"defaultTableSelectExpression":"Timestamp,ServiceName,StatusCode,round(Duration/1e6),SpanName","traceIdExpression":"TraceId",
"spanIdExpression":"SpanId","durationExpression":"Duration","durationPrecision":9,"parentSpanIdExpression":"ParentSpanId",
"spanNameExpression":"SpanName","spanKindExpression":"SpanKind","statusCodeExpression":"StatusCode",
"statusMessageExpression":"StatusMessage","spanEventsValueExpression":"Events","spanLinksValueExpression":"Links","logSourceId":"Logs"}'
export DEFAULT_SOURCES="[$(echo "$logs" | tr -d '\n'),$(echo "$traces" | tr -d '\n')]"
exec sh /etc/local/entry.sh
