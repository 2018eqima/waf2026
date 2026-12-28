# EQIMA Event Normalizer — Deployment Guide

EQIMA AI Shield Phase 2.
Reads Fluent Bit output files from `/var/log/eqima/`, normalises log lines into
structured events, and persists them to PostgreSQL.

---

## Prerequisites

| Component | Version |
|---|---|
| Java | 21 LTS (Temurin recommended) |
| PostgreSQL | 14+ (required for `PARTITION BY RANGE`, `gen_random_uuid()`) |
| systemd | any modern version |
| Fluent Bit | 5.2.2 (Phase 1 must already be running) |

The service must run on the same host that writes `/var/log/eqima/*.json`.

---

## 1. Build

```bash
cd src/phase2/eqima-normalizer
mvn package -DskipTests --no-transfer-progress
# Output: target/eqima-normalizer-1.0.0-SNAPSHOT.jar
```

---

## 2. Database setup

### Create the database and user

```sql
-- Run as postgres superuser
CREATE DATABASE eqima;
CREATE USER eqima WITH PASSWORD 'change-me-strong-password';
GRANT ALL PRIVILEGES ON DATABASE eqima TO eqima;

-- Connect to the eqima database
\c eqima
-- Required for gen_random_uuid() used in V1 migration
CREATE EXTENSION IF NOT EXISTS pgcrypto;
GRANT ALL ON SCHEMA public TO eqima;
```

### Migrations

Flyway runs the four migrations automatically on first startup:

| Migration | Table | Notes |
|---|---|---|
| V1 | `eqima_events` | Monthly partitioned, 2026-12 → 2027-06 + default partition |
| V2 | `eqima_file_offsets` | Byte-offset tracking per watched file |
| V3 | `eqima_normalizer_errors` | Lines that could not be parsed |
| V4 | `eqima_normalizer_metrics` | Daily event-count summary |

---

## 3. Install

```bash
# Install JAR
sudo mkdir -p /opt/eqima-normalizer
sudo cp target/eqima-normalizer-1.0.0-SNAPSHOT.jar /opt/eqima-normalizer/eqima-normalizer.jar

# Create system user
sudo useradd --system --no-create-home --shell /usr/sbin/nologin eqima-normalizer

# Grant read access to the Fluent Bit output files
sudo usermod -aG adm eqima-normalizer   # adm group owns /var/log/eqima/ (created by logrotate)
# Verify: ls -l /var/log/eqima/ should show group adm with r permission
```

---

## 4. Environment variables

Create `/etc/eqima/normalizer.env` (permissions `0640 root:eqima-normalizer`):

```bash
sudo mkdir -p /etc/eqima
sudo tee /etc/eqima/normalizer.env <<'EOF'
EQIMA_DB_URL=jdbc:postgresql://localhost:5432/eqima
EQIMA_DB_USER=eqima
EQIMA_DB_PASS=change-me-strong-password
EQIMA_PORT=8090
EOF
sudo chmod 640 /etc/eqima/normalizer.env
sudo chown root:eqima-normalizer /etc/eqima/normalizer.env
```

---

## 5. Systemd service

Create `/etc/systemd/system/eqima-normalizer.service`:

```ini
[Unit]
Description=EQIMA Event Normalizer
Documentation=https://github.com/2018eqima/waf2026
After=network.target postgresql.service fluent-bit-eqima.service
Requires=postgresql.service

[Service]
Type=simple
User=eqima-normalizer
Group=eqima-normalizer

EnvironmentFile=/etc/eqima/normalizer.env

ExecStart=/usr/bin/java \
    -jar /opt/eqima-normalizer/eqima-normalizer.jar

Restart=on-failure
RestartSec=10

# Hardening
NoNewPrivileges=true
ProtectSystem=strict
ProtectHome=true
PrivateTmp=true
ReadOnlyPaths=/var/log/eqima
ReadWritePaths=/tmp

StandardOutput=journal
StandardError=journal
SyslogIdentifier=eqima-normalizer

[Install]
WantedBy=multi-user.target
```

Enable and start:

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now eqima-normalizer
```

---

## 6. Health check

```bash
# Service status
sudo systemctl status eqima-normalizer

# Application health
curl http://localhost:8090/actuator/health

# Current file offsets
curl http://localhost:8090/api/v1/offsets

# Latest 10 HTTP blocks
curl "http://localhost:8090/api/v1/events?type=HTTP_BLOCK&size=10"

# Latest ModSec alerts
curl "http://localhost:8090/api/v1/events?type=MODSEC_ALERT&size=20"

# Prometheus metrics
curl http://localhost:8090/actuator/prometheus | grep eqima
```

---

## 7. Partition management

New monthly partitions must be created before the month begins.
The default partition (`eqima_events_default`) catches overflow, but queries against
it are slower — keep it empty by adding partitions in advance.

```sql
-- Example: add 2027-07 before July 1
\c eqima
CREATE TABLE IF NOT EXISTS eqima_events_2027_07
    PARTITION OF eqima_events
    FOR VALUES FROM ('2027-07-01') TO ('2027-08-01');
```

Automate with a monthly cron on the database host:

```bash
# /etc/cron.d/eqima-partitions
# Runs on the 1st of each month, creates the partition 2 months ahead
0 1 1 * * postgres /usr/local/bin/eqima-add-partition.sh
```

---

## 8. Log rotation interaction

EQIMA tracks byte offsets per file. When logrotate rotates `/var/log/eqima/*.json`:
- The file is renamed and a new empty file is created (`create 0640 fluent-bit adm`).
- On the next poll, FileWatcherService detects the new file size (0) is less than the
  stored offset and resets the offset to 0 automatically.
- No manual intervention required.

---

## 9. Upgrading

```bash
mvn package -DskipTests
sudo systemctl stop eqima-normalizer
sudo cp target/eqima-normalizer-1.0.0-SNAPSHOT.jar /opt/eqima-normalizer/eqima-normalizer.jar
sudo systemctl start eqima-normalizer
# New Flyway migrations (if any) run automatically on startup
```

---

## 10. Security perimeter

| Rule | Status |
|---|---|
| Does NOT access `/run/docker.sock` | ✅ |
| Does NOT modify Fluent Bit configuration | ✅ |
| Does NOT touch BunkerWeb or Docker Compose | ✅ |
| Read-only access to `/var/log/eqima/` | ✅ (`ReadOnlyPaths` in service unit) |
| No network egress (DB is local) | ✅ |
| Deployment to production requires explicit authorization | ✅ |