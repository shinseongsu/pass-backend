# Superset (14단계, 08 6장): the official image has no database drivers; add Trino (the only data source, gold only)
# and PostgreSQL (its own metadata in the lake PostgreSQL). Version: 00-기술-버전.md (6.1.0).
FROM apache/superset:6.1.0
USER root
RUN uv pip install --no-cache-dir --python /app/.venv/bin/python trino==0.340.0 psycopg2-binary==2.9.13
COPY superset_config.py /app/pythonpath/superset_config.py
COPY run.sh setup.py /opt/pass/
USER superset
ENTRYPOINT ["/bin/bash", "/opt/pass/run.sh"]
