{#
  The current rows of a CDC table (08 8.2 싱크 1). bronze cdc_* only appends every change (the Iceberg sink has no
  upsert), so per primary key the last change wins: newest source time, then the larger Kafka offset (each cdc.*
  topic has one partition, so the offset is the change order). A last change "D" means the row was deleted.
  Selects every source column plus _cdc_ts (when the row last changed in the source database).
#}
{% macro latest_cdc(table, keys) -%}
  select * from (
    select t.*, t."_cdc".ts as _cdc_ts, t."_cdc".op as _cdc_op,
      row_number() over (partition by {{ keys | join(', ') }} order by t."_cdc".ts desc, t."_cdc"."offset" desc) as _cdc_rank
    from {{ source('bronze', table) }} t
  ) where _cdc_rank = 1 and _cdc_op <> 'D'
{%- endmacro %}

{# One row per event_id from a bronze ev_* table (the sink may write an event twice after a retry, 08 4.2). #}
{% macro dedupe_by_event_id(table) -%}
  select * from (
    select t.*, row_number() over (partition by event_id order by _kafka_offset) as _event_rank
    from {{ source('bronze', table) }} t
  ) where _event_rank = 1
{%- endmacro %}
