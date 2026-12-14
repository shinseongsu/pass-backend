{#
  The market's own trading day of a UTC instant (08 4.2): Korea and crypto by Korean time, the US by New York time,
  so a US session that crosses midnight in Korea stays one day. Same rule as core-enum Market.zone.
#}
{% macro trading_date(market, ts) -%}
  cast(case {{ market }}
    when 'OVERSEAS' then {{ ts }} at time zone 'America/New_York'
    else {{ ts }} at time zone 'Asia/Seoul' end as date)
{%- endmacro %}

{# The Korean calendar day of an instant (sign-ups, user counts). #}
{% macro korean_date(ts) -%}
  cast({{ ts }} at time zone 'Asia/Seoul' as date)
{%- endmacro %}
