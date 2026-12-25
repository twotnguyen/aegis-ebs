Language: English | Vietnamese original: README.md

# AEGIS-EBS — Advanced Emergency Governance & Intelligent Signaling

**Emergency Broadcast System for office buildings** — capstone project for **CMP180 · Computer Network Programming** (HUTECH).

> ⚠️ **SIMULATION / TRAINING ONLY.** This is an academic prototype; it does **not** replace certified fire alarm systems, evacuation public-address systems, or life-safety warning devices. Do not send fake alerts to people who are not participating in the demo.

A command center broadcasts emergency alerts to hundreds of clients on a LAN, **with priorities, two-layer acknowledgements, idempotent retries, crash recovery, scoped RBAC, and an audit trail**, together with a **3D digital twin**, a **network fault lab (chaos lab)** and a **real multicast experiment** — all built with **self-implemented Java Socket protocols**, with no broker or cloud push as the primary channel.

---

## Assignment and how it maps to the grading criteria

> **Assignment:** *Emergency Broadcast System for an office building.* Build a server that broadcasts emergency notices to many clients on the network, supporting priority levels, receipt acknowledgement, retry on failure, logging, and permissions for who may broadcast.
>
> **Two-level grading:** networking-course fundamentals **70%**; completeness and professionalism (interface and functionality) **30%**. Combining knowledge and techniques from outside the course is encouraged.

| Assignment requirement | Implementation | See |
|---|---|---|
| Server broadcasts to many clients on the network | TLS fan-out by building / floor / zone to JavaFX clients, a 100–1000 agent simulator, the 3D dashboard and a real ESP32 device | `docs/en/ARCHITECTURE.md` |
| Priority levels | 4 levels `CRITICAL > EMERGENCY > WARNING > INFO`, starvation-free scheduling; each level has its own buzzer pattern and light colour on the device | `docs/en/PROTOCOL.md` |
| Receipt acknowledgement | Two-layer ACK: `ACK_RECEIVED` (device persisted it) kept separate from `ACK_USER` (a person pressed) | `docs/en/TEST-PLAN.md` |
| Retry on failure | Idempotent retry 3s/6s/12s + jitter, stable `deliveryId`, dedup, crash recovery | `docs/en/CHAOS-DESIGN.md` |
| Logging | Append-only audit in the same transaction as the command, p50/p95/p99 metrics, Prometheus | `docs/en/SECURITY.md` |
| Permissions for who may broadcast | Scoped RBAC (building / floor) checked server-side on every command; grant approve/revoke executed by the server | `docs/en/SECURITY.md` |

| Criterion | How it is met | Docs |
|---|---|---|
| **Networking fundamentals (70%)** | Lessons 1–9: TCP/UDP, I/O streams, threads, `InetAddress`, `Socket`/`ServerSocket`, multi-client and object serialization, `DatagramSocket`, `MulticastSocket`, RMI. The EBSP/2.0 application protocol is hand-built on Java sockets, no broker | `docs/report/COURSE-MAP.md` (Vietnamese: lesson, class, test, demo command) |
| **Completeness and professionalism (30%)** | Interface: 3D digital-twin dashboard (**Eco GPU Mode** 0/2/10/30/60 FPS, active-alert red flash + beacons, 40-room tooltips, click-to-target, HUD `aria-pressed`, unified 5-state legend with `INFO #38bdf8`, 100% VI/EN, in-memory Operator Bearer + Audit Chain Verify UI + `HA_PROMOTED`/`RECOVERY`/`SESSION_TTL_EXPIRED` filter), desktop JavaFX `OperatorApp` & `ClientApp`, touch screen + green `ALL_CLEAR` on real ESP32-S3 running 100% LAN offline. Tier-2 quality: **663/663 automated tests PASS**, **12/12 real ESP32-S3 hardware checks PASS** (`H01–H12`, incl. `H10` LittleFS & **3.63 s physical HA failover**), **1.99 s** (standard) / **2.39 s** (mTLS) Active-Standby HA failover with monotonic `haEpoch` + PG advisory lock fencing, **500/500 ACK** real benchmark, native PostgreSQL 18.3 Hybrid, SHA-256 Audit Hash-Chain, CAP 1.2 XML-DSig, independent peer-review `PASS` (0 open issues) | `docs/evidence/`, `docs/en/BAO-CAO-SUMMARY.md` |
| **Techniques beyond the course** | Internal Root CA + mTLS + `wss://`, Ed25519, CAP 1.2 XML-DSig, SHA-256 Audit Hash-Chain, OWASP Argon2id 19 MiB, Prometheus, hand-written WebSocket, Hybrid SQLite WAL + PostgreSQL/HikariCP, Active-Standby HA TLS (`:9448`), Sharded FanoutEngine, virtual threads, chaos lab, ESP32-S3 microcontroller | `docs/report/COURSE-MAP.md` section 2 |

### Screenshots

| 3D digital twin (LIVE) | Admin console |
|---|---|
| ![3D digital twin driven by real status](docs/evidence/dashboard/twin-live-overview.png) | ![Admin console](docs/evidence/dashboard/admin-console-live.png) |

12-minute demo video: [`docs/evidence/video/aegis-ebs-demo.mp4`](docs/evidence/video/aegis-ebs-demo.mp4). Documentation index: [`docs/README.md`](docs/README.md) (Vietnamese) and [`docs/en/README.md`](docs/en/README.md).

---

## 1. Features

**Reliability core (P0):**
- Broadcast alerts by building / floor / zone (immutable target snapshot).
- 4 priority levels `CRITICAL > EMERGENCY > WARNING > INFO`, with anti-starvation fairness scheduling.
- **Separated two-layer ACK:** `ACK_RECEIVED` (client persisted durably) ≠ `ACK_USER` (a human pressed acknowledge).
- Idempotent retries (3s/6s/12s + jitter, at most 3 attempts) with a stable `deliveryId` and a new `messageId` per attempt; duplicate suppression + cancel/expire tombstones.
- Reconnect + SYNC (latest revision only; stale messages are not resurrected); crash recovery from SQLite WAL (`RecoveryScanner` for alerts/deliveries + durable `DEVICE_SOS` reload from `audit_events` within 30 min across server restarts, unchanged 26-table schema).
- Scoped RBAC (building/floor, with strict isolation between building-wide `floorId == null` and floor-scoped grants) enforced on the server for every command; append-only audit; p50/p95/p99 metrics.

**Showcase (P1):**
- **3D digital twin** (Three.js): 10 floors x 4 zones with active-alert red flash + beacon, 40-room tooltips, click-to-target 3D rooms, independent HUD `aria-pressed` toggles, unified 5-state legend including `INFO #38bdf8`, 100% VI/EN localization; incident timeline/replay; chaos panel; reports/export; delivery funnel.
- **Network Chaos Lab:** drop/delay/duplicate ACK, disconnect, server restart — reproducible measurements with a fixed seed.
- **Multicast on the main path (Lesson 8):** on every publish/update the server sends exactly one scoped `ALERT_HINT` (`floorNumber`/`zoneCode` signed with Ed25519) to `239.10.10.10:9998` (TTL 1). Clients (`ClientApp` & ESP32-S3) drop out-of-scope or invalid hints before issuing `SYNC_REQUEST` over TLS (preventing building-wide SYNC storms). Hints carry no content and are not trusted; TLS push + ACK/retry remains the fallback when the network blocks UDP. The JavaFX client shows a **Fast channel** line counting hints/SYNCs for the demo.
- **UDP discovery (Lesson 7):** `--host auto` broadcasts `DISCOVER_EBS` to port 9999. The server replies with its LAN IP and TLS port; only the pinned-truststore TLS connection is trusted.
- **TLS Serialization (Lesson 6):** `AlertArchive` serves over **TLS `:9449`** (bounded virtual threads `Semaphore(16)` + JEP 290 `ObjectInputFilter`). Deliberately kept off the primary JSON protocol. Run: `./run archive`.
- **TLS RMI (Lesson 9):** exports read-only `EbsStatsService` over **TLS (`rmi+tls://127.0.0.1:9446/EbsStats`)**, loopback-only, with **JEP 290 `ObjectInputFilter` on server (`SERVER_FILTER`), registry, and client (`RmiStatsMain`)**, plus optional `--rmi-token` and `--require-mtls` (`--client-keystore`). Run: `./run rmi`.
- **Active-Standby HA (`:9448`) & Hybrid Persistence (Tier-2):** zero-Docker SQLite WAL Edge default plus 2-node `./run ha-primary` + `./run ha-standby <host>:9448` (`VACUUM INTO` over TLS, persisted monotonic `haEpoch` + stale-epoch rejection against split-brain; real `kill -9` failover **1.99 s** standard / **2.39 s** under `--require-mtls` / **3.63 s** on physical ESP32-S3, 0 lost alerts) or optional Enterprise Hybrid PostgreSQL + HikariCP (`./run postgres` / optional `docker-compose.yml`) with `pg_try_advisory_lock` leader fencing across exact **26 tables**.
- **SHA-256 Audit Hash-Chain & CAP 1.2 XML-DSig:** `004_audit_hash_chain.sql` keeps exact 26 tables, length-prefixed encoding (`null;` / `<len>:<val>;`), verified via `./run verify-audit` and Admin UI; `/cap/{id}.xml` signed with **W3C Enveloped XML-DSig (RSA-SHA256)** (`[Transform.ENVELOPED]`, `CAP-v1.2.xsd` compliant).
- **Internal Root CA + mTLS + `wss://` + OWASP Argon2id 19 MiB:** `scripts/gen-server-cert.sh` issues Internal Root CA (`aegis-ca.p12`/`.crt`) + node (`serverAuth,clientAuth`) + client mTLS (`clientAuth`); both Java clients and ESP32-S3 firmware strictly enforce `SERVER_HELLO` `nonce`/`serverId` (rejecting missing/null fields) alongside `HTTPS` SAN; optional `--ws-tls`, `--require-mtls`, `--unique-device-secrets`, in-memory Operator Bearer + 8h absolute TTL.
- **Sharded `FanoutEngine` (4 workers keyed by `deviceId`) & Eco GPU 3D Twin:** measured **500 TLS clients** achieved **500/500 ACK (100%)**, 0 retries, `POST /api/publish` **32.79 ms**, DB `p50=428.30 ms / p95=828.97 ms / p99=855.13 ms`, and **1,003/1,003** valid audit hash-chain rows; 3D twin adds **Eco GPU** adaptive FPS (0/2/10/30 vs 60).
- **Multicast + TLS SYNC Pull (honest apples-to-apples trade-off):** measured 16 subs × 100 msgs × 512 B on `239.10.10.10`: **Scoped 10%** (`fanout-tier2-scoped10.json`, 2/16 in-scope, 0 out-of-scope TLS fetches, 1,400 hints ignored) uses `500` frames / `163,901 B` — saving **−84.8% frames / −85.5% bytes** vs unscoped `Full 100%` multicast+TLS pull (`3,300` frames / `1,134,238 B`, avoiding 2,800 out-of-scope SYNC storm frames), while costing **+150.0% frames / +59.5% bytes** vs equivalent same-scope `TCP_SCOPED_FANOUT` (`200` frames / `102,762 B`), transparently proving scoped multicast is an advisory fast-wake channel over authoritative TLS push rather than replacing targeted TCP unicast; **Full 100%** building-wide (`fanout-tier2-full100.json`) adds **+106.3% frames / +38.0% bytes** vs `TCP_FANOUT` (`1,600` frames / `822,144 B`).
- **Real Zone Beacon device (ESP32-S3 — 100% LAN offline):** C++/PlatformIO client (`pio run` 0 errors, RAM **17.9%** `58,572 B`, Flash **20.7%** `1,358,911 B`, Standby TLS handshake **282 ms** / Primary **294–319 ms**), pins `certs/aegis-ca.crt`, strictly verifies `SERVER_HELLO` `nonce`/`serverId` before offline UTC sync, fast HA rediscovery (2 TLS failures), LittleFS inbox, green `ALL_CLEAR`. **12/12 physical hardware checks (`H01–H12`, incl. `EMERGENCY` `232.4 ms`, `Auto-Expiry` `200.5 ms`, `H10` LittleFS hard-reset durability) + 3.63 s physical Active-Standby HA failover PASS**: `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md` & `docs/en/ZONE-BEACON.md`.

## 2. Architecture

Java modular monolith with 4 planes: **command** (dashboard/operator) · **delivery** (TCP/TLS fanout + ACK/retry) · **persistence/observability** (SQLite WAL + audit + metrics) · **discovery/experiment** (UDP/multicast, untrusted).

| Module | Role | Tests |
|---|---|---:|
| `aegis-protocol` | EBSP/2.0: length-prefix framing + DTO + validation | 57 |
| `aegis-core` | AckLedger, RetryPolicy, DedupIndex, ScopedRBAC, TargetResolver, PriorityScheduler | 76 |
| `aegis-persistence` | Hybrid SQLite WAL + PostgreSQL/HikariCP (`001..004`, exact 26 tables), SHA-256 Audit Hash-Chain, atomic `recordAttemptAndMarkSent`, transactional publish, recovery (incl. 5/5 native PostgreSQL 18.3 ITs) | 81 |
| `aegis-server` | TLS gateway (Internal Root CA, `--require-mtls`), Active-Standby HA (`:9448`, `HaReplicationServer`/`HaStandbyAgent`, monotonic `haEpoch` + PG `pg_try_advisory_lock` fencing, 5/5 HA epoch/failover tests), Sharded `FanoutEngine` (4 workers), OWASP Argon2id 19 MiB, 8h operator absolute TTL, `WebBridgeServer` (`:9445`, in-memory Operator/Admin Bearer, `/api/admin/audit/verify`), `StatusFeedServer` (`ws://`/`--ws-tls` `wss://`, strict Origin), CAP 1.2 XML-DSig, TLS RMI (`:9446` + JEP 290), TLS `AlertArchive` (`:9449`, forced loopback + mTLS under `--require-mtls`), `AuditVerifyMain` (incl. 2/2 native PostgreSQL 18.3 ITs) | 189 |
| `aegis-client` | JavaFX desktop `ClientApp` & `OperatorApp`, `TlsSupport.createVerifiedSocket` (`HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId` + mTLS), HA failover reconnect, durable inbox, two-layer ACK, scoped multicast wakeup | 96 |
| `aegis-simulator` | Headless simulator 1–1000 agents (measured 500-client bench: 500/500 ACK, 0 retries) + fault injection | 20 |
| `aegis-network-lab` | UDP discovery (`discoverTrusted()`), scoped Ed25519 multicast + `MULTICAST_HINT_PLUS_TLS_SYNC` benchmark vs `TCP_SCOPED_FANOUT` & `TCP_FANOUT`, TLS `AlertArchive` (Lesson 6, JEP 290) | 67 |
| `aegis-dashboard` | Web Vite + Three.js 3D twin (**Eco GPU Mode**, active-alert flash, 40-room tooltips, click-to-target), Command Center v2 (in-memory Operator Bearer, Verify Audit Chain, `HA_PROMOTED`/`RECOVERY`/`SESSION_TTL_EXPIRED` filter, HA/DB/mTLS badges, 100% VI/EN), timeline/chaos/reports/funnel | 52 |
| `firmware/zone-beacon` | ESP32-S3 device (C++/PlatformIO, `pio run` 0 errors, RAM **17.9%** `58,572 B`, Flash **20.7%** `1,358,911 B`): pinned `certs/aegis-ca.crt`, strict `SERVER_HELLO` `nonce`/`serverId` check (rejects missing/null), offline UTC sync, fast HA rediscovery, LittleFS inbox, green `ALL_CLEAR`. **12/12 real hardware checks `H01–H12` + `EMERGENCY` + `Auto-Expiry` + `H10` LittleFS + `3.63 s` physical HA failover PASS** (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`) | — |

**Latest verification on 2026-12-25 (`docs/evidence/verify/verify-2026-12-25.log`, independent peer-review `PASS` with 0 open findings in `docs/reviews/tier2-hybrid-review.md`):** **586 Java tests** across **83 surefire XMLs** (`mvn verify`, 0 fail/err/skip — including 5/5 `PostgresHybridIntegrationTest` + 2/2 `ServerPostgresIntegrationTest` with advisory lock fencing on native PostgreSQL 18.3 and 5/5 HA epoch/failover) + **52 dashboard tests** (`npm test` + Vite 8.3.8 build OK) + **25 Python tests** (`test-task2.py` 14 + `test-admin-bridge.py` 11) = **663/663 automated tests PASS** + `ESP32-S3 pio run` 0 errors + **12/12 real ESP32-S3 hardware checks & 3.63 s physical HA failover PASS**. Ports (9 services): TLS `9443` · status WS/WSS `9444` · loopback Java `WebBridgeServer` `9445` · **TLS RMI** `9446` (loopback, JEP 290 server+registry+client) · HTTP CAP XML-DSig/Metrics/Healthz `9447` · **HA TLS replication `9448`** · **TLS `AlertArchive` `9449`** · UDP discovery `9999` · multicast `239.10.10.10:9998` · Vite `5173`.

## 3. Technology

Java 24 (Maven 3.10) · `Socket`/`ServerSocket`/`SSLSocket`/`SSLServerSocket` · `DatagramSocket`/`MulticastSocket` · `ObjectOutputStream`/`ObjectInputFilter` · Java RMI · `ExecutorService`/virtual threads · Ed25519 (JDK) · JDK `HttpServer` · SQLite WAL (`sqlite-jdbc`) · Jackson (JSON) · Argon2id (`argon2-jvm`) · JavaFX 24 · Three.js + Vite (Node 26) · JUnit 5 · ESP32-S3 (Arduino/PlatformIO, LovyanGFX, mbedTLS).

## 4. Directory structure

```
aegis-ebs/
├── pom.xml                  # Maven reactor (7 Java modules)
├── run                     # ./run (Git Bash) · run.cmd (cmd/PowerShell)
├── aegis-protocol/  aegis-core/  aegis-persistence/  aegis-server/
├── aegis-client/    aegis-simulator/  aegis-network-lab/
├── aegis-dashboard/         # Node + Vite + Three.js (3D twin)
├── firmware/                # zone-beacon (real ESP32-S3 device) + hw-test (bring-up tests)
├── scripts/                 # dev.sh, test.sh, initdb.sh, gen-server-cert.sh, demo-web.sh
├── docs/                    # index: docs/README.md (Vietnamese)
│   ├── design/              #   architecture, protocol, ERD, security, performance, ADR
│   ├── guides/              #   build, operation, demo scripts
│   ├── report/              #   report (BAO-CAO), slides, defense Q&A, test plan
│   ├── hardware/            #   Zone Beacon ESP32-S3 + parts/ (parts, wiring, assembly)
│   ├── evidence/  reviews/  #   measured evidence · per-module peer reviews
│   ├── course/              #   CMP180/CMP381 textbooks and slides
│   └── en/                  #   English edition of the main documents
├── certs/                   # locally generated demo TLS material (not committed)
└── .github/workflows/ci.yml
```

## 5. Quickstart

### Web-only demo — recommended for the defense

One command from the repo directory (or `bash <path>/run` from anywhere):

```bash
./run
```

On cmd/PowerShell type `run.cmd`. The wrapper calls `scripts/demo-web.sh`, so there is no long path to remember.

- Open `http://localhost:5173` → **Operator** tab (the sixth tab; HTTP bridge at `http://localhost:9445`).
- **Fleet Start (20)** → **Publish FIRE_DRILL F05** (red zone + ACKs on the LIVE dashboard) → **Retry demo** (1 silent device, `FAILED` after 3s/6s/12s) → **Cancel**.
- Press `Ctrl+C` to stop. The manual setup commands below are only needed for a real studio/chaos setup; see `docs/guides/USER-GUIDE.md` section 0 for details.

### Two-machine demo (Mac as server, PC as client) on the same LAN

1. **Mac:** `./run` (server + bridge + dashboard). The banner prints `multicast : 239.10.10.10:9998` and `discovery : udp :9999`.
2. Copy **`certs/aegis-truststore.p12`** from the Mac to the same path in the repo on the PC. It contains only the public certificate, no keys.
3. **PC:** `run.cmd client DEV-A-F05-B-01 auto`. The client finds the server over UDP and joins the multicast group.
4. Publish on the dashboard. The popup appears (press **Acknowledge** right on it to send `ACK_USER`) and the **Fast channel** line on the PC increments `signed hints`. `SYNC woken` usually stays at 0 because the TLS push arrives before the hint; it only grows when a push is delayed or lost, which is the multicast wake-up's job.

On first run Windows asks for a Java firewall rule: choose **Private network**. If the Wi-Fi blocks multicast or broadcast, use `run.cmd client DEV-A-F05-B-01 <Mac-IP>`; alerts still arrive via TLS push. Disable the two UDP channels on the server with `--no-multicast` / `--no-discovery`; force a NIC with `--multicast-if en0`.

### Zone Beacon: a real ESP32-S3 device

An ESP32-S3 board with a touch screen, 3 LEDs, a buzzer and 2 buttons acts as an EBSP/2.0 client for one zone: alerts arrive over pinned TLS and the buzzer, LEDs and screen present them by priority until a human acknowledges (button or touching the screen, sending `ACK_USER`); holding the SOS button for 3 s sends `DEVICE_SOS`. An acknowledgement made while offline is kept and sent after reconnect. Pin map, behaviour table, flashing steps and real test results: `docs/hardware/ZONE-BEACON.md` (Vietnamese).

```bash
cd firmware/zone-beacon
cp include/secrets.example.h include/secrets.h        # fill in 2.4 GHz WiFi + device code
python tools/gen_server_cert_h.py ../../certs/aegis-ca.crt
python -m platformio run -t upload --upload-port COM4  # the USB port labelled COM
```

### Three-role demo model

The demo is presented through three distinct roles (details: `docs/en/DEMO-3ROLES.md`):

| Role | Screen | Action in the demo |
|---|---|---|
| **3D twin** | Three.js dashboard (`http://localhost:5173`) | Viewing screen: zones change color by severity, timeline/replay, delivery funnel. Observe only; it issues no commands. |
| **Zone client** | JavaFX desktop (`DEV-A-F05-B-01`) | Receives `ALERT_PUSH` for zone `F05-B` only; stores a durable inbox then sends `ACK_RECEIVED`; a person presses **Acknowledge** to send `ACK_USER`. |
| **Admin console** | Admin tab on the dashboard | Monitors fleet/status; approves/revokes `PUBLISH` grants via the server commands `ADMIN_GRANT_APPROVE`/`ADMIN_GRANT_REVOKE` (SYSTEM_ADMIN only, grant + audit in one transaction); reads the `audit_events` log through the extended bridge. |

Five-step flow: admin approves grant -> operator publishes `F05-B` -> JavaFX client popup + Acknowledge -> twin changes color -> admin reads audit. Tailscale works for TCP/TLS/dashboard over `100.x` addresses, **not** for Lesson 8 multicast (TTL=1, L3 overlay) - use a physical LAN or the unicast fallback.

### Prerequisites
```bash
brew install maven          # Java 24+ (Temurin), Maven 3.10
# Node 26 + npm for the dashboard (already installed or install via brew/node)
```

### Build + test + DB
```bash
bash scripts/dev.sh            # mvn -DskipTests package
bash scripts/test.sh           # mvn test  (586 Java tests across 83 XML files)
bash scripts/initdb.sh         # creates aegis.db: 26 tables, clean foreign_key_check
```

**Demo data — 2 modes, NEVER mix them in the same DB** (details: `docs/guides/BUILD.md`):
- **Mode 1 — real demo (recommended):** only run `initdb.sh`, then start the server. `ServerStore.seedWorld` automatically loads the demo world with real Argon2id hashes: building `AEGIS-BLD-A` (code A), 10 floors x 4 zones x 12 devices = **480 devices** `DEV-A-F01-A-01`…`DEV-A-F10-D-12`. **Do NOT** load `seed_demo.sql` into this DB (seedWorld will skip because the building already exists, and the placeholder hashes in that file will block every login).
- **Mode 2 — offline dataset (for viewing ERD/SQL/dashboard mock):** use a separate DB file:
```bash
bash scripts/initdb.sh demo.db
sqlite3 demo.db < aegis-persistence/src/main/resources/db/seed_demo.sql
sqlite3 demo.db 'PRAGMA foreign_key_check;'   # must be clean (no output)
```
`seed_demo.sql` is synchronized with the **actual server world** (same building/device codes/users/grants) but its hashes are intentionally PLACEHOLDER values — to log in on this DB you must replace them with PasswordHasher output (recipe in `docs/guides/BUILD.md`).

### Demo Internal Root CA TLS certificates (2-tier PKI, LAB ONLY)
```bash
bash scripts/gen-server-cert.sh   # generates Internal Root CA (certs/aegis-ca.p12/.crt) + certs/aegis-server.p12 + aegis-truststore.p12 (password: aegis-demo)
```

### Run the server
```bash
mvn -q -pl aegis-server dependency:build-classpath -Dmdep.outputFile=cp.txt
# Note: cp.txt is in aegis-server/ (the module dir). The classpath must also include
# target/classes of the sibling modules in the working tree — aegis-* jars installed
# in ~/.m2 may be OLD (missing new classes → NoClassDefFoundError when a client connects).
java -cp "aegis-server/target/classes:aegis-core/target/classes:aegis-persistence/target/classes:aegis-protocol/target/classes:aegis-network-lab/target/classes:$(cat aegis-server/cp.txt)" \
  aegis.server.ServerMain --db aegis.db --keystore certs/aegis-server.p12 --storepass aegis-demo
# TLS :9443 · status WS :9444 · RMI :9446 · HTTP :9447 · multicast/discovery on
# optional: --tls-port --ws-port --building --devices-per-zone --no-seed --heartbeat-ms --retry-base-ms
#           --multicast-group --multicast-port --multicast-if --no-multicast
#           --discovery-port --no-discovery --advertise-host --rmi-port --no-rmi
#           --http-port --no-http
```
Demo logins (mode 1 — seeded by the server, printed at startup): `admin/admin-demo-secret` (SYSTEM_ADMIN), `secops/secops-demo-secret` (building), `floor7/floor7-demo-secret` (floor 7), `employee/employee-demo-secret` (EMPLOYEE). Device credential: `device-demo-secret` (shared fleet hash, lab only); device code `DEV-A-F{nn}-{A..D}-{01..12}`.

### Run the JavaFX client
```bash
mvn -pl aegis-client javafx:run -Djavafx.args="--host localhost --port 9443 \
  --device-id DEV-A-F05-A-01 --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 \
  --truststore-password aegis-demo --inbox client-inbox.db --sound"
# javafx:run forks with working dir = aegis-client/ → the truststore uses ../certs/…
# --device-id must be a REAL device in the server seed (DEV-A-F{nn}-{A..D}-{01..12})
# and --device-secret must match; the default DEV-SIM-0001/simulation-secret is rejected.
```

### Run the simulator (100–200 agents + fault injection)
```bash
mvn -pl aegis-simulator org.codehaus.mojo:exec-maven-plugin:3.2.0:exec \
  -Dexec.executable=java -Dexec.args="-classpath %classpath aegis.simulator.SimulatorMain \
  --agents 150 --scenario mixed --seed 42 --host localhost --port 9443 \
  --device-prefix SIM-DEV --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 --truststore-password aegis-demo --duration 30"
# scenarios: clean | lossy | delayed | duplicate | flaky | mixed
# exec:exec forks with working dir = aegis-simulator/ → the truststore uses ../certs/…
```
> ⚠️ **The fleet must be registered first.** The simulator assigns device codes `<prefix>-0001…<prefix>-NNNN`;
> the server only authenticates devices already present in the `devices` table (no auto-enroll). The `SIM-DEV-*`
> fleet is **NOT** in the server seed → running immediately produces `auth rejections (permanent)`.
> Register the fleet with the Argon2id hash of `device-demo-secret` — verified recipe
> (jshell + SQL, 2/2 successful consecutively) in `docs/guides/BUILD.md`, section "Simulator fleet".

### Run the 3D dashboard
```bash
cd aegis-dashboard && npm install && npm run dev   # http://localhost:5173
# automatically connects to ws://localhost:9444; without a server it runs a MOCK FEED
```

### Multicast / UDP lab + benchmark
```bash
mvn -q -pl aegis-network-lab compile exec:java \
  -Dexec.mainClass=aegis.networklab.LabMain -Dexec.args="bench --subscribers 8 --messages 200"
# other commands: probe | serve | discover | publish | subscribe  (see aegis-network-lab/src/main/resources/lab-guide.md)
```

## 6. Testing & evidence

- `mvn verify` runs the whole reactor; exact figures come from `target/surefire-reports/*.xml`.
- Test plan: `docs/report/TEST-PLAN.md` (30 acceptance tests + 16 chaos scenarios C01–C16).
- Independent per-module peer reviews: `docs/reviews/` (verdict + issues + recommendations).
- **500-client Sharded Fanout (`docs/evidence/benchmark/tier2-500client-bench.json`, `runId=9e81b02c9c68`):** 500 TLS devices (4 shards, OWASP Argon2id 19 MiB, SQLite WAL, seed 42) authenticated in **10.85 s** → `POST /api/publish` **32.79 ms** → **500/500 ACK (100%)**, **0 retries**, DB latency **`p50 = 428.30 ms / p95 = 828.97 ms / p99 = 855.13 ms`** (max 859.94 ms), `verify-audit` **VALID (`1,003/1,003` rows)**.
- **2-Process & Physical ESP32-S3 `kill -9` Active-Standby HA Failover (`smoke-2026-12-25.log`, `smoke-mtls-2026-12-25.log`, `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`):** Standby promoted to `UP/PROMOTED` in **1.99 s** (`1,992.88 ms`, standard) and **2.39 s** (`2,390.52 ms`, under `--require-mtls`), **0 lost alerts**; on the physical ESP32-S3 board, killing Primary (`kill -9`) triggered Standby promotion in `2,910.4 ms`, ESP32 UDP `:9999` discovery in `3,052.4 ms`, distinct Standby leaf cert verification via `aegis-ca.crt` in `282 ms`, `ONLINE` in **`3,630.7 ms`** (`3.63 s`), and `SYNC_RESULT` in `3,834.2 ms` (0 lost alerts, unbroken **`14/14 VALID`** SHA-256 audit chain). All **12/12 physical hardware checks `H01–H12`** (incl. `EMERGENCY` `232.4 ms`, `Auto-Expiry` 15 s TTL → `ACK_CANCEL` `200.5 ms`, `H10` hard-reset LittleFS loading 15 alerts `3.26 s` before Wi-Fi offline) **PASS**.
- **Scoped vs Full Multicast + TLS SYNC Pull — apples-to-apples comparison (16 subs × 100 msgs × 512 B on `239.10.10.10`):** Scoped 10% (`fanout-tier2-scoped10.json`, 2/16 in-scope) uses `500` frames / `163,901 B` (0 out-of-scope TLS fetches, 1,400 hints ignored) — saving **−84.8% frames / −85.5% bytes** vs unscoped `Full 100%` multicast+TLS pull (`3,300` frames / `1,134,238 B`, avoiding 2,800 SYNC storm frames), while costing **+150.0% frames / +59.5% bytes** vs same-scope `TCP_SCOPED_FANOUT` (`200` frames / `102,762 B`), transparently showing multicast's role as an advisory fast-wake channel over authoritative TLS push; Full 100% (`fanout-tier2-full100.json`) adds **+106.3% frames / +38.0% bytes** vs `TCP_FANOUT` (`1,600` frames / `822,144 B`).
- Measurement evidence is stored in `docs/evidence/`: `verify/verify-2026-12-25.log` (**663/663 tests**: 586 Java across 83 XMLs + 52 Dashboard + 25 Python + `ESP32-S3 pio run` 0 errors), `verify/smoke-2026-12-25.log`, `verify/smoke-mtls-2026-12-25.log`, `hardware/2026-12-25-tier2-zone-beacon.md` (**12/12 H01–H12 + 3.63 s physical HA failover**), `benchmark/` (`tier2-500client-bench.json`, `fanout-tier2-scoped10.json`, `fanout-tier2-full100.json`, `fanout-report.json`), `core/cdc4c40107b1.json`, `chaos/`, `dashboard/`, `fresh-install/`, `video/aegis-ebs-demo.mp4`; independent Tier-2 peer-review is in `docs/reviews/tier2-hybrid-review.md` (`PASS`, 0 open issues). Each run records runId/commit SHA/measurement machine.
- **Web-only demo (`scripts/demo-web.sh`):** evidence `docs/evidence/dashboard/web-only-demo-live.{png}` + `web-only-demo-meta.json` — Fleet Start 20 → publish F05 (12 deliveries, ACKs) → Retry F01-A (11 RECEIVED + 1 FAILED with attempt_count=4) → Cancel, all actions performed in the Operator tab.
- **No invented figures** — every reported result comes from an actual run with runId/commit SHA/measurement machine.

## 7. Security (Tier-2)

Internal Root CA (`aegis-ca.p12`/`.crt`) + `HTTPS` SAN + strict `SERVER_HELLO` `nonce`/`serverId` (on both Java & ESP32-S3) + optional `--require-mtls` & `--ws-tls`; anti-split-brain monotonic `haEpoch` + PostgreSQL `pg_try_advisory_lock` leader fencing; server-side scoped RBAC + in-memory Operator Bearer + 8h absolute TTL; **OWASP Argon2id 19 MiB** (`19,456 KiB`) + optional `--unique-device-secrets`; 64 KiB frame cap; bounded writer queue of 256 + slow-client eviction; `requestId` idempotency; **SHA-256 Audit Hash-Chain (`004` + `./run verify-audit`)**; **W3C Enveloped CAP 1.2 XML-DSig**; scoped Ed25519 multicast hints; `AuthRateLimiter` on both `:9443` and HA `:9448`; **TLS RMI (`:9446`)** & **TLS `AlertArchive` (`:9449`, forced loopback + mTLS under `--require-mtls`)** with JEP 290 `ObjectInputFilter`. **Honest limitations:** self-managed Internal Root CA (no public CA / OCSP), lab default passwords, external `headHash` anchoring is a production upgrade. Details: `docs/en/SECURITY.md` and `docs/adr/0003-tier2-ha-hybrid-trust-audit.md`.

## 8. Documentation

| File | Contents |
|---|---|
| [`docs/guides/MASTER-GUIDE-AND-DEMO.md`](docs/guides/MASTER-GUIDE-AND-DEMO.md) | **Master User Guide (A–Z) & 12-Minute Defense Demo Playbook** (unified single-door guide, Vietnamese) |
| `GLOSSARY.md` | **Domain Glossary** (34 standardized terms including Tier-2 HA/Hybrid/PKI/Audit terms) |
| `docs/report/PRESENTATION-BRIEF.md` | **Defense Presentation Brief** mapped to the 4 mandatory lecturer questions (Model · Features · Advantages · 70%/30% Assessment) |
| `docs/guides/DEMO-DEFENSE-2MACHINES.md` | **2-Machine + ESP32-S3 Live Defense Demo Script** (MacBook + Windows Laptop + 4 live scenes) |
| `docs/adr/` | Architectural Decision Records (`0001` unified TLS command plane, `0002` All-Clear compound pattern, `0003` Tier-2 2A+Hybrid HA/PKI/Audit) |
| `docs/report/COURSE-MAP.md` | **Course map**: Lessons 1–9 + beyond-curriculum techniques → class → test → demo (Vietnamese) |
| `docs/en/DEFENSE-QA.md` | Defense questions with source-grounded answers (Q1–Q29) |
| `docs/design/PROTOCOL.md` | EBSP/2.0 wire contract (framing, envelope, message catalog, ACK/retry) |
| `docs/design/ARCHITECTURE.md` | 4-plane diagrams + deployment + concurrency (mermaid) |
| `docs/design/ERD.md` | ERD with 26 tables + 36 FK relationships |
| `docs/design/SECURITY.md` | Threat model, controls, RBAC matrix, truststore guide, OWASP |
| `docs/report/BAO-CAO.md` | Project report in the HUTECH MauBCMH template (4 chapters) |
| `docs/report/SLIDES.md` | 12-minute defense slide outline + Q&A |
| `docs/guides/BUILD.md` | Reproducible build, fresh install < 30 minutes |
| `docs/guides/DEMO-RUNBOOK.md` | 12-minute demo script |
| `docs/course/` | CMP180 course textbook (PDF + text version + figures), Lesson 1–4 slides, the CMP381 textbook, a lookup index and Lesson 1–4 notes, for cross-checking `COURSE-MAP.md` (Vietnamese) |
| `docs/hardware/parts/` | Zone Beacon hardware: parts list with shop links, wiring diagram, step-by-step breadboard assembly guide (`huong-dan-lap-rap.html`) — Vietnamese |
| `docs/hardware/ZONE-BEACON.md` | Real ESP32-S3 device: parts, pin map, behaviour per priority, flashing, hardware test results (Vietnamese) |
| `docs/en/DEMO-3ROLES.md` | Three-role demo model (3D twin / JavaFX zone client / admin console) + 5-step flow + Tailscale |
| `Agents.md` | Multi-agent orchestration + peer-review process used to build the project |

English parallel documentation: [`README.en.md`](README.en.md) and [`docs/en/README.md`](docs/en/README.md); language switching is described in [`docs/design/I18N.md`](docs/design/I18N.md).

## 9. Academic context

CMP180 project — Computer Network Programming, HUTECH. Advisor: Nguyen Van Can (ThS.). Academic year 2025–2026. References: CMP180 textbook (Lessons 1–9), OASIS CAP 1.2, RFC 8032 (Ed25519), RFC 8085, OWASP, SQLite WAL, Three.js. See the References section of `docs/report/BAO-CAO.md`.

## 10. License

Source code and the documents we wrote: [MIT](LICENSE). **Exceptions:** `docs/course/` (textbooks, slides, CMP381) belongs to the university and its authors and is not under the MIT licence; product photos in `docs/hardware/parts/hinh-anh/` belong to the sellers.
