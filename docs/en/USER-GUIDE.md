Language: English | Vietnamese original: docs/guides/USER-GUIDE.md

# OPERATION GUIDE — AEGIS-EBS (Tier-2: 2A + Hybrid)

> **SIMULATION / TRAINING ONLY.** Run all commands from the repository root `aegis-ebs/`.

> **Recommended quickstart: one-command launcher (`./run` / `.\run.cmd`).** Starts the Java Server (SQLite WAL zero-Docker default), built-in Java `WebBridgeServer` (`127.0.0.1:9445`, **no Python bridge at runtime**), and the 7-tab Eco GPU 3D Dashboard (`:5173`). Sections 1–10 cover desktop JavaFX apps, HA failover, Enterprise PostgreSQL, CLI security tools, simulator, and troubleshooting.

## 0. One-Command Demo — Recommended Quickstart

```bash
# macOS / Linux / Git Bash:
./run

# Windows PowerShell:
.\run.cmd
```

*(Hardened mode: `./run --ws-tls --require-mtls`. Underlying script reference: `scripts/demo-web.sh`.)*

1. Open `http://localhost:5173` — the built-in Java **`WebBridgeServer`** runs on loopback `http://127.0.0.1:9445` (RAM-only Bearer tokens, 8h operator TLS TTL, `0` console errors / `0` Three.js warnings). Wait for the status pill to turn **`LIVE`** (`TRỰC TIẾP`).
2. Navigate across the **7 bilingual VI/EN tabs** (keys 1–7): **Twin · Incidents · Chaos · Reports · Funnel · Operator · Admin** (with **Eco GPU Mode** and **Night Sky Dome** on the 3D Twin).
3. Switch to the **Operator** tab → sign in as `admin` / `admin-demo-secret` (token kept strictly in RAM, never `localStorage`).
4. Click **Start Fleet (20)** → 20 Java virtual devices turn `ONLINE`.
5. Click **Publish FIRE_DRILL for F05** → zone F05 flashes red on the 3D Twin; separated 2-layer ACKs (`ACK_RECEIVED` ≠ `ACK_USER`) and Safety Roll-Call counters update live.
6. Run **Retry demo** (`F01-A`: 12 fleet devices, 1 silent) → retries at `3s / 6s / 12s + jitter` (same `deliveryId`, new `messageId`) → `FAILED` after 3 retries while the other 11 ACK.
7. Click **All-Clear** (or **Cancel**) → silences alerts, syncs tombstones, and emits signed CAP 1.2 XML.
8. Open the **Admin** tab → search/filter across 480 seeded devices by `query` or `floorNumber` (`ADMIN_QUERY(DEVICES)` `<= 50 KiB`), enroll/disable devices or users (`3.5 ms` instant TLS socket close), click **Verify Audit Chain (SHA-256)** (`GET /api/admin/audit/verify`), and click **Logout** (`POST /api/admin/logout`).

Press `Ctrl+C` in the terminal to stop cleanly.

## 1. Preparation & Automated Test Verification
```bash
# Prerequisites: JDK 24+ (Zulu / Temurin / Homebrew), Maven 3.9+, Node.js 20+ (CI uses Node 26), sqlite3
./scripts/dev.sh              # mvn -DskipTests package → BUILD SUCCESS
./scripts/test.sh             # 609 Java tests PASS
cd aegis-dashboard && npm test && npm run build && cd ..   # 61 Dashboard tests PASS + Vite 8.3.8 build OK
# Grand total on current main: 695/695 PASS (609 Java + 61 Dashboard + 25 Python)
# Baseline log docs/evidence/verify/verify-2026-12-25.log records 663/663 (586 Java + 52 Dashboard + 25 Python) before +32 PR #23-#24 tests.

./scripts/initdb.sh           # creates aegis.db: exact 26 tables (001..004), clean foreign_key_check
# Do NOT load seed_demo.sql into aegis.db: placeholder hashes block login; the server auto-seeds 480 devices with OWASP Argon2id 19 MiB.
./scripts/gen-server-cert.sh  # Internal Root CA (certs/aegis-ca.p12/.crt) + server leaf cert + aegis-truststore.p12 (password: aegis-demo)
```

## 2. Running the Server & Tier-2 Modes

| Mode | Command | Notes |
|---|---|---|
| **Edge Default (SQLite WAL)** | `./run` (or `.\run.cmd`) | Zero Docker; starts 9 server services + Vite `:5173` |
| **Hardened (`wss://` + mTLS)** | `./run --ws-tls --require-mtls` | Mandatory client mTLS certs + `wss://:9444` |
| **Active-Standby HA (`:9448`)** | `./run ha-primary` and `./run ha-standby <ip>:9448` | `VACUUM INTO` + SHA-256 + monotonic `haEpoch` (`1→2→3`); `kill -9` failover `1.99 s` (std) / `2.39 s` (mTLS) / `3.63 s` (ESP32-S3) / `9.998 s` (Mac→Win), `0` lost alerts |
| **Enterprise Hybrid PostgreSQL 18.3** | `./run postgres` | Same **26 tables** (`db/pg/001..004`) + HikariCP + `pg_try_advisory_lock` leader fencing |
| **Verify SHA-256 Audit Chain** | `./run verify-audit [--db ...] [--json]` | Verifies `004_audit_hash_chain.sql` (`seq_no`, `prev_hash`, `entry_hash`) |
| **TLS RMI (Lesson 9) & Archive (Lesson 6)** | `./run rmi` · `./run archive` | Loopback TLS `:9446` (3-sided JEP 290) & `:9449` (`Semaphore(16)` + JEP 290) |

Manual `ServerMain` invocation (optional):
```bash
mvn -q -pl aegis-server dependency:build-classpath -Dmdep.outputFile=cp.txt
java -cp "aegis-server/target/classes:aegis-core/target/classes:aegis-persistence/target/classes:aegis-protocol/target/classes:aegis-network-lab/target/classes:$(cat aegis-server/cp.txt)" \
  aegis.server.ServerMain --db aegis.db --keystore certs/aegis-server.p12 --storepass aegis-demo
```

## 3. Desktop JavaFX Apps (`OperatorApp` & `ClientApp`)

Recommended one-command launch (auto-discovers LAN server via UDP `:9999` + verified Internal Root CA TLS):
```bash
# macOS / Linux:
./run operator-ui auto                 # OperatorApp (3 tabs + device search + 150/N truncation notice)
./run client DEV-A-F05-B-01 auto       # ClientApp (multi-cycle popup ACK_USER, AWT-free audio, SOS row, HA reconnect)
```
```powershell
# Windows PowerShell (copy certs/aegis-truststore.p12 from Primary first):
.\run.cmd operator-ui auto
.\run.cmd client DEV-A-F05-B-01 auto
```
- **`OperatorApp`** provides 3 tabs (Command & Roll-Call, Live SOS Inbox with 1-click Escalate, Admin Console with server-side device search and `150/N` truncation notice).
- **`ClientApp`** displays the `SIMULATION` banner, `CONNECTING → ONLINE` status, dedicated SOS status row, reusable multi-cycle popup (`PopupActionController`), AWT-free `javax.sound.sampled` chime, durable SQLite WAL inbox (`ACK_RECEIVED` ≠ `ACK_USER`), and automatic HA failover reconnection.

## 4. Headless Fleet Simulator & Fault Injection
```bash
mvn -pl aegis-simulator org.codehaus.mojo:exec-maven-plugin:3.2.0:exec \
  -Dexec.executable=java -Dexec.args="-classpath %classpath aegis.simulator.SimulatorMain \
  --agents 150 --scenario mixed --seed 42 --host localhost --port 9443 \
  --device-prefix SIM-DEV --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 --truststore-password aegis-demo --duration 30"
# exec:exec forks from aegis-simulator/ → ../certs/…; pre-register SIM-DEV-* first (see BUILD.md §2.2).
```
Scenarios: `clean | lossy | delayed | duplicate | flaky | mixed`. Verified at 500 concurrent TLS agents (`tier2-500client-bench.json`: **`500/500 ACK`**, `0` retries, publish `32.79 ms`, DB `p50=428.30 / p95=828.97 / p99=855.13 ms`).

## 5. 3D Digital Twin Dashboard (`:5173`)
```bash
cd aegis-dashboard && npm install && npm run dev   # http://localhost:5173
```
Connects to `ws://localhost:9444` (or `?ws=wss://localhost:9444` under `--ws-tls`); falls back to `MOCK FEED` when offline. **7 bilingual VI/EN tabs:** `Twin · Incidents · Chaos · Reports · Funnel · Operator · Admin`. Features default-ON **Eco GPU Mode** (`0/2/10/30/60` FPS), **Night Sky Dome**, 40 interactive rooms (hover tooltips + click-to-target), and Admin 480-device search/floor filter, explicit Logout, and Audit Chain verification.

## 6. Publishing & Closed-Loop Incident Flow
Use the **Operator** tab, JavaFX **`OperatorApp`**, or the 100% Java CLI (`./run operator publish|status|cancel`):
1. `ALERT_CREATE` / `ALERT_PUBLISH` (idempotent `requestId`) → server verifies DB-backed RBAC + immutable target snapshot + SHA-256 hash-chained audit.
2. 4-shard `FanoutEngine` dispatches `ALERT_PUSH` (`CRITICAL > EMERGENCY > WARNING > INFO`, burst 8).
3. Client commits durable local inbox (SQLite WAL / ESP32-S3 LittleFS) → `ACK_RECEIVED`; human confirms → `ACK_USER` (tracked separately in Roll-Call).
4. Missing ACK → retries `3s / 6s / 12s + jitter` (max 3 → `FAILED`) with same `deliveryId`, new `messageId`.
5. Disconnect → reconnect `SYNC_REQUEST` (`0.27 s`) restores active alerts + tombstones without resurrecting cancelled/expired alerts.
6. Primary crash → `RecoveryScanner` / Active-Standby HA (`:9448`) preserves `0` lost alerts.
7. Out-of-scope publish (`floor7` → Floor 5) → `FORBIDDEN` + audited; signed CAP 1.2 XML available at `http://localhost:9447/cap/{id}.xml`.

## 7. Benchmarks & Reproducible Scripts
```bash
./scripts/bench-load.sh     # benchmark → docs/evidence/benchmark/<runId>/
./scripts/chaos-run.sh      # chaos scenarios → docs/evidence/chaos/
./scripts/demo-e2e.sh       # manual E2E verification run
```
Every run records `runId`, commit SHA, machine profile, latency percentiles, ACK rate, and retries.

## 8. Default Demo Accounts *(Lab Only — OWASP Argon2id `19 MiB`)*
| Account | Password | Role | Scope |
|---|---|---|---|
| `admin` | `admin-demo-secret` | `SYSTEM_ADMIN` | Global: users, grants, 480-device search/enroll/toggle, audit verify |
| `secops` | `secops-demo-secret` | `SECURITY_OPERATOR` | Publish/update/cancel in granted building `AEGIS-BLD-A` |
| `floor7` | `floor7-demo-secret` | `FLOOR_MANAGER` | Publish/update/cancel on **Floor 7** only (Floor 5 → `FORBIDDEN`) |
| `employee` | `employee-demo-secret` | `EMPLOYEE` | Receive alerts + `ACK_USER`, cannot publish |
| `DEV-A-F{01..10}-{A..D}-{01..12}` | `device-demo-secret` | `DEVICE` | 480 seeded devices (use `--unique-device-secrets` for `0600` per-device keys) |

## 9. Troubleshooting
- **Port in use (`9443`–`9449`, `5173`):** check `lsof -nP -iTCP:9443 -sTCP:LISTEN` and stop stale processes.
- **Certificate / TLS error:** re-run `bash scripts/gen-server-cert.sh`; copy the matching `certs/aegis-truststore.p12` (Java) or embed `certs/aegis-ca.crt` (ESP32-S3). Never disable verification.
- **Multicast blocked (`lo0` / Tailscale / router IGMP snooping):** `aegis-network-lab` falls back to unicast automatically; real multicast requires a physical 2-machine LAN (`--multicast-if` if VPN adapters interfere).
- **JavaFX on headless Linux:** use the simulator + Web 3D Dashboard instead of GUI apps.

## 10. Three-Role & 2-Machine + ESP32-S3 Demo
See [`DEMO-3ROLES.md`](DEMO-3ROLES.md), [`DEMO-RUNBOOK.md`](DEMO-RUNBOOK.md), and [`ZONE-BEACON.md`](ZONE-BEACON.md) for the complete 3-role layout (3D Digital Twin · JavaFX `ClientApp` + real ESP32-S3 `DEV-A-F05-A-02` · Operator/Admin Console) and Tailscale vs physical LAN guidance.
