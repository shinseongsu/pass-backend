"""dbt_daily_marts (14단계, 08 9.1): every day 07:40 Korean time, after iceberg_maintenance (07:00).

Order: source freshness -> silver -> silver tests -> gold -> gold tests (with no_sensitive_columns). A failed step is
tried again twice, 3 minutes apart; the next steps wait. Airflow only starts dbt here: dbt talks to Trino as the user
`dbt` (reads bronze, writes silver and gold), never to the servers' MySQL or APIs (08 9.2).
"""

from datetime import timedelta

import pendulum
from airflow.providers.standard.operators.bash import BashOperator
from airflow.sdk import DAG

DBT = "/opt/dbt/bin/dbt --no-use-colors"
PROJECT = "--project-dir /opt/pass/dbt --profiles-dir /opt/pass/dbt --target dbt"

with DAG(
    dag_id="dbt_daily_marts",
    schedule="40 7 * * *",
    start_date=pendulum.datetime(2026, 12, 14, tz="Asia/Seoul"),
    catchup=False,
    max_active_runs=1,
    is_paused_upon_creation=False,
    default_args={"retries": 2, "retry_delay": timedelta(minutes=3)},
    tags=["lakehouse", "dbt"],
) as dag:
    freshness = BashOperator(task_id="source_freshness", bash_command=f"{DBT} source freshness {PROJECT}")
    silver = BashOperator(task_id="run_silver", bash_command=f"{DBT} run {PROJECT} -s path:models/silver")
    silver_tests = BashOperator(task_id="test_silver", bash_command=f"{DBT} test {PROJECT} -s path:models/silver")
    gold = BashOperator(task_id="run_gold", bash_command=f"{DBT} run {PROJECT} -s path:models/gold")
    gold_tests = BashOperator(
        task_id="test_gold",
        bash_command=f"{DBT} test {PROJECT} -s path:models/gold path:tests/no_sensitive_columns.sql",
    )
    freshness >> silver >> silver_tests >> gold >> gold_tests
