-- Every status change of every order (trade.order_event, insert only), in version order per order.
select id as event_id, order_id, version, event_type, from_status, to_status, cause, created_at
from ({{ latest_cdc('cdc_trade__order_event', ['id']) }})
