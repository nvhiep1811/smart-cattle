#!/bin/sh
set -eu

CONF_PATH="${GATEWAY_NGINX_CONF:-/etc/nginx/nginx.conf}"
ENABLED="${GATEWAY_TRUST_CLOUDFLARE_REALIP:-false}"

case "$ENABLED" in
    ""|false|FALSE|0)
        exit 0
        ;;
    true|TRUE|1)
        ;;
    *)
        echo "Invalid GATEWAY_TRUST_CLOUDFLARE_REALIP value: $ENABLED" >&2
        exit 1
        ;;
esac

# Official Cloudflare IP ranges (https://www.cloudflare.com/ips-v4 and /ips-v6)
CF_CIDRS="
173.245.48.0/20
103.21.244.0/22
103.22.200.0/22
103.31.4.0/22
141.101.64.0/18
108.162.192.0/18
190.93.240.0/20
188.114.96.0/20
197.234.240.0/22
198.41.128.0/17
162.158.0.0/15
104.16.0.0/13
104.24.0.0/14
172.64.0.0/13
131.0.72.0/22
2400:cb00::/32
2606:4700::/32
2803:f800::/32
2405:b500::/32
2405:8100::/32
2a06:98c0::/29
2c0f:f248::/32
"

TMP_CONF="${CONF_PATH}.cf-realip.$$"
BLOCK_FILE="${CONF_PATH}.cf-block.$$"
COUNT_FILE="${CONF_PATH}.cf-count.$$"
trap 'rm -f "$TMP_CONF" "$BLOCK_FILE" "$COUNT_FILE"' EXIT

{
    echo "    # Restored only from trusted Cloudflare edge CIDRs before gateway rate-limit zones"
    for cidr in $CF_CIDRS ${GATEWAY_TRUSTED_PROXY_CIDRS:-}; do
        if ! printf '%s' "$cidr" | grep -Eq '^[0-9A-Fa-f:.]+(/[0-9]{1,3})?$'; then
            echo "Invalid trusted proxy CIDR: $cidr" >&2
            exit 1
        fi
        echo "    set_real_ip_from ${cidr};"
    done
    echo "    real_ip_header CF-Connecting-IP;"
    echo "    real_ip_recursive on;"
} > "$BLOCK_FILE"

CF_BLOCK_FILE="$BLOCK_FILE" CF_COUNT_FILE="$COUNT_FILE" awk '
    BEGIN {
        blockfile = ENVIRON["CF_BLOCK_FILE"]
        countfile = ENVIRON["CF_COUNT_FILE"]
        count = 0
    }
    /^http[[:space:]]*\{[[:space:]]*$/ {
        print $0
        while ((getline line < blockfile) > 0) {
            print line
        }
        close(blockfile)
        count++
        next
    }
    { print }
    END {
        printf "%d", count > countfile
        close(countfile)
    }
' "$CONF_PATH" > "$TMP_CONF"

COUNT=$(cat "$COUNT_FILE")
rm -f "$BLOCK_FILE" "$COUNT_FILE"

if [ "$COUNT" != "1" ]; then
    echo "Expected single http block anchor in $CONF_PATH, found $COUNT" >&2
    exit 1
fi

mv "$TMP_CONF" "$CONF_PATH"
trap - EXIT
