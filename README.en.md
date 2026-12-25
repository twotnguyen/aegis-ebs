<div align="center">

# AEGIS-EBS
### Advanced Emergency Governance & Intelligent Signaling

**Emergency Broadcast System for Office Buildings**  
Capstone Project for **CMP180 — Computer Network Programming** · Ho Chi Minh City University of Technology (**HUTECH**)

[![CI](https://github.com/twotnguyen/aegis-ebs/actions/workflows/ci.yml/badge.svg)](https://github.com/twotnguyen/aegis-ebs/actions/workflows/ci.yml)
![Java 24](https://img.shields.io/badge/Java-24%20(Maven%20Reactor)-ED8B00?logo=openjdk&logoColor=white)
![Protocol](https://img.shields.io/badge/Protocol-EBSP%2F2.0%20TLS%20%2B%20Ed25519-0284c7)
![Tests](https://img.shields.io/badge/Automated%20Tests-695%2F695%20PASS-16a34a)
![Hardware](https://img.shields.io/badge/ESP32--S3-12%2F12%20HW%20%2B%20HA%203.63s-7c3aed)
![License](https://img.shields.io/badge/License-MIT-334155)

🌐 [Tiếng Việt](README.md) · **English** (this page) · [English Docs Index](docs/en/README.md) · [Vietnamese Master Guide & 12-min Demo](docs/guides/MASTER-GUIDE-AND-DEMO.md)

[Overview](#1-overview--verified-metrics) · [Visual Showcase](#2-interfaces--real-hardware-showcase) · [CMP180 Rubric](#3-assignment-requirements--7030-grading-rubric) · [Architecture](#4-system-architecture-4-planes--9-network-services) · [Features](#5-core--advanced-features) · [Quickstart](#6-quickstart) · [Security](#7-defense-in-depth-security-tier-2) · [Verification & Evidence](#8-testing--measured-evidence) · [Docs](#10-documentation-map)

</div>

> [!CAUTION]
> **SIMULATION / TRAINING ONLY.** This is an academic prototype built for coursework. It does **not** replace certified fire-alarm panels, evacuation public-address systems, or life-safety warning devices. Every alert carries a `simulation: true` label; do not send fake alerts to people outside the demo.

---

## 1. Overview & Verified Metrics

**AEGIS-EBS** is an on-premise emergency command center (**100% LAN offline**, zero dependency on cloud push or third-party brokers on the primary path) that broadcasts prioritized alerts to hundreds of desktop workstations and physical audio-visual beacons over a **hand-built Java Socket application protocol (EBSP/2.0)** secured by **TLS 1.3 / Internal Root CA**.

The system runs a **Tier-2 (`2A + Hybrid`)** architecture: it defaults to a lightweight **zero-Docker Edge mode** (SQLite WAL + **2-node Active-Standby HA** over Java TLS sockets `:9448`) for smooth 1- or 2-machine demos, while switching seamlessly to **Enterprise Hybrid PostgreSQL 18.3 + HikariCP** (`--db-type postgres`) across the exact same **26-table schema**.

| Metric | Measured & Verified Result | Evidence |
|---|---|---|
| **Automated Test Suite** | **`695 / 695` PASS** (`609` Java · `61` Dashboard · `25` Python · GitHub Actions CI green) | [`verify-2026-12-25.log`](docs/evidence/verify/verify-2026-12-25.log) · PR #23–#24 |
| **Sharded TLS Fan-out** | **`500 / 500` ACK (100%)** · `0` retries · publish `32.79 ms` · DB `p50=428.3 / p99=855.1 ms` | [`tier2-500client-bench.json`](docs/evidence/benchmark/tier2-500client-bench.json) |
| **Active-Standby HA Failover** | **`1.99 s`** (standard) · **`2.39 s`** (mTLS) · **`3.63 s`** (real ESP32-S3) · **`0` lost alerts** | [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **Real ESP32-S3 Hardware** | **`12 / 12` PASS (`H01–H12`)** · `EMERGENCY` `232.4 ms` · `H10` LittleFS power-loss durability | [`ZONE-BEACON.md`](docs/en/ZONE-BEACON.md) |
| **CMP180 Syllabus Coverage** | **`9 / 9` Lessons** (Lessons 1–9) mapped 1-to-1 to Java classes, tests, and live commands | [`COURSE-MAP.md`](docs/report/COURSE-MAP.md) |
| **Web 3D & Desktop Polish** | **`0` Console Errors · `0` Three.js Warnings** · Eco GPU FPS · macOS/Windows JavaFX clients | [`tier2-hybrid-review.md`](docs/reviews/tier2-hybrid-review.md) |

---

## 2. Interfaces & Real Hardware Showcase

| 3D Digital Twin — Floor 5 `CRITICAL` Alert & Live SOS | 3D Digital Twin — Night Sky Dome & `⚡ Eco GPU` |
| :---: | :---: |
| ![3D Digital Twin Floor 5 CRITICAL and SOS](docs/evidence/playbook/mac-06-twin-critical-f05.png) | ![3D Digital Twin Night Eco GPU](docs/evidence/playbook/mac-04-twin-night.png) |
| **Admin Console — 481-Device Search & SHA-256 Audit `VALID`** | **JavaFX `OperatorApp` — 2-Layer Safety Roll-Call (`ACK_RECEIVED` ≠ `ACK_USER`)** |
| ![Admin Console Search and SHA-256 Audit](docs/evidence/playbook/mac-14-tab7-admin-audit.png) | ![Windows JavaFX OperatorApp Roll-Call](docs/evidence/playbook/win-07-operator-rollcall-before-ack.png) |
| **JavaFX `ClientApp` — Multicast Fast Channel, SOS & HA Failover (`192.168.1.7`)** | **ESP32-S3 Zone Beacon Simulator — `CRITICAL` Alert, LEDs & Buzzer** |
| ![Windows JavaFX ClientApp Post-Failover](docs/evidence/playbook/win-12-client-post-failover.png) | ![ESP32-S3 Zone Beacon CRITICAL](docs/evidence/playbook/esp32-04-critical.png) |

> 📖 **Browse all 50 synchronized 4-view screenshots across 10 core steps (Mac 3D · Windows `OperatorApp` & `ClientApp` · ESP32-S3 · HA Failover · CLI/CAP/Audit):** [`docs/guides/VISUAL-DEMO-PLAYBOOK.md`](docs/guides/VISUAL-DEMO-PLAYBOOK.md) *(VI)* · **Interactive ESP32-S3 simulator:** [`docs/hardware/zone-beacon-simulator.html`](docs/hardware/zone-beacon-simulator.html) · **12-minute demo video:** [`docs/evidence/video/aegis-ebs-demo.mp4`](docs/evidence/video/aegis-ebs-demo.mp4).

---

## 3. Assignment Requirements & 70%/30% Grading Rubric

> **Assignment:** *Emergency Broadcast System for an office building.* Build a server that broadcasts emergency alerts to many clients on the network with priority levels, receipt acknowledgement, retries on failure, logging, and authorization for who may publish.  
> **Two-level grading:** Computer Network Programming fundamentals **70%** · Completeness, professionalism, UI/UX, and real-world applicability **30%**.

### 1. Six Core Assignment Requirements

| Requirement | Implementation in AEGIS-EBS | Documentation |
|---|---|---|
| **Multi-client network broadcast** | Sharded `FanoutEngine` (4 workers keyed by `deviceId`) over TLS `:9443` targeting building, floor, or 40 named rooms across JavaFX, 500+ simulator agents, Web 3D Twin, and physical ESP32-S3 | [`ARCHITECTURE.md`](docs/en/ARCHITECTURE.md) |
| **Priority levels** | 4 levels `CRITICAL > EMERGENCY > WARNING > INFO` with anti-starvation scheduling (`MAX_BURST = 8`); measured `CRITICAL` `176.5 ms` bypassing 10,000 queued `INFO` (`10.9 s`) | [`PROTOCOL.md`](docs/en/PROTOCOL.md) |
| **Receipt acknowledgement** | **Separated 2-layer ACK:** `ACK_RECEIVED` (durable flash/SQLite write) ≠ `ACK_USER` (human confirmation), paired with a live unconfirmed **Safety Roll-Call** view | [`TEST-PLAN.md`](docs/en/TEST-PLAN.md) |
| **Retry on failure** | Idempotent backoff `3s / 6s / 12s + jitter` (up to 3 retries → `FAILED`), stable `deliveryId`, deduplication, cancel/expire tombstones, reconnect `SYNC`, and `RecoveryScanner` | [`CHAOS-DESIGN.md`](docs/en/CHAOS-DESIGN.md) |
| **Audit logging** | Append-only `audit_events` committed in the same transaction, linked via a **SHA-256 hash-chain** (`./run verify-audit` catches 1-byte tampering), plus p50/p95/p99 & Prometheus metrics | [`SECURITY.md`](docs/en/SECURITY.md) |
| **Publisher authorization** | **Scoped RBAC** (5 roles, building vs. floor isolation) enforced server-side on every command; server-transacted grant approve/revoke; revocation closes TLS sockets in `3.5 ms` | [`SECURITY.md`](docs/en/SECURITY.md) |

### 2. Grading Rubric Alignment (70% Fundamentals · 30% Polish)

| Axis | Weight | How AEGIS-EBS Delivers |
|---|---:|---|
| **Networking Fundamentals (CMP180)** | **70%** | Covers **Lessons 1–9**: TCP/UDP, binary I/O `readFully()`, multithreading & virtual threads, `InetAddress`, `SSLServerSocket`/`SSLSocket` with custom `4B BE + JSON` framing, multi-client & JEP 290 TLS object serialization, `DatagramSocket` discovery, Ed25519-signed `MulticastSocket` with honest benchmark trade-offs, and loopback **TLS RMI**. |
| **Polish, Realism & Engineering** | **30%** | 4 synchronized endpoints (**Eco GPU Web 3D Twin**, **JavaFX `OperatorApp`**, **JavaFX `ClientApp`**, **real ESP32-S3**); closed-loop `SOS → Escalate → Roll-Call → Update → All-Clear`; **Active-Standby HA** (`1.99 s` / ESP32 `3.63 s`) + **Hybrid PostgreSQL 18.3**; **Internal Root CA + mTLS + `wss://`**; **OWASP Argon2id `19 MiB`**; **OASIS CAP 1.2 XML-DSig**; `695/695` automated tests & `12/12` hardware checks. |

<details>
<summary><b>📚 Detailed Mapping of CMP180 Lessons 1 → 9</b></summary>

<br>

| Lesson | CMP180 Topic | Implementation in AEGIS-EBS | Verification / Demo |
|---|---|---|---|
| **Lesson 1** | Networking foundations, TCP/UDP, Client–Server | 4-plane architecture separating authoritative TCP/TLS from advisory UDP | [`ARCHITECTURE.md`](docs/en/ARCHITECTURE.md) |
| **Lesson 2** | Binary I/O streams (`InputStream`/`OutputStream`) | `FrameCodec` (`4B Big-Endian length` + UTF-8 JSON, `readFully()`, pre-allocation `64 KiB` cap) | `mvn -pl aegis-protocol test` |
| **Lesson 3** | Multithreading (`ExecutorService`, concurrency) | Sharded `FanoutEngine` (4 workers by `deviceId`), virtual threads, bounded 256-item writer queue + slow-client eviction | `tier2-500client-bench.json` |
| **Lesson 4** | Network addressing (`InetAddress`, `NetworkInterface`) | Real LAN NIC selection (filtering VPN/loopback on Windows/macOS), strict `HTTPS` SAN IP/DNS verification | `./run` + `--multicast-if` |
| **Lesson 5** | `Socket` / `ServerSocket` & application protocols | `TlsGateway` (`:9443`), `HaReplicationServer` (`:9448`), hand-written `StatusFeedServer` (`:9444` WS/WSS), `EBSP/2.0` | `./run operator-ui auto` |
| **Lesson 6** | Multi-client servers & object serialization | `SessionRegistry`, `AlertArchive` over **TLS `:9449`** (`ObjectOutputStream` + JEP 290 `ObjectInputFilter`) | `./run archive` |
| **Lesson 7** | `DatagramSocket` / UDP | UDP Discovery `DISCOVER_EBS` (`:9999`) hardened with `nonce` + `serverId` echo inside TLS `SERVER_HELLO` | `./run client DEV-A-F05-B-01 auto` |
| **Lesson 8** | `MulticastSocket` | Single **Scoped `ALERT_HINT`** (`floorNumber`/`zoneCode`, Ed25519-signed) to `239.10.10.10:9998` + apples-to-apples benchmark | `LabMain bench` |
| **Lesson 9** | Java RMI | Read-only `EbsStatsService` over **TLS RMI (`:9446`)**, loopback-only, 3-sided JEP 290 filter, `--rmi-token` & mTLS | `./run rmi` |

*(Full Vietnamese lesson-to-class matrix: [`docs/report/COURSE-MAP.md`](docs/report/COURSE-MAP.md).)*

</details>

---

## 4. System Architecture (4 Planes · 9 Network Services)

```mermaid
flowchart TB
  subgraph P1["1. Command Plane (Operations & Administration)"]
    OP_FX["Desktop JavaFX OperatorApp<br/>(TLS/mTLS :9443 · HTTPS SAN · 3 Tabs)"]
    WEB_UI["Web Command Center + 3D Twin<br/>(Vite :5173 · Eco GPU · 7 Tabs · VI/EN)"]
    BRIDGE["Java WebBridgeServer<br/>(127.0.0.1:9445 · RAM-only Bearer · Loopback TLS)"]
    WEB_UI -->|HTTP Loopback + Origin Check| BRIDGE
  end

  subgraph CORE["3. Core, Active-Standby HA & Hybrid Persistence (Java 24 · Internal Root CA)"]
    GW["TlsGateway :9443 (TLS/mTLS)<br/>EBSP/2.0 (4B BE + UTF-8 JSON ≤ 64 KiB)"]
    RTR["MessageRouter · AuthRateLimiter · ScopedRBAC (8h TTL)"]
    ENG["AlertService · PriorityScheduler · Sharded FanoutEngine (4 workers) · AdminService"]
    HA["Active-Standby HA TLS :9448<br/>VACUUM INTO + haEpoch (1→2→3) + PG Advisory Lock"]
    DB[("Hybrid 26 Tables (001..004)<br/>Edge: SQLite WAL  |  Enterprise: PostgreSQL 18.3 HikariCP<br/>Outbox + SHA-256 Audit Hash-Chain")]
    OBS["WS/WSS :9444 · TLS RMI :9446 (JEP 290) · HTTP CAP XML-DSig/Metrics :9447 · TLS Archive :9449"]
    GW --> RTR --> ENG --> DB
    ENG --> OBS
    HA <--> DB
  end

  subgraph P2["2. Delivery Plane (Alert Endpoints)"]
    CL_FX["Desktop JavaFX ClientApp<br/>(SQLite Inbox · 2-Layer ACK · HA Failover · SOS)"]
    ESP["ESP32-S3 Zone Beacon (Real Hardware)<br/>(Pinned aegis-ca.crt · LittleFS · TFT/LED/Buzzer · HA 3.63 s)"]
    SIM["Java Fleet Simulator<br/>(1–1,000 Agents · 500/500 ACK · Seeded Chaos)"]
  end

  subgraph P4["4. Discovery & Advisory Plane (Untrusted UDP)"]
    UDP["UDP Discovery :9999 (discoverTrusted + SERVER_HELLO nonce)<br/>Scoped Multicast 239.10.10.10:9998 (Ed25519 floor/zone)"]
  end

  OP_FX <-->|TLS/mTLS :9443| GW
  BRIDGE <-->|Loopback TLS :9443| GW
  GW <-->|TLS/mTLS :9443 + 2-Layer ACK| CL_FX
  GW <-->|TLS :9443 (Internal CA) + 2-Layer ACK| ESP
  GW <-->|TLS :9443| SIM
  ENG -.->|Ed25519-signed + scope| UDP
  UDP -.->|Scope filter → TLS SYNC| CL_FX
  UDP -.->|Scope filter → TLS SYNC| ESP
  OBS -->|WS/WSS status/1| WEB_UI
```

### Network Port & Service Map

| Port | Protocol | Default Bind | Role & Security Controls |
|---:|---|---|---|
| **`9443`** | TCP / **TLS 1.3** (opt. **mTLS**) | `0.0.0.0` | **Single authoritative EBSP/2.0 gateway** (Operator, Client, ESP32-S3, Simulator) · `AuthRateLimiter` · `64 KiB` frame cap |
| **`9444`** | TCP / **WS** or **`wss://`** (`--ws-tls`) | `127.0.0.1` (`--lan-status`) | Real-time `status/1` stream for the 3D Digital Twin · strict RFC 6455 `Origin` validation (`403` foreign origin) |
| **`9445`** | HTTP Loopback | `127.0.0.1` | Java `WebBridgeServer` for Web Operator & Admin tabs · `/api/health` (`haRole`/`haEpoch`/`dbDialect`/`wsTls`/`mtlsRequired`/`auditHeadHash`), in-memory Bearer (8h TTL), `POST /api/admin/logout`, `GET /api/admin/audit/verify` · loopback TLS to `:9443` |
| **`9446`** | **TLS RMI** (`rmi+tls://`) | `127.0.0.1` | Read-only `EbsStatsService` (Lesson 9) · 3-sided JEP 290 `ObjectInputFilter` + `--rmi-token` + mTLS |
| **`9447`** | HTTP | `127.0.0.1` | `/healthz` (`status`/`role`/`db`/`haEpoch`), `/metrics` (Prometheus), `/cap/{id}.xml` (**CAP 1.2 XML-DSig**) |
| **`9448`** | TCP / **TLS** (opt. **mTLS**) | `0.0.0.0` (HA) | **Active-Standby HA** replication channel (`VACUUM INTO` snapshot + SHA-256 + `haEpoch` + non-blocking heartbeats) |
| **`9449`** | TCP / **TLS** (opt. **mTLS**) | `127.0.0.1` | Serialized `AlertArchive` (Lesson 6) · `Semaphore(16)` virtual threads + JEP 290 `ObjectInputFilter` |
| **`9999`** | UDP Broadcast | `0.0.0.0` | `DISCOVER_EBS` (Lesson 7) — untrusted address hint; `nonce` + `serverId` must match TLS `SERVER_HELLO` |
| **`9998`** | UDP Multicast (`239.10.10.10`) | LAN NIC (TTL=1) | Ed25519-signed scoped `ALERT_HINT` (`floorNumber`/`zoneCode`, Lesson 8) — out-of-scope hints dropped locally |
| **`5173`** | HTTP (Dev UI) | `localhost` | Vite + Three.js **3D Digital Twin Dashboard** (7 bilingual VI/EN tabs) |

### Project Modules

| Module | Tech Stack & Responsibilities | Tests |
|---|---|---:|
| [`aegis-protocol`](aegis-protocol) | EBSP/2.0: `FrameCodec` (`4B BE + JSON`), DTOs, `Role`/`Priority` enums, immutable validation | **57** |
| [`aegis-core`](aegis-core) | `AckLedger`, `RetryPolicy`, `DedupIndex`, `ScopedRbac`, `TargetResolver`, `PriorityScheduler` | **76** |
| [`aegis-persistence`](aegis-persistence) | Dual `DbDialect` (SQLite WAL + PostgreSQL 18.3 HikariCP, **26 tables** `001..004`), SHA-256 `AuditRepo`, atomic `recordAttemptAndMarkSent`, `RecoveryScanner` *(incl. 5/5 native PG ITs)* | **81** |
| [`aegis-server`](aegis-server) | `TlsGateway`, `MessageRouter` (`<= 50 KiB` frame budget + DB device search/count), 4-shard `FanoutEngine`, `HaReplicationServer`/`HaStandbyAgent` (`haEpoch` + `pg_try_advisory_lock`), `WebBridgeServer`, `StatusFeedServer`, `CapXmlSigner`, TLS RMI, TLS `AlertArchive`, `AuditVerifyMain`, Argon2id `19 MiB` *(incl. 2/2 native PG ITs)* | **199** |
| [`aegis-client`](aegis-client) | JavaFX `OperatorApp` (3 tabs + device search) & `ClientApp` (reusable multi-cycle `PopupActionController`, AWT-free `javax.sound.sampled`, SOS, HA rediscovery), `OperatorCli`, `TlsSupport` (`HTTPS` SAN + mTLS) | **109** |
| [`aegis-simulator`](aegis-simulator) | Headless simulator for `1–1,000` agents + 6 seeded fault-injection scenarios (`clean`, `lossy`, `delayed`, `duplicate`, `flaky`, `mixed`) | **20** |
| [`aegis-network-lab`](aegis-network-lab) | `TrustedDiscovery`, Ed25519 Scoped Multicast, TLS `AlertArchive` (JEP 290), `FanoutBenchmark` (`TCP_SCOPED_FANOUT` vs `MULTICAST_HINT_PLUS_TLS_SYNC`) | **67** |
| [`aegis-dashboard`](aegis-dashboard) | Vite + Three.js **3D Digital Twin** (Eco GPU `0/2/10/30/60` FPS, 40 interactive rooms, Night Sky Dome, 7 tabs incl. Admin Search/Logout/Audit Verify, 100% VI/EN) | **61** |
| [`firmware/zone-beacon`](firmware/zone-beacon) | C++/PlatformIO for **ESP32-S3** (RAM `17.9%`, Flash `20.7%`): pinned `aegis-ca.crt`, strict `SERVER_HELLO` `nonce`/`serverId`, offline UTC sync, LittleFS inbox, fast HA rediscovery, TFT + 3 LEDs + buzzer + ACK/SOS | **12/12 HW** |
| [`scripts/`](scripts) | `demo-web.sh`, `gen-server-cert.sh` (Internal Root CA + mTLS), `ebsp.py`, Python integration suites (`test-task2.py` + `test-admin-bridge.py`) | **25** |

---

## 5. Core & Advanced Features

### 1. Four Priority Levels Mapped to 9 Real-World Building SOPs (VI + EN)

| Priority | Real-World Scenarios (`ServerStore` SOPs) | Workstation (`ClientApp`) & Hardware (`ESP32-S3`) Behavior |
|---|---|---|
| **`CRITICAL`** | Fire / smoke evacuation (`FIRE_EVAC`) | Preempts queue immediately · Red card + popup · Flashing red 3D zone + beacon · Fast red LED + 5-beep/3s siren until `ACK_USER` |
| **`EMERGENCY`** | Gas/hazmat leak (`HAZMAT_LEAK`), Security lockdown (`SECURITY_LOCKDOWN`), Medical emergency (`MEDICAL_HELP`) | High priority · Orange-red card · Flashing red LED + 3-beep/3s alarm *(verified on real ESP32-S3 at `232.4 ms`)* |
| **`WARNING`** | Power outage (`POWER_OUTAGE`), LAN outage (`NET_OUTAGE`), Water leak (`WATER_LEAK`) | Amber card · Yellow LED + 2 slow beeps every 8s without causing panic |
| **`INFO`** | Scheduled maintenance (`PLANNED_MAINT`), **All-Clear (`ALL_CLEAR`)** | Blue card / **green `ALL_CLEAR` screen** (10-min auto-expiry) · Silences siren & dismisses popups · Emits signed **CAP 1.2 `<responseType>AllClear</responseType>`** |

### 2. Closed-Loop Two-Way Incident Lifecycle

1. **Field SOS (`DEVICE_SOS`):** Triggered from `ClientApp` or a 3-second button hold on **ESP32-S3**; server binds verified floor/zone metadata from the TLS session and persists SOS across restarts (30-min window).
2. **One-Click Escalation (`Escalate`):** Operator inspects incoming SOS in `OperatorApp` or Web Command Center and escalates in one click (preventing false alarms).
3. **Live Safety Roll-Call:** Separates `ACK_RECEIVED` (persisted on device) from `ACK_USER` (confirmed by human), pinpointing every unconfirmed room/device.
4. **Revision Update & All-Clear (`UPDATE rev 2` → `ALL_CLEAR`):** Pushes updated guidance without resurrecting stale revisions on `SYNC`, then closes the incident cleanly with the compound All-Clear pattern (ADR-0002).

### 3. Active-Standby HA & Hybrid Persistence

- **Zero-Docker Edge Default:** Two Java nodes (`./run ha-primary` + `./run ha-standby <ip>:9448`) replicate SQLite atomically via `VACUUM INTO` + SHA-256 over TLS. On Primary `kill -9`, Standby promotes with monotonic **`haEpoch` (`1 → 2 → 3`)** (rejecting stale epochs against split-brain), while Windows `ClientApp` and **real ESP32-S3** auto-rediscover and reconnect with **zero lost alerts**.
- **Enterprise Hybrid PostgreSQL 18.3:** Switch with `--db-type postgres` (`./run postgres` or optional `docker-compose.yml`), sharing the exact **26 tables** (`db/pg/001..004`) with distributed **`pg_try_advisory_lock`** leader fencing.

---

## 6. Quickstart

### Prerequisites
- **JDK 24+** (Zulu / Temurin / Homebrew) & **Maven 3.9+**
- **Node.js 20+** & **npm** (for the Web 3D Dashboard)
- *(Optional)* **PostgreSQL 18** or **Docker** (only for Enterprise Hybrid `--db-type postgres`), **PlatformIO** (only when reflashing ESP32-S3).

### Option 1 — Single-Machine Quick Demo (1 Command, Zero Docker)

```bash
# macOS / Linux / Git Bash:
./run

# Windows PowerShell:
.\run.cmd
```

1. Open **`http://localhost:5173`** and wait for the status pill to turn **`LIVE`** (`TRỰC TIẾP`).
2. Switch to the **Operator** tab → sign in with `admin` / `admin-demo-secret`.
3. Click **Start Fleet (20)** → publish **Fire Drill F05** → watch the 3D floor flash red, inspect Roll-Call, trigger **Retry Demo** (3s/6s/12s → `FAILED`), and close with **All-Clear**.
4. Open the **Admin** tab to search across 480 devices, enroll/disable a device, manage grants, and click **Verify Audit Chain (SHA-256)**.
5. Press `Ctrl+C` in the terminal to stop cleanly.

### Option 2 — Two-Machine Physical Demo + ESP32-S3

> 📖 Step-by-step 4-scene defense runbook: [`docs/guides/DEMO-DEFENSE-2MACHINES.md`](docs/guides/DEMO-DEFENSE-2MACHINES.md) (Vietnamese) & [`docs/en/DEMO-3ROLES.md`](docs/en/DEMO-3ROLES.md).

1. **Machine 1 (macOS — Primary Server + 3D Digital Twin):**
   ```bash
   ./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run
   ```
2. **Copy public truststore:** Copy `certs/aegis-truststore.p12` (public Root CA only, no private keys) to the same path on Machine 2.
3. **Machine 2 (Windows Laptop — 2 PowerShell windows):**
   ```powershell
   # Window 1 — Desktop JavaFX Operator & Admin Console:
   .\run.cmd operator-ui auto

   # Window 2 — Desktop JavaFX Workstation Client (Floor 5):
   .\run.cmd client DEV-A-F05-B-01 auto
   ```
4. **Power ESP32-S3 (`DEV-A-F05-A-02`):** Connects over 2.4 GHz Wi-Fi → UDP Discovery → pinned Internal Root CA TLS → `ONLINE`.

### Unified `./run` (`run.cmd`) Command Reference

| Command | Action |
|---|---|
| `./run` | Start Edge Server (SQLite WAL) + WebBridge + Web 3D Dashboard (`:5173`) |
| `./run --ws-tls --require-mtls` | Start hardened mode (`wss://` + mandatory client mTLS certificates) |
| `./run operator-ui auto` | Launch JavaFX Desktop **Operator & Admin Console** (auto-discovers LAN server) |
| `./run client DEV-A-F05-B-01 auto` | Launch JavaFX Desktop **Workstation Client** for a specific device |
| `./run operator publish\|status\|cancel` | 100% Java CLI Operator over TLS `:9443` |
| `./run ha-primary` / `./run ha-standby <ip>:9448` | Launch 2-node **Active-Standby HA** cluster (`:9448` TLS replication) |
| `./run postgres` | Launch **Enterprise Hybrid** mode backed by PostgreSQL + HikariCP |
| `./run verify-audit [--db ...] [--json]` | Verify integrity of the **SHA-256 Audit Hash-Chain** |
| `./run rmi` / `./run archive` | Query **TLS RMI `:9446`** (Lesson 9) & **TLS `AlertArchive` `:9449`** (Lesson 6) |
| `./run --help` | Print full command and environment variable reference |

### Default Demo Accounts *(Lab Only — Auto-seeded with Argon2id `19 MiB`)*

| Username | Password | Role | Scope |
|---|---|---|---|
| `admin` | `admin-demo-secret` | `SYSTEM_ADMIN` | Full access: users, grants, devices, audit verification |
| `secops` | `secops-demo-secret` | `SECURITY_OPERATOR` | Publish/update/cancel across building `AEGIS-BLD-A` |
| `floor7` | `floor7-demo-secret` | `FLOOR_MANAGER` | Restricted to **Floor 7** only (Floor 5 → `FORBIDDEN`) |
| `employee` | `employee-demo-secret` | `EMPLOYEE` | Receive alerts & `ACK_USER` only, cannot publish |
| `DEV-A-F{01..10}-{A..D}-{01..12}` | `device-demo-secret` | `DEVICE` | 480 seeded devices (use `--unique-device-secrets` for per-device keys) |

<details>
<summary><b>🔧 Manual & Advanced Commands (Build, Tests, Internal Root CA, Simulator, Multicast Benchmark, ESP32-S3 Flash)</b></summary>

#### Build & Run Full Automated Test Suite
```bash
bash scripts/dev.sh            # mvn -DskipTests package
bash scripts/test.sh           # run all 609 Java tests
cd aegis-dashboard && npm test && npm run build   # 61 tests + Vite build
```

#### Generate 2-Tier PKI Certificates (Internal Root CA + Node + Client mTLS)
```bash
bash scripts/gen-server-cert.sh certs aegis-demo --force \
  --extra-san ip:192.168.1.9 --extra-san ip:192.168.1.7
bash scripts/gen-server-cert.sh certs aegis-demo --node standby --force \
  --extra-san ip:192.168.1.9 --extra-san ip:192.168.1.7
bash scripts/gen-server-cert.sh certs aegis-demo --client-cert dev01 --force
```

#### Run Load & Chaos Simulator (100–500 Agents)
```bash
mvn -pl aegis-simulator org.codehaus.mojo:exec-maven-plugin:3.2.0:exec \
  -Dexec.executable=java -Dexec.args="-classpath %classpath aegis.simulator.SimulatorMain \
  --agents 150 --scenario mixed --seed 42 --host localhost --port 9443 \
  --device-prefix SIM-DEV --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 --truststore-password aegis-demo --duration 30"
```
*(Pre-enroll `SIM-DEV-*` in `devices` first — see [`docs/en/BUILD.md`](docs/en/BUILD.md).)*

#### Run Multicast Benchmark (Lesson 8)
```bash
mvn -q -pl aegis-network-lab compile exec:java \
  -Dexec.mainClass=aegis.networklab.LabMain \
  -Dexec.args="bench --subscribers 16 --messages 100"
```

#### Flash Real ESP32-S3 Hardware (`firmware/zone-beacon`)
```bash
cd firmware/zone-beacon
cp include/secrets.example.h include/secrets.h        # configure 2.4 GHz Wi-Fi + device ID
python3 tools/gen_server_cert_h.py ../../certs/aegis-ca.crt
pio run -t upload --upload-port /dev/cu.usbmodem5D330671011
```

#### Offline Dataset (`seed_demo.sql` — Separate DB Only)
```bash
bash scripts/initdb.sh demo-offline.db
sqlite3 demo-offline.db < aegis-persistence/src/main/resources/db/seed_demo.sql
sqlite3 demo-offline.db 'PRAGMA foreign_key_check;'
```

</details>

---

## 7. Defense-in-Depth Security (Tier-2)

- **2-Tier PKI (Internal Root CA) & Mutual Verification:** `certs/aegis-ca.crt`/`.p12` signs distinct leaf certificates for Primary, Standby (`EKU=serverAuth,clientAuth`), and clients (`EKU=clientAuth`). Enforces `HTTPS` SAN verification and strict `SERVER_HELLO` `nonce`/`serverId` checks on both Java and ESP32-S3; supports `--require-mtls` and `--ws-tls` (`wss://` with strict `Origin` checks).
- **Credentials & Sessions:** **OWASP Argon2id `19 MiB`** (`19,456 KiB`), optional `--unique-device-secrets` (`chmod 0600`), in-memory Operator Bearer tokens with **8-hour absolute TTL** (`SESSION_TTL_EXPIRED`), and explicit Admin logout revocation.
- **Audit Integrity & Open Standards:** Length-prefixed **SHA-256 Audit Hash-Chain** (`004_audit_hash_chain.sql`) verified via `./run verify-audit` and Admin UI; **OASIS CAP 1.2 XML** signed with **W3C Enveloped XML-DSig (`RSA-SHA256`)** passing `CAP-v1.2.xsd`.
- **Transport & Deserialization Hardening:** `AuthRateLimiter` on both `:9443` and HA `:9448`; `64 KiB` wire frame cap; bounded 256-entry writer queue + slow-client eviction; **Ed25519** signed multicast hints; **JEP 290 `ObjectInputFilter`** protecting both **TLS RMI (`:9446`)** and **TLS `AlertArchive` (`:9449`)**.

> [!NOTE]
> **Honest Scope & Limitations:** Uses a self-managed lab Internal Root CA (no public CA/OCSP), includes default lab demo credentials, and external WORM/S3 `headHash` anchoring is left as a production deployment step. Full threat model: [`docs/en/SECURITY.md`](docs/en/SECURITY.md) & [`docs/adr/0003-tier2-ha-hybrid-trust-audit.md`](docs/adr/0003-tier2-ha-hybrid-trust-audit.md).

---

## 8. Testing & Measured Evidence

> All numbers below are measured from real runs archived with `runId`, commit SHA, and machine specs under [`docs/evidence/`](docs/evidence/).

| Verification Suite | Measured Result | Artifact |
|---|---|---|
| **Full Automated Suite (`main`, PR #23–#24)** | **`695 / 695` PASS** (`609` Java + `61` Dashboard + `25` Python; `663` baseline + `32` regression tests in PR #23–#24) | [`verify-2026-12-25.log`](docs/evidence/verify/verify-2026-12-25.log) · GitHub CI |
| **500-Client Sharded TLS Benchmark** | `500/500` ACK (`100%`), `0` retries, publish `32.79 ms`, DB `p50=428.30 / p95=828.97 / p99=855.13 ms`, `1,003/1,003 VALID` audit chain | [`tier2-500client-bench.json`](docs/evidence/benchmark/tier2-500client-bench.json) |
| **Active-Standby HA Failover (`kill -9`)** | 2-process: **`1.99 s`** (std) · **`2.39 s`** (mTLS) · Real ESP32-S3: **`3.63 s`** (`282 ms` Standby TLS, `14/14 VALID`) · Cross-machine Mac→Win: `9.998 s` (`402/402 VALID`), `0` lost alerts | [`smoke-2026-12-25.log`](docs/evidence/verify/smoke-2026-12-25.log) · [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **Real ESP32-S3 Hardware (`H01–H12`)** | **`12/12` PASS**: `EMERGENCY` `232.4 ms`, `Auto-Expiry` 15s TTL → `ACK_CANCEL` `200.5 ms`, `H10` offline hard-reset loaded 15 LittleFS alerts in `3.26 s` before Wi-Fi | [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) |
| **`CRITICAL` Preemption & `SYNC`** | E1: `CRITICAL` **`176.5 ms`** ahead of 10,000 `INFO` (`10.9 s`); E5: Reconnect `SYNC` **`0.27 s`**; Grant revocation TLS close **`3.5 ms`** | [`cdc4c40107b1.json`](docs/evidence/core/cdc4c40107b1.json) |
| **Multicast + TLS SYNC Trade-off** | 16 subs × 100 msgs × 512 B on `239.10.10.10`: **Scoped 10%** (`500` frames / `163,901 B`) saves **`−84.8%` frames / `−85.5%` bytes** vs unscoped Full 100% pull (`3,300` frames / `1,134,238 B`), while adding `+150.0%` frames / `+59.5%` bytes vs same-scope `TCP_SCOPED_FANOUT` (`200` frames / `102,762 B`) — transparently confirming multicast as an advisory wake-up aid | [`fanout-tier2-scoped10.json`](docs/evidence/benchmark/fanout-tier2-scoped10.json) · [`fanout-tier2-full100.json`](docs/evidence/benchmark/fanout-tier2-full100.json) |
| **Peer Review & Evaluation Council** | Independent Tier-2 peer review **`PASS`** (`0` open findings) · Blind council unanimous **`10.00 / 10.00`** (`7.00` Networking + `3.00` Polish) | [`tier2-hybrid-review.md`](docs/reviews/tier2-hybrid-review.md) · [`final-council-verdict.md`](docs/reviews/final-council-verdict.md) |

---

## 9. Directory Structure

```text
aegis-ebs/
├── pom.xml                        # Maven multi-module reactor (7 Java modules)
├── run  /  run.cmd                # Unified launcher (macOS / Linux / Windows)
├── docker-compose.yml             # Optional PostgreSQL 18 for Enterprise Hybrid mode
├── aegis-protocol/                # EBSP/2.0 protocol: framing, DTOs, validation
├── aegis-core/                    # Domain core: ACK, Retry, Dedup, RBAC, PriorityScheduler
├── aegis-persistence/             # Hybrid SQLite WAL + PostgreSQL 18.3 (26 tables, Audit Hash-Chain)
├── aegis-server/                  # TLS Gateway, Sharded Fanout, Active-Standby HA, WebBridge, CAP, RMI
├── aegis-client/                  # JavaFX Desktop OperatorApp & ClientApp + OperatorCli
├── aegis-simulator/               # Fleet simulator 1–1,000 agents + Chaos fault injection
├── aegis-network-lab/             # UDP Discovery, Scoped Ed25519 Multicast, TLS AlertArchive, Benchmark
├── aegis-dashboard/               # Vite + Three.js 3D Digital Twin (Eco GPU, 7 Tabs, VI/EN)
├── firmware/                      # zone-beacon (real ESP32-S3) + hw-test (bring-up suite)
├── scripts/                       # dev.sh, test.sh, gen-server-cert.sh, demo-web.sh, ebsp.py
├── docs/                          # Design, reports, slides, hardware guides, evidence (VI & EN)
└── .github/workflows/ci.yml       # GitHub Actions CI (Java 24 + PostgreSQL + Dashboard + Python)
```

---

## 10. Documentation Map

| Category | Key Documents | Summary |
|---|---|---|
| **Getting Started & Demos** | [`VISUAL-DEMO-PLAYBOOK.md`](docs/guides/VISUAL-DEMO-PLAYBOOK.md) · [`docs/en/BUILD.md`](docs/en/BUILD.md) · [`docs/en/USER-GUIDE.md`](docs/en/USER-GUIDE.md) · [`docs/en/DEMO-3ROLES.md`](docs/en/DEMO-3ROLES.md) · [`MASTER-GUIDE-AND-DEMO.md`](docs/guides/MASTER-GUIDE-AND-DEMO.md) | Visual step-by-step playbook (50 real screenshots in synchronized 4-view grids across 10 core steps, VI), reproducible build (< 30 min), operations guide, 3-role & 2-machine defense demos |
| **Reports & Defense** | [`docs/en/BAO-CAO-SUMMARY.md`](docs/en/BAO-CAO-SUMMARY.md) · [`docs/en/SLIDES.md`](docs/en/SLIDES.md) · [`docs/en/DEFENSE-QA.md`](docs/en/DEFENSE-QA.md) · [`PRESENTATION-BRIEF.md`](docs/report/PRESENTATION-BRIEF.md) | Report summary, 12-min defense deck, 29 source-grounded defense Q&As |
| **Architecture & Security** | [`docs/en/ARCHITECTURE.md`](docs/en/ARCHITECTURE.md) · [`docs/en/PROTOCOL.md`](docs/en/PROTOCOL.md) · [`docs/en/ERD.md`](docs/en/ERD.md) · [`docs/en/SECURITY.md`](docs/en/SECURITY.md) · [`GLOSSARY.md`](GLOSSARY.md) · [`docs/adr/`](docs/adr/) | 4-plane architecture, EBSP/2.0 wire spec, 26-table ERD, threat model, ADRs |
| **ESP32-S3 Hardware** | [`docs/en/ZONE-BEACON.md`](docs/en/ZONE-BEACON.md) · [`docs/hardware/parts/`](docs/hardware/parts/INDEX.md) · [`2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md) | BOM, pinout, interactive breadboard guide, `12/12` + `3.63 s` HA hardware evidence |
| **Testing & Process** | [`docs/en/TEST-PLAN.md`](docs/en/TEST-PLAN.md) · [`docs/evidence/`](docs/evidence/) · [`docs/reviews/`](docs/reviews/) · [`Agents.md`](Agents.md) | 30 acceptance tests, 16 chaos scenarios (`C01–C16`), benchmarks, peer reviews |

---

## 11. Academic Info & License

- **Course:** CMP180 — Computer Network Programming · Ho Chi Minh City University of Technology (**HUTECH**) · Academic Year **2025–2026**
- **Advisor:** M.Sc. Nguyễn Văn Cẩn
- **Team:** Nguyễn Ngọc Tình · Bùi Thanh Long Ẩn · Nguyễn Hoàng Tùng · Võ Thành Đông
- **License:** Author-written source code and documentation are released under the **[MIT License](LICENSE)**. *Exceptions:* [`docs/course/`](docs/course/README.md) belongs to the university/textbook authors, and vendor part photos in `docs/hardware/parts/hinh-anh/` belong to their respective sellers.
