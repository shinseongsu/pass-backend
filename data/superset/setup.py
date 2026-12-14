"""Superset setup (14단계, 08 6장), safe to run again: the Trino connection and one dashboard over gold.

The connection logs in to Trino as the user `superset`, which Trino's rules let read the schema `gold` only (4.2-1),
so bronze and silver never show up here. Everything is made through Superset's REST API as the local admin.
"""

import json
import os

import requests

BASE = "http://superset:8088"
DATABASE = "pass 분석 (gold)"
DASHBOARD = "pass 운영 일별"
CHARTS = [
    # (name, dataset, viz, params)
    ("일별 전체 사용자", "users_daily", "echarts_timeseries_line", {
        "x_axis": "day", "time_grain_sqla": "P1D", "groupby": [], "row_limit": 1000,
        "metrics": [
            {"expressionType": "SIMPLE", "column": {"column_name": "total_users"}, "aggregate": "MAX", "label": "전체 사용자"},
            {"expressionType": "SIMPLE", "column": {"column_name": "ordering_users"}, "aggregate": "MAX", "label": "주문한 사용자"},
        ],
    }),
    ("일별 체결·수수료", "trading_daily", "table", {
        "query_mode": "aggregate", "groupby": ["trading_date", "market", "currency"], "row_limit": 1000,
        "metrics": [
            {"expressionType": "SIMPLE", "column": {"column_name": "fills"}, "aggregate": "SUM", "label": "체결 수"},
            {"expressionType": "SIMPLE", "column": {"column_name": "accounts_traded"}, "aggregate": "SUM", "label": "거래 계좌 수"},
            {"expressionType": "SIMPLE", "column": {"column_name": "fee"}, "aggregate": "SUM", "label": "수수료"},
            {"expressionType": "SIMPLE", "column": {"column_name": "tax"}, "aggregate": "SUM", "label": "세금"},
        ],
        "order_desc": True, "timeseries_limit_metric": None,
    }),
]

session = requests.Session()


def call(method, path, **kwargs):
    response = session.request(method, BASE + path, timeout=30, **kwargs)
    if response.status_code >= 400:
        raise SystemExit(f"superset {method} {path} -> {response.status_code} {response.text[:300]}")
    return response.json()


def find(path, field, value):
    for row in call("GET", f"{path}?q=(page_size:100)")["result"]:
        if row.get(field) == value:
            return row["id"]
    return None


def login():
    token = call("POST", "/api/v1/security/login", json={
        "username": "admin", "password": os.environ["SUPERSET_ADMIN_PASSWORD"], "provider": "db", "refresh": False,
    })["access_token"]
    session.headers["Authorization"] = f"Bearer {token}"
    session.headers["X-CSRFToken"] = call("GET", "/api/v1/security/csrf_token/")["result"]
    session.headers["Referer"] = BASE


def database():
    found = find("/api/v1/database/", "database_name", DATABASE)
    body = {"database_name": DATABASE, "sqlalchemy_uri": "trino://superset@trino:8080/iceberg",
            "expose_in_sqllab": True, "allow_dml": False, "allow_file_upload": False}
    if found:
        call("PUT", f"/api/v1/database/{found}", json=body)
        return found
    return call("POST", "/api/v1/database/", json=body)["id"]


def dataset(database_id, table):
    for row in call("GET", "/api/v1/dataset/?q=(page_size:100)")["result"]:
        if row["table_name"] == table and row["schema"] == "gold" and row["database"]["id"] == database_id:
            return row["id"]
    return call("POST", "/api/v1/dataset/", json={"database": database_id, "schema": "gold", "table_name": table})["id"]


def chart(name, dataset_id, viz, params):
    body = {"slice_name": name, "viz_type": viz, "datasource_id": dataset_id, "datasource_type": "table",
            "params": json.dumps({**params, "viz_type": viz, "datasource": f"{dataset_id}__table"})}
    found = find("/api/v1/chart/", "slice_name", name)
    if found:
        call("PUT", f"/api/v1/chart/{found}", json=body)
        return found
    return call("POST", "/api/v1/chart/", json=body)["id"]


def layout(chart_ids):
    position = {
        "DASHBOARD_VERSION_KEY": "v2",
        "ROOT_ID": {"type": "ROOT", "id": "ROOT_ID", "children": ["GRID_ID"]},
        "GRID_ID": {"type": "GRID", "id": "GRID_ID", "children": [], "parents": ["ROOT_ID"]},
        "HEADER_ID": {"type": "HEADER", "id": "HEADER_ID", "meta": {"text": DASHBOARD}},
    }
    for index, (chart_id, (name, *_)) in enumerate(zip(chart_ids, CHARTS)):
        row, cell = f"ROW-{index}", f"CHART-{chart_id}"
        position["GRID_ID"]["children"].append(row)
        position[row] = {"type": "ROW", "id": row, "children": [cell], "parents": ["ROOT_ID", "GRID_ID"],
                         "meta": {"background": "BACKGROUND_TRANSPARENT"}}
        position[cell] = {"type": "CHART", "id": cell, "children": [], "parents": ["ROOT_ID", "GRID_ID", row],
                          "meta": {"chartId": chart_id, "width": 12, "height": 50, "sliceName": name}}
    return json.dumps(position)


def dashboard(chart_ids):
    body = {"dashboard_title": DASHBOARD, "published": True, "position_json": layout(chart_ids)}
    found = find("/api/v1/dashboard/", "dashboard_title", DASHBOARD)
    dashboard_id = found or call("POST", "/api/v1/dashboard/", json=body)["id"]
    if found:
        call("PUT", f"/api/v1/dashboard/{found}", json=body)
    for chart_id in chart_ids:
        call("PUT", f"/api/v1/chart/{chart_id}", json={"dashboards": [dashboard_id]})
    return dashboard_id


login()
database_id = database()
chart_ids = [chart(name, dataset(database_id, table), viz, params) for name, table, viz, params in CHARTS]
print(f"pass: superset dashboard {dashboard(chart_ids)} '{DASHBOARD}' with {len(chart_ids)} charts over gold")
