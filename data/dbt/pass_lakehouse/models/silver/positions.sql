-- Holdings of the virtual ledger as they are now (broker_virtual.position). Rows that went to zero stay (quantity 0).
select account_id, symbol, exchange, quantity, reserved_quantity, average_price, updated_at, _cdc_ts as changed_at
from ({{ latest_cdc('cdc_broker_virtual__position', ['account_id', 'symbol']) }})
