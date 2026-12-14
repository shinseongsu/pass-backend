-- Orders per market trading day and current status (ops mart, 08 6장 ops_daily): how many, from how many accounts,
-- how many came from strategies, how many were ever UNKNOWN (state not known for a while, 05 6-5).
select trading_date, market, status,
  count(*) as orders,
  count(distinct account_id) as accounts,
  count_if(source like 'strategy:%') as strategy_orders,
  count_if(ever_unknown) as ever_unknown_orders
from {{ ref('orders') }}
group by trading_date, market, status
