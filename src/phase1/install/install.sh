#!/bin/bash
# EQIMA AI Shield - Phase 1 installation script
# Server: 178.170.27.202 (frhb105982flex - Ubuntu 26.04 LTS)
# Target: bunkerweb-preprod only. NEVER touches preprod1.
#
# Prerequisites: Fluent Bit 5.2.2 from noble repo already installed.
# Run as root.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SRC_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

log()  { echo "[INFO]  $*"; }
die()  { echo "[ERROR] $*" >&2; exit 1; }

[[ $EUID -ne 0 ]] && die "Must run as root"

# --- 1. Install Fluent Bit 5.2.2 from noble repo ---
log "Installing Fluent Bit 5.2.2..."
curl -fsSL https://packages.fluentbit.io/fluentbit.key | gpg --dearmor -o /usr/share/keyrings/fluentbit-keyring.gpg
echo "deb [signed-by=/usr/share/keyrings/fluentbit-keyring.gpg] https://packages.fluentbit.io/ubuntu/noble noble main" \
    > /etc/apt/sources.list.d/fluent-bit.list
apt-get update -qq
apt-get install -y fluent-bit=5.2.2
systemctl disable fluent-bit  # We use our own unit

# --- 2. Create fluent-bit system user (if not exists) ---
if ! id fluent-bit &>/dev/null; then
    log "Creating fluent-bit system user..."
    useradd --system --no-create-home --shell /usr/sbin/nologin fluent-bit
fi

# --- 3. Add fluent-bit to docker group (read Docker socket for... wait NO)
# fluent-bit user does NOT need docker group.
# Only root (eqima-resolve-cid.service) needs Docker access.

# --- 4. Create directories ---
log "Creating directories..."
install -d -m 0755 -o fluent-bit -g fluent-bit /var/log/eqima
install -d -m 0755 -o fluent-bit -g fluent-bit /var/lib/fluent-bit
install -d -m 0755 -o root       -g root        /var/log/fluent-bit
install -d -m 0755 -o root       -g root        /etc/fluent-bit/eqima

# --- 5. Install Fluent Bit configs ---
log "Installing Fluent Bit configs..."
install -m 0644 "$SRC_DIR/fluent-bit/fluent-bit.conf"  /etc/fluent-bit/fluent-bit.conf
install -m 0644 "$SRC_DIR/fluent-bit/parsers.conf"     /etc/fluent-bit/parsers.conf
install -m 0644 "$SRC_DIR/fluent-bit/eqima/bunkerweb-preprod.conf.tpl" \
                /etc/fluent-bit/eqima/bunkerweb-preprod.conf.tpl

# --- 6. Install CID resolver script ---
log "Installing eqima-resolve-cid.sh..."
install -m 0755 "$SRC_DIR/scripts/eqima-resolve-cid.sh" /usr/local/bin/eqima-resolve-cid.sh

# --- 7. Install systemd units ---
log "Installing systemd units..."
install -m 0644 "$SRC_DIR/systemd/eqima-resolve-cid.service" \
                /etc/systemd/system/eqima-resolve-cid.service
install -m 0644 "$SRC_DIR/systemd/fluent-bit-eqima.service" \
                /etc/systemd/system/fluent-bit-eqima.service

# --- 8. Install logrotate config ---
log "Installing logrotate config..."
install -m 0644 "$SRC_DIR/logrotate/eqima" /etc/logrotate.d/eqima

# --- 9. Enable and start ---
log "Enabling services..."
systemctl daemon-reload
systemctl enable eqima-resolve-cid.service
systemctl enable fluent-bit-eqima.service

log "Starting eqima-resolve-cid.service..."
systemctl start eqima-resolve-cid.service
systemctl status eqima-resolve-cid.service --no-pager

log "Starting fluent-bit-eqima.service..."
systemctl start fluent-bit-eqima.service
sleep 3
systemctl status fluent-bit-eqima.service --no-pager

log "Installation complete."
log "Output files: /var/log/eqima/{access,other,error,modsec}.json"
log "Logs: journalctl -u fluent-bit-eqima -f"