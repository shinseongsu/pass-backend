#!/usr/bin/env python3
"""Creates every CREATE TABLE in docs/architecture/*.md on the local MySQL and reports failures.

Why: the design documents hold the schema long before each server is built. This catches SQL that
MySQL rejects (and mismatches between documents) before it becomes a Flyway migration.

Usage (from backend/, with `pnpm infra:up` running):
    python3 -I infra/tools/check_design_ddl.py [--keep]

Each SQL block goes into its own throwaway schema `ddlcheck_<doc>_<n>`, dropped afterwards unless --keep.
Shorthand used in the documents is expanded first:
  `-- 공통열`          -> created_at, updated_at DATETIME(6) NOT NULL
  column type `D`     -> DECIMAL(20,4)                       (03 문서)
  docs that say the common columns were omitted get them appended when missing (07 문서)
ClickHouse blocks (ENGINE = ...MergeTree / Kafka) are skipped.
"""
import pathlib
import re
import subprocess
import sys

DOCS = pathlib.Path(__file__).resolve().parents[2] / "docs" / "architecture"
CONTAINER = "pass-mysql-1"
ROOT_PASSWORD = "local-root-pass"  # local-only value from infra/compose.local.env
COMMON = "created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL,"
OMITTED_NOTE = "열을 생략했다"
MIN_EXPECTED = 60  # about 70 tables are designed; fewer means the parser missed blocks


def mysql(sql: str) -> str:
    result = subprocess.run(
        ["docker", "exec", "-i", CONTAINER, "mysql", "-uroot", f"-p{ROOT_PASSWORD}", "-N"],
        input=sql, capture_output=True, text=True,
    )
    return "\n".join(line for line in result.stderr.splitlines() if "Using a password" not in line).strip()


def expand(statement: str, omitted: bool) -> str:
    statement = statement.replace("-- 공통열", COMMON)
    statement = re.sub(r"(\b[a-z_0-9]+)\s+D(?=\s+(?:NOT|NULL|DEFAULT)\b|\s*,|\s*\n)", r"\1 DECIMAL(20,4)", statement)
    if omitted and not re.search(r"\bcreated_at\s+DATETIME", statement):
        # MySQL accepts column definitions after key definitions, so append before the closing parenthesis.
        cut = statement.rstrip().rfind(")")
        statement = statement[:cut] + ",\n  " + COMMON.rstrip(",") + "\n" + statement[cut:]
    return statement


def blocks():
    for path in sorted(DOCS.glob("0*.md")):
        text = path.read_text()
        omitted = OMITTED_NOTE in text
        heading = ""
        for index, match in enumerate(re.finditer(r"(^#{2,4} [^\n]*)|```sql\n(.*?)```", text, re.S | re.M)):
            if match.group(1):
                heading = match.group(1).lstrip("# ").strip()
                continue
            body = match.group(2)
            if "CREATE TABLE" not in body or re.search(r"ENGINE\s*=", body):
                continue
            yield path.name, index, heading, body, omitted


def statements(body: str):
    # Drop line comments first so a ';' inside a comment cannot split a statement.
    clean = "\n".join(re.sub(r"--(?!\s*공통열).*$", "", line) for line in body.splitlines())
    for part in clean.split(";"):
        part = part.strip()
        if re.match(r"(CREATE TABLE|CREATE INDEX|CREATE UNIQUE INDEX|ALTER TABLE)", part, re.I):
            yield part


def main() -> int:
    keep = "--keep" in sys.argv
    failures, total = [], 0
    for doc, index, heading, body, omitted in blocks():
        schema = f"ddlcheck_{doc[:2]}_{index}"
        mysql(f"DROP DATABASE IF EXISTS {schema}; CREATE DATABASE {schema};")
        for statement in statements(body):
            total += 1
            name = re.search(r"TABLE\s+(?:IF NOT EXISTS\s+)?`?([\w.]+)", statement)
            error = mysql(f"USE {schema};\n{expand(statement, omitted)};")
            if error:
                failures.append((doc, heading, name.group(1) if name else statement[:40], error))
        if not keep:
            mysql(f"DROP DATABASE {schema};")
    print(f"statements: {total}, failed: {len(failures)}")
    if total < MIN_EXPECTED:
        print(f"only {total} statements found; the document parser is probably broken")
        return 2
    for doc, heading, name, error in failures:
        print(f"- {doc} [{heading}] {name}: {error}")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
