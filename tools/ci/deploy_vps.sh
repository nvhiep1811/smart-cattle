#!/usr/bin/env bash
set -euo pipefail

DEPLOY_DIR="${DEPLOY_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
RELEASE_TAG="${RELEASE_TAG:?RELEASE_TAG must identify an immutable release tag}"
IMAGE_REGISTRY="${IMAGE_REGISTRY:-ghcr.io}"
IMAGE_NAMESPACE="${IMAGE_NAMESPACE:?IMAGE_NAMESPACE must identify the GHCR owner}"
DEPLOY_TIMEOUT_SECONDS="${DEPLOY_TIMEOUT_SECONDS:-180}"
SKIP_PRE_DEPLOY_BACKUP="${SKIP_PRE_DEPLOY_BACKUP:-false}"
IMAGE_RETENTION_HOURS="${IMAGE_RETENTION_HOURS:-168}"

validate_token() {
    local label="$1"
    local value="$2"
    local pattern="$3"
    if [[ ! "$value" =~ $pattern ]]; then
        echo "Invalid $label: $value" >&2
        exit 1
    fi
}

validate_token "RELEASE_TAG" "$RELEASE_TAG" '^[A-Za-z0-9._-]+$'
validate_token "IMAGE_REGISTRY" "$IMAGE_REGISTRY" '^[A-Za-z0-9._:-]+$'
validate_token "IMAGE_NAMESPACE" "$IMAGE_NAMESPACE" '^[A-Za-z0-9._/-]+$'
validate_token "DEPLOY_TIMEOUT_SECONDS" "$DEPLOY_TIMEOUT_SECONDS" '^[0-9]+$'
validate_token "IMAGE_RETENTION_HOURS" "$IMAGE_RETENTION_HOURS" '^[0-9]+$'

cd "$DEPLOY_DIR"

ENV_PROD="$DEPLOY_DIR/.env.prod"
ENV_RELEASE="$DEPLOY_DIR/.env.release"
STATE_FILE="$DEPLOY_DIR/.release-state"
BACKUP_DIR="$DEPLOY_DIR/backups"
COMPOSE_BASE="$DEPLOY_DIR/infrastructure/docker/docker-compose.prod.yml"
COMPOSE_IMAGES="$DEPLOY_DIR/infrastructure/docker/docker-compose.prod.images.yml"
LAST_BACKUP_FILE=""

if [[ ! -f "$ENV_PROD" ]]; then
    echo "Missing $ENV_PROD on VPS. Copy infrastructure/docker/.env.prod.example to $ENV_PROD (chmod 600) first." >&2
    exit 1
fi
if [[ ! -f "$COMPOSE_BASE" || ! -f "$COMPOSE_IMAGES" ]]; then
    echo "Missing production Compose manifests under $DEPLOY_DIR/infrastructure/docker/" >&2
    exit 1
fi

PREVIOUS_RELEASE_TAG=""
if [[ -f "$STATE_FILE" ]]; then
    PREVIOUS_RELEASE_TAG="$(tr -d '[:space:]' < "$STATE_FILE")"
    if [[ -n "$PREVIOUS_RELEASE_TAG" && ! "$PREVIOUS_RELEASE_TAG" =~ ^[A-Za-z0-9._-]+$ ]]; then
        echo "Ignoring malformed previous release state in $STATE_FILE" >&2
        PREVIOUS_RELEASE_TAG=""
    fi
fi

compose() {
    docker compose \
        --project-directory "$DEPLOY_DIR/infrastructure/docker" \
        --env-file "$ENV_PROD" \
        --env-file "$ENV_RELEASE" \
        -f "$COMPOSE_BASE" \
        -f "$COMPOSE_IMAGES" \
        "$@"
}

write_release_env() {
    local tag="$1"
    local tmp_file
    tmp_file="$(mktemp "${ENV_RELEASE}.XXXXXX")"
    chmod 600 "$tmp_file"
    cat > "$tmp_file" <<EOF
IMAGE_REGISTRY=${IMAGE_REGISTRY}
IMAGE_NAMESPACE=${IMAGE_NAMESPACE}
RELEASE_TAG=${tag}
GATEWAY_IMAGE_TAG=${tag}
EOF
    mv "$tmp_file" "$ENV_RELEASE"
}

check_service_health() {
    local service="$1"
    local cid
    cid="$(compose ps -q "$service")"
    if [[ -z "$cid" ]]; then
        return 1
    fi
    local status
    status="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$cid" 2>/dev/null || echo "missing")"
    [[ "$status" == "healthy" ]]
}

wait_for_stack_healthy() {
    local deadline=$((SECONDS + DEPLOY_TIMEOUT_SECONDS))
    local services=(postgres redis core-service ai-service gateway)
    while (( SECONDS < deadline )); do
        local all_healthy=true
        for svc in "${services[@]}"; do
            if ! check_service_health "$svc"; then
                all_healthy=false
                break
            fi
        done
        if [[ "$all_healthy" == "true" ]]; then
            local gateway_cid
            gateway_cid="$(compose ps -q gateway)"
            if docker exec "$gateway_cid" wget -qO- -T 4 http://127.0.0.1/ready >/dev/null 2>&1; then
                return 0
            fi
        fi
        sleep 5
    done
    return 1
}

backup_before_deploy() {
    [[ "$SKIP_PRE_DEPLOY_BACKUP" == "true" ]] && return 0
    local db_cid
    db_cid="$(compose ps -q postgres 2>/dev/null || true)"
    if [[ -z "$db_cid" ]]; then
        echo "No existing postgres container running; skipping pre-deploy pg_dump."
        return 0
    fi
    if ! check_service_health postgres; then
        echo "Existing postgres container is not healthy; refusing blind deployment." >&2
        return 1
    fi
    mkdir -p "$BACKUP_DIR"
    chmod 700 "$BACKUP_DIR"
    local stamp="${PREVIOUS_RELEASE_TAG:-pre}"
    local backup_file="$BACKUP_DIR/pre-deploy-${stamp}-$(date -u +%Y%m%dT%H%M%SZ).dump"
    echo "Creating pre-deploy PostgreSQL backup: $backup_file"
    docker exec "$db_cid" sh -c 'PGPASSWORD="$POSTGRES_BACKUP_PASSWORD" pg_dump -U "$POSTGRES_BACKUP_USER" -d "$POSTGRES_DB" -Fc' > "$backup_file"
    chmod 600 "$backup_file"
    if [[ ! -s "$backup_file" ]]; then
        echo "Pre-deploy backup produced an empty file: $backup_file" >&2
        rm -f "$backup_file"
        return 1
    fi
    LAST_BACKUP_FILE="$backup_file"
    # Retain latest 5 automated pre-deploy dumps
    mapfile -t old_dumps < <(ls -1t "$BACKUP_DIR"/pre-deploy-*.dump 2>/dev/null | tail -n +6 || true)
    if (( ${#old_dumps[@]} > 0 )); then
        rm -f "${old_dumps[@]}"
    fi
}

prune_stale_release_images() {
    docker image prune -f --filter "until=${IMAGE_RETENTION_HOURS}h" >/dev/null 2>&1 || true
    for repo in smartcattle-core smartcattle-ai smartcattle-gateway; do
        local full_repo="${IMAGE_REGISTRY}/${IMAGE_NAMESPACE}/${repo}"
        mapfile -t old_tags < <(docker images "$full_repo" --format '{{.Tag}}' | grep -v '^<none>$' || true)
        local count=0
        for tag in "${old_tags[@]}"; do
            if [[ "$tag" == "$RELEASE_TAG" || "$tag" == "$PREVIOUS_RELEASE_TAG" ]]; then
                continue
            fi
            count=$((count + 1))
            if (( count > 2 )); then
                docker image rm "${full_repo}:${tag}" >/dev/null 2>&1 || true
            fi
        done
    done
}

rollback_release() {
    if [[ -z "$PREVIOUS_RELEASE_TAG" || "$PREVIOUS_RELEASE_TAG" == "$RELEASE_TAG" ]]; then
        echo "No distinct previous release tag available for automatic rollback." >&2
        return 1
    fi
    echo "Deployment failed; rolling back containers to previous release: $PREVIOUS_RELEASE_TAG" >&2
    if [[ -n "$LAST_BACKUP_FILE" ]]; then
        echo "If Flyway already applied a schema change, restore DB from: $LAST_BACKUP_FILE" >&2
    fi
    write_release_env "$PREVIOUS_RELEASE_TAG"
    compose pull || true
    compose up -d --remove-orphans
    if wait_for_stack_healthy; then
        echo "Rollback to $PREVIOUS_RELEASE_TAG recovered healthy service state." >&2
    else
        echo "CRITICAL: Rollback to $PREVIOUS_RELEASE_TAG also failed health checks." >&2
    fi
}

write_release_env "$RELEASE_TAG"
compose config --quiet
echo "Pulling immutable release images for tag $RELEASE_TAG..."
compose pull

backup_before_deploy

echo "Starting release $RELEASE_TAG..."
if ! compose up -d --remove-orphans || ! wait_for_stack_healthy; then
    echo "Release $RELEASE_TAG failed startup or readiness checks." >&2
    compose ps >&2 || true
    compose logs --tail=60 core-service ai-service gateway >&2 || true
    rollback_release || true
    exit 1
fi

printf '%s\n' "$RELEASE_TAG" > "${STATE_FILE}.tmp"
mv "${STATE_FILE}.tmp" "$STATE_FILE"
prune_stale_release_images
echo "Successfully deployed SmartCattle release $RELEASE_TAG."
