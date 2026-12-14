-- Fills of the virtual ledger (broker_virtual.virtual_fill, insert only) with their order and account, and the
-- market's trading day. amount = quantity × price in the account currency, exact: both sides are narrowed first so the
-- product keeps all 16 decimals (two decimal(38,8) would round it to 6 — found by check_gold.py, crypto quantities).
-- Fee and tax are what the ledger charged.
select f.fill_id, f.order_id, o.account_id, a.market, a.currency, o.side, o.symbol, o.exchange, o.instrument_type,
  f.execution_no, f.quantity, f.price, cast(f.quantity as decimal(20, 8)) * cast(f.price as decimal(18, 8)) as amount, f.fee, f.tax, f.filled_at,
  {{ trading_date('a.market', 'f.filled_at') }} as trading_date
from ({{ latest_cdc('cdc_broker_virtual__virtual_fill', ['fill_id']) }}) f
join {{ ref('virtual_orders') }} o on o.order_id = f.order_id
join {{ ref('virtual_accounts') }} a on a.account_id = o.account_id
