-- Daily bars from market.quote (08 6장 market_history, 4.2-1). Only quotes marked visibility = SHARED: a source whose
-- terms let other users see its prices. None is shared yet (KIS asked in writing, Toss·KRX·public data off, crypto
-- owner only), so this table is empty until one is — that is expected. A quote keeps the visibility it had then.
with quotes as (
  select json_extract_scalar(payload, '$.market') as market,
    json_extract_scalar(payload, '$.symbol') as symbol,
    json_extract_scalar(payload, '$.exchange') as exchange,
    json_extract_scalar(payload, '$.currency') as currency,
    json_extract_scalar(payload, '$.sourceId') as source_id,
    json_extract_scalar(payload, '$.visibility') as visibility,
    cast(json_extract_scalar(payload, '$.price') as decimal(38, 8)) as price,
    from_iso8601_timestamp(json_extract_scalar(payload, '$.tradedAt')) as traded_at
  from ({{ dedupe_by_event_id('ev_market_quote') }})
  where json_extract_scalar(payload, '$.visibility') = 'SHARED'
)
select {{ trading_date('market', 'traded_at') }} as trading_date, market, symbol, exchange, currency, source_id,
  min_by(price, traded_at) as open, max(price) as high, min(price) as low, max_by(price, traded_at) as close,
  count(*) as quotes, max(visibility) as visibility
from quotes
group by 1, market, symbol, exchange, currency, source_id
