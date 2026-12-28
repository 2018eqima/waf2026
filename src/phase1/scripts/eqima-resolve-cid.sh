#!/bin/bash
# EQIMA AI Shield - Phase 1
# Resolves the bunkerweb-preprod container CID using Docker label verification.
# Sets ACLs so fluent-bit user can read only that container's log file.
# Generates /etc/fluent-bit/eqima/bunkerweb-preprod.conf from template.
# Run by eqima-resolve-cid.service (Type=oneshot, root) before fluent-bit-eqima.service.

set -euo pipefail

# --- Constants ---
REQUIRED_COMPOSE_PROJECT="bunkerweb-preprod"
REQUIRED_COMPOSE_SERVICE="bunkerweb"
REQUIRED_COMPOSE_WORKDIR="/home/romeo/deploiement/waf-preprod"
REQUIRED_BW_TYPE="bunkerweb"

PREPROD1_CID_PREFIX="fa4817f146df"  # Known CID prefix for preprod1 — never touch

FLUENT_BIT_USER="fluent-bit"

TEMPLATE_PATH="/etc/fluent-bit/eqima/bunkerweb-preprod.conf.tpl"
OUTPUT_PATH="/etc/fluent-bit/eqima/bunkerweb-preprod.conf"
CID_CACHE_PATH="/etc/fluent-bit/eqima/.last-cid"
DB_PATH="/var/lib/fluent-bit/offsets-bunkerweb-preprod.db"
DOCKER_CONTAINERS_DIR="/var/lib/docker/containers"

LOG_TAG="eqima-resolve-cid"

log()  { logger -t "$LOG_TAG" "[INFO]  $*"; echo "[INFO]  $*"; }
warn() { logger -t "$LOG_TAG" "[WARN]  $*"; echo "[WARN]  $*" >&2; }
die()  { logger -t "$LOG_TAG" "[ERROR] $*"; echo "[ERROR] $*" >&2; exit 1; }

# --- Step 1: Find container by 4 Docker Compose labels ---
log "Resolving bunkerweb-preprod container ID via Docker labels..."

CID=$(docker ps --quiet \
    --filter "label=com.docker.compose.project=${REQUIRED_COMPOSE_PROJECT}" \
    --filter "label=com.docker.compose.service=${REQUIRED_COMPOSE_SERVICE}" \
    --filter "label=com.docker.compose.project.working_dir=${REQUIRED_COMPOSE_WORKDIR}" \
    --filter "label=bunkerweb.type=${REQUIRED_BW_TYPE}" \
    --no-trunc 2>/dev/null | head -1)

[[ -z "$CID" ]] && die "Container bunkerweb-preprod not found. Is the Docker Compose stack running?"

log "Found container: ${CID:0:12}"

# --- Step 2: Reject preprod1 CID (defense in depth) ---
if [[ "$CID" == "${PREPROD1_CID_PREFIX}"* ]]; then
    die "SAFETY: Resolved CID ${CID:0:12} matches preprod1 prefix. Refusing to configure."
fi

# --- Step 3: Verify json-file log exists ---
LOG_FILE="${DOCKER_CONTAINERS_DIR}/${CID}/${CID}-json.log"
[[ ! -f "$LOG_FILE" ]] && die "Log file not found: $LOG_FILE"
log "Log file confirmed: $LOG_FILE"

# --- Step 4: Set ACLs — fluent-bit gets minimal traverse + read access only ---
# /var/lib/docker/ is 0710 root:root — fluent-bit (others=---) cannot traverse it.
# Add execute (traverse only) on each directory in the path, then read on the log file.
setfacl -m "u:${FLUENT_BIT_USER}:x" "$(dirname "${DOCKER_CONTAINERS_DIR}")/"
setfacl -m "u:${FLUENT_BIT_USER}:x" "${DOCKER_CONTAINERS_DIR}/"
setfacl -m "u:${FLUENT_BIT_USER}:x" "${DOCKER_CONTAINERS_DIR}/${CID}/"
setfacl -m "u:${FLUENT_BIT_USER}:r" "${LOG_FILE}"

log "ACLs set: fluent-bit can traverse /var/lib/docker/ and read ${LOG_FILE} only"

# --- Step 5: Detect CID change -> revoke old ACLs + reset offset DB ---
LAST_CID=""
[[ -f "$CID_CACHE_PATH" ]] && LAST_CID=$(cat "$CID_CACHE_PATH")

if [[ -n "$LAST_CID" && "$LAST_CID" != "$CID" ]]; then
    warn "CID changed: ${LAST_CID:0:12} -> ${CID:0:12}"
    # Revoke ACLs on old CID directory (best effort)
    OLD_CID_DIR="${DOCKER_CONTAINERS_DIR}/${LAST_CID}"
    if [[ -d "$OLD_CID_DIR" ]]; then
        setfacl -x "u:${FLUENT_BIT_USER}" "${OLD_CID_DIR}/" 2>/dev/null || true
        setfacl -x "u:${FLUENT_BIT_USER}" "${OLD_CID_DIR}/${LAST_CID}-json.log" 2>/dev/null || true
        warn "Revoked ACLs on old CID ${LAST_CID:0:12}"
    fi
    # Reset offset DB so Fluent Bit re-reads from head of new log file
    rm -f "$DB_PATH"
    warn "Offset DB reset for new CID"
fi

echo "$CID" > "$CID_CACHE_PATH"

# --- Step 6: Generate Fluent Bit config from template ---
[[ ! -f "$TEMPLATE_PATH" ]] && die "Template not found: $TEMPLATE_PATH"

sed "s|__BUNKERWEB_PREPROD_LOG__|${LOG_FILE}|g" "$TEMPLATE_PATH" > "$OUTPUT_PATH"

log "Config generated: $OUTPUT_PATH (CID=${CID:0:12})"
log "Isolation: fluent-bit can only read /var/lib/docker/containers/${CID:0:12}.../${CID:0:12}...-json.log"