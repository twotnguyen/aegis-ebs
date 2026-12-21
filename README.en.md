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
| **Completeness and professionalism (30%)** | Interface: 3D digital-twin dashboard, JavaFX client, admin console, touch screen on the real device. Functionality across the whole alert lifecycle (publish, update, cancel, expire, sync). Quality: 450+ automated tests, CI, measured evidence, bilingual docs, security hardening | `docs/evidence/`, `docs/en/BAO-CAO-SUMMARY.md` |
| **Techniques beyond the course** | Pinned-certificate TLS, Ed25519, CAP 1.2, Prometheus, Argon2id, hand-written WebSocket, SQLite WAL, virtual threads, chaos lab, ESP32-S3 microcontroller | `docs/report/COURSE-MAP.md` section 2 |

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
- Reconnect + SYNC (latest revision only; stale messages are not resurrected); crash recovery from SQLite WAL.
- Scoped RBAC (building/floor) enforced on the server for every command; append-only audit; p50/p95/p99 metrics.

**Showcase (P1):**
- **3D digital twin** (Three.js): 10 floors x 4 zones change color with real status; incident timeline/replay; chaos panel; reports/export; delivery funnel.
- **Network Chaos Lab:** drop/delay/duplicate ACK, disconnect, server restart — reproducible measurements with a fixed seed.
- **Multicast on the main path (Lesson 8):** on every publish/update the server sends exactly one `ALERT_HINT` datagram to `239.10.10.10:9998` (TTL 1). A client that receives a hint for a revision it lacks pulls the content over TLS (`SYNC_REQUEST`) at once. Hints carry no content and are not trusted; TLS push + ACK/retry remains the fallback when the network blocks UDP. The JavaFX client shows a **Fast channel** line counting hints/SYNCs for the demo.
- **UDP discovery (Lesson 7):** `--host auto` broadcasts `DISCOVER_EBS` to port 9999. The server replies with its LAN IP and TLS port; only the pinned-truststore TLS connection is trusted.
- **Serialization (Lesson 6):** `AlertArchive` sends `ArrayList<AlertContent>` with `ObjectOutputStream` over TCP; the receiver reads with `ObjectInputStream` behind an `ObjectInputFilter` allow-list (blocks gadgets). Deliberately kept off the main (JSON) protocol. Run: `LabMain archive-serve` / `archive-fetch`.
- **RMI (Lesson 9):** the server exports the read-only remote object `EbsStatsService` (overview, per-alert delivery status, recent audit) at `rmi://127.0.0.1:9446/EbsStats`. Loopback only, no write methods, the CLI client enables an `ObjectInputFilter`. Run: `./run rmi` while `./run` is up.
- **Ed25519-signed multicast:** every `ALERT_HINT` is signed by the server; the public key reaches devices only over TLS (`AUTH_RESULT`); clients drop forged, tampered or >30 s old hints before syncing.
- **CAP 1.2 + Prometheus:** `http://localhost:9447/cap/active` (Atom feed) and `/cap/{id}.xml` publish OASIS CAP 1.2 alerts (drills = `Exercise`, validated against the official XSD); `/metrics` in Prometheus format, `/healthz` for orchestrators.
- **Password-guessing throttle:** per-IP token bucket for failed logins (10 attempts, then 1 per 3 s), checked before Argon2id.
- **Course map:** `docs/report/COURSE-MAP.md` maps Lessons 1–9 and each beyond-curriculum technique to classes, tests and demo commands.
- **Real Zone Beacon device (ESP32-S3):** an EBSP/2.0 client on a microcontroller with a touch screen, 3 LEDs, a buzzer and an SOS button. Alerts are shown by priority (buzzer pattern, light colour) until a person acknowledges; an acknowledgement made while offline is kept and sent after reconnect. Tested against the real server (CRITICAL/WARNING/INFO, ACK, SOS, cancel, server stop/restart): `docs/en/ZONE-BEACON.md`.
- **Multicast lab:** TCP fanout vs multicast comparison (measured: multicast reduces ~87.5% of packets / ~97.8% of bytes on the source link).

## 2. Architecture

Java modular monolith with 4 planes: **command** (dashboard/operator) · **delivery** (TCP/TLS fanout + ACK/retry) · **persistence/observability** (SQLite WAL + audit + metrics) · **discovery/experiment** (UDP/multicast, untrusted).

| Module | Role | Tests |
|---|---|---:|
| `aegis-protocol` | EBSP/2.0: length-prefix framing + DTO + validation | 57 |
| `aegis-core` | AckLedger, RetryPolicy, DedupIndex, ScopedRBAC, TargetResolver, PriorityScheduler | 76 |
| `aegis-persistence` | SQLite WAL, 26-table migration, transactional publish (outbox), recovery | 59 |
| `aegis-server` | TLS gateway, auth/RBAC, incident/alert, fanout, ACK/retry, sync, recovery, audit/metrics, WS status | 97 |
| `aegis-client` | JavaFX desktop, durable inbox, two-layer ACK, reconnect, popup | 56 |
| `aegis-simulator` | Headless 100-agent smoke (200 alerts), accepts 1–1000 agents | 20 |
| `aegis-network-lab` | UDP discovery + trust gate, multicast ALERT_HINT, TCP vs multicast benchmark | 43 |
| `aegis-dashboard` | Web Vite + Three.js 3D twin, timeline/chaos/reports/funnel, VI/EN i18n (Node) | 23 |
| `firmware/zone-beacon` | ESP32-S3 device (C++/PlatformIO): EBSP/2.0 client, NVS inbox, screen, buzzer, LEDs, buttons. Tested by hand H01–H10 (`docs/en/TEST-PLAN.md`), no automated tests yet | — |

**Re-run on 2026-12-22 (Windows 11, JDK 24): 408 Java tests run, 0 failures/errors, 1 skipped (a macOS-only test) + 23 dashboard tests + 19 Python tests (`scripts/test-*.py`).** The earlier logged verify run (2026-12-01, 407 Java + 22 dashboard) is archived in `docs/evidence/verify/`; see `docs/guides/BUILD.md`. Ports: TLS `9443` · status WS `9444` · Operator bridge `9445` · RMI stats `9446` (loopback) · HTTP CAP/metrics `9447` · UDP discovery `9999` · multicast `239.10.10.10:9998` · Vite `5173`.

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
python tools/gen_server_cert_h.py ../../certs/aegis-server.crt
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
bash scripts/test.sh           # mvn test  (408 Java tests, 1 skipped on Windows)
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

### Demo TLS certificate (self-signed, LAB ONLY)
```bash
bash scripts/gen-server-cert.sh   # generates certs/aegis-server.p12 + aegis-truststore.p12 (password: aegis-demo)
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
- Measured metrics (server monotonic p50/p95/p99, timeouts separated); multicast benchmark measured 2026-11-21 (8 subscribers x 200 messages, macOS loopback): **−87.5% publisher writes/datagrams / −97.8% publisher bytes** — application-level counters (hints carry advisory metadata only, excluding the TLS fetch), not a packet capture — `target/lab-report/fanout-report.{json,md}`.
- Measurement evidence is stored in `docs/evidence/`: `verify/` (archived capture: 347 Java tests in 52 XML files; current counts in §2), `benchmark/` (100 clients), `chaos/` (5 presets C01–C05 + runs), `dashboard/` (LIVE screenshots + `web-only-demo-live.png` and metadata for the 100% web-based demo flow), `fresh-install/fresh-1795688539/` (T-30: clone-to-ready 451 s), `simulator/sim150-1795689017/` (150-agent fleet, seed 42), `video/aegis-ebs-demo.mp4` (12-minute presentation video, 720,05 s). Benchmark/chaos/verify sets include runId/commit SHA/measurement machine; the video set has only generation metadata. `scripts/make-demo-video.py` regenerates the video from real evidence.
- **Web-only demo (`scripts/demo-web.sh`):** evidence `docs/evidence/dashboard/web-only-demo-live.{png}` + `web-only-demo-meta.json` — Fleet Start 20 → publish F05 (12 deliveries, ACKs) → Retry F01-A (11 RECEIVED + 1 FAILED with attempt_count=4) → Cancel, all actions performed in the Operator tab.
- **No invented figures** — every reported result comes from an actual run with runId/commit SHA/measurement machine.

## 7. Security (demo)

Self-signed TLS + pinned truststore (no trust-all); server-side scoped RBAC; Argon2id; 64 KiB frame cap; bounded writer queue of 256 + slow-client eviction; requestId idempotency; append-only audit; no secrets in logs; Ed25519-signed multicast hints; per-IP `RATE_LIMITED` on failed logins; admin grant commands executed by the server; filtered Java deserialization (Lessons 6/9). **Limitations:** self-signed certificate (not a public CA), public demo passwords, single-node (no HA). Details: `docs/design/SECURITY.md` (threat model + RBAC matrix + OWASP checklist).

## 8. Documentation

| File | Contents |
|---|---|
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
