#!/bin/sh
set -eu

# Renders deploy-time frontend settings into /usr/share/nginx/html/runtime-config.js without rebuilding.
# Supports both split-domain production (api.*, app.*, admin.*, apex) and single-host staging.
WEB_ROOT="${GATEWAY_WEB_ROOT:-/usr/share/nginx/html}"
CONFIG="$WEB_ROOT/runtime-config.js"

validate_https_url() {
    label="$1"
    value="$2"
    if ! printf '%s' "$value" | grep -Eq '^https://[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?$'; then
        echo "Invalid $label: $value" >&2
        exit 1
    fi
}

API_URL="${GATEWAY_PUBLIC_API_URL:-}"
if [ -n "$API_URL" ]; then
    API_URL="${API_URL%/}"
    validate_https_url "GATEWAY_PUBLIC_API_URL" "$API_URL"
    case "$API_URL" in
        */api/v1) ;;
        *) API_URL="$API_URL/api/v1" ;;
    esac
fi

TENANT_URL="${GATEWAY_TENANT_PORTAL_URL:-}"
if [ -z "$TENANT_URL" ] && [ -n "$API_URL" ] && [ -n "${GATEWAY_APP_DOMAIN:-}" ]; then
    TENANT_URL="https://${GATEWAY_APP_DOMAIN}"
fi
if [ -n "$TENANT_URL" ]; then
    TENANT_URL="${TENANT_URL%/}"
    validate_https_url "GATEWAY_TENANT_PORTAL_URL" "$TENANT_URL"
fi

SITE_URL="${GATEWAY_WEBSITE_URL:-}"
if [ -z "$SITE_URL" ] && [ -n "$API_URL" ] && [ -n "${GATEWAY_WEB_DOMAIN:-}" ]; then
    SITE_URL="https://${GATEWAY_WEB_DOMAIN}"
fi
if [ -n "$SITE_URL" ]; then
    SITE_URL="${SITE_URL%/}"
    validate_https_url "GATEWAY_WEBSITE_URL" "$SITE_URL"
fi

AUTH_TRANSPORT="${GATEWAY_AUTH_TRANSPORT:-}"
if [ -n "$AUTH_TRANSPORT" ]; then
    case "$AUTH_TRANSPORT" in
        bearer|cookie) ;;
        *)
            echo "Invalid GATEWAY_AUTH_TRANSPORT: $AUTH_TRANSPORT (expected bearer or cookie)" >&2
            exit 1
            ;;
    esac
fi

if [ -z "$API_URL" ] && [ -z "$TENANT_URL" ] && [ -z "$SITE_URL" ] && [ -z "$AUTH_TRANSPORT" ]; then
    exit 0
fi

[ -f "$CONFIG" ] || { echo "Missing runtime config template: $CONFIG" >&2; exit 1; }

TMP="${CONFIG}.tmp.$$"
trap 'rm -f "$TMP"' EXIT
awk -v sq="'" \
    -v api_url="$API_URL" \
    -v tenant_url="$TENANT_URL" \
    -v site_url="$SITE_URL" \
    -v transport="$AUTH_TRANSPORT" '
    api_url != "" && /^[[:space:]]*apiBaseUrl:/ { next }
    tenant_url != "" && /^[[:space:]]*tenantPortalUrl:/ { next }
    site_url != "" && /^[[:space:]]*websiteUrl:/ { next }
    transport != "" && /^[[:space:]]*authTransport:/ { next }
    { print }
    /^window\.__SMARTCATTLE_CONFIG__ = \{/ {
        if (api_url != "") print "  apiBaseUrl: " sq api_url sq ","
        if (tenant_url != "") print "  tenantPortalUrl: " sq tenant_url sq ","
        if (site_url != "") print "  websiteUrl: " sq site_url sq ","
        if (transport != "") print "  authTransport: " sq transport sq ","
        found = 1
    }
    END { if (!found) exit 3 }
' "$CONFIG" > "$TMP" || { echo "runtime-config.js has no window.__SMARTCATTLE_CONFIG__ object" >&2; exit 1; }
cat "$TMP" > "$CONFIG"
