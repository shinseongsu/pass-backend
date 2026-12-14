-- Day-end account copies (Vitess account.daily_account_snapshot, 03 11-1): the newest revision per account and day.
-- The holdings JSON is left out (it lists symbols and prices per user; gold needs only the totals).
select user_id, account_id, trade_date, revision, market, environment, currency, as_of, cash, purchase_amount,
  valuation, total_assets, realized_pnl, realized_pnl_estimated, unrealized_pnl, fx_rate
from (
  select s.*, row_number() over (partition by account_id, trade_date order by revision desc) as _revision_rank
  from ({{ latest_cdc('cdc_account__daily_account_snapshot', ['user_id', 'account_id', 'trade_date', 'revision']) }}) s
) where _revision_rank = 1
