-- Fills per market trading day (ops mart, 08 6장): counts and sums over every virtual account, never per user or
-- account (4.2-1: totals cannot give a price back). Amounts, fees and taxes in the account currency.
select trading_date, market, currency,
  count(*) as fills,
  count(distinct order_id) as orders_filled,
  count(distinct account_id) as accounts_traded,
  count_if(side = 'BUY') as buy_fills,
  count_if(side = 'SELL') as sell_fills,
  coalesce(sum(case when side = 'BUY' then amount end), 0) as buy_amount,
  coalesce(sum(case when side = 'SELL' then amount end), 0) as sell_amount,
  sum(fee) as fee,
  sum(tax) as tax
from {{ ref('executions') }}
group by trading_date, market, currency
