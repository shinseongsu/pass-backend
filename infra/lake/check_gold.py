"""Compares the gold marts with the same numbers computed straight from MySQL (14단계 확인, 08 12장).

`pnpm infra:lake:check` after `dbt_daily_marts` ran. Reads MySQL as root inside the mysql container (the password
never leaves it) and gold through Trino as `pass_admin`. Prints each compared row count and every difference, and
exits 1 if any number differs. Run it while no order is being placed, or changes after the last dbt run show up.
"""

import subprocess
import sys
from decimal import Decimal

COMPOSE = ["docker", "compose", "-f", "backend/infra/docker-compose.yml"]

TRADING = """
select {date}, a.market, a.currency, count(*), sum(o.side = 'BUY'), sum(o.side = 'SELL'),
  coalesce(sum(case when o.side = 'BUY' then f.quantity * f.price end), 0),
  coalesce(sum(case when o.side = 'SELL' then f.quantity * f.price end), 0), sum(f.fee), sum(f.tax)
from broker_virtual.virtual_fill f
join broker_virtual.virtual_order o on o.order_id = f.order_id
join broker_virtual.virtual_account a on a.account_id = o.account_id
group by 1, 2, 3"""
TRADING_DATE = ("date(convert_tz(f.filled_at, 'UTC', "
                "case a.market when 'OVERSEAS' then 'America/New_York' else 'Asia/Seoul' end))")
ORDERS = """
select date(convert_tz(created_at, 'UTC', case market when 'OVERSEAS' then 'America/New_York' else 'Asia/Seoul' end)),
  market, status, count(*), count(distinct account_id), sum(source like 'strategy:%'), sum(ever_unknown)
from trade.orders group by 1, 2, 3"""
USERS = """
select d.day, (select count(*) from (select user_id, min(opened_at) o from broker_virtual.virtual_account group by user_id) u
    where date(convert_tz(u.o, 'UTC', 'Asia/Seoul')) <= d.day),
  (select count(distinct user_id) from trade.orders where date(convert_tz(created_at, 'UTC', 'Asia/Seoul')) = d.day)
from (select distinct date(convert_tz(created_at, 'UTC', 'Asia/Seoul')) day from trade.orders) d"""

CHECKS = [
    ("trading_daily", TRADING.format(date=TRADING_DATE),
     "select trading_date, market, currency, fills, buy_fills, sell_fills, buy_amount, sell_amount, fee, tax "
     "from iceberg.gold.trading_daily", 3),
    ("orders_daily", ORDERS,
     "select trading_date, market, status, orders, accounts, strategy_orders, ever_unknown_orders "
     "from iceberg.gold.orders_daily", 3),
    ("users_daily", USERS,
     "select day, total_users, ordering_users from iceberg.gold.users_daily "
     "where day in (select distinct cast(created_at at time zone 'Asia/Seoul' as date) from iceberg.silver.orders)", 1),
]


def run(command, sql):
    out = subprocess.run(command, input=sql, capture_output=True, text=True, check=False)
    if out.returncode != 0:
        sys.exit(f"query failed: {out.stderr.strip()[:400]}")
    return [line.split("\t") for line in out.stdout.splitlines() if line.strip()]


def mysql(sql):
    shell = 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -B'
    return run(COMPOSE + ["exec", "-T", "mysql", "sh", "-c", shell], sql)


def trino(sql):
    rows = run(["docker", "exec", "-i", "pass-trino-1", "trino", "--user", "pass_admin", "--output-format", "TSV"], sql)
    return rows


def normal(value):
    value = value.strip().strip('"')
    try:
        number = Decimal(value)
        return str(number.normalize()) if number != number.to_integral() else str(int(number))
    except ArithmeticError:
        return value


def table(rows, key_width):
    return {tuple(normal(v) for v in row[:key_width]): [normal(v) for v in row[key_width:]] for row in rows}


failed = False
for name, mysql_sql, trino_sql, key_width in CHECKS:
    source, gold = table(mysql(mysql_sql), key_width), table(trino(trino_sql), key_width)
    differences = [(key, source.get(key), gold.get(key)) for key in sorted(source.keys() | gold.keys())
                   if source.get(key) != gold.get(key)]
    print(f"{name}: MySQL {len(source)} rows, gold {len(gold)} rows, differences {len(differences)}")
    for key, expected, actual in differences:
        print(f"  {key}: MySQL {expected} / gold {actual}")
    failed = failed or bool(differences)
    if name == "trading_daily":
        for currency in sorted({key[2] for key in source}):
            sums = [[sum(Decimal(v[i]) for k, v in rows.items() if k[2] == currency) for i in (0, 3, 4, 5, 6)]
                    for rows in (source, gold)]
            labels = ("fills", "buy", "sell", "fee", "tax")
            print(f"  {currency} totals MySQL / gold: " + ", ".join(
                f"{label} {a.normalize():f} / {b.normalize():f}" for label, a, b in zip(labels, *sums)))
sys.exit(1 if failed else 0)
