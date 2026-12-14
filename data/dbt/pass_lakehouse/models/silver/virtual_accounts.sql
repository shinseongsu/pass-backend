-- Virtual accounts as they are now (broker_virtual.virtual_account, the real ledger, 09 4.2). One row per account.
select account_id, user_id, market, currency, status, generation, previous_account_id, order_hold, close_reason,
  opened_at, closed_at, updated_at, _cdc_ts as changed_at
from ({{ latest_cdc('cdc_broker_virtual__virtual_account', ['account_id']) }})
