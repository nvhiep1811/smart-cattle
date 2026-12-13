#!/usr/bin/env bash
# Operator-run first creation or password recovery of a platform SUPER_ADMIN.
#
# Flyway never creates this account and the application has no public path to become one, so a fresh
# production database has nobody who can sign in to admin.<domain>. Run this on the VPS by someone who
# already holds shell access to it; the password is read without echo, hashed in a throwaway container
# (never on a command line) and only the bcrypt hash reaches PostgreSQL.
#
#   sudo -u deploy tools/operations/bootstrap-super-admin.sh              # dry run: validates, changes nothing
#   sudo -u deploy tools/operations/bootstrap-super-admin.sh --apply      # create the first Super Admin
#   sudo -u deploy tools/operations/bootstrap-super-admin.sh --apply --reset-password
#                                                                         # recover an existing Super Admin
#
# Options: --apply, --reset-password, --password-stdin (read the password from stdin; for automation tests)
# Environment: DB_CONTAINER (smartcattle-db), HASH_IMAGE (httpd:2.4-alpine), DEPLOY_DIR (/opt/smartcattle),
#              BOOTSTRAP_ADMIN_USERNAME / _EMAIL / _DISPLAY_NAME (otherwise prompted).
set -euo pipefail
umask 077

DB_CONTAINER="${DB_CONTAINER:-smartcattle-db}"
HASH_IMAGE="${HASH_IMAGE:-httpd:2.4-alpine}"
DEPLOY_DIR="${DEPLOY_DIR:-/opt/smartcattle}"
APPLY=0
RESET=0
PASSWORD_STDIN=0

fail() { echo "ERROR: $*" >&2; exit 1; }

for arg in "$@"; do
    case "$arg" in
        --apply) APPLY=1 ;;
        --reset-password) RESET=1 ;;
        --password-stdin) PASSWORD_STDIN=1 ;;
        -h|--help) sed -n 2,16p "$0"; exit 0 ;;
        *) fail "Unknown option: $arg" ;;
    esac
done

ask() {
    local var="$1" prompt="$2" value
    if [[ -n "${!var:-}" ]]; then return 0; fi
    if (( PASSWORD_STDIN )); then fail "$var must be set when --password-stdin is used"; fi
    read -r -p "$prompt: " value
    printf -v "$var" '%s' "$value"
}

ask BOOTSTRAP_ADMIN_USERNAME "Username (lowercase letters, digits, . _ -)"
username="${BOOTSTRAP_ADMIN_USERNAME}"
[[ "$username" =~ ^[a-z0-9][a-z0-9._-]{2,49}$ ]] || fail "Username must be 3-50 characters: lowercase letters, digits, '.', '_' or '-'"
if (( ! RESET )); then
    case "$username" in demo.*|admin|root|administrator) fail "Choose a non-guessable username (not demo.*, admin, root, administrator)";; esac
fi

ask BOOTSTRAP_ADMIN_EMAIL "Email"
email="$(printf '%s' "${BOOTSTRAP_ADMIN_EMAIL}" | tr 'A-Z' 'a-z')"
[[ ${#email} -le 150 && "$email" =~ ^[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}$ ]] || fail "Invalid email address"
case "$email" in *@example.test|*@example.com|*@localhost) fail "Use a real mailbox you control, not a placeholder domain";; esac

display_name="${BOOTSTRAP_ADMIN_DISPLAY_NAME:-}"
if [[ -z "$display_name" ]]; then display_name="SmartCattle Super Admin"; fi
[[ ${#display_name} -le 100 && ! "$display_name" =~ [\'\"\;\\\$\`[:cntrl:]] ]] || fail "Display name has forbidden characters or is too long"

if (( PASSWORD_STDIN )); then
    IFS= read -r password || true
else
    [[ -t 0 ]] || fail "Run from an interactive terminal (or pass --password-stdin)"
    IFS= read -r -s -p "Password (12-72 bytes): " password; echo
    IFS= read -r -s -p "Repeat password: " confirm; echo
    [[ "$password" == "$confirm" ]] || fail "Passwords do not match"
    unset confirm
fi

# bcrypt only reads the first 72 bytes, so reject anything longer instead of silently truncating it.
bytes="$(printf '%s' "$password" | LC_ALL=C wc -c | tr -d ' ')"
(( bytes >= 12 && bytes <= 72 )) || fail "Password must be 12-72 bytes"
classes=0
[[ "$password" =~ [a-z] ]] && classes=$((classes + 1))
[[ "$password" =~ [A-Z] ]] && classes=$((classes + 1))
[[ "$password" =~ [0-9] ]] && classes=$((classes + 1))
[[ "$password" =~ [^a-zA-Z0-9] ]] && classes=$((classes + 1))
(( classes >= 3 )) || fail "Password needs at least three of: lowercase, uppercase, digit, symbol"
lower_password="$(printf '%s' "$password" | tr 'A-Z' 'a-z')"
[[ "$lower_password" != *"$username"* && "$lower_password" != *"${email%%@*}"* ]] || fail "Password must not contain the username or the email name"

command -v docker >/dev/null || fail "docker is required"
docker inspect -f '{{.State.Running}}' "$DB_CONTAINER" 2>/dev/null | grep -qx true || fail "Database container $DB_CONTAINER is not running"

psql_db() {
    docker exec -i "$DB_CONTAINER" sh -c 'psql -X -q -t -A -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
}

# Guard before hashing: a table that does not look like the application schema means wrong database.
psql_db <<< "SELECT 1 FROM information_schema.columns WHERE table_name='users' AND column_name='platform_role';" | grep -qx 1 ||
    fail "users.platform_role not found; has Core finished its Flyway migrations on this database?"

admins="$(psql_db <<< "SELECT count(*) FROM users WHERE platform_role='SUPER_ADMIN';")"
if (( RESET )); then
    (( admins >= 1 )) || fail "No Super Admin exists; run without --reset-password to create the first one"
else
    (( admins == 0 )) || fail "A Super Admin already exists ($admins). Use --reset-password to recover access; this tool never adds extra admins"
fi

hash="$(printf '%s' "$password" | docker run --rm -i "$HASH_IMAGE" htpasswd -niBC 10 x | cut -d: -f2- | tr -d '\r\n')"
unset password lower_password
[[ "$hash" =~ ^\$2[aby]\$10\$[./A-Za-z0-9]{53}$ ]] || fail "Could not produce a bcrypt hash (is $HASH_IMAGE available?)"

if (( APPLY )); then end="COMMIT"; else end="ROLLBACK"; fi

if (( RESET )); then
    sql="UPDATE users SET password = :'hash', token_version = token_version + 1,
            authentication_generation = authentication_generation + 1, row_version = row_version + 1, enabled = TRUE
        WHERE username = :'username' AND platform_role = 'SUPER_ADMIN' RETURNING id;"
else
    # The pre-hash count is advisory. Serialize the final check and creation;
    # READ COMMITTED takes a fresh snapshot after any earlier creator commits.
    sql="LOCK TABLE users IN SHARE ROW EXCLUSIVE MODE;
        INSERT INTO users (id, username, email, password, display_name, platform_role, enabled, email_verified, created_at)
        SELECT gen_random_uuid(), :'username', :'email', :'hash', :'display_name', 'SUPER_ADMIN', TRUE, TRUE, now()
        WHERE NOT EXISTS (SELECT 1 FROM users WHERE platform_role = 'SUPER_ADMIN') RETURNING id;"
fi

# Values travel on psql's stdin, never on a command line. All of them passed the strict checks above.
result="$(psql_db <<SQL
\\set username '$username'
\\set email '$email'
\\set display_name '$display_name'
\\set hash '$hash'
BEGIN ISOLATION LEVEL READ COMMITTED;
SET LOCAL lock_timeout = '5s';
$sql
$end;
SQL
)"
unset hash
user_id="$(printf '%s\n' "$result" | grep -E '^[0-9a-f-]{36}$' | head -1 || true)"
[[ -n "$user_id" ]] || fail "No account was changed (username or email may belong to another user, or a Super Admin appeared meanwhile)"

if (( APPLY )); then
    action="created"; (( RESET )) && action="password reset"
    if [[ -d "$DEPLOY_DIR" && -w "$DEPLOY_DIR" ]]; then
        printf '%s super-admin %s by=%s username=%s id=%s\n' "$(date -u +%FT%TZ)" "$action" "${SUDO_USER:-${USER:-unknown}}" "$username" "$user_id" >> "$DEPLOY_DIR/bootstrap-admin.log"
    fi
    echo "Super Admin $action: $username ($user_id)"
    echo "Next: sign in at the admin site, register a Passkey, then store the recovery procedure with the runbook."
else
    echo "Dry run passed for $username; nothing was written. Re-run with --apply to commit."
fi
