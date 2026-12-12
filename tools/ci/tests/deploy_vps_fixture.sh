#!/usr/bin/env bash
# Runs the real release script with a fake Docker/HTTPS boundary and a disposable directory.
set -euo pipefail
script="$1"
scenario="$2"
root="$(mktemp -d)"
trap 'rm -rf -- "$root"' EXIT
export FIXTURE_ROOT="$root" FIXTURE_SCENARIO="$scenario"
export FIXTURE_OLD="$(printf 'a%.0s' {1..40})" FIXTURE_NEW="$(printf 'b%.0s' {1..40})"
export FIXTURE_PYTHON="$(command -v python || command -v python3)"
export PATH="$root/bin:$PATH"
export DEPLOY_DIR="$root/deploy" RELEASE_TAG="$FIXTURE_NEW" IMAGE_NAMESPACE=fixture
export PRODUCTION_URL=https://web.example.invalid PRODUCTION_API_URL=https://api.example.invalid
unset RELEASE_TARGET MCP_STAGING MCP_PRODUCTION
export FIXTURE_IMAGE_SUFFIX=""
if [[ "$scenario" == staging-* ]]; then
    export RELEASE_TARGET=staging PRODUCTION_URL=https://staging.smartcattle.test PRODUCTION_API_URL=https://staging.smartcattle.test
    if [[ "$scenario" == staging-healthy ]]; then export FIXTURE_IMAGE_SUFFIX=-staging; fi
    if [[ "$scenario" == staging-candidate-* ]]; then export RELEASE_TARGET=staging-candidate; fi
fi
export RELEASE_BUNDLE="$root/incoming"
old="$DEPLOY_DIR/releases/$FIXTURE_OLD"
new="$DEPLOY_DIR/releases/$FIXTURE_NEW"
mkdir -p "$root/bin" "$DEPLOY_DIR/verified-releases" "$old/infrastructure/docker" "$RELEASE_BUNDLE/infrastructure/docker"
touch "$DEPLOY_DIR/verified-releases/$FIXTURE_OLD"
if [[ "$scenario" == production-mcp-* ]]; then
    export MCP_PRODUCTION=true
    mkdir -m 700 "$DEPLOY_DIR/mcp-production"
    for asset in operator.yaml signing.pem upstream.p12 upstream-ca.pem; do
        (umask 077; printf 'test material\n' > "$DEPLOY_DIR/mcp-production/$asset")
    done
    if [[ "$scenario" == production-mcp-wrong-host ]]; then
        (umask 077; printf 'wrong.example.invalid\n' > "$DEPLOY_DIR/mcp-production/hostname")
    else
        (umask 077; printf 'mcp.smartcattle.id.vn\n' > "$DEPLOY_DIR/mcp-production/hostname")
    fi
    if [[ "$scenario" == production-mcp-one-farm ]]; then
        printf '%s\n' 'APP_MCP_ACCESS_ALLOWED_FARMS=11111111-1111-4111-8111-111111111111' > "$DEPLOY_DIR/.env.prod"
    else
        printf '%s\n' 'APP_MCP_ACCESS_ALLOWED_FARMS=11111111-1111-4111-8111-111111111111,22222222-2222-4222-8222-222222222222' > "$DEPLOY_DIR/.env.prod"
    fi
else
    : > "$DEPLOY_DIR/.env.prod"
fi
printf '%s\n' "$FIXTURE_OLD" > "$DEPLOY_DIR/.release-state"
printf '%s\n' 'docker docker_postgres_data' > "$DEPLOY_DIR/.release-identity"
for bundle in "$old" "$RELEASE_BUNDLE"; do
    for compose in docker-compose.prod.yml docker-compose.prod.images.yml; do
        printf '%s\n' "$bundle" > "$bundle/infrastructure/docker/$compose"
    done
    if [[ "$scenario" == session-cutover-failure && "$bundle" == "$RELEASE_BUNDLE" ||
          "$scenario" == session-downgrade && "$bundle" == "$old" ||
          "$scenario" == rollback ]]; then
        echo 'x-smartcattle-session-format: digest-v1' >> "$bundle/infrastructure/docker/docker-compose.prod.yml"
    fi
    touch "$bundle/release.env"
    mkdir -p "$bundle/infrastructure/"{postgres,clamav}
    for asset in postgres/{init.sql,initialize-roles.sh,roles.sql} \
                 clamav/{clamd.conf,freshclam.conf,healthcheck.sh}; do
        (umask 077; touch "$bundle/infrastructure/$asset")
    done
done

if [[ "$scenario" == web-assets-* ]]; then
    for bundle in "$old" "$RELEASE_BUNDLE"; do
        touch "$bundle/infrastructure/docker/docker-compose.prod.web-assets.yml"
    done
fi

if [[ "$scenario" == production-mcp-* ]]; then
    mkdir -p "$RELEASE_BUNDLE/infrastructure/nginx" "$RELEASE_BUNDLE/tools/ci"
    touch "$RELEASE_BUNDLE/infrastructure/docker/docker-compose.prod.mcp-production.yml" \
          "$RELEASE_BUNDLE/infrastructure/nginx/mcp-production.conf"
    cp tools/ci/check_mcp_production_allowlist.py "$RELEASE_BUNDLE/tools/ci/"
    cat > "$RELEASE_BUNDLE/tools/ci/mcp_ingress_probe.py" <<'PY'
PROBE_HELPER_VERSION = 1
PY
    cat > "$RELEASE_BUNDLE/tools/ci/mcp_production_ingress_probe.py" <<'PY'
import mcp_ingress_probe
import os
import pathlib
import sys

assert mcp_ingress_probe.PROBE_HELPER_VERSION == 1
assert sys.argv[1] == "mcp.smartcattle.id.vn"
mode = "origin" if "--origin-loopback" in sys.argv else "public"
root = pathlib.Path(os.environ["FIXTURE_ROOT"])
with (root / "mcp-production-probes.log").open("a") as stream:
    stream.write(mode + "\n")
scenario = os.environ["FIXTURE_SCENARIO"]
if scenario == "production-mcp-origin-reject" and mode == "origin":
    sys.exit(1)
if scenario == "production-mcp-reject-retry" and mode == "public":
    marker = root / "failed-once"
    if not marker.exists():
        marker.write_text("1")
        sys.exit(1)
PY
    if [[ "$scenario" == "production-mcp-reject-retry" ]]; then
        cp -R "$RELEASE_BUNDLE" "$root/fresh-bundle"
    fi
fi

if [[ "$scenario" == staging-candidate-mcp-* ]]; then
    export MCP_STAGING=true
    mkdir -m 700 "$DEPLOY_DIR/mcp-staging"
    for asset in operator.yaml signing.pem upstream.p12 gateway-chain.pem gateway-key.pem upstream-ca.pem gateway-ca.pem; do
        (umask 077; printf 'test material\n' > "$DEPLOY_DIR/mcp-staging/$asset")
    done
    (umask 077; printf 'mcp-staging.example.invalid\n' > "$DEPLOY_DIR/mcp-staging/hostname")
    if [[ "$scenario" == staging-candidate-mcp-insecure-key ]]; then
        chmod 0644 "$DEPLOY_DIR/mcp-staging/gateway-key.pem"
    fi
    mkdir -p "$RELEASE_BUNDLE/infrastructure/nginx" "$RELEASE_BUNDLE/tools/ci"
    touch "$RELEASE_BUNDLE/infrastructure/nginx/mcp-staging.conf.template" \
          "$RELEASE_BUNDLE/infrastructure/docker/docker-compose.prod.mcp.yml"
    cat > "$RELEASE_BUNDLE/tools/ci/mcp_ingress_probe.py" <<'PY'
import os
import pathlib
import sys

assert sys.argv[1] == "mcp-staging.example.invalid"
mode = "origin" if "--origin-ca" in sys.argv else "public"
with (pathlib.Path(os.environ["FIXTURE_ROOT"]) / "mcp-probes.log").open("a") as stream:
    stream.write(mode + "\n")
sys.exit(mode == "public" and os.environ["FIXTURE_SCENARIO"] == "staging-candidate-mcp-reject")
PY
fi
if [[ "$scenario" == production-reject-mcp ]]; then export MCP_STAGING=true; fi

export FIXTURE_CHMOD="$(command -v chmod)"
cat > "$root/bin/chmod" <<'FAKE_CHMOD'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$FIXTURE_ROOT/chmod.log"
exec "$FIXTURE_CHMOD" "$@"
FAKE_CHMOD

cat > "$root/bin/docker" <<'FAKE_DOCKER'
#!/usr/bin/env bash
set -eu
case "$1" in
  compose)
    project_dir="$3"
    release="$(basename "$(dirname "$(dirname "$project_dir")")")"
    shift 11
    mcp=off
    if [[ "$1" == -f && ( "$2" == */docker-compose.prod.mcp.yml || "$2" == */docker-compose.prod.mcp-production.yml ) ]]; then
        mcp=on
        shift 2
    fi
    web_assets=off
    if [[ "$1" == -f && "$2" == */docker-compose.prod.web-assets.yml ]]; then
        web_assets=on
        shift 2
    fi
    action="$1"
    printf '%s %s %s\n' "$release" "$action" "$*" >> "$FIXTURE_ROOT/docker.log"
    if [[ "$action" == up ]]; then printf '%s %s\n' "$release" "$mcp" >> "$FIXTURE_ROOT/mcp-overlay.log"; fi
    case "$action" in
      config)
        if [[ "$2" == "--images" ]]; then printf 'postgres:fixture\n'; exit; fi
        if [[ "$FIXTURE_SCENARIO" == "bad-config" && "$release" == "incoming" ]]; then exit 1; fi
        digest="$(printf 'a%.0s' {1..64})"
        gateway_digest="$digest"
        if [[ "$FIXTURE_SCENARIO" == web-assets-* && "$release" != "$FIXTURE_OLD" ]]; then
            gateway_digest="$(printf 'b%.0s' {1..64})"
        fi
        if [[ "$release" == "$FIXTURE_OLD" &&
              ("$FIXTURE_SCENARIO" == staging-candidate-* || "$FIXTURE_SCENARIO" == production-reject-staging-baseline) ]]; then
            FIXTURE_IMAGE_SUFFIX=-staging
        fi
        vision_service=vision-service vision_repo=vision
        # A baseline released before the vision-service rename still names the service ai-service.
        if [[ "$release" == "$FIXTURE_OLD" && "$FIXTURE_SCENARIO" == legacy-ai-baseline ]]; then
            vision_service=ai-service vision_repo=ai
        fi
        cat <<JSON
{"name":"docker","volumes":{"postgres_data":{"name":"docker_postgres_data"}},"services":{
"postgres":{"volumes":[{"target":"/var/lib/postgresql/data","type":"volume","source":"postgres_data"}]},
"core-service":{"image":"ghcr.io/fixture/smartcattle-core${FIXTURE_IMAGE_SUFFIX}@sha256:$digest","pull_policy":"never"},
"$vision_service":{"image":"ghcr.io/fixture/smartcattle-${vision_repo}${FIXTURE_IMAGE_SUFFIX}@sha256:$digest","pull_policy":"never"},
"gateway":{"image":"ghcr.io/fixture/smartcattle-gateway${FIXTURE_IMAGE_SUFFIX}@sha256:$gateway_digest","pull_policy":"never"}}}
JSON
        ;;
      ps)
        if [[ "$FIXTURE_SCENARIO" == "ps-error" ]]; then exit 1; fi
        if [[ "$*" == "ps --all -q postgres" && "$FIXTURE_SCENARIO" != "first-install" &&
              "$FIXTURE_SCENARIO" != "orphan-volume" ]]; then echo 'fixture-postgres'; fi
        ;;
      run)
        [[ "$*" == 'run --rm --no-deps -T --pull never gateway nginx -t' ]]
        [[ ! -e "$DEPLOY_DIR/.release-pending" ]]
        if [[ "$FIXTURE_SCENARIO" == gateway-unreadable-key ]]; then exit 1; fi
        ;;
      up)
        if [[ "$FIXTURE_SCENARIO" == web-assets-* ]]; then
            [[ "$web_assets" == on && -f "$SC_WEB_ASSETS_DIR/active/assets/Chunk-aaaaaaaa.js" &&
               -f "$SC_WEB_ASSETS_DIR/active/assets/Chunk-bbbbbbbb.js" ]]
        fi
        if [[ "$FIXTURE_SCENARIO" == "rollback-failed" ||
              ("$release" == "$FIXTURE_NEW" &&
               ("$FIXTURE_SCENARIO" == rollback || "$FIXTURE_SCENARIO" == staging-candidate-rollback ||
                "$FIXTURE_SCENARIO" == session-cutover-failure ||
                "$FIXTURE_SCENARIO" == web-assets-rollback)) ]]; then exit 1; fi
        ;;
      *) exit 91 ;;
    esac
    ;;
  inspect)
    if [[ "$FIXTURE_SCENARIO" == "stopped-db" ]]; then echo "exited unhealthy"; else echo "running healthy"; fi
    ;;
  image) [[ "$2" == "inspect" ]] ;;
  create)
    [[ "$FIXTURE_SCENARIO" == web-assets-* && "$2" == --pull=never ]]
    [[ ! -e "$DEPLOY_DIR/.release-pending" ]]
    printf '%s\n' "${3##*@sha256:}"
    ;;
  cp)
    [[ "$FIXTURE_SCENARIO" == web-assets-* && "$2" == *:/usr/share/nginx/html/assets/. ]]
    container="${2%%:*}"
    if [[ "$FIXTURE_SCENARIO" == web-assets-invalid && "$container" == b* ]]; then exit 1; fi
    printf 'export const sku = "%s";\n' "${container:0:8}" > "$3/Chunk-${container:0:8}.js"
    ;;
  rm) [[ "$FIXTURE_SCENARIO" == web-assets-* ]] ;;
  volume)
    if [[ "$FIXTURE_SCENARIO" == "orphan-volume" ]]; then echo "docker_postgres_data"; fi
    ;;
  exec)
    if [[ "$2" == "-i" ]]; then
        if [[ "$FIXTURE_SCENARIO" == "corrupt-dump" ]]; then exit 1; fi
        [[ "$(cat)" == "fixture-dump" ]]
    else
        printf 'fixture-dump\n'
    fi
    ;;
  *) exit 92 ;;
esac
FAKE_DOCKER
cat > "$root/bin/curl" <<'FAKE_CURL'
#!/usr/bin/env bash
printf '%s\n' "${!#}" >> "$FIXTURE_ROOT/probes.log"
printf '%s\n' "$*" >> "$FIXTURE_ROOT/probe-args.log"
public=0
case "$*" in *--dump-header*) public=1 ;; esac
candidate_active=0
if [[ "$(grep ' up up ' "$FIXTURE_ROOT/docker.log" | tail -1 | cut -d ' ' -f 1)" == "$FIXTURE_NEW" ]]; then
    candidate_active=1
fi
if [[ "$FIXTURE_SCENARIO" == "public-failure" && "$candidate_active" == 1 ]]; then
    printf '503'
    exit
fi
if [[ "$FIXTURE_SCENARIO" == "origin-failure" && "$candidate_active" == 1 && "$public" == 0 ]]; then
    printf '502'
    exit
fi
if [[ "$FIXTURE_SCENARIO" == "public-challenged" && "$public" == 1 ]]; then
    printf 'HTTP/2 403\r\ncf-mitigated: challenge\r\n\r\n\n403'
    exit
fi
if [[ "$FIXTURE_SCENARIO" == "public-origin-error" && "$candidate_active" == 1 && "$public" == 1 ]]; then
    printf 'HTTP/2 521\r\n\r\n\n521'
    exit
fi
printf '200'
FAKE_CURL
cat > "$root/bin/sleep" <<'FAKE_SLEEP'
#!/usr/bin/env bash
exit 0
FAKE_SLEEP
cat > "$root/bin/flock" <<'FAKE_FLOCK'
#!/usr/bin/env bash
[[ "$FIXTURE_SCENARIO" != "locked" ]]
FAKE_FLOCK
cat > "$root/bin/python3" <<'FAKE_PYTHON'
#!/usr/bin/env bash
exec "$FIXTURE_PYTHON" "$@"
FAKE_PYTHON
cat > "$root/bin/timeout" <<'FAKE_TIMEOUT'
#!/usr/bin/env bash
if [[ "$1" == "--kill-after=15" ]]; then shift; fi
shift
exec "$@"
FAKE_TIMEOUT
chmod +x "$root/bin/"*

case "$scenario" in
    first-install|orphan-volume) rm -f "$DEPLOY_DIR/.release-state" "$DEPLOY_DIR/.release-identity" ;;
    unverified) unset RELEASE_BUNDLE ;;
    interrupted) touch "$DEPLOY_DIR/.release-pending" ;;
esac
status=0
bash "$script" || status=$?
case "$scenario" in
    session-cutover-failure)
        [[ "$status" != 0 && -e "$DEPLOY_DIR/.release-pending" ]]
        [[ "$(grep -E ' up up ' "$root/docker.log" | cut -d ' ' -f 1)" == "$FIXTURE_NEW" ]]
        ;;
    session-downgrade)
        [[ "$status" != 0 && ! -e "$DEPLOY_DIR/.release-pending" ]]
        ! grep -q ' up up ' "$root/docker.log"
        ;;
    healthy|legacy-ai-baseline|first-install|staging-healthy|staging-candidate-update|public-challenged|staging-candidate-mcp-pass|production-mcp-pass|web-assets-promote)
        [[ "$status" == 0 && "$(cat "$DEPLOY_DIR/.release-state")" == "$FIXTURE_NEW" ]]
        [[ -f "$DEPLOY_DIR/verified-releases/$FIXTURE_NEW" && ! -e "$DEPLOY_DIR/.release-pending" ]]
        grep -Fxq "$FIXTURE_NEW up up -d --no-build --pull never --wait --wait-timeout 300" "$root/docker.log"
        grep -Fxq "$FIXTURE_NEW run run --rm --no-deps -T --pull never gateway nginx -t" "$root/docker.log"
        grep -Fxq "$PRODUCTION_API_URL/health" "$root/probes.log"
        # The required origin probe resolves both public names to the local gateway.
        grep -Eq -- "--resolve [^ ]+:443:127[.]0[.]0[.]1" "$root/probe-args.log"
        for asset in postgres/{init.sql,initialize-roles.sh,roles.sql} \
                     clamav/{clamd.conf,freshclam.conf,healthcheck.sh}; do
            grep -Fxq "0644 -- $new/infrastructure/$asset" "$root/chmod.log"
        done
        expected_public=6
        case "$scenario" in
            staging-candidate-mcp-pass)
                grep -Fxq "0644 -- $new/infrastructure/nginx/mcp-staging.conf.template" "$root/chmod.log"
                expected_public=7 ;;
            production-mcp-pass)
                grep -Fxq "0644 -- $new/infrastructure/nginx/mcp-production.conf" "$root/chmod.log"
                expected_public=7 ;;
        esac
        [[ "$(grep -c '^0644 -- ' "$root/chmod.log")" == "$expected_public" ]]
        if [[ "$scenario" == "healthy" ]]; then [[ "$(find "$DEPLOY_DIR/backups" -name '*.dump' | wc -l)" == 1 ]]; fi
        if [[ "$scenario" == staging-candidate-mcp-pass ]]; then
            [[ "$(cat "$root/mcp-overlay.log")" == "$FIXTURE_NEW on" ]]
            [[ "$(cat "$root/mcp-probes.log")" == $'origin\npublic' ]]
        fi
        if [[ "$scenario" == production-mcp-pass ]]; then
            [[ "$(cat "$root/mcp-overlay.log")" == "$FIXTURE_NEW on" ]]
            [[ "$(cat "$root/mcp-production-probes.log")" == $'origin\npublic' ]]
            [[ ! -e "$new/tools/ci/__pycache__" ]]
        fi
        ;;
    production-mcp-origin-reject)
        [[ "$status" != 0 && "$(cat "$DEPLOY_DIR/.release-state")" == "$FIXTURE_OLD" ]]
        [[ ! -e "$DEPLOY_DIR/verified-releases/$FIXTURE_NEW" && ! -e "$DEPLOY_DIR/.release-pending" ]]
        [[ "$(cat "$root/mcp-overlay.log")" == "$(printf '%s on\n%s off' "$FIXTURE_NEW" "$FIXTURE_OLD")" ]]
        [[ "$(cat "$root/mcp-production-probes.log")" == "origin" ]]
        [[ ! -e "$new/tools/ci/__pycache__" ]]
        ;;
    production-mcp-reject-retry)
        [[ "$status" != 0 && "$(cat "$DEPLOY_DIR/.release-state")" == "$FIXTURE_OLD" ]]
        [[ ! -e "$DEPLOY_DIR/verified-releases/$FIXTURE_NEW" && ! -e "$DEPLOY_DIR/.release-pending" ]]
        [[ ! -e "$new/tools/ci/__pycache__" ]]
        export RELEASE_BUNDLE="$root/fresh-bundle"
        retry_status=0
        bash "$script" || retry_status=$?
        [[ "$retry_status" == 0 && "$(cat "$DEPLOY_DIR/.release-state")" == "$FIXTURE_NEW" ]]
        [[ -f "$DEPLOY_DIR/verified-releases/$FIXTURE_NEW" && ! -e "$DEPLOY_DIR/.release-pending" ]]
        [[ "$(cat "$root/mcp-production-probes.log")" == $'origin\npublic\norigin\npublic' ]]
        [[ ! -e "$new/tools/ci/__pycache__" ]]
        ;;
    rollback|public-failure|origin-failure|public-origin-error|rollback-failed|staging-candidate-rollback|staging-candidate-mcp-reject|web-assets-rollback)
        [[ "$status" != 0 && "$(cat "$DEPLOY_DIR/.release-state")" == "$FIXTURE_OLD" ]]
        [[ ! -e "$DEPLOY_DIR/verified-releases/$FIXTURE_NEW" ]]
        if [[ "$scenario" == "rollback-failed" ]]; then
            [[ -f "$DEPLOY_DIR/.release-pending" ]]
        else
            [[ ! -e "$DEPLOY_DIR/.release-pending" ]]
        fi
        [[ "$(grep -E ' up up ' "$root/docker.log" | cut -d ' ' -f 1)" == "$(printf '%s\n%s' "$FIXTURE_NEW" "$FIXTURE_OLD")" ]]
        if [[ "$scenario" == staging-candidate-mcp-reject ]]; then
            [[ "$(cat "$root/mcp-overlay.log")" == "$(printf '%s on\n%s off' "$FIXTURE_NEW" "$FIXTURE_OLD")" ]]
            [[ "$(cat "$root/mcp-probes.log")" == $'origin\npublic' ]]
        fi
        ;;
    *)
        [[ "$status" != 0 && ! -e "$DEPLOY_DIR/verified-releases/$FIXTURE_NEW" ]]
        if [[ "$scenario" == gateway-unreadable-key ]]; then
            grep -q ' run run ' "$root/docker.log"
            [[ ! -e "$DEPLOY_DIR/.release-pending" ]]
        fi
        if [[ "$scenario" == web-assets-invalid ]]; then
            [[ ! -e "$DEPLOY_DIR/.release-pending" && ! -e "$DEPLOY_DIR/.web-release-assets/active" ]]
        fi
        if [[ "$scenario" != "orphan-volume" ]]; then
            [[ "$(cat "$DEPLOY_DIR/.release-state")" == "$FIXTURE_OLD" ]]
        fi
        if [[ -f "$root/docker.log" ]] && grep -Eq ' up up ' "$root/docker.log"; then
            echo "Preflight failure activated an image" >&2
            exit 1
        fi
        ;;
esac
echo "Fixture passed: $scenario"
