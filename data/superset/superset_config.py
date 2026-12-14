"""Superset settings (14단계, 08 6장). Values come from /opt/pass/run.sh, which builds them from the local env file."""

import os

SECRET_KEY = os.environ["SUPERSET_SECRET_KEY"]
SQLALCHEMY_DATABASE_URI = os.environ["SUPERSET_DATABASE_URI"]

# Local only (127.0.0.1:18088, plain HTTP). Before anyone else can reach it: HTTPS and Talisman on (08 6장 배포 조건).
TALISMAN_ENABLED = False
SESSION_COOKIE_SECURE = False
WTF_CSRF_ENABLED = True

BABEL_DEFAULT_LOCALE = "ko"
LANGUAGES = {"ko": {"flag": "kr", "name": "Korean"}, "en": {"flag": "us", "name": "English"}}

# No sample data, no upload of files into a database, no SQL that changes data (the Trino user can only read gold).
SUPERSET_LOAD_EXAMPLES = False
CSV_EXTENSIONS: set[str] = set()
EXCEL_EXTENSIONS: set[str] = set()
COLUMNAR_EXTENSIONS: set[str] = set()
PREVENT_UNSAFE_DB_CONNECTIONS = True

# One process: a small cache in memory instead of Redis.
CACHE_CONFIG = {"CACHE_TYPE": "SimpleCache", "CACHE_DEFAULT_TIMEOUT": 300}
DATA_CACHE_CONFIG = CACHE_CONFIG
