"""Compares what Flink wrote to ClickHouse with the ledger in MySQL (15단계 확인, 08 12장).

`pnpm infra:rt:check` while the rt profile runs. Fills: every row of rt.execution_fill must be a fill of
broker_virtual.virtual_fill with the same side, quantity, price, fee and tax, and every MySQL fill since the first one
Flink saw must be in ClickHouse (Kafka keeps broker.execution 30 days, so older fills may be missing on purpose).
Totals: rt.trading_today against the same sums from MySQL for each day Flink saw from its start. Reads MySQL as root
inside the mysql container and ClickHouse as pass_admin inside a one-shot container; no password leaves them.
Exits 1 on any difference. Run it when no order is being placed (a fill on its way shows as missing).
"""

import subprocess
import sys
from decimal import Decimal
from pathlib import Path

INFRA = Path(__file__).resolve().parent.parent
COMPOSE = ["docker", "compose", "-f", str(INFRA / "docker-compose.yml")]

MYSQL_FILLS = """
select f.order_id, f.execution_no, a.market, a.currency, o.side, f.quantity, f.price, f.fee, f.tax,
  date(convert_tz(f.filled_at, 'UTC', case a.market when 'OVERSEAS' then 'America/New_York' else 'Asia/Seoul' end))
from broker_virtual.virtual_fill f
join broker_virtual.virtual_order o on o.order_id = f.order_id
join broker_virtual.virtual_account a on a.account_id = o.account_id
where f.filled_at >= '{since}'"""
CH_FILLS = ("SELECT order_id, splitByChar(':', execution_no)[-1], market, currency, side, quantity, price, fee, tax, trading_date "
            "FROM rt.execution_fill FINAL")
CH_SINCE = "SELECT formatDateTime(min(filled_at), '%Y-%m-%d %H:%i:%s.%f') FROM rt.execution_fill FINAL"
CH_TOTALS = "SELECT trading_date, market, currency, fills, buy_amount, sell_amount, fee, tax FROM rt.trading_today"


def run(command, sql):
    out = subprocess.run(command, input=sql, capture_output=True, text=True, check=False)
    if out.returncode != 0:
        sys.exit(f"query failed: {out.stderr.strip()[-400:]}")
    return [line.split("\t") for line in out.stdout.splitlines() if line.strip()]


def mysql(sql):
    shell = 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -B'
    return run(COMPOSE + ["exec", "-T", "mysql", "sh", "-c", shell], sql)


def clickhouse(sql):
    return run(["sh", str(INFRA / "rt" / "ch-query.sh")], sql)


def number(text):
    return Decimal(text).normalize()


def fills(rows):
    """(order, execution number) → (market, currency, side, quantity, price, fee, tax, trading day)."""
    return {(r[0], str(int(r[1]))): (r[2], r[3], r[4], number(r[5]), number(r[6]), number(r[7]), number(r[8]), r[9]) for r in rows}


def totals(fill_map):
    out = {}
    for market, currency, side, quantity, price, fee, tax, day in fill_map.values():
        key = (day, market, currency)
        count, buy, sell, fees, taxes = out.get(key, (0, Decimal(0), Decimal(0), Decimal(0), Decimal(0)))
        amount = quantity * price
        out[key] = (count + 1, buy + (amount if side == "BUY" else 0), sell + (amount if side == "SELL" else 0), fees + fee, taxes + tax)
    return {k: tuple(v if isinstance(v, int) else v.normalize() for v in value) for k, value in out.items()}


def main():
    since = clickhouse(CH_SINCE)
    if not since or since[0][0].startswith("1970"):
        sys.exit("rt.execution_fill is empty: is the today-pnl job running?")
    ch = fills(clickhouse(CH_FILLS))
    db = fills(mysql(MYSQL_FILLS.format(since=since[0][0])))
    problems = [f"only in ClickHouse: {k}" for k in ch.keys() - db.keys()]
    problems += [f"missing in ClickHouse: {k}" for k in db.keys() - ch.keys()]
    problems += [f"differs {k}: clickhouse {ch[k]} mysql {db[k]}" for k in ch.keys() & db.keys() if ch[k] != db[k]]
    ch_totals = {(r[0], r[1], r[2]): (int(r[3]),) + tuple(number(v) for v in r[4:]) for r in clickhouse(CH_TOTALS)}
    db_totals = totals(db)
    for key in sorted(db_totals):
        if ch_totals.get(key) != db_totals[key]:
            problems.append(f"totals {key}: clickhouse {ch_totals.get(key)} mysql {db_totals[key]}")
        else:
            count, buy, sell, fee, tax = db_totals[key]
            print(f"{key[0]} {key[1]} {key[2]}: fills {count}, buy {buy:f}, sell {sell:f}, fee {fee:f}, tax {tax:f} — same")
    print(f"fills compared: clickhouse {len(ch)}, mysql {len(db)} (since {since[0][0]} UTC)")
    for line in problems:
        print(line)
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
