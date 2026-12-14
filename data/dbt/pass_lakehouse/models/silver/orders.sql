-- Orders as trade-server keeps them now (trade.orders): status, fill progress and where the order came from
-- (`source`: user or strategy:<id>). No client order id or request hash.
select id as order_id, kind, parent_order_id, user_id, account_id, environment, market, broker, symbol, exchange_code,
  side, order_type, quantity, price, order_amount, instrument_type, currency, status, reject_kind, reject_code,
  close_reason, filled_quantity, avg_fill_price, send_attempts, ever_unknown = 1 as ever_unknown, source, version, sending_at,
  created_at, updated_at, {{ trading_date('market', 'created_at') }} as trading_date, _cdc_ts as changed_at
from ({{ latest_cdc('cdc_trade__orders', ['id']) }})
