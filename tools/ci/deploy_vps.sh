#!/usr/bin/env bash
set -euo pipefail
umask 077
# Never write __pycache__ into immutable release directories checked by diff -qr.
export PYTHONDONTWRITEBYTECODE=1

fail() { echo "$*" >&2; exit 1; }

DEPLOY_DIR="${DEPLOY_DIR:?DEPLOY_DIR must identify the provisioned deployment directory}"
RELEASE_TAG="${RELEASE_TAG:?RELEASE_TAG must identify a full Git SHA}"
IMAGE_NAMESPACE="${IMAGE_NAMESPACE:?IMAGE_NAMESPACE must identify the GHCR owner}"
PRODUCTION_API_URL="${PRODUCTION_API_URL:?PRODUCTION_API_URL must be the public API origin}"
PRODUCTION_URL="${PRODUCTION_URL:?PRODUCTION_URL must be the public web origin}"
DEPLOY_TIMEOUT_SECONDS="${DEPLOY_TIMEOUT_SECONDS:-300}"
RELEASE_TARGET="${RELEASE_TARGET:-production}"
MCP_STAGING="${MCP_STAGING:-false}"
MCP_PRODUCTION="${MCP_PRODUCTION:-false}"
MCP_DEPLOY_OVERLAY=off
CANDIDATE_MCP=off
IMAGE_SUFFIX=""
case "$RELEASE_TARGET" in
    production) ;;
    staging|staging-candidate)
        [[ "$PRODUCTION_URL" == https://staging.smartcattle.test &&
           "$PRODUCTION_API_URL" == "$PRODUCTION_URL" ]] || fail "Invalid staging origin"
        if [[ "$RELEASE_TARGET" == staging ]]; then IMAGE_SUFFIX="-staging"; fi
        ;;
    *) fail "Invalid release target" ;;
esac
case "$MCP_STAGING" in
    false) ;;
    true)
        [[ "$RELEASE_TARGET" == staging-candidate && -n "${RELEASE_BUNDLE:-}" ]] ||
            fail "MCP is only allowed for an incoming staging candidate"
        CANDIDATE_MCP=staging
        ;;
    *) fail "Invalid staging MCP setting" ;;
esac
case "$MCP_PRODUCTION" in
    false) ;;
    true)
        [[ "$MCP_STAGING" == false && "$RELEASE_TARGET" == production ]] ||
            fail "Production MCP is only allowed for production and cannot be combined with staging MCP"
        CANDIDATE_MCP=production
        ;;
    *) fail "Invalid production MCP setting" ;;
esac

[[ "$RELEASE_TAG" =~ ^[0-9a-f]{40}$ && "$IMAGE_NAMESPACE" =~ ^[a-z0-9][a-z0-9-]*$ ]] ||
    fail "Invalid release SHA or registry owner"
[[ "$DEPLOY_TIMEOUT_SECONDS" =~ ^[1-9][0-9]{0,2}$ ]] || fail "Invalid deployment timeout"
for origin in "$PRODUCTION_API_URL" "$PRODUCTION_URL"; do
    [[ "$origin" =~ ^https://[a-zA-Z0-9][a-zA-Z0-9.-]*$ ]] || fail "Expected an HTTPS origin without a path"
done
DEPLOY_DIR="$(cd -- "$DEPLOY_DIR" && pwd -P)"
[[ "$DEPLOY_DIR" != "/" ]] || fail "Deployment directory must not be the filesystem root"

ENV_PROD="$DEPLOY_DIR/.env.prod"
STATE_FILE="$DEPLOY_DIR/.release-state"
IDENTITY_FILE="$DEPLOY_DIR/.release-identity"
PENDING_FILE="$DEPLOY_DIR/.release-pending"
RELEASES="$DEPLOY_DIR/releases"
VERIFIED="$DEPLOY_DIR/verified-releases"
CANDIDATE="$RELEASES/$RELEASE_TAG"
WEB_ASSETS_DIR="$DEPLOY_DIR/.web-release-assets"
DEPLOY_SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
LAST_BACKUP_FILE=""

[[ -f "$ENV_PROD" ]] || fail "Missing protected .env.prod; provision it before deploying"
exec 9>"$DEPLOY_DIR/.deploy.lock"
flock -n 9 || fail "Another deployment holds the VPS lock"
[[ ! -e "$PENDING_FILE" ]] || fail "Unresolved deployment attempt; recover the last good release before clearing .release-pending"
mkdir -p "$RELEASES" "$VERIFIED"

compose() {
    local bundle="$1"
    shift
    local -a overlays=()
    case "$MCP_DEPLOY_OVERLAY" in
        off) ;;
        staging) overlays=(-f "$bundle/infrastructure/docker/docker-compose.prod.mcp.yml") ;;
        production) overlays=(-f "$bundle/infrastructure/docker/docker-compose.prod.mcp-production.yml") ;;
        *) fail "Invalid MCP deployment overlay" ;;
    esac
    if [[ -f "$bundle/infrastructure/docker/docker-compose.prod.web-assets.yml" ]]; then
        overlays+=(-f "$bundle/infrastructure/docker/docker-compose.prod.web-assets.yml")
    fi
    # Shell variables have precedence over --env-file in Compose. The image set must come from the bundle.
    timeout --kill-after=15 "$((DEPLOY_TIMEOUT_SECONDS + 60))" \
        env -u CORE_RELEASE_IMAGE -u VISION_RELEASE_IMAGE -u GATEWAY_RELEASE_IMAGE -u GATEWAY_IMAGE_TAG -u MCP_TLS_KEY_STORE_PASSWORD -u APP_MCP_ACCESS_ALLOWED_FARMS \
        SC_WEB_ASSETS_DIR="$WEB_ASSETS_DIR" \
        docker compose \
        --project-directory "$bundle/infrastructure/docker" \
        --env-file "$ENV_PROD" --env-file "$bundle/release.env" \
        -f "$bundle/infrastructure/docker/docker-compose.prod.yml" \
        -f "$bundle/infrastructure/docker/docker-compose.prod.images.yml" "${overlays[@]}" "$@"
}

validate_bundle() {
    local bundle="$1" manifests="$1/infrastructure/docker" suffix="${2-$IMAGE_SUFFIX}" legacy="${3-}"
    [[ -f "$bundle/release.env" && -f "$manifests/docker-compose.prod.yml" &&
       -f "$manifests/docker-compose.prod.images.yml" ]] || return 1
    # Emit only the effective project name and persistent DB volume, never rendered secrets.
    compose "$bundle" config --format json | python3 -B -c '
import json, re, sys
cfg = json.load(sys.stdin)
for service, component in (("core-service", "core"), ("vision-service", "vision"), ("gateway", "gateway")):
    # shortcut: a bundle released before the vision-service rename still names it ai-service; only
    # the previous bundle may do so, remove once every recorded release uses the new name.
    if sys.argv[3] and service == "vision-service" and service not in cfg["services"]:
        service, component = "ai-service", "ai"
    spec = cfg["services"][service]
    expected = r"ghcr[.]io/" + re.escape(sys.argv[1]) + "/smartcattle-" + component + re.escape(sys.argv[2]) + r"@sha256:[0-9a-f]{64}"
    if spec.get("build") or spec.get("pull_policy") != "never" or not re.fullmatch(expected, spec.get("image", "")):
        sys.exit("Unexpected build, pull policy or digest for " + service)
db = [v for v in cfg["services"]["postgres"]["volumes"] if v["target"] == "/var/lib/postgresql/data"]
if len(db) != 1 or db[0].get("type") != "volume":
    sys.exit("PostgreSQL must use the expected named data volume")
print(cfg["name"], cfg["volumes"][db[0]["source"]]["name"])
' "$IMAGE_NAMESPACE" "$suffix" "$legacy"
}

origin_host() {
    local url="${1#https://}"
    printf '%s' "${url%%/*}"
}

# Required: the local gateway answers for both public hostnames. Resolving to loopback makes this
# independent of DNS and of Cloudflare's bot protection; the origin certificate is not publicly
# trusted by curl, so TLS trust is deliberately not asserted here.
probe_origin() {
    local attempt web api web_host api_host
    web_host="$(origin_host "$PRODUCTION_URL")"
    api_host="$(origin_host "$PRODUCTION_API_URL")"
    for attempt in {1..5}; do
        web="$(curl --silent --show-error --insecure --proto '=https' --connect-timeout 4 --max-time 8 \
            --resolve "$web_host:443:127.0.0.1" --output /dev/null --write-out '%{http_code}' \
            "$PRODUCTION_URL/" 2>/dev/null)" || web="unreachable"
        api="$(curl --silent --show-error --insecure --proto '=https' --connect-timeout 4 --max-time 8 \
            --resolve "$api_host:443:127.0.0.1" --output /dev/null --write-out '%{http_code}' \
            "$PRODUCTION_API_URL/health" 2>/dev/null)" || api="unreachable"
        if [[ "$web" == "200" && "$api" == "200" ]]; then return 0; fi
        if (( attempt < 5 )); then sleep 5; fi
    done
    echo "Origin gateway smoke did not pass (web=$web, api=$api)" >&2
    return 1
}

# Prints "<status> <challenged>"; challenged=1 when Cloudflare answered with a bot/WAF challenge,
# which proves DNS, Cloudflare and the public TLS name work but says nothing about the origin.
public_status() {
    local out status challenged=0
    out="$(curl --silent --show-error --proto '=https' --connect-timeout 4 --max-time 8 \
        --output /dev/null --dump-header - --write-out $'\n%{http_code}' "$1" 2>/dev/null)" || {
        printf 'unreachable 0'
        return 0
    }
    status="${out##*$'\n'}"
    if grep -qi '^cf-mitigated:' <<< "$out"; then challenged=1; fi
    printf '%s %s' "$status" "$challenged"
}

# Public path through DNS and Cloudflare. A Cloudflare challenge is reported but accepted (the origin
# was already verified); any other non-200 (521/522/525, DNS failure, 5xx) still fails the release.
probe_public() {
    local attempt web api web_status web_challenged api_status api_challenged
    for attempt in {1..5}; do
        read -r web_status web_challenged <<< "$(public_status "$PRODUCTION_URL/")"
        read -r api_status api_challenged <<< "$(public_status "$PRODUCTION_API_URL/health")"
        web="$web_status"; api="$api_status"
        if [[ "$web_status" == "200" || "$web_challenged" == "1" ]] &&
           [[ "$api_status" == "200" || "$api_challenged" == "1" ]]; then
            if [[ "$web_challenged" == "1" || "$api_challenged" == "1" ]]; then
                echo "WARNING: Cloudflare challenged the deployment probe (web=$web_status, api=$api_status); the origin gateway is healthy. Allow the VPS IP in Cloudflare to restore the public check." >&2
            fi
            return 0
        fi
        if (( attempt < 5 )); then sleep 5; fi
    done
    echo "Public HTTPS smoke did not pass (web=$web, api=$api)" >&2
    return 1
}

backup_before_deploy() {
    local bundle="$1" volume="$2" db_cid volumes health tmp final
    db_cid="$(compose "$bundle" ps --all -q postgres)" || return 1
    if [[ -z "$db_cid" ]]; then
        volumes="$(docker volume ls --format '{{.Name}}')" || return 1
        if [[ -n "$PREVIOUS_RELEASE_TAG" ]] || grep -Fxq -- "$volume" <<< "$volumes"; then
            echo "Existing PostgreSQL state without a running database; refusing to skip backup" >&2
            return 1
        fi
        echo "No previous release, PostgreSQL container or matching volume: first install"
        return 0
    fi
    [[ -n "$PREVIOUS_RELEASE_TAG" ]] || {
        echo "Unmanaged PostgreSQL installation; establish a verified baseline release first" >&2
        return 1
    }
    health="$(docker inspect -f '{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{end}}' "$db_cid")" || return 1
    [[ "$health" == "running healthy" ]] || {
        echo "PostgreSQL is not running and healthy; refusing to skip backup" >&2
        return 1
    }
    mkdir -p "$DEPLOY_DIR/backups" || return 1
    tmp="$(mktemp "$DEPLOY_DIR/backups/pre-deploy-${PREVIOUS_RELEASE_TAG}.XXXXXX.partial")" || return 1
    final="${tmp%.partial}.dump"
    if ! timeout 600 docker exec "$db_cid" sh -c \
        'PGPASSWORD="$POSTGRES_BACKUP_PASSWORD" pg_dump -U "$POSTGRES_BACKUP_USER" -d "$POSTGRES_DB" -Fc' > "$tmp" ||
       [[ ! -s "$tmp" ]] ||
       ! timeout 600 docker exec -i "$db_cid" pg_restore --file=/dev/null < "$tmp"; then
        rm -f -- "$tmp"
        echo "Pre-deploy backup or archive validation failed" >&2
        return 1
    fi
    mv -- "$tmp" "$final" || return 1
    LAST_BACKUP_FILE="$final"
    echo "Validated local pre-deploy archive: $LAST_BACKUP_FILE"
}

preflight_mcp_staging() {
    local bundle="$1" file relative perms
    MCP_STAGING_DIR="$DEPLOY_DIR/mcp-staging"
    [[ -d "$MCP_STAGING_DIR" && ! -L "$MCP_STAGING_DIR" && -O "$MCP_STAGING_DIR" &&
       "$(realpath -- "$MCP_STAGING_DIR")" == "$MCP_STAGING_DIR" ]] || return 1
    perms="$(stat -c '%a' -- "$MCP_STAGING_DIR")" || return 1
    [[ "$perms" == 700 ]] || return 1
    for relative in hostname operator.yaml signing.pem upstream.p12 gateway-chain.pem gateway-key.pem upstream-ca.pem gateway-ca.pem; do
        file="$MCP_STAGING_DIR/$relative"
        [[ -f "$file" && ! -L "$file" && -O "$file" && -r "$file" && -s "$file" ]] || return 1
        perms="$(stat -c '%a' -- "$file")" || return 1
        [[ "$perms" == 600 || "$perms" == 640 ]] || return 1
    done
    MCP_STAGING_HOST="$(<"$MCP_STAGING_DIR/hostname")"
    [[ "${#MCP_STAGING_HOST}" -le 253 &&
       "$MCP_STAGING_HOST" =~ ^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,62}$ &&
       "https://$MCP_STAGING_HOST" != "$PRODUCTION_URL" &&
       "https://$MCP_STAGING_HOST" != "$PRODUCTION_API_URL" ]] || return 1

    for relative in infrastructure/docker/docker-compose.prod.mcp.yml \
                    infrastructure/nginx/mcp-staging.conf.template tools/ci/mcp_ingress_probe.py; do
        file="$bundle/$relative"
        [[ -f "$file" && ! -L "$file" && "$(realpath -- "$file")" == "$file" ]] || return 1
    done
    export MCP_STAGING_DIR MCP_STAGING_HOST
    MCP_DEPLOY_OVERLAY=staging compose "$bundle" config --quiet >/dev/null 2>&1
}

preflight_mcp_production() {
    local bundle="$1" file relative perms
    MCP_PRODUCTION_DIR="$DEPLOY_DIR/mcp-production"
    [[ -d "$MCP_PRODUCTION_DIR" && ! -L "$MCP_PRODUCTION_DIR" && -O "$MCP_PRODUCTION_DIR" &&
       "$(realpath -- "$MCP_PRODUCTION_DIR")" == "$MCP_PRODUCTION_DIR" ]] || return 1
    perms="$(stat -c '%a' -- "$MCP_PRODUCTION_DIR")" || return 1
    [[ "$perms" == 700 ]] || return 1
    for relative in hostname operator.yaml signing.pem upstream.p12 upstream-ca.pem; do
        file="$MCP_PRODUCTION_DIR/$relative"
        [[ -f "$file" && ! -L "$file" && -O "$file" && -r "$file" && -s "$file" ]] || return 1
        perms="$(stat -c '%a' -- "$file")" || return 1
        [[ "$perms" == 600 || "$perms" == 640 ]] || return 1
    done
    MCP_PRODUCTION_HOST="$(<"$MCP_PRODUCTION_DIR/hostname")"
    [[ "${#MCP_PRODUCTION_HOST}" -le 253 &&
       "$MCP_PRODUCTION_HOST" == mcp.smartcattle.id.vn &&
       "$MCP_PRODUCTION_HOST" =~ ^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,62}$ &&
       "https://$MCP_PRODUCTION_HOST" != "$PRODUCTION_URL" &&
       "https://$MCP_PRODUCTION_HOST" != "$PRODUCTION_API_URL" ]] || return 1

    for relative in infrastructure/docker/docker-compose.prod.mcp-production.yml \
                    infrastructure/nginx/mcp-production.conf tools/ci/mcp_ingress_probe.py \
                    tools/ci/mcp_production_ingress_probe.py \
                    tools/ci/check_mcp_production_allowlist.py; do
        file="$bundle/$relative"
        [[ -f "$file" && ! -L "$file" && "$(realpath -- "$file")" == "$file" ]] || return 1
    done
    python3 -B "$bundle/tools/ci/check_mcp_production_allowlist.py" "$ENV_PROD" >/dev/null 2>&1 || return 1
    export MCP_PRODUCTION_DIR MCP_PRODUCTION_HOST
    MCP_DEPLOY_OVERLAY=production compose "$bundle" config --quiet >/dev/null 2>&1
}

report_mcp_container_diagnostics() {
    local bundle="$1"
    echo "--- Candidate MCP container state (before rollback) ---" >&2
    docker inspect --format '{{.Name}} status={{.State.Status}} health={{if .State.Health}}{{.State.Health.Status}}{{end}} exit={{.State.ExitCode}} oom={{.State.OOMKilled}} restarts={{.RestartCount}}' \
        smartcattle-core smartcattle-gateway 2>&1 | cut -c1-240 >&2 || true
    # Never emit MCP ingress access/request logs; surface only bounded startup, TLS, or OOM errors.
    echo "--- Filtered Core/Gateway startup and TLS diagnostics (last 30 matches) ---" >&2
    compose "$bundle" logs --no-color --tail 120 core-service gateway 2>&1 |
        grep -E 'Tomcat|8443|SSL|PKCS12|KeyStore|OutOfMemory|OOM|BindException|Application run failed|Caused by:|upstream timed out|SSL_do_handshake|\[(emerg|crit|error)\]' |
        tail -n 30 | cut -c1-240 >&2 || true
}

activate() {
    local bundle="$1" mcp_mode="$2"
    MCP_DEPLOY_OVERLAY="$mcp_mode" compose "$bundle" up -d --no-build --pull never --wait --wait-timeout "$DEPLOY_TIMEOUT_SECONDS" &&
        probe_origin && probe_public &&
        { [[ "$mcp_mode" == off ]] ||
          { [[ "$mcp_mode" != staging ]] ||
            { python3 -B "$bundle/tools/ci/mcp_ingress_probe.py" "$MCP_STAGING_HOST" --origin-ca "$MCP_STAGING_DIR/gateway-ca.pem" &&
              python3 -B "$bundle/tools/ci/mcp_ingress_probe.py" "$MCP_STAGING_HOST"; }; } &&
          { [[ "$mcp_mode" != production ]] ||
            { python3 -B "$bundle/tools/ci/mcp_production_ingress_probe.py" "$MCP_PRODUCTION_HOST" --origin-loopback &&
              python3 -B "$bundle/tools/ci/mcp_production_ingress_probe.py" "$MCP_PRODUCTION_HOST"; }; }; }
}

prepare_images() {
    local bundle="$1" images image
    images="$(compose "$bundle" config --images)" || return 1
    [[ -n "$images" ]] || return 1
    while IFS= read -r image; do
        [[ -n "$image" ]] || continue
        if ! docker image inspect -- "$image" >/dev/null 2>&1; then
            timeout 600 docker pull -- "$image" || return 1
        fi
    done <<< "$images"
}

gateway_image() {
    compose "$1" config --format json |
        python3 -B -c 'import json, sys; print(json.load(sys.stdin)["services"]["gateway"]["image"])'
}

PREVIOUS_RELEASE_TAG=""
PREVIOUS=""
if [[ -f "$STATE_FILE" ]]; then
    PREVIOUS_RELEASE_TAG="$(<"$STATE_FILE")"
    [[ "$PREVIOUS_RELEASE_TAG" =~ ^[0-9a-f]{40}$ && -f "$VERIFIED/$PREVIOUS_RELEASE_TAG" ]] ||
        fail "Previous release is not a verified bundle; establish a baseline before switching"
    PREVIOUS="$RELEASES/$PREVIOUS_RELEASE_TAG"
fi

if [[ -n "${RELEASE_BUNDLE:-}" ]]; then
    validate_bundle "$RELEASE_BUNDLE" >/dev/null || fail "Incoming release bundle failed preflight"
    if [[ -e "$CANDIDATE" ]]; then
        diff -qr -- "$RELEASE_BUNDLE" "$CANDIDATE" >/dev/null ||
            fail "This SHA already has a different saved bundle; refusing to overwrite release history"
    else
        mv -- "$RELEASE_BUNDLE" "$CANDIDATE"
    fi
else
    [[ -f "$VERIFIED/$RELEASE_TAG" ]] || fail "Rollback target has not previously passed verification on this VPS"
fi

# V264 retires all raw refresh tokens. A rollback swaps binaries, not the database.
# Check both bundles before switching and prevent old writers after a failed cutover.
session_cutover=false
if [[ -n "$PREVIOUS" ]]; then
    session_marker='x-smartcattle-session-format: digest-v1'
    if grep -Fxq "$session_marker" "$PREVIOUS/infrastructure/docker/docker-compose.prod.yml"; then
        grep -Fxq "$session_marker" "$CANDIDATE/infrastructure/docker/docker-compose.prod.yml" ||
            fail "Cannot downgrade to a Core release without refresh-token digest support"
    elif grep -Fxq "$session_marker" "$CANDIDATE/infrastructure/docker/docker-compose.prod.yml"; then
        session_cutover=true
    fi
fi

# Tar extracts under umask 077. Only allowlisted, non-secret bind mounts need
# to be readable by the PostgreSQL, ClamAV and gateway UIDs inside their containers.
public_mounts=(infrastructure/postgres/{init.sql,initialize-roles.sh,roles.sql}
               infrastructure/clamav/{clamd.conf,freshclam.conf,healthcheck.sh})
case "$CANDIDATE_MCP" in
    staging) public_mounts+=(infrastructure/nginx/mcp-staging.conf.template) ;;
    production) public_mounts+=(infrastructure/nginx/mcp-production.conf) ;;
esac
for relative in "${public_mounts[@]}"; do
    asset="$CANDIDATE/$relative"
    [[ -f "$asset" && ! -L "$asset" && "$(realpath -- "$asset")" == "$asset" ]] ||
        fail "Missing or unsafe release asset: $relative"
    chmod 0644 -- "$asset" || fail "Cannot set release asset permissions: $relative"
done

candidate_identity="$(validate_bundle "$CANDIDATE")" || fail "Saved release bundle failed preflight"
read -r candidate_project candidate_volume <<< "$candidate_identity"
[[ -n "$candidate_project" && -n "$candidate_volume" ]] || fail "Missing Compose project or PostgreSQL volume identity"
if [[ "$CANDIDATE_MCP" == staging ]]; then
    preflight_mcp_staging "$CANDIDATE" || fail "Staging MCP preflight failed (protected files, dedicated hostname or Compose configuration)"
elif [[ "$CANDIDATE_MCP" == production ]]; then
    preflight_mcp_production "$CANDIDATE" || fail "Production MCP preflight failed (protected files, exact two-farm allowlist, dedicated hostname or Compose configuration)"
fi
if [[ -n "$PREVIOUS" ]]; then
    if ! previous_identity="$(validate_bundle "$PREVIOUS" "$IMAGE_SUFFIX" legacy)"; then
        # A verified staging baseline can predate the switch to shared packages.
        # Incoming candidates and production never receive this fallback.
        [[ "$RELEASE_TARGET" != production ]] || fail "Cannot validate the previous release bundle"
        previous_suffix="-staging"
        if [[ "$IMAGE_SUFFIX" == "-staging" ]]; then previous_suffix=""; fi
        previous_identity="$(validate_bundle "$PREVIOUS" "$previous_suffix" legacy)" ||
            fail "Cannot validate the previous staging release bundle"
    fi
    [[ -f "$IDENTITY_FILE" && "$previous_identity" == "$(<"$IDENTITY_FILE")" &&
       "$candidate_identity" == "$previous_identity" ]] || fail "Release changes the recorded Compose project or PostgreSQL volume identity"
    # Retain the previous image locally so automatic rollback does not depend on the registry.
    prepare_images "$PREVIOUS" || fail "Unable to cache previous release images"
fi
# Pull explicitly; activation never rebuilds or re-resolves any of the three application digests.
prepare_images "$CANDIDATE" || fail "Unable to cache candidate release images"
backup_before_deploy "${PREVIOUS:-$CANDIDATE}" "$candidate_volume" || fail "Pre-deploy backup gate failed"
if [[ -f "$CANDIDATE/infrastructure/docker/docker-compose.prod.web-assets.yml" ||
      ( -n "$PREVIOUS" && -f "$PREVIOUS/infrastructure/docker/docker-compose.prod.web-assets.yml" ) ]]; then
    candidate_gateway="$(gateway_image "$CANDIDATE")" || fail "Unable to resolve candidate gateway digest"
    web_images=("$candidate_gateway")
    if [[ -n "$PREVIOUS" ]]; then
        previous_gateway="$(gateway_image "$PREVIOUS")" || fail "Unable to resolve previous gateway digest"
        web_images+=("$previous_gateway")
    fi
    # Stage both asset sets before switching either way, including an automatic recovery.
    python3 -B "$DEPLOY_SCRIPT_DIR/retain_web_assets.py" "$WEB_ASSETS_DIR" "${web_images[@]}" ||
        fail "Unable to retain adjacent gateway assets; running release was not changed"
fi

# Verify the candidate's actual UID, certificates and selected overlay before
# replacing any running containers. The assets bind mount must exist first.
MCP_DEPLOY_OVERLAY="$CANDIDATE_MCP" compose "$CANDIDATE" run --rm --no-deps -T --pull never gateway nginx -t ||
    fail "Gateway preflight failed; check TLS mount permissions and Nginx configuration"

printf '%s\n' "$RELEASE_TAG" > "$PENDING_FILE"
if ! activate "$CANDIDATE" "$CANDIDATE_MCP"; then
    echo "Release $RELEASE_TAG failed container readiness or public HTTPS validation" >&2
    compose "$CANDIDATE" ps >&2 || true
    # Diagnostics must be captured before rollback recreates the failed containers.
    if [[ "$CANDIDATE_MCP" == off ]]; then
        echo "--- Candidate container logs (last 80 lines each, before rollback) ---" >&2
        compose "$CANDIDATE" logs --no-color --tail 80 core-service gateway 2>&1 | cut -c1-300 >&2 || true
    else
        report_mcp_container_diagnostics "$CANDIDATE"
    fi
    # MCP opt-in can fail even when the candidate uses the same saved image set.
    # Re-applying the verified base without the optional overlay is still a recovery.
    if [[ "$session_cutover" == true ]]; then
        echo "CRITICAL: V264 may have run. Keep .release-pending and recover with a digest-compatible release" >&2
    elif [[ -n "$PREVIOUS" && ( "$PREVIOUS_RELEASE_TAG" != "$RELEASE_TAG" || "$CANDIDATE_MCP" != off ) ]] && activate "$PREVIOUS" off; then
        echo "Restored images and manifests of $PREVIOUS_RELEASE_TAG; PostgreSQL was not restored" >&2
        rm -f -- "$PENDING_FILE"
    else
        echo "CRITICAL: No verified recovery from this attempt; keep .release-pending and follow the runbook" >&2
    fi
    if [[ -n "$LAST_BACKUP_FILE" ]]; then
        echo "Validated recovery archive (restore only after explicit approval): $LAST_BACKUP_FILE" >&2
    fi
    exit 1
fi

touch "$VERIFIED/$RELEASE_TAG"
printf '%s\n' "$candidate_identity" > "${IDENTITY_FILE}.tmp"
mv -- "${IDENTITY_FILE}.tmp" "$IDENTITY_FILE"
printf '%s\n' "$RELEASE_TAG" > "${STATE_FILE}.tmp"
mv -- "${STATE_FILE}.tmp" "$STATE_FILE"
rm -f -- "$PENDING_FILE"
echo "Release $RELEASE_TAG passed container readiness and public HTTPS smoke."
