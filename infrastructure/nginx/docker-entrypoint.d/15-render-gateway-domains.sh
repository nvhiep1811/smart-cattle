#!/bin/sh
set -eu

CONF_PATH="${GATEWAY_NGINX_CONF:-/etc/nginx/nginx.conf}"
DOMAINS=""

validate_hostname() {
    candidate="$1"
    case "$candidate" in
        ""|-*|*.*.*.*.*.*.*.*.*.*.*.*) ;; # noop fallback check below
    esac
    if ! printf '%s' "$candidate" | grep -Eq '^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$'; then
        echo "Invalid gateway domain hostname: $candidate" >&2
        exit 1
    fi
}

append_domain() {
    raw="$1"
    [ -n "$raw" ] || return 0
    validate_hostname "$raw"
    for existing in $DOMAINS; do
        if [ "$existing" = "$raw" ]; then
            return 0
        fi
    done
    DOMAINS="${DOMAINS:+$DOMAINS }$raw"
}

append_domain "${GATEWAY_API_DOMAIN:-}"
append_domain "${GATEWAY_ADMIN_DOMAIN:-}"
append_domain "${GATEWAY_APP_DOMAIN:-}"
append_domain "${GATEWAY_WEB_DOMAIN:-}"
for extra in ${GATEWAY_EXTRA_DOMAINS:-}; do
    append_domain "$extra"
done

[ -n "$DOMAINS" ] || exit 0

# The container filesystem survives `docker restart`, a host reboot and `compose up` without recreate,
# so this script runs again on an already rendered nginx.conf. Always render from a pristine copy kept
# next to it, otherwise the anchor is gone on the second start and the gateway crash-loops.
TEMPLATE_PATH="${GATEWAY_NGINX_CONF_TEMPLATE:-${CONF_PATH}.template}"
[ -f "$TEMPLATE_PATH" ] || cp "$CONF_PATH" "$TEMPLATE_PATH"

TMP_CONF="${CONF_PATH}.rendered.$$"
trap 'rm -f "$TMP_CONF"' EXIT

REPLACED=$(awk -v names="$DOMAINS" '
    BEGIN { count = 0 }
    /^[[:space:]]*server_name[[:space:]]+api\.smartcattle\.id\.vn;[[:space:]]*$/ {
        match($0, /^[[:space:]]*/)
        indent = substr($0, RSTART, RLENGTH)
        print indent "server_name " names ";"
        count++
        next
    }
    { print }
    END { printf "%d", count > "/dev/stderr" }
' "$TEMPLATE_PATH" 2>"${TMP_CONF}.count" >"$TMP_CONF") || true

COUNT=$(cat "${TMP_CONF}.count")
rm -f "${TMP_CONF}.count"

if [ "$COUNT" != "1" ]; then
    echo "Expected single REST server_name anchor in $TEMPLATE_PATH, found $COUNT" >&2
    exit 1
fi

mv "$TMP_CONF" "$CONF_PATH"
trap - EXIT
