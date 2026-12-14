-- 08 8.4·12장: silver and gold have no column named like an account number, token, secret, password or contact.
-- gold also has no user or account id (4.2-1: marts are totals). Any row returned fails the test.
select table_schema, table_name, column_name
from {{ target.database }}.information_schema.columns
where table_schema in ('silver', 'gold')
  and (regexp_like(column_name, '(account_no|account_number|cano|acnt|token|secret|password|email|phone|ip_address|user_agent)')
    or (table_schema = 'gold' and column_name in ('user_id', 'account_id')))
