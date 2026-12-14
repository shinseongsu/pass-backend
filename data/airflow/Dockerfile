# Airflow for the lakehouse jobs (14단계, 08 9.1): the official image plus dbt in its own virtual environment, so dbt's
# libraries never clash with Airflow's. Versions: 00-기술-버전.md (Airflow 3.4.0, dbt-core 1.12.8, dbt-trino 1.12.0).
FROM apache/airflow:3.4.0-python3.13
USER root
RUN python -m venv /opt/dbt && /opt/dbt/bin/pip install --no-cache-dir dbt-core==1.12.8 dbt-trino==1.12.0 \
  && chown -R airflow: /opt/dbt
COPY run.sh /opt/pass/run.sh
USER airflow
ENTRYPOINT ["/bin/bash", "/opt/pass/run.sh"]
