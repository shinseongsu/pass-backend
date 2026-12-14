-- Orders of the virtual ledger as they are now (broker_virtual.virtual_order). No request hash or broker request id.
select order_id, account_id, side, order_type, symbol, exchange, instrument_type, quantity, limit_price, order_amount,
  filled_quantity, average_fill_price, status, reject_code, trade_date, accepted_at, created_at, updated_at,
  _cdc_ts as changed_at
from ({{ latest_cdc('cdc_broker_virtual__virtual_order', ['order_id']) }})
