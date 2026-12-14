-- Users per Korean calendar day (ops mart): new users (first virtual account opened that day), all users so far,
-- users who placed an order, users who got a fill. Counts only; users are known by internal id in silver alone.
with first_open as (
  select user_id, {{ korean_date('min(opened_at)') }} as day from {{ ref('virtual_accounts') }} group by user_id
), days as (
  select day from unnest(sequence(
    (select min(day) from first_open), cast(current_timestamp at time zone 'Asia/Seoul' as date))) as t(day)
), ordered as (
  select {{ korean_date('created_at') }} as day, count(distinct user_id) as users
  from {{ ref('orders') }} group by 1
), filled as (
  select {{ korean_date('e.filled_at') }} as day, count(distinct a.user_id) as users
  from {{ ref('executions') }} e join {{ ref('virtual_accounts') }} a on a.account_id = e.account_id group by 1
)
select d.day,
  (select count(*) from first_open f where f.day = d.day) as new_users,
  (select count(*) from first_open f where f.day <= d.day) as total_users,
  coalesce(o.users, 0) as ordering_users,
  coalesce(x.users, 0) as trading_users
from days d
left join ordered o on o.day = d.day
left join filled x on x.day = d.day
