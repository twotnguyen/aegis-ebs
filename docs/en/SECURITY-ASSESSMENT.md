Language: English | Vietnamese original: docs/design/SECURITY-ASSESSMENT.md

# INDEPENDENT SECURITY ASSESSMENT — AEGIS-EBS (Tier-2: 2A + Hybrid)

> Security review document grounded in the current `main` source code (`Tier-2 2A + Hybrid`, verified by **`695 / 695` automated tests PASS** + **`12/12` physical ESP32-S3 hardware checks & `3.63 s` HA failover PASS** + independent peer review `PASS` with `0` open findings in [`docs/reviews/tier2-hybrid-review.md`](../reviews/tier2-hybrid-review.md)). Clearly distinguishes **implemented** (✅), **lab/demo-level** (🟡), and **production operational upgrades** (🔧). **SIMULATION / TRAINING ONLY.**

## 1. Scope & trust boundaries
The system enforces strict boundaries across four planes and **9 network services** (+ Vite `:5173`):
- **Command & Delivery planes (`:9443` TLS 1.3 / optional `--require-mtls`):** single authoritative EBSP/2.0 channel anchored by a 2-tier **Internal Root CA (`certs/aegis-ca.p12`/`.crt`)**. Built-in Java `WebBridgeServer` (`127.0.0.1:9445`, **no Python bridge at runtime**) uses RAM-only Bearer tokens and forwards commands over pinned loopback TLS (`LoopbackEbspClient` with `HTTPS` endpoint ID).
- **Persistence & HA plane (`db/001..004` SQLite WAL default == `db/pg/001..004` PostgreSQL 18.3 + HikariCP, exact 26 tables; HA TLS `:9448`):** tamper-evident SHA-256 audit hash-chain (`004_audit_hash_chain.sql`) and anti-split-brain Active-Standby HA (`haEpoch` + PG `pg_try_advisory_lock`).
- **Read-only Observability & Auxiliary planes:** WS/WSS `:9444` (`--ws-tls`, strict `Origin` `403`), **TLS RMI `:9446`** (loopback, 3-sided JEP 290 + `--rmi-token`/mTLS), HTTP `:9447` (`/healthz`, `/metrics`, `/cap/{id}.xml` **W3C Enveloped CAP 1.2 XML-DSig `RSA-SHA256`**), **TLS `AlertArchive` `:9449`** (Lesson 6, `Semaphore(16)` + JEP 290 + forced loopback mTLS under `--require-mtls`).
- **Discovery & Advisory plane (UNTRUSTED):** UDP Discovery `:9999` + Scoped Ed25519 Multicast `239.10.10.10:9998`. Only an authenticated TLS channel may display or mutate alerts.

## 2. Verification of implemented controls (Tier-2)
| Control | Status | Evidence |
|---|---|---|
| **2-Tier Internal Root CA, `HTTPS` SAN & `--require-mtls`** | ✅ | `scripts/gen-server-cert.sh` issues Root CA (`certs/aegis-ca.p12`/`.crt`) + node leaf certs (`CN=AEGIS-BLD-A`, `EKU=serverAuth,clientAuth`) + client mTLS certs (`EKU=clientAuth`). All Java clients (`TlsSupport.createVerifiedSocket`, `LoopbackEbspClient`) enforce `HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId`; ESP32-S3 pins `certs/aegis-ca.crt` and strictly validates `SERVER_HELLO` `nonce`/`serverId` (`LinkResult::BadCert` on missing/null). No trust-all anywhere. |
| **Auth gate & brute-force rate limit** | ✅ | `MessageRouter` rejects all application messages before `AUTH_*` (`NOT_AUTHENTICATED`); `AuthRateLimiter` enforces per-IP token bucket on both `:9443` and HA `:9448` **before** Argon2id (attempt 11 → `RATE_LIMITED`). |
| **Scoped RBAC deny-by-default & instant revocation** | ✅ | `RbacService.grantsFor` reloads `role_grants` from DB per command; `ScopedRBAC.canPublish` isolates building vs floor scope; `ADMIN_USER_TOGGLE` / `ADMIN_DEVICE_TOGGLE` closes open TLS sockets in **`3.5 ms`** (`closeUser()`/`closeDevice()`). |
| **OWASP Argon2id `19 MiB` & `--unique-device-secrets`** | ✅ | `ServerConfig` defaults to **OWASP Argon2id `19 MiB` (`19,456 KiB`, `t=2, p=1`, RFC 9106)**, wiping `char[]` buffers; `--unique-device-secrets` writes per-device credentials atomically with `0600` permissions. |
| **Frame cap, JSON depth & `ADMIN_QUERY` budget** | ✅ | `FrameCodecImpl` rejects `L > 65536` BEFORE allocation, enforces strict UTF-8 (`REPORT`), single JSON object, `maxNestingDepth=32`, `version==2`, `MessageType` enum; `ADMIN_QUERY(DEVICES)` enforces `<= 50 KiB` wire budget + DB `totalCount`/`query`/`floorNumber`. |
| **Bounded writer queue & backpressure** | ✅ | `BoundedWriterQueue` 256/session, priority eviction (`CRITICAL` preserved), slow-client disconnect + `SLOW_CLIENT_DISCONNECT` audit + `aegis_slow_client_drops_total` metric. |
| **Pre-auth TTL, 8h absolute Operator TTL & Bearer logout** | ✅ | `TlsGateway` enforces 10 s pre-auth TTL + `maxConnections=512`; `ClientSession` enforces **8h absolute Operator TTL** (`SESSION_TTL_EXPIRED`); `WebBridgeServer` uses RAM-only Bearer tokens (zero `localStorage`, 30m idle, max 32 sessions, `POST /api/operator/logout` & `POST /api/admin/logout`). |
| **SHA-256 Audit Hash-Chain (`004`) & Append-Only (`003`)** | ✅ | `003_audit_append_only.sql` blocks `UPDATE`/`DELETE`; `004_audit_hash_chain.sql` (SQLite & PG, exact 26 tables) links `seq_no` (`UNIQUE idx_audit_events_seq_no`), `prev_hash`, `entry_hash` via length-prefixed SHA-256; verified by `./run verify-audit` and `GET /api/admin/audit/verify` (detects 1-byte tampering). |
| **W3C Enveloped CAP 1.2 XML-DSig** | ✅ | `/cap/{id}.xml` validated against official `CAP-v1.2.xsd` and signed with `RSA-SHA256` (`[Transform.ENVELOPED]`, XXE/DTD disabled, `secureValidation=true`); 1-char tamper and wrong-key rejected (`CapXmlTest`). |
| **Hardened WS/WSS, TLS RMI & TLS `AlertArchive`** | ✅ | `:9444` supports `--ws-tls` (`wss://`) + strict lowercase `Origin` (`403` on blank/foreign); `:9446` TLS RMI (`rmi+tls://`) enforces 3-sided JEP 290 + `--rmi-token`/mTLS; `:9449` TLS `AlertArchive` enforces `Semaphore(16)` + JEP 290 + forced loopback mTLS under `--require-mtls`. |
| **Active-Standby HA anti-split-brain** | ✅ | `:9448` HA TLS replication combines `everAuthenticated`/`SSLException` guards, monotonic persisted `haEpoch` (`1→2→3`, rejecting stale epochs), and Shared-PostgreSQL `pg_try_advisory_lock` leader fencing (`5/5` HA + `2/2` native PG 18.3 server ITs PASS). |
| **`requestId` idempotency, ACK ownership & sanitized errors** | ✅ | `alert_operations.request_id UNIQUE` + SHA-256 `payload_hash` (`CONFLICT` on mismatch); `DeliveryRepo.recordAck` verifies device ownership + SQL rank guard; `INTERNAL` errors sanitized (no SQL/stack trace leaked, NFR-017); fixed-width 9-digit nanosecond timestamps (`Sql.TS`/`Json.ts`). |

## 3. Threat model (STRIDE)
| ID | Threat | STRIDE | Control | Test | Status |
|---|---|---|---|---|---|
| T1 | Rogue LAN spoof discovery / multicast forge | Spoofing / Tamper | UDP nonce echo + Internal Root CA pin + `HTTPS` SAN + `CN==serverId` + strict `SERVER_HELLO` `nonce`/`serverId` (Java & ESP32) + scoped Ed25519 `ALERT_HINT` | T-24, T-25, C13, C14 | ✅ blocked |
| T2 | Stolen device credential | Spoofing | OWASP Argon2id `19 MiB`, `--unique-device-secrets` (`0600`), `--require-mtls`, instant `closeDevice()` | T-06, C09 | ✅ (🟡 lab default secret unless flags enabled) |
| T3 | Session replay / stale session | Replay | UUIDv4 (122-bit) + TLS 1.3 + 10 s pre-auth TTL + **8h Operator absolute TTL** + RAM-only Bearer + `logout` | T-13..17, C09 | ✅ |
| T4 | Role escalation | Elevation | Server-side DB-reloaded RBAC on every command (`ScopedRBAC`), `3.5 ms` revocation | T-07, C08 | ✅ |
| T5 | Out-of-scope broadcast | Elevation | Immutable `TargetResolver` snapshot + building/floor grant isolation | T-08, C08 | ✅ |
| T6 | Malformed / oversize frame | DoS / Tamper | Pre-allocation `64 KiB` cap, `ADMIN_QUERY` `<= 50 KiB`, strict UTF-8/JSON, `maxNestingDepth=32` | T-01..04, C10 | ✅ |
| T7 | Slow-client exhaustion | DoS | `BoundedWriterQueue` 256 + priority eviction + disconnect + `aegis_slow_client_drops_total` | T-23, C16 | ✅ |
| T8 | Log exposure | Info disclosure | Sanitized errors ✅; `wipeArray` ✅; centralized log-masking filter 🔧 | T-28 | 🟡 |
| T9 | Privileged misuse / audit tampering | Repudiation / Tamper | Append-only triggers (`003`) + **SHA-256 Audit Hash-Chain (`004`)** + `./run verify-audit` ✅; external `headHash` anchor & dual-approval 🔧 | FR-020, C08 | ✅ (🔧 off-host anchor) |
| T10 | DB file exposure | Info disclosure | OWASP Argon2id `19 MiB`, PII minimization, `0600` secret file; disk encryption/KMS 🔧 | NFR-012, NFR-016 | 🟡 |

## 4. RBAC matrix (role × action × scope)
| Role | Publish / Cancel | Read status (`status/1`) | Admin (`ADMIN_*`) | Scope |
|---|---|---|---|---|
| `SYSTEM_ADMIN` | ✅ | ✅ | ✅ | Global |
| `SECURITY_OPERATOR` | ✅ | ✅ | ❌ | Granted building |
| `FLOOR_MANAGER` | ✅ | ✅ (floor grant) | ❌ | Granted floor only |
| `EMPLOYEE` | ❌ | ❌ (subscribe denied) | ❌ | Receive + `ACK_USER` |
| `DEVICE` | ❌ | ❌ | ❌ | Self ACK + `DEVICE_SOS` |

## 5. Residual risks & production recommendations (honest)
- 🟡 **Self-managed Internal Root CA:** no public trust root or OCSP/CRL revocation; browsers must trust `certs/aegis-ca.crt` when `--ws-tls` is enabled. Production should use an enterprise PKI/KMS/HSM with revocation and rotation.
- 🟡 **Public lab defaults in fast-start mode:** default demo passwords (`*-demo-secret`) and shared `device-demo-secret` are lab-only; production must use `--unique-device-secrets`, `--require-mtls`, and a secret manager.
- 🟡 **Edge SQLite HA RPO window:** snapshot replication (`VACUUM INTO`) between intervals has a small RPO window on sudden Primary crash (eliminated in Hybrid `--db-type postgres` shared PostgreSQL mode with `pg_try_advisory_lock` leader fencing).
- 🔧 **Production operational hardening:** per-client frames/sec wire quota, centralized Logback secret-masking filter, external WORM/S3 anchoring of `auditHeadHash`, external Argon2 pepper, and optional dual-operator approval.

## 6. OWASP checklist (summary — see [`SECURITY.md`](SECURITY.md) §7 for full table)
- **Authorization:** deny-by-default ✅; DB-reloaded check on every command ✅; building/floor scope isolation ✅; client role never trusted ✅; denied actions hash-chain audited ✅.
- **Session Management:** UUIDv4 entropy 122 bits ✅; TLS 1.3 + optional mTLS ✅; 10 s pre-auth TTL ✅; **8h Operator absolute TTL** ✅; RAM-only WebBridge Bearer + explicit `logout` ✅; `3.5 ms` revocation ✅.
- **Password Storage:** **OWASP Argon2id `19 MiB` (`19,456 KiB`, `t=2, p=1`) default** ✅; unique salt ✅; `char[]` wipe ✅; `--unique-device-secrets` (`0600`) ✅; external pepper 🔧.

## 7. Conclusion
In Tier-2 (`2A + Hybrid`), all major pre-Tier-2 security gaps (Argon2id 19 MiB, 8h absolute Operator TTL, `--ws-tls`, Internal Root CA + mTLS, SHA-256 audit hash-chain, CAP 1.2 XML-DSig, TLS RMI & TLS `AlertArchive` JEP 290, HA anti-split-brain fencing, `ADMIN_QUERY` `<= 50 KiB` cap, and explicit Admin logout) have been implemented and verified across **`695 / 695` automated tests PASS** (`609` Java + `61` Dashboard + `25` Python; `docs/evidence/verify/verify-2026-12-25.log` records the `663/663` Tier-2 baseline before +32 PR #23–#24 regression tests), **`12/12` physical ESP32-S3 hardware checks + `3.63 s` HA failover PASS**, and an independent peer review (`PASS`, 0 open findings). Remaining gaps are clearly scoped production-deployment operations (public CA/OCSP, KMS, off-host `headHash` anchoring, centralized log-masking filter, per-second wire frame quota). Full details: [`SECURITY.md`](SECURITY.md).
