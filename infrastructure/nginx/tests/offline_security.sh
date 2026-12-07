#!/bin/sh
# All target-controlled config and behavioral tests execute only inside Docker.
set -eu
passed=0
failed=0
pid=
stop_gateway() {
    if [ -n "$pid" ]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; pid=; fi
}
trap stop_gateway EXIT INT TERM
ok() { passed=$((passed + 1)); }
bad() { failed=$((failed + 1)); printf 'FAIL %s: %s\n' "$variant" "$*"; }
equal() { if [ "$1" = "$2" ]; then ok; else bad "$3 expected=$2 actual=$1"; fi; }
contains() { if grep -Fq -- "$1" "$2"; then ok; else bad "$3 missing=$1"; fi; }
absent() { if grep -Fiq -- "$1" "$2"; then bad "$3 unexpected=$1"; else ok; fi; }
request() {
    path=$1; shift
    sleep 0.08  # Stay below real rate limits rather than disabling policy in tests.
    # No host networking, proxy env, credentials, providers or published ports.
    # A curl failure is a fixture error, never a passing security assertion.
    status=$(curl --silent --show-error --noproxy '*' --max-time 5 --connect-timeout 1 \
        --max-filesize 1048576 --path-as-is --cacert /dummy-tls/cert.pem \
        -D /tmp/headers -o /tmp/response -w '%{http_code}' "$@" "$base$path")
}
check_status() { expected=$1; path=$2; shift 2; request "$path" "$@"; equal "$status" "$expected" "$path"; }
check_put() {
    path=$1; shift
    request "$path" -X PUT "$@"
    case "$status" in 201|204) ok ;; *) bad "$path expected=201/204 actual=$status" ;; esac
}
core() { contains 'CORE|' /tmp/response "$1 must select Core"; }
prepare() {
    # Adapt only operational addresses/paths. Keep locations, body, CORS and TLS policy intact.
    sed -e 's@smartcattle-core:8080@127.0.0.1:18081@g' \
        -e 's@smartcattle-vision:8000@127.0.0.1:18082@g' \
        -e 's@host.docker.internal:[0-9]*@127.0.0.1:9@g' \
        -e 's@resolver 127.0.0.11 @resolver 127.0.0.1:9 @' \
        -e 's@listen 80;@listen 127.0.0.1:18080;@' \
        -e 's@listen 443 ssl default_server;@listen 127.0.0.1:18443 ssl default_server;@' \
        -e 's@/run/gateway-certs/fullchain.pem@/dummy-tls/cert.pem@g' \
        -e 's@/run/gateway-certs/privkey.pem@/dummy-tls/cert-key.pem@g' \
        -e 's@/etc/nginx/mcp-enabled/@/tmp/mcp-enabled/@g' \
        -e 's@/var/log/nginx/access.log@/tmp/gateway-access.log@g' \
        -e 's@/var/log/nginx/error.log@/tmp/gateway-error.log@g' \
        -e '/^http {/a\
    client_body_temp_path /tmp/client-body;\
    proxy_temp_path /tmp/proxy;\
    fastcgi_temp_path /tmp/fastcgi;\
    uwsgi_temp_path /tmp/uwsgi;\
    scgi_temp_path /tmp/scgi;' \
        -e '$d' "/source/$variant" > /tmp/nginx.conf
    cat /source/tests/fixtures/offline-core.conf >> /tmp/nginx.conf
    printf '\n}\n' >> /tmp/nginx.conf
    sed -e 's@smartcattle-core:8443@127.0.0.1:18444@g' \
        -e 's@listen 443 ssl;@listen 127.0.0.1:18443 ssl;@' \
        -e 's@mcp.smartcattle.example@localhost@' \
        -e 's@/run/mcp-certs/cert.pem@/dummy-tls/cert.pem@g' \
        -e 's@/run/mcp-certs/key.pem@/dummy-tls/cert-key.pem@g' \
        -e 's@/run/mcp-certs/upstream-ca.pem@/dummy-tls/cert.pem@g' \
        /source/mcp-tls-server.conf.example > /tmp/mcp-enabled/server.conf
}

mkdir -p /tmp/mcp-enabled /tmp/core-body
dd if=/dev/zero of=/tmp/16k-plus bs=1 count=16385 2>/dev/null
dd if=/dev/zero of=/tmp/64k-plus bs=1 count=65537 2>/dev/null
dd if=/dev/zero of=/tmp/8k bs=1024 count=8 2>/dev/null
cp /tmp/8k /tmp/8k-plus
printf x >> /tmp/8k-plus
dd if=/dev/zero of=/tmp/1m-plus bs=1024 count=1024 2>/dev/null
printf x >> /tmp/1m-plus
dd if=/dev/zero of=/tmp/10m bs=1048576 count=10 2>/dev/null
cp /tmp/10m /tmp/10m-plus
printf x >> /tmp/10m-plus
dd if=/dev/zero of=/tmp/12m-plus bs=1048576 count=12 2>/dev/null
printf x >> /tmp/12m-plus

for variant in nginx.conf nginx.prod.conf; do
    ai_before=0
    core_before=0
    if [ -f /tmp/ai-access.log ]; then ai_before=$(wc -l < /tmp/ai-access.log); fi
    if [ -f /tmp/core-access.log ]; then core_before=$(wc -l < /tmp/core-access.log); fi
    prepare
    nginx -t -e /tmp/bootstrap-error.log -c /tmp/nginx.conf -g 'pid /tmp/nginx.pid; worker_processes 1;' 2>&1
    nginx -e /tmp/bootstrap-error.log -c /tmp/nginx.conf -g 'pid /tmp/nginx.pid; worker_processes 1; daemon off;' > /tmp/process.log 2>&1 &
    pid=$!
    base=http://127.0.0.1:18080
    for attempt in 1 2 3 4 5 6 7 8 9 10; do
        if curl --silent --noproxy '*' --max-time 1 "$base/health" > /dev/null; then break; fi
        sleep 0.1
    done
    check_status 200 /health
    contains '"status":"UP"' /tmp/response liveness
    check_status 200 /ready
    if [ "$variant" = nginx.prod.conf ]; then
        before_http=$(wc -l < /tmp/core-access.log)
        check_status 426 /api/v1/auth/login -X POST -d '{"usernameOrEmail":"dummy","password":"dummy"}'
        check_status 426 /api/v1/auth/me -H 'Authorization: Bearer dummy' -H 'X-Forwarded-Proto: https'
        equal "$(wc -l < /tmp/core-access.log)" "$before_http" 'production HTTP must never contact Core'
        for path in / /api/v1/auth/refresh /api/v1/auth/%6cogin /api/v1/cattle /api/v1/diagnoses/preview \
            /api/v1/attachments/id/content /api/v1/webhooks/payos /health-extra /ready-extra; do
            check_status 426 "$path" -H 'Forwarded: proto=https'
        done
        check_status 426 /api/v1/auth/login -X OPTIONS -H 'X-Forwarded-Proto: https'
        equal "$(wc -l < /tmp/core-access.log)" "$before_http" 'all plaintext paths rejected before upstream'
        base=https://127.0.0.1:18443
        check_status 200 /health
        contains 'Strict-Transport-Security: max-age=31536000' /tmp/headers 'HTTPS HSTS'
        check_status 200 /api/v1/auth/login -X POST -d '{}' -H 'X-Forwarded-Proto: http'
        core 'HTTPS auth forwarding'
        contains '|http|' /tmp/response 'REST private HTTP upstream remains separate from native MCP TLS'
        contains '|https|' /tmp/response 'REST forwards actual external HTTPS scheme'
        # The sample native-TLS vhost coexists with the ordinary REST listener;
        # it retains its separate origin and verified native Core connection.
        check_status 426 /api/v1/mcp
        check_status 426 /api/v1/farms/fixture/ai-settings -X PUT -d '{}'
        sed 's@ssl_certificate /dummy-tls/cert.pem@ssl_certificate /dummy-tls/missing.pem@g' \
            /tmp/nginx.conf > /tmp/missing-cert.conf
        if nginx -t -e /tmp/missing-cert.log -c /tmp/missing-cert.conf -g 'pid /tmp/missing.pid; worker_processes 1;' > /tmp/missing-cert-result 2>&1; then
            bad 'missing production certificate must fail startup'
        else
            ok
        fi
    fi
    check_status 404 /api/v1/actuator/health/readiness
    check_status 404 /api/v1/actuator/health/readiness/
    check_status 200 '/api/v1/cattle?limit=1'
    core cattle
    contains '/api/v1/cattle?limit=1' /tmp/response 'URI/query preservation'
    check_status 401 /api/v1/auth/me -H 'Origin: http://localhost:5173'
    contains 'Access-Control-Allow-Origin: http://localhost:5173' /tmp/headers 'Core 401 retains allowed CORS'
    absent 'Access-Control-Allow-Origin: *' /tmp/headers 'no wildcard on Core 401'

    # Wrong-upstream regression: parent-designated public AI route belongs to Core.
    check_status 200 /api/v1/ai/diagnose -X POST -d '{}' -H 'Origin: http://localhost:5173'
    core ai-diagnose
    equal "$(grep -ic '^Access-Control-Allow-Origin:' /tmp/headers)" 1 'one Core origin'
    contains 'Access-Control-Allow-Origin: http://localhost:5173' /tmp/headers 'Core origin allowlist'
    absent 'Access-Control-Allow-Origin: *' /tmp/headers 'no wildcard AI CORS'
    check_status 204 /api/v1/ai/diagnose -X OPTIONS -H 'Origin: http://localhost:5173'
    absent 'Access-Control-Allow-Origin: *' /tmp/headers 'no wildcard preflight'
    check_status 403 /api/v1/ai/diagnose -X OPTIONS -H 'Origin: https://cors-test.invalid'
    absent 'Access-Control-Allow-Origin:' /tmp/headers 'denied origin'
    for path in /api/v1/ai /api/v1/ai/health /api/v1/ai/ready /api/v1/ai/predict /api/v1/vision; do
        check_status 404 "$path"
        absent 'Access-Control-Allow-Origin: *' /tmp/headers 'private alias CORS'
    done
    check_status 404 /api/v1/vision/predict -X POST -d '{}'
    check_status 404 /api/v1/vision/ -X OPTIONS -H 'Origin: http://localhost:5173'

    # Inherited 50M must not reach ordinary/public fallback routes.
    for path in /api/v1/cattle /api/v1/unknown /api/v1/auth/unknown /unknown; do
        check_status 413 "$path" -X POST --data-binary @/tmp/1m-plus -H 'Expect:'
    done
    for path in /api/v1/auth/login /api/v1/auth/email/verification/confirm \
        /api/v1/auth/email/verification/resend /api/v1/auth/worker-invitations/accept \
        /api/v1/auth/%65mail/verification/confirm /api/v1/onboarding/farms /api/v1/farms; do
        check_status 413 "$path" -X POST --data-binary @/tmp/16k-plus -H 'Expect:'
    done
    check_status 413 /api/v1/webhooks/payos -X POST --data-binary @/tmp/64k-plus -H 'Expect:'
    check_status 413 /api/v1/webhooks/%70ayos -X POST --data-binary @/tmp/64k-plus -H 'Expect:'
    check_status 200 /api/v1/auth/login -X POST -d '{}'
    check_status 200 /api/v1/auth/passkey/register-verify -X POST --data-binary @/tmp/64k-plus -H 'Expect:'
    check_status 413 /api/v1/auth/passkey/login-verify -X POST --data-binary @/tmp/1m-plus -H 'Expect:'
    check_status 413 /api/v1/attachments -X POST --data-binary @/tmp/16k-plus -H 'Expect:'
    check_status 413 /api/v1/attachment-drafts -X POST --data-binary @/tmp/16k-plus -H 'Expect:'

    # Supported 10MiB image + multipart overhead must still reach Core.
    for path in /api/v1/diagnoses/preview /api/v1/ai/diagnose; do
        check_status 200 "$path" -F image=@/tmp/10m -H 'Expect:'
        core "$path upload"
        check_status 413 "$path" -X POST --data-binary @/tmp/12m-plus -H 'Expect:'
    done
    for path in /api/v1/attachments/file/content /api/v1/admin/attachments/file/content; do
        # A real streamed PUT is consumed and written by the Core fixture, not a synthetic return.
        check_put "$path" --data-binary @/tmp/10m -H 'Transfer-Encoding: chunked' -H 'Expect:'
        equal "$(wc -c < "/tmp/core-body$path" | tr -d ' ')" 10485760 "$path bytes received"
        check_status 413 "$path" -X PUT --data-binary @/tmp/10m-plus -H 'Expect:'
        check_status 413 "$path" -X PUT --data-binary @/tmp/12m-plus -H 'Expect:'
    done
    check_status 413 /api/v1/cattle -X POST --data-binary @/tmp/1m-plus -H 'Transfer-Encoding: chunked' -H 'Expect:'

    # Nginx still rejects ambiguous framing before any upstream request.
    for framing in 'Content-Length: 0\r\nContent-Length: 1' 'Content-Length: 0\r\nTransfer-Encoding: chunked'; do
        printf "POST /api/v1/cattle HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n$framing\r\n\r\n0\r\n\r\n" \
            | timeout 3 nc -w 2 127.0.0.1 18080 > /tmp/framing
        contains '400 Bad Request' /tmp/framing 'request framing'
    done

    base=http://127.0.0.1:18080
    for path in /api/v1/mcp /api/v1/mcp/login /api/v1/oauth2/authorize \
        /api/v1/approvals/login /api/v1/approvals/logout /api/v1/approvals/delegated \
        /api/v1/approvals/delegated/fixture/approve /api/v1/approvals/mcp/fixture \
        /.well-known/oauth-authorization-server/api/v1 /.well-known/oauth-protected-resource/api/v1/mcp \
        /api/v1/farms/fixture/ai-settings /api/v1/farms/fixture/ai-provider-keys/OPENAI; do
        check_status 426 "$path" -H 'Forwarded: proto=https' -H 'X-Forwarded-Proto: https'
    done
    check_status 426 /api/v1/farms/fixture/ai-settings -X PUT -d '{}' -H 'Forwarded: proto=https'

    # SNI/Host localhost selects the native TLS vhost; production REST uses
    # the default vhost via 127.0.0.1 on that same port. Test both together.
    base=https://localhost:18443
    request /api/v1/mcp -H 'Host: wrong-host.invalid'
    wrong_host_status=502
    if [ "$variant" = nginx.prod.conf ]; then wrong_host_status=426; fi
    equal "$status" "$wrong_host_status" 'cold wrong-host refusal'
    for path in /api/v1/mcp /api/v1/mcp/login /api/v1/oauth2/authorize \
        /api/v1/approvals/login /api/v1/approvals/delegated/fixture/approve \
        /.well-known/oauth-authorization-server/api/v1 /.well-known/oauth-protected-resource/api/v1/mcp \
        /api/v1/farms/fixture/ai-settings /api/v1/farms/fixture/ai-provider-keys/OPENAI; do
        check_status 200 "$path"
        core "$path native TLS"
        contains '|https|' /tmp/response 'TLS to Core'
    done
    contains '/api/v1/farms/fixture/ai-provider-keys/OPENAI' /tmp/response 'BYOK URI retained'
    check_put /api/v1/farms/fixture/ai-settings -d '{}'
    contains 'Cache-Control: no-store' /tmp/headers 'BYOK no-store'
    check_put /api/v1/farms/fixture/ai-settings --data-binary @/tmp/8k -H 'Expect:'
    check_status 413 /api/v1/farms/fixture/ai-settings -X PUT --data-binary @/tmp/8k-plus -H 'Expect:'
    check_status 200 /api/v1/approvals/login -H "Origin: $base" \
        -H 'Forwarded: proto=http' -H 'X-Forwarded-Proto: https' -H 'X-Forwarded-For: 198.51.100.17'
    contains "|https|${base#https://}|$base|||127.0.0.1" /tmp/response 'trusted Host/Origin/IP'
    check_status 413 /api/v1/approvals/login -X POST --data-binary @/tmp/16k-plus -H 'Expect:'
    check_status 413 /api/v1/mcp -X POST --data-binary @/tmp/64k-plus -H 'Expect:'
    check_status 413 /api/v1/oauth2/token -X POST --data-binary @/tmp/64k-plus -H 'Expect:'
    check_status 404 /api/v1/cattle
    request /api/v1/mcp -H 'Host: wrong-host.invalid'
    equal "$status" "$wrong_host_status" 'warm wrong-host refusal'

    # With two TLS vhosts, an unknown Host can be refused by the REST fallback
    # before reaching native Core. Independently prove the native upstream's
    # hostname verification using the correct public Host and a wrong SNI name.
    sed 's@proxy_ssl_name $host;@proxy_ssl_name wrong-host.invalid;@' \
        /tmp/mcp-enabled/server.conf > /tmp/wrong-sni.conf
    cp /tmp/wrong-sni.conf /tmp/mcp-enabled/server.conf
    stop_gateway
    nginx -e /tmp/bootstrap-error.log -c /tmp/nginx.conf -g 'pid /tmp/nginx.pid; worker_processes 1; daemon off;' > /tmp/process.log 2>&1 &
    pid=$!
    sleep 0.3
    request /api/v1/mcp
    equal "$status" 502 'native upstream hostname verification'
    sed 's@proxy_ssl_name wrong-host.invalid;@proxy_ssl_name $host;@' \
        /tmp/mcp-enabled/server.conf > /tmp/restored-sni.conf

    # Change fixture trust only, reload real config: native TLS must fail closed.
    sed 's@proxy_ssl_trusted_certificate /dummy-tls/cert.pem@proxy_ssl_trusted_certificate /dummy-tls/untrusted.pem@' \
        /tmp/restored-sni.conf > /tmp/untrusted.conf
    cp /tmp/untrusted.conf /tmp/mcp-enabled/server.conf
    # Restart clears cached upstream TLS sessions; do not mistake session reuse for CA validation.
    stop_gateway
    nginx -e /tmp/bootstrap-error.log -c /tmp/nginx.conf -g 'pid /tmp/nginx.pid; worker_processes 1; daemon off;' > /tmp/process.log 2>&1 &
    pid=$!
    sleep 0.3
    request /api/v1/mcp
    equal "$status" 502 'untrusted upstream CA'
    stop_gateway
    ai_after=0
    if [ -f /tmp/ai-access.log ]; then ai_after=$(wc -l < /tmp/ai-access.log); fi
    equal "$ai_after" "$ai_before" 'zero public requests to internal AI'
    printf 'Upstream counters %s: Core=%s AI=%s\n' "$variant" \
        "$(( $(wc -l < /tmp/core-access.log) - core_before ))" "$(( ai_after - ai_before ))"
    printf 'Checked %s (cumulative assertions: %s passed, %s failed)\n' "$variant" "$passed" "$failed"
done
printf 'Offline gateway assertions: %s passed, %s failed\n' "$passed" "$failed"
[ "$failed" -eq 0 ]
