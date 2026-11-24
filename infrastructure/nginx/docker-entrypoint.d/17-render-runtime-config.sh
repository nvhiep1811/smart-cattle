#!/bin/sh
set -eu

# Points the static frontends at the public API origin without rebuilding the bundle.
# GATEWAY_PUBLIC_API_URL is explicit opt-in (e.g. https://api.example.com): when unset the frontends
# keep calling the same-origin /api/v1, which single-host staging relies on.
WEB_ROOT="${GATEWAY_WEB_ROOT:-/usr/share/nginx/html}"
CONFIG="$WEB_ROOT/runtime-config.js"
URL="${GATEWAY_PUBLIC_API_URL:-}"

[ -n "$URL" ] || exit 0

URL="${URL%/}"
if ! printf '%s' "$URL" | grep -Eq '^https://[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?$'; then
    echo "Invalid GATEWAY_PUBLIC_API_URL: $URL" >&2
    exit 1
fi
case "$URL" in
    */api/v1) ;;
    *) URL="$URL/api/v1" ;;
esac

[ -f "$CONFIG" ] || { echo "Missing runtime config template: $CONFIG" >&2; exit 1; }

TMP="${CONFIG}.tmp.$$"
trap 'rm -f "$TMP"' EXIT
awk -v url="$URL" '
    /^[[:space:]]*apiBaseUrl:/ { next }
    { print }
    /^window\.__SMARTCATTLE_CONFIG__ = \{/ { print "  apiBaseUrl: \x27" url "\x27," ; found = 1 }
    END { if (!found) exit 3 }
' "$CONFIG" > "$TMP" || { echo "runtime-config.js has no window.__SMARTCATTLE_CONFIG__ object" >&2; exit 1; }
cat "$TMP" > "$CONFIG"
