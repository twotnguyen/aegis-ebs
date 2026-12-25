Language: English | Vietnamese original: docs/design/SECURITY.md

# AEGIS-EBS — Security & Privacy Model (SECURITY)

**Course:** CMP180 — Computer Network Programming · **Project:** AEGIS Emergency Broadcast System (Showcase Edition)
**Document type:** Security design + implementation mapping + OWASP checklist.
**Sources:** Blueprint `docs/plan/AEGIS_MASTER_BLUEPRINT.md` §9 (Security & privacy), §7 (EBSP/2.0), §3 (NFR); `docs/design/PROTOCOL.md` (EBSP/2.0 wire contract); OWASP Cheat Sheet Series (Authorization, Session Management, Password Storage).

> ⚠️ **SIMULATION / TRAINING.** This document describes the security design of an **academic simulation system**, not a certified fire alarm/evacuation system, and does not replace life-safety devices. All test figures must be **real evidence** (runId, commit SHA, machine configuration, timestamp) per NFR-018; this document **does not** fill in assumed measurements.

---

## 0. Implementation status conventions

For academic honesty, every measure is labeled with its status at the time of writing:

| Label | Meaning |
|---|---|
| ✅ **Implemented** | Code exists in the reactor with corresponding unit/integration tests. |
| 🟡 **Partial / demo** | Code exists but parameters or scope are demo-level and need tuning for real deployment. |
| 🔧 **Needs hardening** | Demo-level code exists but needs production configuration/tests (per-second frame quota, absolute TTL, central log masking, dual approval). No longer means "gateway missing". |

**Current-state note (updated 2026-12-25 — Tier-2 2A + Hybrid, `main`):** The full automated suite passes **`695 / 695` tests** (0 fail/err/skip: **`609` Java** — `protocol` 57 · `core` 76 · `persistence` 81 [incl. 5/5 native PostgreSQL 18.3] · `network-lab` 67 · `server` 199 [incl. 2/2 native PostgreSQL 18.3 w/ advisory lock fencing + 5/5 HA epoch/failover] · `client` 109 · `simulator` 20 + **`61` Dashboard** [`npm test` + Vite 8.3.8 build, 7 tabs, Night Sky Dome, Admin search/floor/logout/Audit Verify, `0` console errors / `0` Three.js warnings] + **`25` Python** [`test-task2.py` 14 + `test-admin-bridge.py` 11] + clean `ESP32-S3 pio run` 0 errors, RAM **17.9%** `58,572 B`, Flash **20.7%** `1,358,911 B`, **12/12 physical hardware checks H01–H12 PASS** + **Physical ESP32-S3 HA `kill -9` Failover PASS** in `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`; independent peer-review `PASS` with 0 open findings in `docs/reviews/tier2-hybrid-review.md`). *(Baseline log note: `docs/evidence/verify/verify-2026-12-25.log` records the `663 / 663` Tier-2 baseline — `586` Java across `83` surefire XMLs + `52` Dashboard + `25` Python — before +32 regression tests in PR #23–#24 brought `main` to `695 / 695`.)* Implemented Tier-2 security controls:
- **Internal Root CA (`aegis-ca.p12`/`.crt`) + `HTTPS` SAN + optional `--require-mtls`:** `scripts/gen-server-cert.sh` signs node keystores (`eku=serverAuth,clientAuth`, `CN=AEGIS-BLD-A`, `--extra-san`) and mTLS client keystores (`--client-cert`, strictly `eku=clientAuth`); `TlsSupport.createVerifiedSocket` enforces `HTTPS` endpoint identification and mandatory `SERVER_HELLO` `nonce`/`serverId` matching across all Java clients (`ClientApp`, `OperatorSession`, `OperatorCli`), `LoopbackEbspClient` enables `HTTPS` endpoint identification on loopback TLS sockets, and ESP32-S3 (`firmware/zone-beacon/src/ebsp_client.cpp`, pinned to `certs/aegis-ca.crt`) enforces strict `SERVER_HELLO` `nonce` & `serverId` string validation (removed `!isNull()` bypasses; missing or mismatched non-string fields reject with `LinkResult::BadCert`, matching Java clients).
- **OWASP Argon2id 19 MiB default (`19456 KiB, t=2, p=1`)** + optional `--unique-device-secrets` (pre-hashed outside DB write lock, atomic `0600` `demo-device-secrets.json`).
- **Operator/Admin Bearer tokens, Logout & Absolute Session TTL:** `WebBridgeServer` (`:9445`, no Python bridge at runtime) uses in-memory Operator & Admin Bearer tokens (no `localStorage`, 30m idle TTL, `POST /api/operator/logout` & `POST /api/admin/logout` explicit teardown, `operatorRequest` isolated from HTTP write errors); TLS `ClientSession` enforces an **8h absolute TTL** (`--operator-ttl-ms`, audited as `SESSION_TTL_EXPIRED`); `ADMIN_QUERY(DEVICES)` enforces a **`<= 50 KiB`** wire budget with DB-backed `totalCount`/`query`/`floorNumber` filters inside the `64 KiB` frame limit.
- **Tamper-evident SHA-256 Audit Hash-Chain (`004_audit_hash_chain.sql` & `db/pg/004`) + W3C Enveloped CAP 1.2 XML-DSig:** exact 26-table schema parity (`db/001..004` == `db/pg/001..004`), `UNIQUE idx_audit_events_seq_no`, unambiguous length-prefixed encoding (`null;` / `<len>:<val>;`), verified via `./run verify-audit` (`-h`/`--help`) and `/api/admin/audit/verify`; `/cap/{id}.xml` signed with RSA-SHA256 strictly `[Transform.ENVELOPED]`.
- **Hardened HA anti-split-brain & auxiliary transports:** `--ws-tls` (`wss://:9444`) + strict lowercase `Origin` allowlist (`403` on blank `Origin:`, dev defaults only when `--bridge-origins` unset); **TLS RMI (`:9446`)** with JEP 290 server/registry/client filters + optional `--rmi-token` & `--require-mtls` (`RmiStatsMain` `-h`/`--help`); **TLS `AlertArchive` (`:9449`)** with bounded virtual threads (`Semaphore(16)`) + JEP 290 — under `--require-mtls` (+ `--lan-status`), forces loopback-only bind + `setNeedClientAuth(true)` and `AlertArchiveMain` accepts `--client-keystore`/`--client-keypass` (`AEGIS_CLIENT_KEYSTORE`/`PASS`) + `-h`/`--help`; **HA TLS (`:9448`)** with `AuthRateLimiter`, max 8 peers, split-brain guards (`everAuthenticated`, refuses promotion on `SSLException`), **monotonic persisted `haEpoch`** (`1 -> 2 -> 3` in `HA_PROMOTED` `{epoch, previousPrimary, recoveredDeliveries}`, carried on `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT`, exposed on `/healthz` and `/api/health`, rejecting stale-epoch heartbeat/auth), and **Shared-PostgreSQL leader fencing** (`SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` on dedicated keeper `Connection` with `tcpKeepAlive=true`); `AegisServer.isVirtualOrIgnoredInterface` filters `br-`, `veth`, `virbr`, `podman`, `cni`, `flannel` (plus `utun`/`bridge`/`vmnet`/`docker`/`virtual`).
- Remaining 🔧 items are **production operational gaps** (per-second frame quota, centralized log masking filter, external `headHash` anchoring, KMS/HSM, dual-approval).

---

## 1. Scope, trust boundaries & assumptions

### 1.1. Four planes (blueprint §6.1) and trust boundaries

| Plane | Channel | Trust level | Security notes |
|---|---|---|---|
| Command plane | EBSP/2.0 over **TCP/TLS** port 9443 | **Trusted** after authentication | Dashboard/operator logs in, scope checked, incident & alert create/update/cancel. |
| Delivery plane | EBSP/2.0 over **TCP/TLS** 9443 | **Trusted** after authentication | Authenticated device sessions, bounded queues, retry, ACK. |
| Persistence/observability | SQLite WAL (default) or PostgreSQL 17/18 + HikariCP (`--db-type postgres`) | Internally trusted | Exact 26 tables (`001..004`); append-only audit + **SHA-256 hash-chain** (`UNIQUE seq_no`); metrics; read-only replay. |
| Active-Standby HA | **TCP/TLS port 9448** (`HaReplicationServer` ↔ `HaStandbyAgent`) | **Internally trusted** | Internal Root CA + `HA_AUTH` (`AuthRateLimiter`) + `MAX_HA_CONNECTIONS=8` + optional `--require-mtls`; anti-split-brain via `everAuthenticated`, refuses promotion on `SSLException`, **monotonic persisted `haEpoch`** (`1 -> 2 -> 3`, stale-epoch rejection), and **Shared-PostgreSQL `pg_try_advisory_lock`** leader fencing. |
| Discovery/experiment | **UDP 9999** + **Multicast 239.10.10.10:9998** | **UNTRUSTED** | *Hint/advisory* only; never triggers official alert display. Scoped Ed25519 signature verified with TLS-delivered key. |
| Read-only observation & archive | **HTTP 9447** (`/cap/*` XML-DSig, `/metrics`, `/healthz`) · **TLS RMI 9446** · **TLS AlertArchive 9449** · **WS/WSS 9444** | Read-only, loopback default | No endpoint changes state or leaks credentials; RMI uses TLS + JEP 290 server/registry/client + optional `--rmi-token`/mTLS; AlertArchive uses TLS + JEP 290 + bounded virtual threads (under `--require-mtls` + `--lan-status` forces loopback-only + `setNeedClientAuth(true)`, `AlertArchiveMain` accepts `--client-keystore`); WS supports `--ws-tls` and strict `Origin`. |

**Trust-boundary principles (blueprint §0.2, §7.7; PROTOCOL.md):**

1. **Only authenticated TCP/TLS** may trigger alert display. UDP discovery and multicast hints are **not** authenticated sources.
2. The client **never** treats multicast/UDP as an operator command (invariant §5).
3. The server **derives the allowed scope from the DB**, never from client-supplied role/floor metadata (§7.2).
4. The `simulation` field in the payload is **not a security boundary**; the server's demo mode + a separate device allowlist are the controls (§7.2).
5. `sessionId` is **not by itself authorization evidence** outside the authenticated connection (§7.4).
6. The demo runs on an **isolated LAN**; never broadcast fake alerts to public networks or real-user environments.

### 1.2. Hard assumptions

- **Edge single-node** can scale up to **2-node Active-Standby HA** (`:9448`, live `kill -9` failover **1.99 s** standard / **2.39 s** under `--require-mtls` / **9.998 s** cross-machine Mac→Win; physical ESP32-S3 hardware failover: Standby promoted `2,910.4 ms`, ESP32 `ONLINE` `3,630.7 ms`, `SYNC_RESULT` `3,834.2 ms`, 0 lost alerts, `14/14 VALID` unbroken audit chain) or a **2-node shared PostgreSQL cluster** (`--db-type postgres`); SQLite WAL HA has a short RPO window between `VACUUM INTO` snapshots, while shared PostgreSQL Hybrid mode eliminates both the RPO window and dual-active split-brain via `pg_try_advisory_lock` + monotonic persisted `haEpoch`.
- TLS uses a self-managed **Internal Root CA** (`certs/aegis-ca.p12`/`.crt`) for lab/LAN deployments (see §6); not a public CA (no OCSP/CRL).
- Fast lab defaults use a shared device credential (`device-demo-secret`), while `--unique-device-secrets` (atomic `0600` file) and `--require-mtls` (`--client-cert`) provide per-device identity hardening.
- No real sirens, elevators, doors or locks are controlled; scenarios affect only authorized demo clients and the ESP32-S3 prototype.

---

## 2. Threat model

Method: list actors/vectors → threatened assets → impact → countermeasures → test mapping. STRIDE notation: **S**poofing, **T**ampering, **R**epudiation, **I**nformation disclosure, **D**enial of service, **E**levation of privilege.

| ID | Threat | STRIDE | Vector / actor | Assets & impact | Countermeasure (see §3) | Status | Tests |
|---|---|---|---|---|---|---|---|
| **T1** | **Rogue LAN spoof discovery** — an attacker on the LAN forges `DISCOVER_EBS`/`ALERT_HINT` responses to redirect clients to a fake server | S, T | Unauthenticated UDP unicast/broadcast 9999; multicast 239.10.10.10:9998 | Client connects to attacker server → credential leak, fake alert display | Hints advisory only; all Java clients (`ClientApp`, `OperatorSession`, `OperatorCli`) use `DiscoveryClient.discoverTrusted()` + `TlsSupport.createVerifiedSocket` anchored to the **Internal Root CA (`aegis-truststore.p12`)**, enforcing `HTTPS` SAN + `CN==serverId` + mandatory `SERVER_HELLO` `nonce`/`serverId` (any rogue server lacking a CA-signed private key fails TLS with `PKIX path building failed`); **ESP32-S3** (`ebsp_client.cpp`) pins `certs/aegis-ca.crt` and strictly validates non-null string `SERVER_HELLO` `nonce`/`serverId` (removed `!isNull()` bypasses, rejecting with `LinkResult::BadCert`); authoritative content only over TLS; `ALERT_HINT` is Ed25519-signed over `floorNumber`/`zoneCode`, the public key travels only in `AUTH_RESULT` over TLS, and clients drop unsigned/foreign-key/tampered/out-of-scope/>30 s skewed hints | ✅ | T-24, T-25; C13, C14; `DiscoveryTrustTest`, `DiscoveryNonceEchoTest`, `VerifiedAlertSubscriberTest`, `HintSignerTest`, `AlertHintScopeTest`, `MulticastWakeupTest`, `UdpChannelsIntegrationTest`, `ClientMtlsAndDiscoveryTest` |
| **T2** | **Stolen device credential** — credential theft (inbox file, memory, logs, network) to impersonate a device | S, I | `device-secret` leak; DB `credential_hash` read | Impersonate device to receive/send false ACKs; escalate to operator session | Argon2id (memory-hard, unique salt) instead of plaintext/fast SHA; wipe char arrays; `enabled=0` accounts cannot authenticate; credential revoke/rotate; no secrets in logs; TLS against eavesdropping | ✅ 🟡 | T-05, T-06; `AuthService`, `Argon2idHasher`; C09 |
| **T3** | **Session replay** — capture and replay frames/sessionId to reuse a session or old ACK | S, R | TCP sniffing (without TLS); replay of `ALERT_PUSH`/ACK; guess sessionId | Old alerts replayed; fake ACKs; session impersonation | TLS against transport eavesdropping/replay; sessionId UUIDv4 (122-bit entropy, CSPRNG); session expiry (idle + absolute); `deviceOnline()` closes old sessions on reconnect; ACK only advances state (rank guard); dedup `(alertId,revision,deviceId)`; tombstones prevent stale redisplay | ✅ 🔧 | T-13..17; C03, C05, C12; `AckLedgerTest`, `DedupIndexTest`, `InboxStoreTest` |
| **T4** | **Role escalation** — operator/device elevates privileges (edits role/grant in payload, calls commands above its role) | E, T | Client sends self-declared role/floor; EMPLOYEE/DEVICE calls `ALERT_PUBLISH` | Unauthorized alert broadcast; self privilege modification | Server derives scope from DB (`RbacService.grantsFor`), ignores client role; `ScopedRBAC.canPublish` deny-by-default; router validates message types against authenticated role; EMPLOYEE/DEVICE never publish; no self-service privilege change | ✅ 🔧 | T-07; C08; `ScopedRBACTest` |
| **T5** | **Out-of-scope broadcast** — Floor Manager/Security Operator publishes to floors/buildings outside the grant | E, T | Arbitrary target payload extends floor/zone | Alerts to out-of-scope devices → disturbance, area information leak | Immutable `Grants` (defensive copy); `canPublish` checks building/floor; `TargetResolver` immutable snapshot from DB; empty target → explicit error; audit every DENIED | ✅ | T-07, T-08; C08; `ScopedRBACTest`, `TargetResolverTest`, `TransactionalPublisherTest` |
| **T6** | **Malformed frame** — oversize frame, invalid UTF-8, deep/broken JSON, wrong version/type to crash or exhaust memory | T, D | Length prefix > 64KiB; deeply nested JSON; invalid UTF-8; trailing tokens | Memory overflow, server crash, denial of service | `FrameCodecImpl` rejects oversize **BEFORE** allocation; `readFully` handles partial/coalesced reads; strict UTF-8 (REPORT); objects only, no trailing tokens; `version==2`; type in enum; JSON depth limit (Jackson `StreamReadConstraints`); read timeout + quota | ✅ 🟡 | T-01..04; C10; `FrameCodecStreamTest`, `FrameCodecValidationTest` |
| **T7** | **Slow-client exhaustion** — slow/non-reading client fills queues and slows the whole system | D | Client does not drain socket; INFO flood | Queue memory exhaustion; delivery to other clients blocked | `BoundedWriterQueue` capacity 256/session; priority eviction (CRITICAL not blocked by INFO); `REJECTED_SLOW` → disconnect slow client; one writer thread/session (no frame interleaving); queue depth metrics | ✅ | T-23; C16, C04; `BoundedWriterQueue` (bounded queue test) |
| **T8** | **Log exposure** — secret/password/token/raw PII leaking into logs or reports | I | Logging auth commands, payloads, credential-bearing exceptions | Credential/PII leak via logs, incident reports | No logging of passwords/credentials; `Argon2idHasher.wipeArray`; audit records only actor/action/scope/outcome/correlationId; masking filter (design); permission-controlled incident reports; T-28 log scan | 🟡 🔧 | T-28; NFR-016 |
| **T9** | **Privileged operator misuse** — a valid operator abuses authority (wrong publish/cancel, erasing traces) | R, E | Malicious SYSTEM_ADMIN/SECURITY_OPERATOR actions | False alerts; repudiation | Append-only audit + **SHA-256 audit hash-chain (`004_audit_hash_chain.sql` + `./run verify-audit`)** ✅ (external `headHash` anchoring limit §3.10); dual-approval 🔧 (demo, optional); least privilege | ✅ 🔧 | FR-020; C08 (audit); `AuditHashChainTest` |
| **T10** | **Database & log data exposure** — reading SQLite files/backups containing hashes, PII, audit | I | Access to `aegis.db`, WAL, backups | Credential hash, PII, incident history leak | Argon2id (irreversible hash); PII minimization; DB file permissions; bounded retention (NFR-012); pepper (optional, defense-in-depth) | 🟡 🔧 | NFR-012, NFR-016 |

---

## 3. Controls

### 3.1. Server authentication via Internal Root CA, `HTTPS` SAN & mTLS (against T1, T2, T3)

- **Internal Root CA trust chain & strict verification (never trust-all):** `scripts/gen-server-cert.sh` creates an **Internal Root CA** (`certs/aegis-ca.p12`/`.crt`, RSA 2048, 1825d, `CA:true`), signs node keystores (`aegis-server.p12` with `CN=AEGIS-BLD-A`, `--node standby`, `eku=serverAuth,clientAuth`, SAN including `dns:AEGIS-BLD-A,dns:localhost,ip:127.0.0.1,ip:<lan-ip>` + `--extra-san`), and signs mTLS client keystores (`--client-cert <name>`, strictly `eku=clientAuth`). All clients trust `certs/aegis-truststore.p12` (alias `aegis-ca`) or `certs/aegis-ca.crt` (Python `scripts/ebsp.py`, ESP32-S3 `gen_server_cert_h.py`). No trust-all `X509TrustManager` or `setInsecure()` exists anywhere (NFR-009).
- **`HTTPS` endpoint identification & mandatory `SERVER_HELLO` `nonce`/`serverId` on all Java clients & ESP32-S3 (✅):** `DiscoveryClient.discoverTrusted()` verifies discovery nonce, TLS handshake + `HTTPS` SAN, `CN == serverId` (`AEGIS-BLD-A`), and `SERVER_HELLO` nonce echo. `TlsSupport.createVerifiedSocket(...)` is the sole client socket constructor across `aegis-client/src/main` (`ClientApp`, `OperatorSession`, `OperatorCli`), always enabling `HTTPS` endpoint identification and requiring non-null matching `nonce` and `serverId` on discovered connections; `LoopbackEbspClient` likewise enables `HTTPS` endpoint identification on loopback TLS sockets. ESP32-S3 (`firmware/zone-beacon/src/ebsp_client.cpp`) pins `certs/aegis-ca.crt` and enforces strict `SERVER_HELLO` `nonce` & `serverId` string validation — removed `!isNull()` bypasses so missing or mismatched non-string fields reject with `LinkResult::BadCert` (matching Java clients) before syncing UTC and authenticating.
- **Mutual TLS (`--require-mtls`, ✅):** enables `setNeedClientAuth(true)` on `TlsGateway` (`:9443`), `HaReplicationServer` (`:9448`), and `EbsStatsServer` (`:9446`), and forces loopback-only bind + `setNeedClientAuth(true)` on `AlertArchive` (`:9449`) when combined with `--lan-status`. Clients lacking a CA-signed cert fail at handshake (`certificate_required`). `LoopbackEbspClient` and `HaStandbyAgent` present node peer certs (`serverAuth,clientAuth`), while `client`/`operator-ui`/`./run rmi`/`./run archive` (`AlertArchiveMain`) accept `--client-keystore`/`--client-keypass` (or `AEGIS_CLIENT_KEYSTORE`/`AEGIS_CLIENT_KEYPASS`).
- **Authoritative content only over TLS:** `VerifiedAlertSubscriber` fetches over TLS and ignores the hint's revision; `TlsGateway` rejects all application messages before authentication (FR-001).

### 3.2. RBAC + scope at EVERY command (against T4, T5)

- **Deny-by-default, least privilege** (OWASP Authorization). `aegis.core.ScopedRBAC.canPublish(role, grants, buildingId, floorId)` ✅:
  - `SYSTEM_ADMIN` → everywhere;
  - `SECURITY_OPERATOR` → within the granted building (all floors of that building);
  - `FLOOR_MANAGER` → only the granted floor within the granted building;
  - `EMPLOYEE`, `DEVICE` → **never** publish.
- **Immutable grants** (`aegis.core.Grants`): defensive copy in the constructor, accessors return unmodifiable views → mutating the source collection after creation cannot change scope.
- **Scope from DB, not client** (`aegis.server.RbacService.grantsFor(userId)` ✅): loads `role_grants` → `Grants`, strictly isolating building-wide grants (`floor_id IS NULL`) from floor-specific grants so a floor manager can never widen scope or inspect another floor's view.
- **Immutable target snapshot** (`TargetResolver` + `TransactionalPublisher` ✅): resolve devices from the DB at activation time; no out-of-scope devices; snapshot unchanged after activation (FR-009, T-08).
- ✅ **Router enforces per message** (`MessageRouter.requireOperator`/`requireDevice` + `freshGrants`): `MessageType` is checked against the authenticated role/scope **before** services run; every denial → FORBIDDEN/INVALID_SCOPE + audit (FR-006, FR-020, NFR-008).
- **No self-elevation**: an operator cannot change its own role/grants (Security Operator persona, blueprint §1.1); grant administration belongs to SYSTEM_ADMIN only.

### 3.3. Argon2id password storage (against T2, T10)

- **Algorithm**: `aegis.server.Argon2idHasher` ✅ uses `de.mkammerer:argon2-jvm:2.11`, `Argon2Factory.Argon2Types.ARGON2id` (native libs bundled linux/win/darwin including aarch64).
- **OWASP-compliant defaults (✅):** `ServerConfig` defaults to **`iterations=2`, `memoryKib=19456` (19 MiB), `parallelism=1`**, meeting the OWASP Password Storage Cheat Sheet (RFC 9106) minimum out of the box while remaining injectable for fast unit tests.
- **Optional per-device secrets (`--unique-device-secrets`, ✅):** `ServerStore.seedWorld` pre-hashes unique per-device Argon2id credentials outside the DB write lock and writes `demo-device-secrets.json` atomically with `0600` (`rw-------`) POSIX permissions.
- **Unique salt per password**: Argon2id generates a random salt embedded in the `$argon2id$...` encoded string → defeats rainbow tables.
- **No plaintext, no fast hash**: SHA-256 is used only for idempotency `payload_hash` (not passwords). Passwords/credentials always go through Argon2id.
- **Memory wipe**: `hash()`/`verify()` use `char[]` and `argon2.wipeArray(chars)` in `finally` → fewer credential traces in RAM.
- **Safe verify**: accepts only strings starting with `$argon2id$`; malformed hash → `false` (no auth crash); `raw==null` → `false`.
- **Disabled accounts**: `AuthService.authenticateOperator/authenticateDevice` ✅ checks `enabled()`; `enabled=0` accounts/devices **never** authenticate (FR-003, T-06).
- **Pepper** (optional, defense-in-depth — OWASP): a key stored outside the DB may be added; by itself it does not increase security if used alone.
- 🟡 **Demo**: `ServerStore.seedWorld` hashes demo credentials (`admin-demo-secret`, `secops-demo-secret`, `floor7-demo-secret`, `employee-demo-secret`, fleet-shared `device-demo-secret`). These values are **public in source code** → lab only, never production (see §6.5).

### 3.4. requestId idempotency (against T3, command replay)

- **CREATE/PUBLISH**: `TransactionalPublisher.publish(Request)` ✅ writes `alert_operations(request_id UNIQUE, state DONE, payload_hash sha256)` in **one** `BEGIN IMMEDIATE` transaction; enqueue only **after** commit (transactional outbox).
- **Replay with the same requestId** → returns the ORIGINAL alert, no second fanout (`AlertService.publish` ✅: `findOperationByRequestId` → `CommandOutcome.ok(..., duplicate=true)` + `PUBLISH_DUPLICATE` audit).
- **Concurrent race**: `UNIQUE request_id` collision → re-read the winner and return the idempotent result (✅ catches `SQLException duplicateRace`).
- **UPDATE/CANCEL**: `ServerStore.insertOperation` writes `request_id` + `payload_hash` (canonical sha256) ✅; replay returns the original result.
- **Distinguishing CONFLICT** (blueprint UC-01/§5) ✅: same requestId with a **different payload** (canonical sha256 `payload_hash` mismatch) → `AlertService.publish` returns `CONFLICT` + audit (on both pre-check and `UNIQUE` race paths); reusing a requestId across different commands also returns `CONFLICT`. Only identical payloads return the original (`PUBLISH_DUPLICATE`).
- **Idempotent delivery**: each delivery has a stable `deliveryId` + `alertId` + `revision`; each transport attempt uses a new `messageId`; ACK only advances state (PROTOCOL.md, `DeliveryRepo.recordAck` rank guard).

### 3.5. 64KiB frame cap + depth limits (against T6)

- **Hard cap:** `Protocol.MAX_FRAME_BYTES = 65536`, `PREFIX_BYTES = 4` ✅. `FrameCodecImpl.checkLength` rejects `L < 1 || L > 65536` **BEFORE allocating the body** (in `decode`, `readFrame`, `encode`) → no unbounded memory allocation (NFR-010). `ADMIN_QUERY(DEVICES)` additionally enforces a **`<= 50 KiB`** wire budget with DB-backed `totalCount`/`query`/`floorNumber` filters so querying 480 devices never exceeds the frame limit.
- **Exact byte contract**: `uint32 BE length L` + `L bytes strict UTF-8 JSON`; `DataInputStream.readFully` for the 4 header bytes then the body → partial reads handled; coalesced frames consumed correctly with no over-read (✅ `FrameCodecStreamTest`).
- **Strict UTF-8**: `CharsetDecoder.onMalformedInput(REPORT).onUnmappableCharacter(REPORT)` → invalid UTF-8 rejected (✅).
- **Strict JSON**: objects only; no trailing tokens after the object; `version` must be integer == 2; `type` in `MessageType` enum; `messageId`/`sentAt` required non-blank; `payload` required (✅ `FrameCodecValidationTest`).
- **Max depth — ✅ explicit in the decoder:** `FrameCodecImpl.java:34-38` sets `maxNestingDepth=32`, `maxStringLength=65536`, `maxNumberLength=64` on the decode `ObjectMapper`, alongside the 64 KiB frame cap. Server metadata parsing still uses `Json.MAPPER` defaults, but frame payloads always go through `FrameCodecImpl`.
- **Read timeout + per-connection quota** (blueprint §7.1): 🔧 the gateway must set `setSoTimeout`, limit connection count and frames/second quota against floods (with `RATE_LIMITED`, `SERVER_BUSY`).

### 3.6. Bounded queue + slow-client policy (against T7)

- **`BoundedWriterQueue`** ✅ default capacity **256**/session (`ServerConfig.writerQueueCapacity`), `TreeSet` sorted by priority (higher first) then FIFO within a tier:
  - not full → `ACCEPTED`;
  - full & new frame outranks the lowest-priority frame → `EVICTED_LOWER` (evict low frame; CRITICAL not blocked by INFO flood);
  - full & no eviction possible → `REJECTED_SLOW` → caller **disconnects the slow client** (`ClientSession.onSlowClient`).
- **One writer thread/session** (`ClientSession.writerLoop` ✅): all server→client frames go through one queue + one writer → **no interleaving of different frames' bytes** on the same Socket (blueprint §6.4).
- **Global priority scheduling** (`PriorityScheduler` + `FanoutEngine` ✅): `CRITICAL > EMERGENCY > WARNING > INFO` (ascending `Priority` ordinal), bounded burst + fairness (process at most 8 higher-tier items then consider a lower tier — blueprint §7.6); critical jobs are never silently dropped; INFO may be delayed/coalesced under a documented policy.
- **Metrics**: queue depth per priority/session, high-water mark, `evictedCount()`, and `aegis_slow_client_drops_total` wired from `ClientSession` (NFR-011, NFR-014).
- **Network I/O outside DB transactions** (blueprint §7.6, §8.3): enqueue only after commit; retry scheduling idempotent.

### 3.7. Session expiry & session management (against T3)

- **Heartbeat/presence** ✅ (`SessionRegistry`): heartbeat 10s, suspect after **3 misses** (`heartbeatIntervalMs=10000`, `heartbeatMaxMissed=3`); `sweep(now, interval, maxMissed)` is pure logic on an injectable `Clock` → deterministic tests; caller audits + closes suspects.
- **Close old sessions on reconnect** ✅: `deviceOnline(session)` replaces the previous session of the same `deviceId` and calls `close()` on it → prevents parallel stale sessions.
- **Strong random sessionId**: `Json.uuid()` = `UUID.randomUUID()` (UUIDv4, **122-bit entropy from CSPRNG `SecureRandom`**) → satisfies OWASP Session Management (entropy ≥ 64 bits, length ≥ 128 bits, meaningless content). `messageId`/`correlationId` are also UUIDv4.
- **sessionId is not authorization evidence outside the authenticated connection** (PROTOCOL §7.4): every command still goes through role/scope checks on the authenticated session.
- **Absolute session TTL (✅):** TLS operator sessions (`ClientSession`) enforce an **8-hour absolute TTL** (`--operator-ttl-ms`, `28_800_000 ms`) in addition to heartbeat/idle checks; expired sessions emit audit action `SESSION_TTL_EXPIRED` (filterable in `#admin-audit-action`), are denied, and closed.
- **In-memory WebBridge Operator Bearer token (✅):** browsers authenticate via `POST /api/operator/login` and keep the Bearer token strictly in RAM (zero `localStorage`, `password` stripped from command bodies, 30m idle TTL, max 32 sessions, case-insensitive `Bearer ` parsing, `operatorRequest` isolated from HTTP write errors).
- **Revocation & LOGOUT:** `LOGOUT`, `POST /api/operator/logout`, `POST /api/admin/logout`, and `SessionRegistry.closeUser()`/`closeDevice()` (measured 3.5 ms) revoke sessions immediately. 🔧 In-place `sessionId` renewal on privilege change remains a future improvement (privilege changes already take effect on the very next command via DB reload).

### 3.8. Secret masking in logs (against T8, T10)

- **No credential logging** ✅: `AuthService` does not log passwords/credentials; `Argon2idHasher` wipes `char[]`; `AlertService`/`FanoutEngine` log only `requestId`/`deliveryId`/`alertId` (business identifiers, not secrets).
- **Minimal-PII audit** ✅ (`AuditService`): records `actorId, action, scope, outcome, correlationId, payload` — payload is business metadata (requestId/alertId/priority/targets), no passwords.
- 🟡 **Centralized masking filter** (NFR-016): 🔧 a log filter (logback pattern/layout) is needed to mask all sensitive fields (password, token, credential, secret) before writing; there is no central filter yet — not logging secrets relies on per-call-site discipline.
- **T-28 log scan** (TEST-PLAN): scanning logs for secrets/passwords/raw tokens must be clean; real evidence must include a runId.
- **Permission-controlled incident reports** (NFR-016): only authorized roles may view reports containing sensitive information.

### 3.9. Sanitized errors (against T8, information disclosure)

- **Typed error codes** (PROTOCOL §7.3): `AUTH_REQUIRED, ACCESS_DENIED, INVALID_SCOPE, INVALID_FRAME, INVALID_VERSION, MESSAGE_TOO_LARGE, RATE_LIMITED, CONFLICT, EXPIRED, SERVER_BUSY, INTERNAL_ERROR` — with `correlationId` for tracing without leaking internals (NFR-017).
- **Strict error payload** ✅ (`Json.BadPayload`): missing/wrong-typed fields → `BadPayload` with the field name, mapped to `ERROR/BAD_PAYLOAD` on the wire.
- ✅ **Sanitized exceptions** (S-04): `AlertService.publish/update/cancel` return generic `INTERNAL` error messages without appending `e.getMessage()`, while full SQL/path details stay in the server log (`LOG.warn(..., e)` with `requestId`/`alertId`), matching NFR-017.
- **No stack traces/paths/SQL exposed to clients**; authentication errors do not distinguish "user does not exist" from "wrong password" (avoid user enumeration) — `AuthService` returns `Optional.empty()` for both.

### 3.10. Audit, tamper-evidence & additional controls

- **Append-only audit** ✅ (`AuditService` + `audit_events`): all high-risk actions (PUBLISH, UPDATE, CANCEL, DENIED, RETRY, DELIVERY_FAILED, SUPERSEDED, DEDUP_SUPPRESS, ALERT_FULLY_ACKED) record actor/scope/outcome/correlationId. Best-effort: an audit write error is logged but **does not break the command path** (this trade-off needs review for real deployment — see §7).
- **Dual operator approval** (blueprint §9, 🔧 optional): for non-emergency training workflows; a demo may require 2 approvals before publishing a simulation scenario to a wide target set. **Not** a rule for real emergency alerts without an approved safety process.
- **Tamper-evident SHA-256 Audit Hash-Chain (✅):** additive migration `004_audit_hash_chain.sql` (SQLite) & `db/pg/004_audit_hash_chain.sql` (PostgreSQL) preserves exact **26 tables**, adding `seq_no` (`UNIQUE INDEX idx_audit_events_seq_no`), `prev_hash`, `entry_hash` on `audit_events`. `AuditRepo.computeEntryHash(...)` computes SHA-256 over unambiguous length-prefixed fields (`null;` vs `<charLength>:<value>;`, `<seqNo>;`), verified offline/online via `./run verify-audit` (`AuditVerifyMain`) and `GET /api/admin/audit/verify` (1-byte tampering detected at exact `seq_no`, exit code `1`, even after dropping `003` triggers). **Honest limitation:** anchoring `headHash` (exposed on `/api/health`) externally is still needed to prevent a DB administrator from rewriting the entire history.
- **W3C Enveloped CAP 1.2 XML-DSig (✅):** `CapXml` signs `/cap/{id}.xml` with RSA-SHA256 (`<Signature xmlns="http://www.w3.org/2000/09/xmldsig#">`, `CAP-v1.2.xsd` compliant); `CapXml.verifySignature` disables XXE/DTD, enables `secureValidation=true`, pins caller `PublicKey`, and requires strictly `[Transform.ENVELOPED]`.
- **Connection bounds, WS `Origin` & `--ws-tls` (`wss://`, ✅):** `TlsGateway` enforces `maxConnections` (512) and 10 s pre-auth timeout; `StatusFeedServer` (`:9444`) supports `--ws-tls` (`wss://`), caps HTTP headers (64 lines / 16 KiB) & control frames (`<= 125 B`), normalizes `Origin` to lowercase (stripping `/`), adds dev origins only when `--bridge-origins` is unset, and rejects blank `Origin:` with `403 Forbidden`.
- **Password-guessing & anti-split-brain HA protection (`AuthRateLimiter` + `haEpoch` + PostgreSQL leader fencing, ✅):** `AuthRateLimiter` guards both `AUTH_OPERATOR`/`AUTH_DEVICE` (`:9443`) and `HA_AUTH` (`:9448`, `MAX_HA_CONNECTIONS=8`) before Argon2id 19 MiB; `HaStandbyAgent` blocks promotion before `everAuthenticated` or on `SSLException`. **Anti-split-brain hardening:** (1) **monotonic persisted `haEpoch`** (`1 -> 2 -> 3` across promotions/restarts) stored in `HA_PROMOTED` audit payload `{epoch, previousPrimary, recoveredDeliveries}`, carried on `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT`, exposed on `/healthz` and `/api/health`, rejecting stale-epoch heartbeat/auth so a returning old Primary cannot hijack an active cluster (`5/5` `HaActiveStandbyIntegrationTest` PASS); (2) **Shared-PostgreSQL leader fencing** via dedicated keeper `Connection` (`tcpKeepAlive=true`, unlocked/closed last in `AegisServer.close()`) acquiring `SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` — refuses a 2nd Primary startup (`IllegalStateException`), keeps a partitioned Standby fenced (`haFenced=true`, `tlsPort=-1`) while Primary holds the lock, and immediately acquires lock + advances `haEpoch` on Primary loss (`2/2` `ServerPostgresIntegrationTest` PASS on native PG 18.3).
- **TLS Java serialization + JEP 290 & CLI ergonomics (✅):** `AlertArchive` (Lesson 6, `:9449`) serves over **TLS** with bounded virtual threads (`Semaphore(16)`, 10 s timeout) and JEP 290 `ObjectInputFilter` (`./run archive`); under `--require-mtls` (+ `--lan-status`), forces loopback-only bind + `setNeedClientAuth(true)` and `AlertArchiveMain` accepts `--client-keystore`/`--client-keypass` (`AEGIS_CLIENT_KEYSTORE`/`PASS`). **TLS RMI (Lesson 9, `:9446`)** enforces `rmi+tls://`, JEP 290 on **server + registry + client** (tightened `RmiStatsMain.FILTER`), plus optional `--rmi-token` and `--require-mtls`. `AuditVerifyMain`, `AlertArchiveMain`, and `RmiStatsMain` all support `-h`/`--help` (exit `0`). `AegisServer.isVirtualOrIgnoredInterface` filters container/VM interfaces `br-`, `veth`, `virbr`, `podman`, `cni`, `flannel` (plus `utun`/`bridge`/`vmnet`/`docker`/`virtual`).
- **Scoped Ed25519 multicast** ✅: `ALERT_HINT` includes `floorNumber`/`zoneCode` inside the Ed25519 signature; clients drop forged, >30 s skewed, or out-of-scope hints before issuing `SYNC_REQUEST`.
- **PII minimization** (blueprint §9): collect only the personal data needed for ACK_USER accountability; bounded retention (NFR-012).
- **Credential rotation/revocation** (FR-003): devices/users can rotate credentials and be disabled; `enabled=0` blocks authentication immediately.

---

## 4. RBAC matrix (role x action x scope)

### 4.1. Roles in source code

`aegis.protocol.Role` ✅ has **5** values: `SYSTEM_ADMIN, SECURITY_OPERATOR, FLOOR_MANAGER, EMPLOYEE, DEVICE`.

**Blueprint persona §1.1 → Role mapping:**

| Persona (blueprint) | Role in code | Notes |
|---|---|---|
| System Administrator | `SYSTEM_ADMIN` | Manages buildings/devices/users/grants/retention/policy. |
| Emergency Operations Controller | `SECURITY_OPERATOR` (building-wide grant) or `SYSTEM_ADMIN` | Coordinates incidents/alerts by building/floor. |
| Security Operator | `SECURITY_OPERATOR` | Publish/cancel in the granted scope; cannot change own permissions. |
| Floor Manager | `FLOOR_MANAGER` | Publish only to floors in scope; cannot extend targets with arbitrary payload. |
| Employee | `EMPLOYEE` | Receive alerts + ACK_USER; personal identity if accountability is needed. |
| Device Agent | `DEVICE` | Device identity, local storage, ACK_RECEIVED, heartbeat, sync. |
| Instructor/Observer | *(not a Role enum value)* | **Read-only** demonstration mode, cannot publish real alerts. |

### 4.2. Action matrix

Cell convention: **✓** = allowed; **✗** = denied (deny-by-default); **S** = allowed *within scope* (see §4.3). Server→client commands (`ALERT_PUSH`, `CANCEL_PUSH`, `COMMAND_RESULT`, `SYNC_RESULT`, `SERVER_HELLO`, `AUTH_RESULT`, `HEARTBEAT_ACK`, `STATUS_*`) are not client-initiated and are not listed as client permissions.

| Action group (MessageType) | SYSTEM_ADMIN | SECURITY_OPERATOR | FLOOR_MANAGER | EMPLOYEE | DEVICE | Scope / condition |
|---|---|:--:|:--:|:--:|:--:|---|
| User/device enrollment, role grants, retention/policy administration | ✓ | ✗ | ✗ | ✗ | ✗ | System-wide; no self-elevation |
| `INCIDENT_CREATE`, `INCIDENT_TRANSITION` | ✓ | S | S | ✗ | ✗ | In granted building (SECOPS) / floor (FM) — *design* |
| `ALERT_CREATE`, `ALERT_PUBLISH` | ✓ | S | S | ✗ | ✗ | **`ScopedRBAC.canPublish` ✅**; building/floor scope from DB |
| `ALERT_UPDATE`, `ALERT_CANCEL` | ✓ | S | S | ✗ | ✗ | Must match the scope of the alert being edited/cancelled — *router check* |
| `STATUS_SUBSCRIBE` (dashboard read) | ✓ | S | S | ✗ | ✗ | Read in scope; Instructor/Observer read-only demo mode |
| `ACK_RECEIVED` | ✗ | ✗ | ✗ | ✗ | ✓ | Only for the **authenticated device's own** delivery |
| `ACK_USER` | ✗ | ✗ | ✗ | ✗ | ✓ | Human gesture over an authenticated device session (`userId` in payload ignored under shared lab secret; tracked separately via `userAcknowledged`) |
| `ACK_CANCEL` | ✗ | ✗ | ✗ | ✗ | ✓ | Cancellation receipt to the correct device |
| `SYNC_REQUEST` | ✗ | ✗ | ✗ | ✗ | ✓ | Own device state only |
| `HEARTBEAT` | ✓ | ✓ | ✓ | ✗ | ✓ | Keepalive of an authenticated session |
| `AUTH_OPERATOR` | ✓ | ✓ | ✓ | ✓ | ✗ | Operator authentication (Argon2id) |
| `AUTH_DEVICE` | ✗ | ✗ | ✗ | ✗ | ✓ | Device authentication (Argon2id) |
| `HELLO`, `LOGOUT` | ✓ | ✓ | ✓ | ✓ | ✓ | Session lifecycle |

> **Enforcement status:** `MessageRouter` is the single auth gate: it rejects application messages before `AUTH_*`, separates device/operator sessions, and calls `ScopedRBAC.canPublish` with grants **reloaded from the DB on every privileged command** (revocation is immediate). `RbacService` loads only `PUBLISH` grants. The matrix above is enforced end-to-end alongside the SHA-256 audit hash-chain (`004_audit_hash_chain.sql`); dual approval remains a design extension.

### 4.3. Scope rules by role (source: DB `role_grants`)

| Role | Publish scope | Mechanism |
|---|---|---|
| `SYSTEM_ADMIN` | All buildings/floors/zones | `canPublish → true` |
| `SECURITY_OPERATOR` | Granted building (all its floors) | `Grants.coversBuilding(buildingId)`; grant with `floor_id=NULL` → whole building |
| `FLOOR_MANAGER` | Only the granted floor within the granted building | `Grants.coversFloor(buildingId, floorId)`; grant with a specific `floor_id` |
| `EMPLOYEE` | No publish | `canPublish → false` |
| `DEVICE` | No publish | `canPublish → false` |

- `Grants.none()` (empty) → every scoped role is denied.
- `RbacService.canPublish` substitutes `floorId=null` with `BUILDING_WIDE_FLOOR="*"` (does not match a specific floor grant) → only SYSTEM_ADMIN or a building-wide grant passes.
- **Target snapshot** resolved from the DB (`TargetResolver.resolveBuilding/resolveFloor/resolveZone`), not from client payload; an empty target set → `NO_TARGETS` (explicit error, no silent broadcast).

---

## 5. Control ↔ NFR/FR ↔ test mapping

| Control | NFR/FR | Test (TEST-PLAN) | Chaos |
|---|---|---|---|
| TLS truststore verify, no trust-all | NFR-009, FR-001 | T-05, T-06 | C09 |
| RBAC scope per command, deny-by-default | NFR-008, FR-006 | T-07 | C08 |
| Immutable target snapshot | FR-009 | T-08 | — |
| Argon2id, disabled account | FR-003 | T-06 | C09 |
| requestId idempotency | FR-016 | T-09, T-10 | C03 |
| 64KiB frame + depth + strict parse | NFR-010, FR-002 | T-01..04 | C10 |
| Bounded queue + slow-client | NFR-011 | T-23 | C16, C04 |
| Session expiry / reconnect / tombstone | FR-004, FR-015, FR-017 | T-15..17 | C05, C12 |
| Mask secrets in logs | NFR-016 | T-28 | — |
| Sanitized errors | NFR-017 | T-01..04 (ERROR) | C10 |
| UDP spoof / multicast untrusted | FR-031, FR-032 | T-24, T-25 | C13, C14 |
| Append-only audit | FR-020 | T-07 (deny audited) | C08 |

---

## 6. Guide: Internal Root CA, Truststore & mTLS (`scripts/gen-server-cert.sh`)

```bash
# 1) Internal Root CA (aegis-ca.p12/.crt) + Primary cert (CN=AEGIS-BLD-A, auto LAN IP SAN, eku=serverAuth,clientAuth) + unified truststore
bash scripts/gen-server-cert.sh certs aegis-demo
# 2) HA Standby node cert (eku=serverAuth,clientAuth) and optional Docker SANs
bash scripts/gen-server-cert.sh certs aegis-demo --node standby
# 3) mTLS client cert (strictly eku=clientAuth)
bash scripts/gen-server-cert.sh certs aegis-demo --client-cert dev01
```

- Copy `certs/aegis-truststore.p12` (CA public cert only) to secondary LAN hosts; Python `scripts/ebsp.py` and ESP32-S3 `gen_server_cert_h.py` prefer `certs/aegis-ca.crt`.
- For `docker-compose.yml` `--profile cluster`, add `--extra-san dns:node1` on Primary and `--node standby --extra-san dns:node2` on Standby.
- Under `--require-mtls`, pass `--client-keystore certs/client-dev01.p12 --client-keypass aegis-demo` (or set `AEGIS_CLIENT_KEYSTORE`/`AEGIS_CLIENT_KEYPASS`) to `./run client`, `./run operator-ui`, `./run rmi`, and `./run archive` (`AlertArchiveMain`).

### 6.5. Limitations of the Internal Root CA (MUST be stated in the defense)

1. **Not a public CA:** browsers/OS do not trust `aegis-ca.crt` by default (required for `--ws-tls`); no OCSP/CRL revocation.
2. **Public lab defaults:** `aegis-demo` and default seeded passwords are lab-only; production requires `--unique-device-secrets`, `--require-mtls`, secret rotation, and KMS/HSM.

---

## 7. OWASP checklist

Status: **Met** ✅ · **Partial/demo** 🟡 · **Designed (awaiting gateway)** 🔧 · **Not done** ✗.

### 7.1. OWASP Authorization Cheat Sheet

| # | OWASP recommendation | AEGIS current state | Status | Evidence |
|---|---|---|---|---|
| A1 | Enforce least privilege | Scoped roles; EMPLOYEE/DEVICE cannot publish; minimal grants | ✅ | `ScopedRBAC`, `Grants` |
| A2 | Deny by default | `Grants.none()` → denied; unmatched role → false | ✅ | `ScopedRBAC.canPublish` |
| A3 | Check authorization at EVERY request/command | `MessageRouter.requireOperator`/`requireDevice` checks type against role before services | ✅ | `MessageRouter.java:293-319`; `ScopedRBACTest` |
| A4 | Prevent horizontal/vertical escalation | Building/floor scope from DB; no self-service privilege change | ✅ | `RbacService.grantsFor`; router |
| A5 | Do not trust client-supplied role/scope | Server derives scope from DB, ignores client metadata | ✅ | blueprint §7.2; `TargetResolver` |
| A6 | Log authorization violations (attributable) | DENIED audit + actor/scope/correlationId | ✅ | `AuditService`; router records DENIED |
| A7 | Fail safely on check errors | `Objects.requireNonNull`; null grants → none | ✅ | `ScopedRBAC`, `Grants` |
| A8 | Test deny-by-default + abnormal conditions | `ScopedRBACTest`, `RbacServiceTest` (T-07, C08) | ✅ | 76 core tests + 8 RbacService tests |
| A9 | Separate authentication ≠ authorization | `AuthService` (identity) ≠ `RbacService` (scope) | ✅ | two separate services |

### 7.2. OWASP Session Management Cheat Sheet

| # | OWASP recommendation | AEGIS current state | Status | Evidence |
|---|---|---|---|---|
| S1 | Session ID entropy ≥ 64 bit, CSPRNG | UUIDv4 = 122-bit entropy (`SecureRandom`) | ✅ | `Json.uuid()` |
| S2 | Session ID length ≥ 128 bit, meaningless content | 128-bit UUID, no PII | ✅ | `Json.uuid()` |
| S3 | Session ID is not authorization evidence outside the authenticated connection | Role/scope checked per command on the session | ✅ | PROTOCOL §7.4; router |
| S4 | Idle + absolute expiry | Heartbeat suspect (10s/3 misses) ✅ + **8h Operator absolute TTL** (`--operator-ttl-ms`) ✅ + 30m WebBridge Bearer ✅ | ✅ | `ClientSession`, `SessionRegistry.sweep`, `WebBridgeServer` |
| S5 | Renew session ID on privilege change / against fixation | Reconnect creates new session; DB grants reloaded per command; in-place renewal pending | 🟡 🔧 | UC-03; `MessageRouter` |
| S6 | Session revocation (logout/revoke) | `LOGOUT`, `/api/operator/logout`, `/api/admin/logout`, `closeUser`/`closeDevice` (3.5 ms) | ✅ | `SessionRegistry`, `WebBridgeServer` |
| S7 | Protect session store from exposure | Sessions in server RAM; raw tokens not persisted | ✅ | `SessionRegistry` (ConcurrentHashMap) |
| S8 | No session ID leak via URL/log | sessionId not logged; TLS channel | 🟡 🔧 | masking filter §3.8 |
| S9 | TLS protects the session exchange channel | TLS 9443, truststore verification | ✅ | `TlsSupport`; NFR-009 |

### 7.3. OWASP Password Storage Cheat Sheet

| # | OWASP recommendation | AEGIS current state | Status | Evidence |
|---|---|---|---|---|
| P1 | No plaintext storage | Only Argon2id hashes | ✅ | `users.password_hash`, `devices.credential_hash` |
| P2 | Use Argon2id (memory-hard) | `Argon2Factory.Argon2Types.ARGON2id` | ✅ | `Argon2idHasher` |
| P3 | Minimum parameters m=19 MiB, t=2, p=1 | **Default m=19 MiB (`19456 KiB`), t=2, p=1** (OWASP RFC 9106 compliant) | ✅ | `ServerConfig`, `Tier2SecurityAndFeaturesTest` |
| P4 | Unique salt per password | Argon2id generates salt embedded in `$argon2id$` | ✅ | `Argon2idHasher.hash` |
| P5 | No fast hash (SHA-256) for passwords | SHA-256 only for idempotency payload_hash | ✅ | `AlertService.sha256` (not passwords) |
| P6 | Wipe secrets from memory | `wipeArray(char[])` in finally | ✅ | `Argon2idHasher` |
| P7 | Safe verify, no crash on bad hash | `$argon2id$` prefix check; malformed → false | ✅ | `Argon2idHasher.verify` |
| P8 | Pepper (optional defense-in-depth) | Not used | ✗ | recommend adding a key outside the DB |
| P9 | Rotate/revoke credentials | `enabled=0` blocks auth; rotation via hash update | ✅ 🟡 | `AuthService`; FR-003 |
| P10 | No password logging | No credential logging; wipe | ✅ 🟡 | §3.8; T-28 |

---

## 8. Security limitations & unfinished work (honest)

1. 🔧 **No per-second wire frame quota yet.** In place: auth gate, pre-auth TTL, `maxConnections` (512 TLS / 8 HA), `AuthRateLimiter` on both `:9443` and `:9448`, WS header/frame caps, and 64 KiB frame limit.
2. ✅ **8h Operator absolute TTL (`SESSION_TTL_EXPIRED`)**, **in-memory Operator/Admin Bearer tokens + `POST /api/admin/logout`**, **`ADMIN_QUERY(DEVICES)` `<= 50 KiB` wire budget**, **OWASP Argon2id 19 MiB default**, **SHA-256 Audit Hash-Chain (`004` + `./run verify-audit`)**, **CAP 1.2 XML-DSig**, **Internal Root CA + `HTTPS` SAN (incl. `LoopbackEbspClient`) + strict ESP32 `SERVER_HELLO` `nonce`/`serverId` + `--require-mtls` + `--ws-tls`**, **monotonic persisted `haEpoch` + Shared-PostgreSQL `pg_try_advisory_lock` leader fencing**, **TLS RMI (`:9446`) + TLS `AlertArchive` (`:9449`, loopback+mTLS guard)** are implemented and verified (**`695 / 695` tests PASS**: `609` Java + `61` Dashboard + `25` Python — with `verify-2026-12-25.log` recording the `663/663` Tier-2 baseline before +32 PR #23–#24 regression tests — plus **12/12 physical ESP32-S3 hardware checks H01–H12 & `3.63 s` physical HA failover PASS**, independent peer-review `PASS` with 0 open findings).
3. 🟡 **No centralized log masking filter**; secret protection relies on call-site discipline, `WebBridgeServer` error scrubbing, and T-28 scans.
4. 🟡 **Public lab passwords in fast-start mode** (though `--unique-device-secrets` + `--require-mtls` are available) → production needs KMS/HSM and rotated credentials.
5. 🔧 **Dual-approval, external pepper, scheduled Ed25519 key rotation, and external `headHash` anchoring** remain production upgrades.
6. **Self-managed Internal Root CA** has no public trust root or OCSP/CRL; browsers need to trust `certs/aegis-ca.crt` when `--ws-tls` is enabled.
7. **SQLite HA RPO window:** SQLite WAL Active-Standby HA replicates via `VACUUM INTO` snapshots (eliminated in Hybrid `--db-type postgres` mode sharing one PostgreSQL DB, which also prevents dual-active split-brain via `pg_try_advisory_lock` + monotonic persisted `haEpoch`).
8. **Not a certified life-safety system**; every scenario is SIMULATION/TRAINING.

---

## 9. References

1. `docs/plan/AEGIS_MASTER_BLUEPRINT.md` — §9 (Security & privacy), §7 (EBSP/2.0), §3 (NFR-008..018), §5 (invariants), §6 (architecture), §12 (chaos), §16 (Q&A).
2. `docs/design/PROTOCOL.md` — EBSP/2.0 wire contract (framing, envelope, idempotency, message catalog, TLS primary / multicast advisory).
3. OWASP **Authorization** Cheat Sheet — https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html
4. OWASP **Session Management** Cheat Sheet — https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html
5. OWASP **Password Storage** Cheat Sheet — https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html
6. IETF **RFC 9106** — Argon2 Inputs and Outputs (Argon2id parameters).
7. IETF **RFC 8085** — UDP Usage Guidelines (unreliable multicast/discovery).
8. Oracle Java SE — `SSLSocket` / `SSLServerSocket` / `TrustManagerFactory` / `KeyStore`.
9. OASIS **CAP 1.2** — XML export via `/cap/*`, validated against the official `CAP-v1.2.xsd` in `CapXmlTest`; severity/urgency/certainty kept separate from broadcast priority. IETF **RFC 8032** — Ed25519 (multicast hint signatures).
10. Cross-checked source code: `aegis.protocol.{Protocol,FrameCodecImpl,Role,MessageType,Priority}`, `aegis.core.{ScopedRBAC,Grants,AckLedger,DedupIndex,RetryPolicy,PriorityScheduler,TargetResolver}`, `aegis.server.{AuthService,Argon2idHasher,RbacService,SessionRegistry,ClientSession,BoundedWriterQueue,FanoutEngine,AlertService,AuditService,ServerStore}`, `aegis.client.{TlsSupport,ClientConfig,InboxStore}`, `aegis-network-lab` (lab-guide.md), `scripts/gen-server-cert.sh`.
