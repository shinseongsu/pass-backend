{# Models go to the schema named in dbt_project.yml (silver, gold) as it is, not "<target schema>_<name>". #}
{% macro generate_schema_name(custom_schema_name, node) -%}
  {{ custom_schema_name | trim if custom_schema_name else target.schema }}
{%- endmacro %}
