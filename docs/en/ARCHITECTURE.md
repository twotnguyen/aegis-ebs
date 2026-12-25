Language: English | Vietnamese original: docs/design/ARCHITECTURE.md

# AEGIS-EBS System Architecture

**Document type:** Software Architecture Description — CMP180 capstone project.

**Status:** This document describes the design approved in the blueprint and maps it to the repository's current source code. The system serves academic research, simulation and training (**SIMULATION / TRAINING**); it does not replace fire alarm, evacuation or life-safety warning systems.

**Primary sources:**

- `docs/plan/AEGIS_MASTER_BLUEPRINT.md` — §5 (state machines and invariants), §6 (physical / logical / deployment architecture), §7 (EBSP/2.0 protocol), §8 (data architecture).
- Source code of the modules: `aegis-protocol`, `aegis-core`, `aegis-persistence`, `aegis-server`, `aegis-client`, `aegis-network-lab`, `aegis-simulator`, `aegis-dashboard`.
- Unified 26-table schema across two dialects: SQLite WAL (`aegis-persistence/src/main/resources/db/001..004`, including `004_audit_hash_chain.sql`) and PostgreSQL (`aegis-persistence/src/main/resources/db/pg/001..004`) — **exact 26 tables preserved**, specified in [`docs/design/ERD.md`](../design/ERD.md) and [`docs/adr/0003-tier2-ha-hybrid-trust-audit.md`](../adr/0003-tier2-ha-hybrid-trust-audit.md).
- Related documents: [`docs/design/PROTOCOL.md`](PROTOCOL.md) (EBSP/2.0 wire contract), `aegis-dashboard/docs/status-contract.md` (status feed contract `status/1`).

---

## 1. Overview and architectural principles

AEGIS-EBS is a platform combining **incident command + reliable alert distribution + digital twin + an observable network fault lab**, built as a Java **modular monolith**. The CMP180 assessment focus is **self-building an application-layer protocol over TCP/UDP** (Socket/ServerSocket, DatagramSocket, MulticastSocket); the system does not use cloud push or a message broker as its primary transport.

Cross-cutting architectural principles:

1. **Separation of four planes:** command, delivery, persistence–observability, discovery–experiment (§2). Each plane has its own responsibility, trust boundary and protection mechanisms.
2. **Tier-2 2A + Hybrid architecture (Edge default + optional Enterprise HA):** runs out-of-the-box with zero Docker on **SQLite WAL**, supports **2-node Active-Standby HA** over a custom Java TLS Socket replication protocol on `:9448` (`HaReplicationServer` / `HaStandbyAgent`, atomic `VACUUM INTO` snapshots, live `kill -9` failover measured at **1.99 s** standard / **2.39 s** under `--require-mtls` / **9.998 s** cross-machine Mac→Win; on physical ESP32-S3 hardware Standby promoted in **2,910.4 ms**, ESP32 reached `ONLINE` in **3,630.7 ms**, `SYNC_RESULT` in **3,834.2 ms**), hardened against split-brain via **monotonic persisted `haEpoch`** (`1 -> 2 -> 3`, stored in `HA_PROMOTED` audit payload `{epoch, previousPrimary, recoveredDeliveries}`, carried on `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT`, exposed on `/healthz` and `/api/health`, stale-epoch heartbeat/auth rejected) and **Shared-PostgreSQL leader fencing** (`pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` on a dedicated keeper `Connection` with `tcpKeepAlive=true`); and optionally switches to **PostgreSQL 17/18 + HikariCP** (`--db-type postgres`, exact 26-table parity `db/001..004` == `db/pg/001..004`, optional `docker-compose.yml`).
3. **Durable-first (transactional outbox) & SHA-256 Audit Hash-Chain:** every alert / target / delivery state must be committed (`SQLite WAL` or `PostgreSQL`) **before** network dispatch; `deliveries` is the durable outbox (§6). Every `audit_events` row is linked in a tamper-evident **SHA-256 hash-chain** (`004_audit_hash_chain.sql`, length-prefixed encoding `<len>:<val>;` / `null;`, `UNIQUE idx_audit_events_seq_no`) verifiable via `./run verify-audit`.
4. **TCP/TLS anchored by an Internal Root CA is the only authenticated channel.** `scripts/gen-server-cert.sh` issues an **Internal Root CA** (`aegis-ca.p12`/`.crt`) signing Primary/Standby certs (`eku=serverAuth,clientAuth`, `CN=AEGIS-BLD-A`) and mTLS client certs (`eku=clientAuth`); all Java clients use `TlsSupport.createVerifiedSocket` (`HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId`), `LoopbackEbspClient` also enables `HTTPS` endpoint identification on loopback TLS sockets, and ESP32-S3 firmware (`ebsp_client.cpp`, pinned to `certs/aegis-ca.crt`) strictly enforces non-null string `SERVER_HELLO` `nonce`/`serverId` validation (removed `!isNull()` bypasses, rejecting with `LinkResult::BadCert`). Supports optional `--ws-tls` (`wss://`) and `--require-mtls`. UDP discovery and multicast hints remain **untrusted** advisories.
5. **Bounded resources at every layer:** 64 KiB max frame, 256-element writer queue per session, bounded thread pools, short DB transactions, limited retention — no unbounded memory allocation from malformed data.
6. **Immutable shared contracts:** `aegis-protocol` (EBSP/2.0) and the 26-table schema are common ground for every module; changing the wire contract requires a version bump, changing the schema requires an additive migration.

### 1.1 Current module map

Blueprint §6.3 proposes a reference package tree; the repository merges several proposed modules into `aegis-core` (pure logic) and `aegis-server` (application services), and implements the dashboard as a web + Three.js application instead of pure JavaFX:

| Module | Technology | Main responsibility |
|---|---|---|
| `aegis-protocol` | Java, Jackson | EBSP/2.0 wire contract: `FrameCodec`, `Envelope`, `MessageType`, `Priority`, `Role`; length-prefix framing, validation. |
| `aegis-core` | Java (pure, no I/O) | Logic shared by server/client: `ScopedRBAC`, `TargetResolver`, `PriorityScheduler`, `RetryPolicy`, `DedupIndex`, `AckLedger`, `Grants`. |
| `aegis-persistence` | Java, sqlite-jdbc, PostgreSQL JDBC, HikariCP | `Db` (Hybrid: SQLite WAL default + optional PostgreSQL HikariCP), `MigrationRunner` (`001..004` + `db/pg/001..004`, exact 26 tables), `AuditRepo` (length-prefixed SHA-256 hash-chain + `verifyChain()`), atomic `DeliveryRepo.recordAttemptAndMarkSent`, `TransactionalPublisher`, `RecoveryScanner`, `DeliveryEnqueuer`. |
| `aegis-server` | Java, SLF4J/Logback, Argon2-jvm (19 MiB) | TLS gateway (optional `--require-mtls`), `MessageRouter` (`ADMIN_QUERY(DEVICES)` `<= 50 KiB` wire budget + DB `totalCount`/`query`/`floorNumber`), `ClientSession` (8h operator absolute TTL, `SESSION_TTL_EXPIRED` audit), `SessionRegistry` (`closeDevice`/`closeUser`), `BoundedWriterQueue`, **Sharded `FanoutEngine`** (4 workers keyed by `deviceId`), `HaReplicationServer` (`:9448`) & `HaStandbyAgent` (Active-Standby HA with monotonic persisted `haEpoch` + PostgreSQL `pg_try_advisory_lock` leader fencing), `AegisServer.isVirtualOrIgnoredInterface` (filters `br-`/`veth`/`virbr`/`podman`/`cni`/`flannel` plus `utun`/`bridge`/`vmnet`/`docker`/`virtual`), `AuthService`/`RbacService`, `AlertService`, `IncidentService`, `SyncService`, `AuditService` + `AuditVerifyMain` (`-h`/`--help`), `MetricsRegistry`, `StatusFeedServer` (`ws://` / `--ws-tls` `wss://`, strict Origin), `WebBridgeServer` (`:9445`, no Python bridge at runtime, in-memory Operator/Admin Bearer tokens, `POST /api/admin/logout`, `GET /api/admin/audit/verify`, `LoopbackEbspClient` with `HTTPS` endpoint ID, `/api/health`), `JavaFleetManager`, `HttpApiServer` + `CapXml` (W3C Enveloped CAP 1.2 XML-DSig, Prometheus), `EbsStatsServer` + `RmiStatsMain` (TLS RMI `:9446` + JEP 290 server/registry/client + `--rmi-token`/mTLS + `-h`/`--help`), `AlertArchiveMain` (TLS `:9449`, supports `--client-keystore`/`--client-keypass` + `-h`/`--help`). |
| `aegis-client` | Java, JavaFX, sqlite-jdbc | `AlertClientEngine` (headless engine + SOS + HA failover reconnect), `InboxStore`, `ClientApp` (`PopupActionController` multi-cycle popup `ACK_USER`, AWT-free `javax.sound.sampled` audio, dedicated SOS status row, HA reconnect), `OperatorSession` & `OperatorApp` (3 tabs + server-side device search + `150/N` truncation notice), `OperatorCli`, `TlsSupport` (`createVerifiedSocket` enforcing `HTTPS` SAN + optional mTLS keystore + mandatory `SERVER_HELLO` `nonce`/`serverId`), `MulticastWakeup`. |
| `aegis-simulator` | Java | Large headless device fleet (measured **500-client** benchmark: 500/500 ACK, 0 retries; accepts 1–1000) + fault injection, running in explicit simulation mode. |
| `aegis-network-lab` | Java | UDP discovery (`DiscoveryServer`/`DiscoveryClient.discoverTrusted()`), scoped multicast/unicast hints + `MULTICAST_HINT_PLUS_TLS_SYNC` benchmark honestly compared against both same-scope `TCP_SCOPED_FANOUT` and unscoped `full100`, TLS lab, `HintSigner` (scoped Ed25519), `AlertArchive` (Lesson 6, TLS `:9449`, bounded virtual threads + JEP 290; forces loopback-only + `setNeedClientAuth(true)` under `--require-mtls` + `--lan-status`). |
| `aegis-dashboard` | Node, Vite 8.3.8, Three.js | 3D web digital twin (**7 tabs**: Twin · Incidents · Chaos · Reports · Funnel · Operator · Admin; **Eco GPU Mode** adaptive 0/2/10/30/60 FPS & `pixelRatio ≤ 1.5`, **Night Sky Dome**, active-alert flash + beacons, 40-room tooltips, click-to-target) & Command Center v2 (in-memory Operator/Admin Bearer tokens, Admin 480-device search/floor filter + explicit Logout + Audit Hash-Chain verify UI, `#admin-audit-action` including `HA_PROMOTED`, `RECOVERY`, `SESSION_TTL_EXPIRED`, HA/DB/mTLS badges, **`0` console errors / `0` Three.js warnings**), 100% VI/EN (**`61/61` tests PASS**); not a second backend. |

Maven dependency relations: `protocol ← core ← {persistence, server, client, simulator}`; `server ← {protocol, core, persistence}`; `network-lab ← protocol`; `{server, client} ← network-lab` (discovery, multicast, hint signatures). The dashboard is independent (Node), communicating only via WebSocket `status/1`.

---

## 2. Four-plane model (blueprint §6.1)

### 2.1 Command plane

Responsible for **authorized control and administration**: operator login, identity and scope verification, incident creation / transition, alert creation / publish / update / cancel, Safety Roll-Call (`ALERT_STATUS`), SOP template loading (`TEMPLATE_LIST`), and all administrative operations (`ADMIN_GRANT_*`, `ADMIN_QUERY`, `ADMIN_DEVICE_ENROLL`, `ADMIN_DEVICE_TOGGLE`, `ADMIN_USER_TOGGLE`). Every command travels solely over EBSP/2.0 on TLS `:9443` (ADR 0001) from both JavaFX `OperatorApp` and Web Command Center (via the built-in Java `WebBridgeServer :9445`) and is answered with `COMMAND_RESULT` carrying a typed error code.

Implementation: `AuthService` + `RbacService` (server) call `ScopedRBAC` (core); `IncidentService` manages the incident lifecycle; `AlertService` coordinates publish/update/cancel through `TransactionalPublisher`; `AdminService` handles grant/enroll/toggle actions. **RBAC is enforced before alert services run**; the target scope is derived from the DB (`TargetResolver`), never from client-supplied role/floor metadata. Out-of-scope or unauthorized commands are denied with `FORBIDDEN` and audited; disabling a user or device invokes `SessionRegistry.closeUser()` / `closeDevice()` to terminate active TLS sockets immediately.

### 2.2 Delivery plane

Responsible for **reliable delivery** to authenticated device sessions: session management (`SessionRegistry`), priority fanout (`FanoutEngine` + `PriorityScheduler`), bounded per-session writer queue (`BoundedWriterQueue`), backoff retry (`RetryPolicy`), ACK intake and resync after reconnect (`SyncService`). Each target device has exactly one `deliveries` record for each `(alertId, revision, deviceId)` tuple; each transport attempt uses a new `messageId` but keeps the same logical `deliveryId`.

### 2.3 Persistence & Observability plane

Responsible for the **durable source of truth and measurement**: SQLite WAL (26 tables), atomic publish (`TransactionalPublisher`), crash recovery (`RecoveryScanner`), append-only audit (`AuditService`), incident event log (`incident_events`) for read-only replay, metrics (`MetricsRegistry`) and the bridge to the dashboard status feed (`StatusNotifier` → `StatusFeedService`, WebSocket `status/1`). SQLite's single-writer bottleneck is acknowledged and mitigated with short transactions, `busy_timeout` and a bounded worker pool (§5.5).

### 2.4 Discovery & Experiment plane

Responsible for **server discovery and controlled network experimentation** on the isolated demo LAN: UDP `DISCOVER_EBS` on port 9999 (nonce, protocolVersion, clientType; response contains serverId, host, tlsPort, nonce echo) and multicast `ALERT_HINT` to group `239.10.10.10:9998` (administratively-scoped group). The server enables both by default (`ServerMain`; disable with `--no-multicast`/`--no-discovery`) and sends exactly one hint per publish/update. Both are **untrusted**: hints are Ed25519-signed and only trigger `SYNC_REQUEST` over TLS; the client always verifies server identity via the truststore before authenticating. The chaos lab (drop/delay ACK, duplicate, forced disconnect, reorder at the simulated message layer, server restart) runs through the simulator and gateway adapters, with seeds for deterministic reproduction.

### 2.5 Combined four-plane diagram

```mermaid
flowchart TB
  subgraph CP["Command plane"]
    OP["Operator JavaFX / command UI"]
    AUTH["AuthService + RbacService + ScopedRBAC"]
    INC["IncidentService — incident lifecycle"]
    ALS["AlertService — create / publish / update / cancel"]
    OP -->|"AUTH_OPERATOR, INCIDENT_*, ALERT_*"| AUTH
    AUTH --> INC
    AUTH --> ALS
  end

  subgraph DP["Delivery plane"]
    REG["SessionRegistry — TLS sessions + heartbeat"]
    FAN["FanoutEngine + PriorityScheduler"]
    BQ["BoundedWriterQueue per session — 256"]
    RET["RetryPolicy + ScheduledExecutorService timers"]
    RET --> FAN
    FAN --> BQ
  end

  subgraph PO["Persistence & Observability plane"]
    TP["TransactionalPublisher — BEGIN IMMEDIATE … COMMIT"]
    DBX["SQLite WAL — 26 tables"]
    REC["RecoveryScanner — rebuild history after crash"]
    AUD["AuditService + incident_events"]
    MET["MetricsRegistry + StatusFeedService"]
    TP --> DBX
    REC --> DBX
    AUD --> DBX
    MET --> DBX
  end

  subgraph DE["Discovery & Experiment plane — untrusted"]
    UDP["UDP DISCOVER_EBS :9999"]
    MC["Multicast ALERT_HINT 239.10.10.10:9998"]
    CHAOS["Chaos lab + aegis-simulator — seeded fault injection"]
  end

  DEV["Floor agents / device clients / simulator"]
  DASH["Web dashboard + Three.js"]

  ALS --> TP
  TP -->|"DeliveryEnqueuer — ONLY after COMMIT"| FAN
  REG --> FAN
  BQ -->|"ALERT_PUSH / CANCEL_PUSH — EBSP TLS :9443"| DEV
  DEV -->|"ACK_RECEIVED / ACK_USER / HEARTBEAT / SYNC_REQUEST"| REG
  REC -->|"recoverEnqueue at startup"| FAN
  FAN --> MET
  MET -->|"WebSocket status/1 :9444"| DASH
  UDP -.->|"server hint — must be re-verified over TLS"| DEV
  MC -.->|"advisory hint — triggers SYNC_REQUEST"| DEV
  CHAOS -.->|"drop / delay / disconnect / reorder"| DP
```

---

## 3. Deployment model (blueprint §6.2)

### 3.1 Deployment diagram

```mermaid
flowchart LR
  subgraph LAN["Isolated demo LAN — SIMULATION / TRAINING"]
    OPJ["Operator JavaFX<br/>(command center)"]
    FA["Floor agents xN<br/>(device client)"]
    SIM["aegis-simulator<br/>100–500 headless agents"]
    DASH["Web dashboard + Three.js<br/>(Vite dev :5173)"]
    SRV["Java AEGIS Server<br/>EBSP/2.0 gateway"]
    DBF["SQLite WAL<br/>aegis.db — 26 tables"]
    OPJ -->|"EBSP/2.0 — TLS :9443"| SRV
    FA -->|"EBSP/2.0 — TLS :9443"| SRV
    SIM -->|"EBSP/2.0 — TLS :9443<br/>simulation credential"| SRV
    DASH -->|"WebSocket status/1 :9444"| SRV
    SRV -->|"JDBC — WAL, foreign_keys=ON"| DBF
    FA -.->|"UDP :9999 — DISCOVER_EBS"| SRV
    SRV -.->|"Multicast 239.10.10.10:9998 — ALERT_HINT"| FA
    SRV -.->|"Multicast — ALERT_HINT"| SIM
  end
```

### 3.2 Port and channel table

| Port | Transport | Purpose | Trust level |
|---|---|---|---|
| 9443 | TCP + TLS 1.3/1.2 | EBSP/2.0: handshake (`HELLO`/`SERVER_HELLO` `nonce`+`serverId`), operator/admin commands, `ALERT_PUSH`/`CANCEL_PUSH`, ACK, SYNC, HEARTBEAT, `DEVICE_SOS` | **Internal Root CA** (`aegis-truststore.p12`, `HTTPS` SAN) + OWASP Argon2id 19 MiB; optional `--require-mtls`; sole primary channel |
| 9444 | TCP + WebSocket (`ws://` or `--ws-tls` `wss://`) | `status/1` feed for dashboard: `STATUS_SNAPSHOT` / `STATUS_DELTA` | Read-only, loopback default (`--lan-status` for LAN); strict lowercase `Origin` check (`403` on blank `Origin:`, dev defaults only when `--bridge-origins` unset) |
| 9445 | TCP + HTTP (loopback) | Built-in Java **`WebBridgeServer`** (`aegis-server`, **no Python bridge at runtime**): in-memory **Operator & Admin Bearer** (`POST /api/operator/login`, `POST /api/admin/logout`), `GET /api/admin/devices?onlyEnabled=&query=&floorNumber=&limit=`, `GET /api/admin/audit/verify`, `/api/health` (`ok`, `mode`, `tlsPort`, `tlsOpen`, `bridgePort`, `fleetCount`, `haRole`, `haEpoch`, `dbDialect`, `wsTls`, `mtlsRequired`, `auditHeadHash?`), forwards over pinned loopback TLS `:9443` (`LoopbackEbspClient` with `HTTPS` endpoint identification + mTLS-ready) | Loopback `127.0.0.1` only; strict `Origin`; auth/RBAC enforced on TLS `:9443` |
| 9446 | TCP + **TLS**, Java RMI (loopback) | Read-only `EbsStatsService` / `EbsStatsServer` (`rmi+tls://127.0.0.1:9446/EbsStats`) — Lesson 9 (`RmiStatsMain` supports `-h`/`--help`) | `127.0.0.1` only; **TLS required**, JEP 290 `ObjectInputFilter` on **server + registry + client**, optional `--rmi-token` and `--require-mtls` (`--client-keystore`) |
| 9447 | TCP + HTTP | `/cap/active` (Atom), `/cap/{id}.xml` (CAP 1.2 signed with **W3C Enveloped XML-DSig RSA-SHA256**), `/metrics` (Prometheus), `/healthz` (`status`, `role`, `db`, `haEpoch?`, `lastSyncAt?`) | Read-only, loopback default (`--lan-status` for LAN); GET/HEAD |
| **9448** | **TCP + TLS** | **Active-Standby HA replication** (`HaReplicationServer` ↔ `HaStandbyAgent`): `HA_AUTH`/`HA_AUTH_OK` + `VACUUM INTO` snapshots (`HA_SNAPSHOT`) + `HA_HEARTBEAT` carrying **monotonic persisted `haEpoch`** (`1 -> 2 -> 3`) | Internal Root CA + `HA_AUTH` secret + `AuthRateLimiter` + `MAX_HA_CONNECTIONS=8` + stale-epoch heartbeat/auth rejection + PostgreSQL `pg_try_advisory_lock` leader fencing + optional `--require-mtls`; enabled when `--ha-role primary` |
| **9449** | **TCP + TLS** | **TLS `AlertArchive`** (Lesson 6, `ObjectOutputStream`/`ObjectInputStream`, fetched via `./run archive`; `AlertArchiveMain` supports `-h`/`--help` and `--client-keystore`/`--client-keypass` / `AEGIS_CLIENT_KEYSTORE`/`PASS`) | Loopback default (`--lan-status` for LAN); **under `--require-mtls` (+ `--lan-status`), forces loopback-only bind + `setNeedClientAuth(true)`**; pinned TLS + bounded virtual threads (`Semaphore(16)`, 10 s timeout) + JEP 290 `ObjectInputFilter` |
| 9999 | UDP | `DISCOVER_EBS` / discovery response (`serverId`, `host`, `tlsPort`, `nonce` echo) | Untrusted; client verifies over TLS (`HTTPS` SAN + `CN==serverId` + `SERVER_HELLO` `nonce`) |
| 9998 | UDP multicast, group `239.10.10.10` (TTL 1) | `ALERT_HINT {alertId, revision, serverId, issuedAt, sig, floorNumber?, zoneCode?}` | Untrusted; scoped Ed25519 signature; out-of-scope dropped before SYNC (**`scoped10` saves −84.8% frames / −85.5% bytes vs unscoped `full100` pull, but adds +150.0% frames / +59.5% bytes vs same-scope `TCP_SCOPED_FANOUT`; `full100` adds +106.3% frames / +38.0% bytes vs `TCP_FANOUT`; hint-only datagram layer on `en0` saves −87.5% packets / −97.8% bytes**) |
| 5173 | TCP + HTTP | Dashboard Vite dev server (**7 tabs**: Twin · Incidents · Chaos · Reports · Funnel · Operator · Admin; Eco GPU, Night Sky Dome, 100% VI/EN) | Not a business channel |

Default server configuration (`ServerConfig`): `tlsPort=9443`, `wsPort=9444`, `bridgePort=9445`, `rmiPort=9446`, `httpPort=9447`, `haPort=9448` (`--ha-role primary`), `archivePort=9449` (`ServerMain`), `buildingId="AEGIS-BLD-A"`, max 512 TLS connections, 10 s pre-auth timeout, 10 s heartbeat / 3 misses suspect, **8h Operator absolute session TTL** (`--operator-ttl-ms 28800000`), 3 s base retry / max 3 retries, 256 writer queue, **Sharded `FanoutEngine` 4 workers** (`--fanout-workers 4`), 500 ms status batching, **OWASP Argon2id 19 MiB** (`iterations=2, memory=19456 KiB, parallelism=1`), `haFailoverMs=4000`, `dbDialect=SQLITE` (optional `--db-type postgres --pg-url ... --pg-pool-size 16`).

### 3.3 Deployment notes

- **Dual storage modes & Split-Brain-Hardened Active-Standby HA (2A + Hybrid):** Edge default (`./run` / `.\run.cmd`) runs zero-Docker on SQLite WAL (`aegis.db`) with optional 2-node Active-Standby HA (`./run ha-primary` + `./run ha-standby`, live `kill -9` failover **1.99 s** standard / **2.39 s** under `--require-mtls` / **9.998 s** cross-machine Mac→Win, 0 lost alerts, valid hash-chain continuity). **Monotonic persisted `haEpoch`** (`1 -> 2 -> 3`, persisted in `HA_PROMOTED` audit payload `{epoch, previousPrimary, recoveredDeliveries}`, carried on `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT`, exposed on `/healthz` and `/api/health`) rejects stale-epoch heartbeats/auth so a returning old Primary cannot hijack an active cluster (`5/5` `HaActiveStandbyIntegrationTest` PASS). Enterprise Hybrid (`./run postgres` or optional `docker-compose.yml` `--profile cluster`) backs both nodes with shared PostgreSQL 17/18 + HikariCP and enforces **session-held leader fencing** via `SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` on a dedicated keeper `Connection` (`tcpKeepAlive=true`, unlocked/closed last in `AegisServer.close()`): a second Primary startup is refused (`IllegalStateException`), a partitioned Standby stays fenced (`haFenced=true`, `tlsPort=-1`) while the Primary holds the lock, and immediately acquires the lock + advances `haEpoch` on Primary loss (`2/2` `ServerPostgresIntegrationTest` PASS on native PG 18.3).
- **Full verification suite & 500-client benchmark (`tier2-500client-bench.json`):** Current `main` passes **`695 / 695` automated tests** (0 fail/err/skip: **`609` Java** — `protocol` 57 · `core` 76 · `persistence` 81 [5/5 native PG 18.3] · `network-lab` 67 · `server` 199 [2/2 native PG 18.3 w/ advisory lock fencing + 5/5 HA epoch/failover] · `client` 109 · `simulator` 20; **`61` Dashboard** + Vite 8.3.8 build; **`25` Python** [`test-task2.py` 14 + `test-admin-bridge.py` 11]). *(Note: `docs/evidence/verify/verify-2026-12-25.log` records the `663 / 663` Tier-2 baseline — `586` Java across `83` surefire XMLs + `52` Dashboard + `25` Python — before +32 regression tests in PR #23–#24 brought `main` to `695 / 695`.)* 500 TLS devices on SQLite WAL + 4 fanout shards + OWASP Argon2id 19 MiB achieved **500/500 ACK (100%)**, 0 retries, `POST /api/publish` **32.79 ms**, DB latency **`p50=428.30 ms / p95=828.97 ms / p99=855.13 ms`**, and **1,003/1,003** valid audit hash-chain rows.
- **Honest `MULTICAST_HINT_PLUS_TLS_SYNC` trade-off (Lesson 8, 16 subs × 100 msgs × 512 B, `239.10.10.10`):**
  - **Scoped 10% (`fanout-tier2-scoped10.json`, 2/16 in-scope):** `MULTICAST_HINT_PLUS_TLS_SYNC` = **`500 frames / 163,901 B`** (`0` out-of-scope TLS fetches, `1,400` hints ignored).
    - vs unscoped `full100` multicast+TLS pull (`3,300 frames / 1,134,238 B`): **−84.8% frames / −85.5% bytes** (`2,800` avoided TLS SYNC frames — eliminates out-of-scope SYNC storms!).
    - vs equivalent same-scope **`TCP_SCOPED_FANOUT`** (`200 frames / 102,762 B`): **+150.0% frames / +59.5% bytes** — transparently proving scoped multicast is an **advisory fast-wake channel** layered over authoritative TLS push, not a replacement for targeted TCP unicast.
  - **Full 100% (`fanout-tier2-full100.json`, 16/16 in-scope):** `3,300 frames / 1,134,238 B` vs `TCP_FANOUT` (`1,600 frames / 822,144 B`) = **+106.3% frames / +38.0% bytes**.
  - **Hint-only datagram layer (`en0`):** saves **−87.5% packets / −97.8% bytes** vs TCP fanout (hint datagram layer only, excluding authoritative TLS SYNC content).
- **3D Dashboard & Eco GPU Mode:** Vite 8.3.8 + Three.js renders from `status/1` (`ws://` or `?ws=wss://localhost:9444`); **Eco GPU** (ON by default) adapts FPS (`0` hidden, `2` panel open, `10` idle, `30` interacting/replaying/active alerts, `60` Eco off) and caps `pixelRatio ≤ 1.5`.
- No real building electrical/life-safety actuators are controlled; the sole physical prototype is the **ESP32-S3 Zone Beacon** (`firmware/zone-beacon`, `pio run` 0 errors, RAM **17.9%** `58,572 B`, Flash **20.7%** `1,358,911 B`), pinned to `certs/aegis-ca.crt`, strictly validating non-null string `SERVER_HELLO` `nonce`/`serverId` (removed `!isNull()` bypasses, rejecting with `LinkResult::BadCert`), offline UTC sync, and fast HA re-discovery after `TLS_FAILS_BEFORE_REDISCOVER = 2` consecutive TLS failures. Physical hardware verification (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`) passed **12/12 checks H01–H12** (`EMERGENCY` `232.4 ms`, `Auto-Expiry` 15 s TTL -> `ACK_CANCEL` `200.5 ms`, `H10` hard-reset LittleFS loading 15 alerts `3.26 s` before Wi-Fi offline) plus **Physical ESP32-S3 HA `kill -9` Failover PASS** (Standby promoted `2,910.4 ms`, ESP32 UDP `:9999` discover `3,052.4 ms`, Standby TLS via `aegis-ca.crt` `282 ms`, `ONLINE` `3,630.7 ms`, `SYNC_RESULT` `3,834.2 ms`, 0 lost alerts, `14/14 VALID` unbroken audit chain).

---

## 4. Module contracts (blueprint §6.4)

### 4.1 Contract table

Mapping the blueprint's internal contract table to the current modules:

| Module / component | Input | Output / Contract | Dependencies |
|---|---|---|---|
| Protocol (`aegis-protocol`) | bytes, envelope | Validated frame + typed message; framing `uint32 BE length + UTF-8 JSON`, L ∈ [1, 65536]; reject oversize frames **before** allocation | Jackson, Java I/O |
| Gateway (`ClientSession`, accept loop) | TLS socket | AuthenticatedSession events; one reader + one writer per session | Protocol, Auth |
| Identity (`AuthService`, `RbacService`, `ScopedRBAC`) | credential / session | principal + scope (grants derived from DB) | Persistence, Argon2id |
| Incident (`IncidentService`) | create / transition | Durable event stream (`incident_events`) | Persistence, Policy |
| Alert (`AlertService`, `TransactionalPublisher`) | create / publish / cancel | Immutable revision + immutable target snapshot; idempotency record `alert_operations` | Auth, Persistence |
| Fanout (`FanoutEngine`, `TargetResolver`, `PriorityScheduler`) | target snapshot | Bounded queue entries per device; priority order with fairness | Persistence, SessionRegistry |
| Delivery (`FanoutEngine`, `RetryPolicy`, `DeliveryRepo`) | ACK / timeout | Advance-only state updates (rank guard), retry tasks, `delivery_attempts` | Persistence, Fanout |
| Presence (`SessionRegistry`) | heartbeat / connect | online / suspect / offline state + sync trigger | SessionRegistry |
| Client (`AlertClientEngine`, `InboxStore`) | frames | Local DB commit **before** ACK + UI events + ACK; dedup, reconnect | Protocol, Core, ClientStore |
| Dashboard (`aegis-dashboard`) | `status/1` status events | Charts, number map, operator commands | Auth/TLS (commands), WS (feed) |
| Chaos Lab (`aegis-simulator`, `aegis-network-lab`) | scenario + seed | Fault events + reproducible results | Simulator / Gateway adapters |

### 4.2 Mandatory contract rules

1. **One `SessionWriter` owns all writes to one stream.** Executor tasks must never interleave bytes of different frames on the same Socket; implementation: each `ClientSession` has exactly one writer thread running `writerLoop()`, taking frames from `BoundedWriterQueue`.
2. **No network I/O inside a DB transaction.** Transactions contain only short SQLite operations; network enqueue happens after COMMIT.
3. **Every queue is bounded** to prevent unbounded memory growth; each writer queue has an explicit slow-client policy (§5.2).
4. **`DeliveryEnqueuer` may only be called after the publish transaction commits** (or by `RecoveryScanner` rebuilding history after restart). This is the key transactional-outbox contract.
5. **Wire contracts and schema are shared invariants**: no module changes framing, enums, or columns on its own; changes require a version bump / additive migration.

---

## 5. Concurrency model

### 5.1 Accept loop + reader per connection + writer per session

The server's threading model follows blueprint §6.4 and the `ClientSession` implementation:

- **Accept loop:** one thread accepts connections on `SSLServerSocket` (TLS :9443). Each accepted socket becomes a `ClientSession` (initially `UNAUTHENTICATED`), registered in `SessionRegistry` and assigned its own read task.
- **Reader per connection:** a task in `ExecutorService` reads frames sequentially with `FrameCodec` (`readFully` 4 length bytes then payload), validates UTF-8 / JSON / version / enum / role authorization, then dispatches to the corresponding service (Auth, Alert, Incident, Sync, Heartbeat). One connection has only one reader, so inbound frame order is preserved.
- **Writer per session:** on session creation, `writerExecutor.execute(this::writerLoop)` runs **a single write thread** for that session: `queue.take()` (blocking until a frame is available or the queue closes), then `codec.writeFrame(out, next)`. Frame bytes never interleave, and a broken pipe / codec error closes only that connection.
- **Timers:** `ScheduledExecutorService` (`timers` in `FanoutEngine`) schedules retries by `next_retry_at`, sweeps suspect heartbeats, and batches the status feed (default 500 ms). Pure time logic receives an injectable `Clock` for deterministic tests.

```mermaid
flowchart LR
  ACC["Accept loop<br/>SSLServerSocket :9443"] -->|"each new socket"| CS["ClientSession<br/>UNAUTHENTICATED → OPERATOR / DEVICE"]
  CS --> RD["Reader task / connection<br/>(ExecutorService)"]
  RD -->|"FrameCodec.readFrame<br/>validate + role-based dispatch"| SVC["AuthService / AlertService /<br/>IncidentService / SyncService"]
  SVC -->|"send(priority, envelope)"| BQ["BoundedWriterQueue — 256<br/>priority + FIFO within tier"]
  BQ --> WR["Single writer thread / session<br/>writerLoop()"]
  WR -->|"writeFrame — no frame interleaving"| SOCK["TLS socket → client"]
  TIM["ScheduledExecutorService<br/>retry · heartbeat sweep · status batch 500 ms"] --> SVC
```

### 5.2 Bounded writer queue and slow-client policy

`BoundedWriterQueue` (default 256 elements / session) implements a deterministic policy:

| `offer` result | Condition | Behavior |
|---|---|---|
| `ACCEPTED` | Queue not full | Accept frame; FIFO within the same priority tier |
| `EVICTED_LOWER` | Full, and the new frame outranks the lowest-priority queued frame | Evict lowest frame, accept new one — CRITICAL traffic is never blocked by an INFO flood |
| `REJECTED_SLOW` | Full, no eviction possible | Call `onSlowClient` → **disconnect the slow client** (it is not draining the socket); one slow client must not stall others |

Priority order is **application-level** (`Priority` enum), not Java thread priority. The blueprint reserves a few slots for cancel/critical control messages; under saturation, critical jobs are never silently dropped — mark `QUEUE_BLOCKED` and escalate to monitoring/retry; INFO may only be deferred/coalesced under an explicitly documented policy.

### 5.3 Global priority scheduling with fairness & Sharded `FanoutEngine`

`PriorityScheduler` (core) dispatches in order `CRITICAL > EMERGENCY > WARNING > INFO`, FIFO within a tier (max burst 8 before servicing a lower tier). In Tier-2, `FanoutEngine` shards delivery work across **`--fanout-workers 4` worker threads** keyed deterministically by `Math.floorMod(deviceId.hashCode(), shards.length)`, preserving strict per-device ordering while parallelizing fanout. Atomic `DeliveryRepo.recordAttemptAndMarkSent` merges attempt logging and rank-guarded `SENT` update into a single transaction.

### 5.4 Client-side concurrency

The client uses a headless engine (`AlertClientEngine`) with separated reader/writer loops and durable SQLite WAL inbox (`synchronous=FULL`) committed **before** `ACK_RECEIVED`. Reconnect uses exponential backoff + jitter (`RetryPolicy`) and supports automatic HA failover reconnection to a promoted Standby before issuing `SYNC_REQUEST`.

### 5.5 Hybrid persistence concurrency (SQLite WAL & PostgreSQL HikariCP)

`Db` runs identical 26-table semantics across `db/001..004` (SQLite) and `db/pg/001..004` (PostgreSQL):
- **Edge (SQLite WAL default):** `PRAGMA foreign_keys=ON`, `journal_mode=WAL`, `busy_timeout=5000`, short `BEGIN IMMEDIATE` write transactions, atomic `recordAttemptAndMarkSent`.
- **Enterprise Hybrid (`--db-type postgres`):** PostgreSQL 17/18 via **HikariCP** (`--pg-pool-size 16`), `pg_advisory_xact_lock` in `MigrationRunner`, serialized `seq_no` hash-chain inserts in `AuditRepo.insertOn`, and **session-held HA leader fencing** via `SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` on a dedicated keeper `Connection` (`tcpKeepAlive=true`, unlocked/closed last in `AegisServer.close()`) — refusing a second Primary (`IllegalStateException`), keeping a partitioned Standby fenced (`haFenced=true`, `tlsPort=-1`) while the Primary holds the lock, and removing the single-writer limit for multi-node HA clusters.

### 5.6 Heartbeat and presence

Heartbeat every 10 s; a session is marked **suspect** after 3 consecutive missed intervals (`SessionRegistry`, pure logic on an injectable `Clock`). The caller audits and closes suspect sessions; a reconnecting device creates a new session, with `deviceOnline` replacing the old connection (closing the stale session). online / suspect / offline states are reflected in the dashboard feed via `connectivityChanged`.

---

## 6. Flow: publish → fanout → ACK → retry → recovery

### 6.1 Atomic publish (transactional outbox)

Sequence of `TransactionalPublisher.publish(Request)` — corresponds to UC-01 and blueprint §8.3:

1. **Validate permissions** (RBAC + scope derived from DB) and `requestId`; an empty target set → explicit error.
2. `BEGIN IMMEDIATE`.
3. Write in **one transaction**: `alerts` (ACTIVE, revision 1) + `alert_revisions` (content immutable per revision) + `alert_targets` (immutable target snapshot) + `deliveries` (PENDING, one row per target device) + `alert_operations` (idempotency record: `request_id` UNIQUE, `payload_hash` SHA-256, state DONE).
4. `COMMIT`.
5. **Only after commit**, call `DeliveryEnqueuer.enqueue(batch)` to hand the batch to `FanoutEngine`.

Any failure → `ROLLBACK`, nothing is enqueued. Duplicate `requestId` → no new alert (duplicate result returned; different payload → `CONFLICT`). If the enqueuer fails **after** commit, the rows are still durable and `RecoveryScanner` rebuilds history at restart — no lost alerts, no duplicate dispatch beyond dedup.

### 6.2 Fanout

`FanoutEngine` takes a PENDING batch, orders it through the global `PriorityScheduler`, then calls `ClientSession.send(priority, envelope)` into each target device's writer queue. `DedupIndex` blocks the **first dispatch** of a stale delivery: if a revision equal to or older than one already dispatched to the same device arrives, the stale push is suppressed (e.g. a late retry of revision 1 after revision 2 was published). Retries and recovery deliveries **bypass** this gate because they continue an already-owned lifecycle. Each `ALERT_PUSH` frame carries a stable `deliveryId` and a new `messageId`; a `pushWritten` event is reported to `StatusNotifier`.

### 6.3 ACK and state semantics

- The client validates the payload, checks `(alertId, revision)` with `DedupIndex` (seeded from the durable inbox), **commits the local inbox and only then sends `ACK_RECEIVED`**; a duplicate message is re-ACKed idempotently but shows no second popup.
- The server verifies the ACK comes from the correct authenticated device for the correct alert / revision / deliveryId; writes `device_acks` and updates `deliveries` in **one transaction** (`DeliveryRepo.recordAck`). State only advances under the SQL rank guard: `PENDING(0) < SENT/RETRY_SCHEDULED(1) < RECEIVED(2) < ACKNOWLEDGED/FAILED(3) < EXPIRED/CANCELLED(4)` — never RECEIVED → SENT after a retry.
- `ACK_RECEIVED` (confirmation of local storage) **differs from** `ACK_USER` (a user action, requiring an authenticated user identity if responsibility is attributed); `ACK_USER` is never inferred from `ACK_RECEIVED`. `ACK_CANCEL` acknowledges the cancellation semantics.

### 6.4 Bounded retry

When an ACK is missing, `RetryPolicy` schedules exponential backoff: **3 s / 6 s / 12 s + jitter** (jitter uniform in `[0, baseDelay)`), at most **3 retries after the initial send**, then `FAILED`. Each attempt has a new `messageId`, an unchanged `deliveryId`, and a new `delivery_attempts` row; the delivery moves to `RETRY_SCHEDULED` with `next_retry_at`. A FAILED record of a still-active alert can be rescheduled by an explicit recovery event after reconnect; expired/cancelled alerts are never enqueued as new active alerts.

### 6.5 Crash / restart recovery

At startup, `RecoveryScanner.scan()` (read-only) queries deliveries still owned by the scheduler — `PENDING / SENT / RETRY_SCHEDULED / FAILED` — ordered by `created_at, id`; `FanoutEngine.recoverEnqueue(...)` rebuilds the queue from durable state. State transitions still belong to the scheduler; the scanner never changes state itself. This is the **transactional outbox pattern**: the `deliveries` table is the durable dispatch queue, with no separate outbox table.

### 6.6 Cancellation and resync

Cancellation is a **separate semantic operation** (`ALERT_CANCEL` → tombstone + `CANCEL_PUSH` + `ACK_CANCEL`, new operationId/revision, receipt tracked separately in `operation_receipts`); retries of an old `ALERT_PUSH` must not resurrect a cancelled revision. After reconnect, the client sends `SYNC_REQUEST {knownLatestRevisionByAlert}` and receives `SYNC_RESULT` with authoritative active work + cancellation tombstones; expired/cancelled/superseded alerts never reappear as new alerts. Closing an incident is not equivalent to force-ACKing devices; timeline replay reads `incident_events` only, it does not re-publish alerts.

### 6.7 Combined sequence diagram

```mermaid
sequenceDiagram
  autonumber
  participant OP as Operator
  participant SV as Server (RBAC + AlertService)
  participant PB as TransactionalPublisher
  participant DB as SQLite WAL
  participant FE as FanoutEngine
  participant CL as Device client

  OP->>SV: ALERT_PUBLISH (requestId, scope, priority)
  SV->>SV: ScopedRBAC — scope derived from DB, not payload
  SV->>PB: publish(Request)
  PB->>DB: BEGIN IMMEDIATE
  PB->>DB: alerts (ACTIVE, rev 1) + alert_revisions
  PB->>DB: alert_targets — immutable snapshot
  PB->>DB: deliveries PENDING — one row per device
  PB->>DB: alert_operations (requestId UNIQUE, payload_hash, DONE)
  PB->>DB: COMMIT
  PB-->>FE: DeliveryEnqueuer.enqueue(batch) — only after commit
  FE->>FE: PriorityScheduler (CRITICAL first, max burst 8)
  FE->>CL: ALERT_PUSH (stable deliveryId, new messageId)
  CL->>CL: DedupIndex + commit durable inbox (WAL, FULL)
  CL-->>FE: ACK_RECEIVED
  FE->>DB: device_acks + recordAck (rank guard — advance only)
  Note over FE,DB: PENDING → SENT → RECEIVED, ACK_USER → ACKNOWLEDGED
  alt ACK lost (network / chaos injection)
    FE->>FE: RetryPolicy 3s/6s/12s + jitter (max 3 retries)
    FE->>CL: retry ALERT_PUSH — same deliveryId, new messageId
    CL-->>FE: idempotent re-ACK — no duplicate popup
    FE->>DB: retries exhausted → FAILED, each attempt logged in delivery_attempts
  end
  Note over FE,DB: Server crash after COMMIT — restart
  FE->>DB: RecoveryScanner.scan() (PENDING/SENT/RETRY_SCHEDULED/FAILED)
  DB-->>FE: pending deliveries, ordered by created_at then id
  FE->>FE: recoverEnqueue — rebuild history, no new alerts created
```

### 6.8 Key invariants (blueprint §5)

- Each device in the activation snapshot has **at most one** `deliveries` row for `(alertId, revision, deviceId)`.
- Each send has its own `messageId`, reusing the stable `deliveryId`.
- ACKs are accepted only from the correct authenticated device + alert + revision + deliveryId; ACK only advances state.
- `ACK_USER` is never inferred from `ACK_RECEIVED`.
- The `requestId` of CREATE_ALERT is globally unique per authorized operation; a payload fingerprint blocks conflicting reuse.
- The client never trusts multicast/UDP as an operator command.
- Expired/cancelled/superseded alerts are not redisplayed as new active alerts after sync.
- Every bounded writer queue has a slow-client policy; one slow client does not stall the others.
- Alert priority and CAP `severity`/`urgency`/`certainty` are separate semantics.

---

## 7. Observability and the dashboard status feed

- **`MetricsRegistry`** measures server-side: connection count, p50/p95/p99 percentile latency (monotonic clock for local RTT/ACK), retry count, queue depth, resources (CPU, RSS, threads, WAL size) per NFR-014.
- **`StatusNotifier`** is the hook interface called by `FanoutEngine` to keep the feed current: `pushWritten`, `ackReceived` (first time, monotonic), `deliveryFailed`, `alertsChanged`, `connectivityChanged`. `StatusFeedService` batches (default 500 ms) and publishes over WebSocket :9444.
- **`status/1` contract** (see `aegis-dashboard/docs/status-contract.md`): envelope `{version:1, type, buildingId, ts}`; `STATUS_SNAPSHOT` is sent immediately on connect (and after resync), `STATUS_DELTA` contains only changes; `activeAlerts` replaces the whole list when present; deltas before a snapshot are discarded. Zone severity is derived by a canonical rule (offline / critical / warning / online) from real delivery counters — **the online client count is never used as the ACK denominator**.
- **Append-only audit** (`audit_events`): actor, action, scope, outcome, correlationId; denied publishes still appear in the audit view. **Incident replay** reads `incident_events` only, it does not re-publish alerts.
- The dashboard's funnel counts targeted / written / received / user-ack from real delivery records, with no double-counting after retries (FR-025).

---

## 8. Security boundaries (summary)

1. **Internal Root CA & strict TLS verification:** `aegis-ca.p12`/`.crt` + unified `aegis-truststore.p12`; `TlsSupport.createVerifiedSocket` enforces `HTTPS` SAN + `CN==AEGIS-BLD-A` + mandatory `SERVER_HELLO` `nonce`/`serverId`; `LoopbackEbspClient` enables `HTTPS` endpoint identification on loopback TLS sockets; ESP32-S3 (`ebsp_client.cpp`) strictly validates non-null string `SERVER_HELLO` `nonce`/`serverId` (no `!isNull()` bypass, rejecting with `LinkResult::BadCert`); optional `--require-mtls` and `--ws-tls` (`wss://`).
2. **OWASP Argon2id 19 MiB** (`19456 KiB, t=2, p=1`) default; optional `--unique-device-secrets` (`0600` atomic file); immediate lockout via `closeDevice()`/`closeUser()` (3.5 ms).
3. **Scoped RBAC** (`role_grants`) + **8h Operator absolute session TTL** (`--operator-ttl-ms`, audited as `SESSION_TTL_EXPIRED`) + in-memory **WebBridge Operator Bearer** token (no `localStorage`).
4. **SHA-256 Audit Hash-Chain & CAP 1.2 XML-DSig:** `004_audit_hash_chain.sql` (`UNIQUE seq_no`, length-prefixed encoding, `./run verify-audit` with `-h`/`--help`, `/api/admin/audit/verify`) + W3C Enveloped RSA-SHA256 XML-DSig (`[Transform.ENVELOPED]`) on `/cap/{id}.xml`.
5. **Untrusted UDP/multicast:** discovery verified via `discoverTrusted()`; scoped Ed25519 hints only trigger TLS `SYNC_REQUEST`; `AegisServer.isVirtualOrIgnoredInterface` filters virtual NICs (`br-`, `veth`, `virbr`, `podman`, `cni`, `flannel`, `utun`, `bridge`, `vmnet`, `docker`, `virtual`).
6. **Brute-force & split-brain-hardened HA protection:** `AuthRateLimiter` on both `:9443` and `:9448` (`MAX_HA_CONNECTIONS=8`); `HaStandbyAgent` refuses promotion before `everAuthenticated` or on `SSLException`, paired with **monotonic persisted `haEpoch`** (`1 -> 2 -> 3`, rejecting stale-epoch heartbeat/auth) and **Shared-PostgreSQL `pg_try_advisory_lock`** leader fencing.
7. **Hardened auxiliary surfaces:** **TLS RMI (`:9446`)** and **TLS `AlertArchive` (`:9449`)** enforce TLS + JEP 290 `ObjectInputFilter` (loopback default); under `--require-mtls` (+ `--lan-status`), `AlertArchive :9449` forces loopback-only bind + `setNeedClientAuth(true)` and `AlertArchiveMain` supports `--client-keystore`/`--client-keypass` (`AEGIS_CLIENT_KEYSTORE`/`PASS`); WS `:9444` enforces strict lowercase `Origin`.
8. **Simulation marking** mandatory; zero secrets in logs; sanitized control-plane errors with `correlationId`.

---

## References

1. `docs/plan/AEGIS_MASTER_BLUEPRINT.md` — AEGIS EBS Command Center / Showcase Edition, CMP180 Capstone Blueprint v2.0 (§5–§8).
2. `docs/design/PROTOCOL.md` — EBSP/2.0 wire contract (framing, envelope, idempotency, retry, message catalog).
3. `aegis-dashboard/docs/status-contract.md` — status feed contract `status/1` (WebSocket :9444).
4. `aegis-persistence/src/main/resources/db/001..004` & `db/pg/001..004` — exact 26-table schema parity across SQLite WAL & PostgreSQL; relationships specified in [`docs/design/ERD.md`](../design/ERD.md).
5. Reference source code: `ClientSession`, `BoundedWriterQueue`, `FanoutEngine`, `SessionRegistry`, `ServerConfig` (aegis-server); `PriorityScheduler`, `RetryPolicy`, `TargetResolver`, `ScopedRBAC`, `DedupIndex` (aegis-core); `TransactionalPublisher`, `RecoveryScanner`, `DeliveryRepo`, `Db`, `MigrationRunner` (aegis-persistence); `AlertClientEngine`, `InboxStore` (aegis-client); `LabDefaults`, `DiscoveryServer`, `MulticastHintPublisher` (aegis-network-lab).
