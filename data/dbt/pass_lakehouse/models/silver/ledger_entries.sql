-- Ledger lines (broker_virtual.ledger_entry, insert only): every cash and quantity change of a virtual account.
select e.entry_id, e.account_id, a.market, a.currency, e.entry_type, e.cash_delta, e.reserved_delta, e.symbol,
  e.quantity_delta, e.price, e.order_id, e.fill_id, e.action_id, e.cash_after, e.occurred_at,
  {{ trading_date('a.market', 'e.occurred_at') }} as trading_date
from ({{ latest_cdc('cdc_broker_virtual__ledger_entry', ['entry_id']) }}) e
join {{ ref('virtual_accounts') }} a on a.account_id = e.account_id
