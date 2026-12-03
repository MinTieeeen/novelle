#!/usr/bin/env bash
# Creates NovelleDB on the SQL Server in novelle/.env (the `sqlserver` service of docker-compose.yml):
#   1. database/bootstrap/00, 01   as DB_ADMIN_USER (sa): database, the three logins and their users
#   2. database/schema/01 ... 07   as novelle_migrator: tables, indexes, full-text, views, procedures,
#                                  triggers, reference data
# Every script is idempotent, so running this again only fills in what is missing (and re-creates views,
# procedures and triggers, which use CREATE OR ALTER). Mock data: ./scripts/db-seed.sh afterwards.
#
#   ./scripts/db-setup.sh
#
# Needs in novelle/.env: DB_HOST, DB_PORT, DB_ADMIN_USER, DB_ADMIN_PASSWORD, MIGRATOR_PASSWORD, APP_PASSWORD,
# RO_PASSWORD.
set -euo pipefail
cd "$(dirname "$0")/.."

env_file=../.env
[ -f "$env_file" ] || { echo "novelle/.env not found (copy novelle/.env.example to novelle/.env)" >&2; exit 1; }
set -a; . <(tr -d '\r' < "$env_file"); set +a
for k in DB_HOST DB_ADMIN_USER DB_ADMIN_PASSWORD MIGRATOR_PASSWORD APP_PASSWORD RO_PASSWORD; do
  [ -n "${!k:-}" ] || { echo "$k missing in novelle/.env" >&2; exit 1; }
done
# sqlcmd (ODBC Driver 17 on Windows) cannot connect to the container by the name "localhost".
[ "$DB_HOST" = localhost ] && DB_HOST=127.0.0.1
server="$DB_HOST,${DB_PORT:-1433}"

run_sql() {   # run_sql <user> <password> <database> <file> [sqlcmd -v args...]
  local user="$1" password="$2" db="$3" file="$4"; shift 4
  echo "=== $file ($user) ==="
  SQLCMDPASSWORD="$password" sqlcmd -S "$server" -U "$user" -d "$db" -C -b -l 30 -f 65001 -W -s"|" "$@" -i "$file"
}

run_sql "$DB_ADMIN_USER" "$DB_ADMIN_PASSWORD" master database/bootstrap/00_create_database.sql
run_sql "$DB_ADMIN_USER" "$DB_ADMIN_PASSWORD" master database/bootstrap/01_create_logins_users.sql \
  -v MIGRATOR_PASSWORD="$MIGRATOR_PASSWORD" -v APP_PASSWORD="$APP_PASSWORD" -v RO_PASSWORD="$RO_PASSWORD"

for f in database/schema/*.sql; do
  run_sql novelle_migrator "$MIGRATOR_PASSWORD" NovelleDB "$f"
done
echo "Database ready. Next: ./scripts/db-seed.sh (mock data)."
