"""iceberg_maintenance (14단계, 08 9.1): every day 07:00 Korean time, before dbt_daily_marts (07:40).

One dbt macro (data/dbt/pass_lakehouse/macros/iceberg_maintenance.sql) runs Trino's table procedures as the user
`maintenance`: retention deletes, compaction of files older than today, snapshot expiry; on Sundays also orphan files
and manifests. Trino does what the design's Spark job would do, so no Spark is kept running (08 9.1).
"""

from datetime import timedelta

import pendulum
from airflow.providers.standard.operators.bash import BashOperator
from airflow.sdk import DAG

WEEKLY = "{{ 'true' if logical_date.in_timezone('Asia/Seoul').isoweekday() == 7 else 'false' }}"

with DAG(
    dag_id="iceberg_maintenance",
    schedule="0 7 * * *",
    start_date=pendulum.datetime(2026, 12, 14, tz="Asia/Seoul"),
    catchup=False,
    max_active_runs=1,
    is_paused_upon_creation=False,
    default_args={"retries": 2, "retry_delay": timedelta(minutes=3)},
    tags=["lakehouse", "maintenance"],
) as dag:
    BashOperator(
        task_id="maintain_tables",
        bash_command=(
            "/opt/dbt/bin/dbt --no-use-colors run-operation iceberg_maintenance"
            " --project-dir /opt/pass/dbt --profiles-dir /opt/pass/dbt --target maintenance"
            f" --args '{{weekly: {WEEKLY}}}'"
        ),
    )
