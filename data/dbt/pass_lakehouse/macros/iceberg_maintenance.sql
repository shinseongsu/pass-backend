{#
  iceberg_maintenance (08 9.1), run by Airflow as `dbt run-operation iceberg_maintenance --target maintenance`
  (Trino user `maintenance`, catalog iceberg_maintain). Trino's table procedures replace the Spark job of the design:
  compaction of files written before today (the sink keeps adding to today), snapshot expiry (7 days, each table keeps
  at least 10 — table property), retention deletes (08 4.2: quotes 90 days, health·alerts 1 year), and on Sundays
  orphan files and manifests. Args: weekly (bool) — Airflow passes true on Sundays.
#}
{% macro iceberg_maintenance(weekly=false) %}
  {% set retention = {'ev_market_quote': 90, 'ev_broker_health': 365, 'ev_risk_alert': 365, 'ev_data_alert': 365} %}
  {# Files are compacted only in whole partitions before the one being written now (08 4.2 partitions). #}
  {% set daily = ['ev_market_quote', 'ev_broker_execution', 'ev_trade_order_event'] %}
  {% set dates = run_query("select cast(current_timestamp at time zone 'UTC' as date),"
    ~ " date_trunc('month', cast(current_timestamp at time zone 'UTC' as date))").rows[0] %}
  {% set today, month_start = dates[0], dates[1] %}
  {% for schema in ['bronze', 'silver', 'gold'] %}
    {% set tables = run_query("select table_name from " ~ target.database ~ ".information_schema.tables where table_schema = '"
      ~ schema ~ "' and table_type = 'BASE TABLE' order by 1").columns[0].values() %}
    {% for table in tables %}
      {% set name = target.database ~ '.' ~ schema ~ '.' ~ table %}
      {% if table in retention %}
        {% do run_query("delete from " ~ name ~ " where occurred_at < date '" ~ today ~ "' - interval '" ~ retention[table] ~ "' day") %}
        {% do log('retention ' ~ name ~ ' older than ' ~ retention[table] ~ ' days removed', info=true) %}
      {% endif %}
      {% if table.startswith('ev_') and table not in ['ev_corporate_action_schedule', 'ev_corporate_action_applied'] %}
        {% set before = today if table in daily else month_start %}
        {% do run_query("alter table " ~ name ~ " execute optimize where occurred_at < date '" ~ before ~ "'") %}
      {% elif schema == 'bronze' %}
        {% do run_query("alter table " ~ name ~ " execute optimize") %}
      {% endif %}
      {% do run_query("alter table " ~ name ~ " execute expire_snapshots(retention_threshold => '7d')") %}
      {% if weekly %}
        {% do run_query("alter table " ~ name ~ " execute remove_orphan_files(retention_threshold => '3d')") %}
        {% do run_query("alter table " ~ name ~ " execute optimize_manifests") %}
      {% endif %}
      {% do log('maintained ' ~ name, info=true) %}
    {% endfor %}
  {% endfor %}
{% endmacro %}
