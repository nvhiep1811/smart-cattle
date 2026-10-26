#!/bin/sh
set -eu
# Mounted into production's initdb directory; existing volumes are never reset.
# An operator may reapply it explicitly. roles.sql owns one atomic transaction
# and installs the bootstrap-owned history guard before Flyway creates tables.
: "${POSTGRES_RUNTIME_USER:?runtime user required}"
: "${POSTGRES_RUNTIME_PASSWORD:?runtime password required}"
: "${POSTGRES_MIGRATION_USER:?migration user required}"
: "${POSTGRES_MIGRATION_PASSWORD:?migration password required}"
: "${POSTGRES_BACKUP_USER:?backup user required}"
: "${POSTGRES_BACKUP_PASSWORD:?backup password required}"
for role in "$POSTGRES_USER" "$POSTGRES_RUNTIME_USER" "$POSTGRES_MIGRATION_USER" "$POSTGRES_BACKUP_USER"; do
    case "$role" in ''|*[!a-z0-9_]*|[0-9]*) echo 'Invalid PostgreSQL role identifier' >&2; exit 1;; esac
done
if [ "$POSTGRES_USER" = "$POSTGRES_RUNTIME_USER" ] || [ "$POSTGRES_USER" = "$POSTGRES_MIGRATION_USER" ] || [ "$POSTGRES_USER" = "$POSTGRES_BACKUP_USER" ]; then
    echo 'Bootstrap and application identities must differ' >&2; exit 1
fi
psql -X --set=ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv database POSTGRES_DB
\getenv runtime POSTGRES_RUNTIME_USER
\getenv runtime_password POSTGRES_RUNTIME_PASSWORD
\getenv migrator POSTGRES_MIGRATION_USER
\getenv migrator_password POSTGRES_MIGRATION_PASSWORD
\getenv backup POSTGRES_BACKUP_USER
\getenv backup_password POSTGRES_BACKUP_PASSWORD
\i /opt/smartcattle/roles.sql
SQL
