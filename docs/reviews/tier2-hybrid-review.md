# Independent Peer Review — Tier-2 (2A + Hybrid) on `feat/tier2-hybrid-10`

- **Reviewer:** `t2-reviewer` (independent read-only audit)
- **Branch:** `feat/tier2-hybrid-10` (72 modified files + 17 new files vs `main`)
- **Date:** 2026-12-25
- **Round-1 Verdict:** `CHANGES_REQUESTED` (1 `P0-Blocker` · 3 `P1-High` · 6 `P2-Medium` · 4 `P3-Low/Nit`)
- **Final Verdict (Round-2 Re-Verification):** **`PASS`** (**0 open P0 · 0 open P1 · 0 open P2 · 0 open P3** — all 14 findings verified fixed in source code + empirical cert/EKU checks, zero regressions)

---

## Executive Summary by Audit Axis

| # | Axis | Status | Key Findings |
|---|---|---|---|
| 1 | Persistence & Hash-Chain (`aegis-persistence/`) | **WARN** | Exact 26-table SQLite/PG parity, clean PG/SQLite SQL portability, rank-guarded `recordAttemptAndMarkSent`, HikariCP `AutoCloseable` cleanup all verified. **P2-1** (non-unique `idx_audit_events_seq_no` + SQLite standalone `insertOn` tx gap), **P3-3**. |
| 2 | Active-Standby HA (`aegis-server/`) | **FAIL** | `VACUUM INTO` cleanup, atomic DB swap + `-wal`/`-shm` removal, `RecoveryScanner` + `HA_PROMOTED` hash-chain continuity are solid. **P0-1** (mTLS breaks Standby→Primary), **P1-1** (cold-start / TLS-error split-brain promotion, triggered immediately by `docker-compose.yml` `node1` SAN mismatch), **P1-3** (unbounded HA connections/no auth backoff + slow peer blocks shared `timers`), **P2-3** (shutdown lock inversion). |
| 3 | Sharded `FanoutEngine` (`aegis-server/`) | **PASS** | Strict per-device ordering via `Math.floorMod(deviceId.hashCode(), shards.length)`, atomic `tracked`/`trackedByDevice` CHM bin-lock cleanup, clean N-shard shutdown/interruption, safe cross-shard `cancelAlert`/`resumeDevice`/`onAck`. |
| 4 | Transport & Auth Security (`aegis-server/`, `aegis-client/`, `firmware/`) | **FAIL** | Strong CAP 1.2 XML-DSig (XXE-safe, `secureValidation=true`, singleton key), strong JEP 290 `AlertArchive` & RMI filters, clean Operator absolute TTL, Argon2id 19 MiB default + zero secret leaks. **P0-1** (`--require-mtls` breaks WebBridge, Fleet, HA, RMI with `gen-server-cert.sh` certs), **P2-2** (`WebBridgeServer.withOperator` evicts session on HTTP write `IOException`), **P2-4**, **P2-5**, **P3-2**, **P3-4**. |
| 5 | Client Failover & Trust (`aegis-client/`) | **WARN** | `DiscoveryClient.discoverTrusted()` end-to-end with `gen-server-cert.sh` certs (`CN=AEGIS-BLD-A`, LAN IP SAN) and `AlertClientEngine` HA reconnect/cleanup work cleanly. **P2-4** (second TLS session socket omits `HTTPS` endpoint identification and accepts omitted `SERVER_HELLO` `nonce`/`serverId`). |
| 6 | Dashboard Eco GPU & Bearer UI (`aegis-dashboard/`) | **PASS** | Adaptive Eco GPU loop wakes cleanly on all interactions/alerts/resize/tab return with `dt` clamped (`<= 0.1s`), in-memory Operator Bearer token (zero `localStorage`, `password` stripped), Roll-Call stops on `401/403/404/429`, Audit Verify UI matches `/api/admin/audit/verify`, 100% VI/EN parity. (**P3-4** minor nits only.) |
| 7 | Scripts, Certs & Docker (`scripts/`, `run`, `run.cmd`, `docker-compose.yml`) | **FAIL** | **P0-1** (`eku=serverAuth` breaks mTLS loopback/HA), **P1-1** (`docker-compose.yml` missing `dns:node1` SAN), **P1-2** (`scripts/ebsp.py` fails TLS handshake on Python ≤ 3.12 with CA-signed leaf cert; `ci.yml` embeds leaf cert into ESP32 firmware), **P2-6** (`demo-web.sh` fails on `--ha-role standby` / `--no-bridge` and omits `?ws=wss://...` for `--ws-tls`), **P3-1**. |
| 8 | CI / GitHub Actions (`.github/workflows/ci.yml`) | **WARN** | `PostgresHybridIntegrationTest` & `ServerPostgresIntegrationTest` gracefully skip via `Assumptions.assumeTrue` when `initdb`/`pg_ctl` aren't on `PATH` (Ubuntu puts PG under `/usr/lib/postgresql/*/bin`); all other tests use ephemeral loopback ports. **P1-2** affects Python 3.12 TLS scripts and `ci.yml:117` firmware cert generation. |

---

## Findings

### P0-Blocker

#### `P0-1` — `--require-mtls` breaks `WebBridgeServer`, `JavaFleetManager`, `HaStandbyAgent`, and `./run rmi` (`RmiStatsMain`) with `scripts/gen-server-cert.sh` certs
- **Locations:**
  - `scripts/gen-server-cert.sh:393` (`-ext "eku=serverAuth"` on server/node keystores)
  - `aegis-server/src/main/java/aegis/server/LoopbackEbspClient.java:81-84` (presents `config.keystore()` as client cert for `WebBridgeServer` & `JavaFleetManager`)
  - `aegis-server/src/main/java/aegis/server/HaStandbyAgent.java:81-83` (presents `config.keystore()` as client cert to `HaReplicationServer`, which sets `setNeedClientAuth(config.requireMtls())` at `HaReplicationServer.java:147`)
  - `aegis-server/src/main/java/aegis/server/EbsStatsServer.java:93` (`ss.setNeedClientAuth(requireMtls)`) vs `aegis-server/src/main/java/aegis/server/RmiStatsMain.java:53` (`TlsGateway.clientContext(truststore, trustpass, null, null)` — no client keystore option)
- **Root Cause & Empirical Proof:**
  1. `scripts/gen-server-cert.sh:393` signs `aegis-server.p12` and `aegis-<node>.p12` with **`eku=serverAuth` ONLY** (omitting `clientAuth`).
  2. When `--require-mtls` is enabled (advertised directly in `./run --help`), `LoopbackEbspClient` and `HaStandbyAgent` present `aegis-server.p12` / `aegis-standby.p12` as the **mTLS client certificate** to `TlsGateway` / `HaReplicationServer`.
  3. **Empirically reproduced on this host JVM** against freshly generated `scripts/gen-server-cert.sh` certs via `X509TrustManager.checkClientTrusted(chain, "RSA")`:
     ```text
     RESULT_SERVER_AS_CLIENT: REJECTED -> sun.security.validator.ValidatorException: Extended key usage does not permit use for TLS client authentication
     RESULT_SERVER_AS_SERVER: ACCEPTED
     ```
     (Existing `Tier2SecurityAndFeaturesTest.requireMtlsAcceptsSignedClientCertAndRejectsClientWithoutCert` missed this because it did not enable `.bridge(0)`, `.rmi(0)`, or HA Standby.)
  4. In addition, `RmiStatsMain` passes `null, null` for `clientKeystore` and exposes no `--client-keystore` / `--client-keypass` flags, so `./run rmi` always fails TLS handshake when `--require-mtls` is active on `EbsStatsServer`.
- **Concrete Fix:**
  1. In `scripts/gen-server-cert.sh:393`, set `-ext "eku=serverAuth,clientAuth"` for server/node peer certificates (`aegis-server.p12`, `aegis-<alias>.p12`) while keeping `--client-cert` strictly `-ext "eku=clientAuth"`. (Standard peer-node EKU used by Kubernetes/etcd/Kafka so loopback bridge and HA Standby→Primary mTLS succeed out of the box.)
  2. In `RmiStatsMain.java` (and `./run rmi`), add optional `--client-keystore` / `--client-keypass` (plus `AEGIS_CLIENT_KEYSTORE` / `AEGIS_CLIENT_KEYPASS` env fallback, or default to `certs/aegis-server.p12` when mTLS client cert is needed).
  3. Add a regression test in `Tier2SecurityAndFeaturesTest` running `AegisServer` with real CA-signed certs (`eku=serverAuth,clientAuth`), `.requireMtls(true).bridge(0).rmi(0)`, verifying `/api/operator/login`, `/api/admin/login`, HA Standby sync, and `RmiStatsMain` end-to-end.

---

### P1-High

#### `P1-1` — `HaStandbyAgent` cold-start & TLS-error split-brain auto-promotion (triggered immediately by `docker-compose.yml` `node1` SAN mismatch)
- **Locations:**
  - `aegis-server/src/main/java/aegis/server/HaStandbyAgent.java:101-196`
  - `aegis-server/src/main/java/aegis/server/AegisServer.java:132-141, 217-229`
  - `docker-compose.yml:13-15, 149-151`
  - `scripts/gen-server-cert.sh:349-362`
- **Root Cause & Impact:**
  1. `HaStandbyAgent.runLoop()` sets `lastContactMs = clock.millis()` at line 101 **before ever authenticating** to Primary, and `catch (Exception e)` at line 179 treats **every** failure — including `SSLHandshakeException` (untrusted CA, SAN mismatch, wrong mTLS EKU) and boot-order `ConnectException` — identically to a Primary crash.
  2. After `haFailoverMs` (default 4s), `triggerPromotion()` runs even when `snapshotsReceived == 0` and Standby has **never** connected to Primary. In SQLite mode, `AegisServer.initActiveRuntime(true)` creates a brand-new empty DB (`seedDemo` is skipped because `promoted == true` → 0 buildings/users/devices) and flips to `HaRole.PROMOTED` while the real Primary is still serving (**split-brain**).
  3. **`docker-compose.yml` triggers this 100% deterministically:** `docker-compose.yml:13-15` instructs running `scripts/gen-server-cert.sh` (which emits `SAN=dns:AEGIS-BLD-A,dns:localhost,ip:127.0.0.1,ip:<host-ip>` — **no `dns:node1`**), while `node2` runs `--ha-primary node1:9448` (`docker-compose.yml:150`). `HaStandbyAgent.java:109` enables `HTTPS` endpoint identification → every dial fails with `SSLHandshakeException: No subject alternative DNS name matching node1 found` → 4s later `node2` self-promotes alongside live `node1`!
- **Concrete Fix:**
  1. In `HaStandbyAgent.java`:
     - Track `boolean everAuthenticated = false` (set `true` only after `FRAME_AUTH_OK`). Do **not** trigger auto-promotion if `!everAuthenticated` (and on SQLite require `snapshotsReceived.get() > 0 || Files.exists(config.dbFile())`).
     - Catch `javax.net.ssl.SSLException` explicitly: log `ERROR` ("TLS certificate/hostname verification failed against Primary — will NOT split-brain promote") and do **not** advance failover promotion on TLS trust/SAN failures.
  2. In `docker-compose.yml`: update the cert setup comment to pass `--extra-san dns:node1` (e.g., `bash scripts/gen-server-cert.sh certs aegis-demo --extra-san dns:node1`) or run `node1` with `--node node1` (`aegis-node1.p12`, which gets `dns:aegis-node1`, and point `node2` at `--ha-primary aegis-node1:9448` with service alias `aegis-node1`).
  3. Add unit tests in `HaActiveStandbyIntegrationTest` proving Standby does **not** promote on TLS SAN/CA error or when Primary never came up.

#### `P1-2` — `scripts/ebsp.py:116` breaks TLS verification on Python ≤ 3.12 (including `ubuntu-latest` CI) against CA-signed `aegis-server.crt`; `.github/workflows/ci.yml:117` embeds leaf cert into ESP32 firmware
- **Locations:**
  - `scripts/ebsp.py:115-119` (`cafile=str(CERTS / "aegis-server.crt")`)
  - `.github/workflows/ci.yml:62-67, 115-117`
  - `firmware/zone-beacon/tools/gen_server_cert_h.py:63`
- **Root Cause & Empirical Proof:**
  1. `scripts/gen-server-cert.sh` changed `certs/aegis-server.crt` from a self-signed cert to a **CA-signed leaf (`CA:false`, `Issuer=AEGIS-EBS Internal Root CA`)**, placing the Root CA at `certs/aegis-ca.crt`.
  2. **Empirically verified on OpenSSL 3.0.18** simulating Python 3.12 default flags (`VERIFY_X509_TRUSTED_FIRST` without Python 3.13's `VERIFY_X509_PARTIAL_CHAIN`):
     ```text
     Py3.12-default | cafile=aegis-server.crt: FAILED -> SSLCertVerificationError: self-signed certificate in certificate chain
     Py3.12-default | cafile=aegis-ca.crt:     SUCCESS
     ```
     On Ubuntu 24.04 (`ubuntu-latest` runs Python 3.12) and any Python 3.10–3.12 environment, all Python TLS actors in `scripts/ebsp.py` (`Operator`, `Device`, `bench-load.sh`, `chaos-run.sh`, `demo-e2e.sh`) fail TLS handshake after `scripts/gen-server-cert.sh` runs.
  3. `.github/workflows/ci.yml:117` runs `python firmware/zone-beacon/tools/gen_server_cert_h.py certs/aegis-server.crt` (and `gen_server_cert_h.py:63` defaults to `../../certs/aegis-server.crt`). That sets `AEGIS_SERVER_CERT_NAME="localhost"` and embeds the `CA:false` leaf instead of `certs/aegis-ca.crt`, which mbedTLS on ESP32 rejects as a trust anchor when verifying a CA-signed chain.
- **Concrete Fix:**
  1. In `scripts/ebsp.py:115-119`:
     ```python
     ca_file = CERTS / "aegis-ca.crt"
     if not ca_file.is_file():
         ca_file = CERTS / "aegis-server.crt"
     ctx = ssl.create_default_context(cafile=str(ca_file))
     ```
  2. In `.github/workflows/ci.yml:117`, change `certs/aegis-server.crt` to `certs/aegis-ca.crt`.
  3. In `firmware/zone-beacon/tools/gen_server_cert_h.py`, default to `../../certs/aegis-ca.crt` if it exists (falling back to `../../certs/aegis-server.crt` for legacy self-signed setups).

#### `P1-3` — `HaReplicationServer` has no connection cap / `HA_AUTH` brute-force protection, and slow Standby snapshots block the shared `timers` scheduler
- **Locations:**
  - `aegis-server/src/main/java/aegis/server/HaReplicationServer.java:162-163, 217-220, 232-275, 308-323`
  - `aegis-server/src/main/java/aegis/server/AegisServer.java:108, 290`
- **Root Cause & Impact:**
  1. **Shared timer starvation:** `sendHeartbeats()` runs on `AegisServer.timers` (3-thread pool shared with `FanoutEngine` retries, heartbeat sweeps, alert expiry, and status deltas) and calls `StandbyPeer.sendControl()`, which blocks on `synchronized (writeLock)`. `StandbyPeer.sendSnapshot()` holds `writeLock` while streaming up to 256 MiB over TCP with `soTimeout=0` (and blocking socket writes have no timeout). A slow or stalled Standby stalls `timers` threads and starves alert retries and heartbeat sweeps on the Primary.
  2. **Unbounded connections & brute-force:** `haPort` binds wildcard `0.0.0.0` by default in `ServerMain`, yet `acceptLoop()` has no connection cap (unlike `TlsGateway.maxConnections`) and `handleStandby()` applies zero rate limiting or backoff on failed `HA_AUTH` attempts, allowing wire-speed `haSecret` guessing or connection flooding.
- **Concrete Fix:**
  1. Replace `StandbyPeer.writeLock` (`Object`) with a `ReentrantLock`; dispatch heartbeat sends onto `ioExecutor` and use `tryLock()` for heartbeats (skipping a heartbeat tick if a snapshot is currently streaming on that socket, since snapshot bytes already keep Standby's `lastContactMs` fresh).
  2. Enforce a tight connection limit (e.g., `MAX_HA_CONNECTIONS = 8`) and apply per-IP exponential backoff / `AuthRateLimiter` on rejected `HA_AUTH` attempts.

---

### P2-Medium

#### `P2-1` — Non-unique `idx_audit_events_seq_no` + SQLite standalone `AuditRepo.insertOn` transaction gap
- **Locations:**
  - `aegis-persistence/src/main/resources/db/004_audit_hash_chain.sql:6`
  - `aegis-persistence/src/main/resources/db/pg/004_audit_hash_chain.sql:5`
  - `aegis-persistence/src/main/java/aegis/persistence/AuditRepo.java:74-105`
- **Details:** Both `004` migrations create a non-unique `CREATE INDEX` on `audit_events(seq_no)` instead of `CREATE UNIQUE INDEX` (both SQLite and PostgreSQL permit multiple `NULL`s in a `UNIQUE` index, so legacy unchained rows remain compatible). Furthermore, `AuditRepo.insertOn(Connection c, AuditEvent e)` auto-wraps a transaction + table lock only when `Db.isPostgres(c)` is true; on SQLite (`pg == false`), any caller invoking `insertOn` outside `db.beginWrite(c)` executes `SELECT seq_no` and `INSERT` in separate autocommit statements, allowing concurrent callers to insert duplicate `seq_no` rows and silently fork the hash chain. (All current `aegis-server` callers wrap in `db.beginWrite(c)`, so this is currently latent.)
- **Concrete Fix:** Change `CREATE INDEX IF NOT EXISTS idx_audit_events_seq_no` to `CREATE UNIQUE INDEX IF NOT EXISTS idx_audit_events_seq_no` in both `db/004_audit_hash_chain.sql` and `db/pg/004_audit_hash_chain.sql`, and ensure SQLite `insertOn` either begins `BEGIN IMMEDIATE` when autocommit is true or rejects non-transactional SQLite connections.

#### `P2-2` — `WebBridgeServer.withOperator` & `handleAlertStatus` catch HTTP write `IOException`, evicting healthy Bearer sessions
- **Locations:**
  - `aegis-server/src/main/java/aegis/server/WebBridgeServer.java:399-410, 543-551`
- **Details:** Unlike `adminRequest()` (`WebBridgeServer.java:791-797`), which catches `IOException` strictly around `s.client().request(...)`, `withOperator()` wraps the entire `action.run(op)` — including `forwardCommandReply(ex, rep)` → `sendJson(ex, 200, p)`. If a browser aborts/closes an HTTP connection while reading the response, `sendJson` throws `IOException` ("Broken pipe"), causing `withOperator` to evict the operator's valid Bearer session and attempt a second `sendJson(ex, 401, ...)` after response headers were already sent. Also, `FrameException` from `LoopbackEbspClient` is not caught to evict a desynced socket, and `Authorization` scheme matching (`startsWith("Bearer ")`) is case-sensitive.
- **Concrete Fix:** Extract an `operatorRequest(ex, handle, type, payload)` helper mirroring `adminRequest` so `catch (IOException | FrameException)` wraps only `client.request(...)`, never `sendJson(...)`; parse `Bearer ` case-insensitively.

#### `P2-3` — `AegisServer.close()` lock-inversion with `promoteFromStandby()` stalls shutdown and leaves half-promoted state on error
- **Locations:**
  - `aegis-server/src/main/java/aegis/server/AegisServer.java:217-229, 526-550`
- **Details:**
  1. `promoteFromStandby()` runs on an `ioExecutor` virtual thread and acquires `synchronized (lifecycleLock)`. `AegisServer.close()` holds `synchronized (lifecycleLock)` while calling `ioExecutor.awaitTermination(3, TimeUnit.SECONDS)`. If `close()` races with promotion, `promoteFromStandby()` blocks on `lifecycleLock` while `close()` blocks for the full 3s waiting for `ioExecutor` to finish.
  2. In `promoteFromStandby()`, `currentRole = HaRole.PROMOTED` is set **before** `startActiveServices(true)` succeeds; if binding a port throws, `haRole()` reports `PROMOTED` despite incomplete startup.
- **Concrete Fix:** Flip `closing = true` and stop `haStandby` under `lifecycleLock`, release `lifecycleLock` before `ioExecutor.awaitTermination(...)`, and set `currentRole = HaRole.PROMOTED` only after `startActiveServices(true)` completes cleanly.

#### `P2-4` — Java client session sockets omit `HTTPS` endpoint identification and tolerate omitted `SERVER_HELLO` `nonce`/`serverId`
- **Locations:**
  - `aegis-client/src/main/java/aegis/client/ClientApp.java:319`
  - `aegis-client/src/main/java/aegis/client/OperatorSession.java:148-167`
  - `aegis-client/src/main/java/aegis/client/OperatorCli.java:136-145`
  - `aegis-client/src/main/java/aegis/client/AlertClientEngine.java:371-383`
- **Details:** With Tier-2's Internal Root CA truststore (`aegis-ca`), `DiscoveryClient.discoverTrusted()` enforces `HTTPS` SAN + `CN == serverId` + mandatory `nonce`/`serverId` echo on the discovery probe socket (`LabTlsClient.java:68-105`), but the **actual session socket** opened immediately afterward by `ClientApp`, `OperatorSession`, and `OperatorCli` creates a plain `SSLSocket` without `SSLParameters.setEndpointIdentificationAlgorithm("HTTPS")` and checks `SERVER_HELLO` `nonce`/`serverId` only `if (hasNonNull(...))`. A MitM holding any cert signed by the same CA (e.g., another building's server cert) on the second connection or direct `--host` connection can bypass hostname verification, and omitting `nonce`/`serverId` in `SERVER_HELLO` silently bypasses binding.
- **Concrete Fix:** Enable `HTTPS` endpoint identification on the session `SSLSocket` (`gen-server-cert.sh` includes `dns:localhost`, `ip:127.0.0.1`, and `ip:<lan-ip>` in SAN; add opt-out only for legacy tests if needed). When an `Endpoint` carries a discovery `nonce`/`serverId` from `discoverTrusted()`, **require** `SERVER_HELLO` to contain matching non-null `nonce` and `serverId` rather than skipping the check when absent.

#### `P2-5` — `StatusFeedServer` `Origin` check hardcodes dev origins even when overridden, is case-sensitive, and allows blank `Origin`
- **Locations:**
  - `aegis-server/src/main/java/aegis/server/StatusFeedServer.java:80-91, 199-203`
  - `aegis-server/src/main/java/aegis/server/WebBridgeServer.java:116-127`
- **Details:**
  1. `parseOrigins(String raw)` unconditionally adds `http://localhost:5173` and `http://127.0.0.1:5173` even when the operator explicitly configures `--bridge-origins https://ops.corp`, preventing lockdown of dev origins.
  2. `origin != null && !origin.isBlank() && !allowedOrigins.contains(origin)` performs case-sensitive matching (violating RFC 6454 case-insensitive scheme/host) and skips validation if a present-but-blank `Origin:` header is sent.
- **Concrete Fix:** Only populate `localhost:5173`/`127.0.0.1:5173` defaults when `raw == null || raw.isBlank()`; normalize allowed and incoming origins to lowercase (stripping trailing `/`); reject any present-but-blank `Origin` header with `403 Forbidden`.

#### `P2-6` — `scripts/demo-web.sh` fails on documented `--ha-role standby` / `--no-bridge` flags and prints wrong WS URL for `--ws-tls`
- **Locations:**
  - `scripts/demo-web.sh:42, 387-395, 420`
  - `aegis-dashboard/src/main.js:659`
- **Details:**
  1. `demo-web.sh --help` advertises `--ha-role <primary|standby>` and parses `--no-bridge`, yet lines 387–395 unconditionally run `wait_port "$TLS_PORT"` (90s) and `wait_port "$BRIDGE_PORT"` (20s). Because `AegisServer` intentionally keeps TLS Gateway and WebBridge OFF in `STANDBY` mode (and bridge OFF under `--no-bridge`), `demo-web.sh` times out and kills the server.
  2. Under `./run --ws-tls`, `StatusFeedServer` serves `wss://localhost:9444`, but `aegis-dashboard` defaults to plaintext `ws://localhost:9444` unless `?ws=wss://localhost:9444` is supplied. `demo-web.sh:420` prints plain `http://localhost:$DASH_PORT`, so opening the printed URL fails TLS handshake and falls back to `MOCK FEED`.
- **Concrete Fix:** Skip waiting on `$TLS_PORT` / `$BRIDGE_PORT` when `HA_ROLE=standby` (wait on HTTP `/healthz` port instead) or `--no-bridge` is present; when `WS_TLS=1`, print `http://localhost:$DASH_PORT/?ws=wss://localhost:$WS_PORT` with a note to trust `certs/aegis-ca.crt`.

---

### P3-Low / Nit

#### `P3-1` — `./run ha-standby`, `docker-compose.yml`, and `ServerMain` minor HA/Archive ergonomics
- **Locations:** `run:187-190, 224-239`, `docker-compose.yml:59-65, 114-119`, `aegis-server/src/main/java/aegis/server/ServerMain.java:61`
- **Details:** `./run ha-standby` does not include `--archive-port "${AEGIS_ARCHIVE_PORT:-9449}"` in `STANDBY_ARGS` or in the same-host override example (`run:187-190`); `docker-compose.yml` does not map port `9449`; `ServerMain.java:61` prints `database : <path>/aegis.db` in Standby+PostgreSQL mode instead of the PostgreSQL URL.
- **Fix:** Add `--archive-port` to `run` `ha-standby` defaults & help text, expose `9449` in `docker-compose.yml`, and branch on `config.dbDialect()` in `ServerMain.java:61`.

#### `P3-2` — `ServerStore.seedWorld` holds DB write lock during `--unique-device-secrets` Argon2id hashing + non-atomic `0600` file mode
- **Locations:** `aegis-server/src/main/java/aegis/server/ServerStore.java:832-941`
- **Details:** With default `devicesPerZone=12` (480 devices) and 19 MiB Argon2id, hashing all 480 unique secrets inside `db.beginWrite(c)` holds the SQLite write lock for ~20–30s at first boot. Also `writeDeviceSecretsFile()` calls `Files.writeString()` before `Files.setPosixFilePermissions("rw-------")` (brief world-readable window under default umask).
- **Fix:** Pre-generate & hash per-device secrets before `db.beginWrite(c)` and create the secrets file with `PosixFilePermissions.asFileAttribute(...)` atomically.

#### `P3-3` — `AuditRepo.computeEntryHash` uses unescaped `|` delimiter and collapses `null` to `""`
- **Locations:** `aegis-persistence/src/main/java/aegis/persistence/AuditRepo.java:286-294`
- **Details:** Joining fields with raw `"|"` and `nullSafe(s)` (`null -> ""`) is theoretically ambiguous if an unescaped `|` appears inside `scope`/`outcome`/`payloadJson` or between `null` and `""`.
- **Fix:** Use length-prefixed encoding or canonical JSON (similar to `TransactionalPublisher.canonicalPayloadJson`) if migrating before production freeze.

#### `P3-4` — Minor CLI, filter, XML-DSig, and Dashboard polish
- `RmiStatsMain.java:32-40`, `AlertArchiveMain.java:34-43`, `AuditVerifyMain.java:34-41`: `args[++i]` lacks bounds checking (throws `ArrayIndexOutOfBoundsException` instead of exiting `2` when a flag value is missing).
- `RmiStatsMain.java:24`: client JEP 290 `FILTER` permits wildcard `java.util.*`; tighten to `java.util.ArrayList;java.util.LinkedHashMap;java.util.HashMap;java.util.Collections$*;java.util.ImmutableCollections$*`.
- `CapXml.java:240-262`: `verifySignature` can additionally assert that `<Reference>` transforms contain only `Transform.ENVELOPED` (defense-in-depth against XPath subsetting).
- `AlertArchive.java:87-99`: `serveTls` handles connections sequentially on one thread (a 10s slow client blocks other archive fetches if `--lan-status` is enabled).
- `aegis-dashboard/src/panels.js:1673-1686, 1761-1776`: editing `#op-user`/`#op-pass` calls `operatorClient.logout()` but only `adminClient.invalidateToken()` without best-effort `POST /api/admin/logout`; also `adminVerifyAuditChain` retains any previous green banner when a subsequent verify call errors.
- `scripts/demo-web.sh:349`: checks `[ "$DB_TYPE" != "postgres" ]` (misses `postgresql`/`pg` aliases accepted by `ServerMain.java:186`).

---

## Verified Strengths (No Issues Found)

- **Schema & PostgreSQL Portability:** Exact 26-table parity between `db/001`+`002` and `db/pg/001`+`002`; `MigrationRunner` handles `$$`/`$tag$` dollar-quoting and `pg_advisory_xact_lock`; all SQL across `aegis-persistence` and `aegis-server` is portable (zero stray `BEGIN IMMEDIATE`, `INSERT OR IGNORE`, or `rowid`); `DeliveryRepo.recordAttemptAndMarkSent` is atomic and rank-guarded; HikariCP `Db.close()` is properly wired.
- **Sharded `FanoutEngine`:** Strict per-device ordering, race-free `tracked`/`trackedByDevice` cleanup, clean multi-shard shutdown.
- **CAP 1.2 XML-DSig & Crypto Defaults:** Enveloped RSA-SHA256 signature validates against official `CAP-v1.2.xsd`, disables XXE/DTD, enables `secureValidation`, pins caller `PublicKey`, and rejects 1-char tampers; OWASP Argon2id 19 MiB default is active; zero secrets are logged or tracked in git.
- **Dashboard Eco GPU & Bearer Auth:** Zero frozen-canvas paths, clamped `dt <= 0.1s` after hidden tab pause, strictly in-memory Bearer token with `password` stripped from JSON bodies, clean `401` handling & Roll-Call termination, exact contract match with `WebBridgeServer`, 100% VI/EN i18n parity.
- **Firmware (`firmware/zone-beacon/`):** Clean `gen_server_cert_h.py` `--cn` support, `DISCOVER_EBS_REPLY` nonce capture, `SERVER_HELLO` nonce/`serverId` verification before clock sync/`AUTH_DEVICE`, fast HA rediscovery (`TLS_FAILS_BEFORE_REDISCOVER = 2`), and intact `buzzerStop()` guards.

---

## Re-Verification (Round 2 — Final Audit)

All 14 findings from Round 1 were re-audited directly against the current working tree on `feat/tier2-hybrid-10` (plus empirical read-only certificate EKU/SAN, JSSE `X509TrustManager`, Python CA store, and client `createSocket` checks).

### Item-by-Item Resolution Checklist

| ID | Severity | Status | Verified Evidence (`file:line`) |
|---|---|---|---|
| `P0-1` | P0-Blocker | **FIXED** | `scripts/gen-server-cert.sh:393` sets `-ext "eku=serverAuth,clientAuth"` on server/node keystores while keeping `--client-cert` strictly `-ext "eku=clientAuth"` (`:440`). `RmiStatsMain.java:40-67` and `run:160-191` support `--client-keystore`/`--client-keypass` + `AEGIS_CLIENT_KEYSTORE`/`AEGIS_CLIENT_KEYPASS`. Regression coverage added in `Tier2SecurityAndFeaturesTest.mtlsEndToEndWorksWithWebBridgeAndRmiStatsMain`. |
| `P1-1` | P1-High | **FIXED** | `HaStandbyAgent.java:58-59,106,152-153,188-224` tracks `everAuthenticated` (set only after `FRAME_AUTH_OK`), catches `SSLException` explicitly (`tlsError = true`, refuses promotion), and requires `snapshotsReceived > 0 \|\| Files.exists(config.dbFile())` on SQLite. `docker-compose.yml:13-14` documents `--extra-san dns:node1` and `--extra-san dns:node2`. Regression coverage added in `HaActiveStandbyIntegrationTest` (`standbyNeverPromotesWhenPrimaryNeverStarts`, `standbyNeverPromotesOnTlsTrustError`). |
| `P1-2` | P1-High | **FIXED** | `scripts/ebsp.py:114-120` prefers `certs/aegis-ca.crt` (fallback `aegis-server.crt`). `.github/workflows/ci.yml:117` passes `certs/aegis-ca.crt`. `firmware/zone-beacon/tools/gen_server_cert_h.py:23-49` defaults to `../../certs/aegis-ca.crt` with `AEGIS_SERVER_CERT_NAME="AEGIS-BLD-A"`. |
| `P1-3` | P1-High | **FIXED** | `HaReplicationServer.java:64,75-76,88,111-119,185-198,249-263,297-315,345,377`: `ReentrantLock` + `trySendHeartbeat()` (`writeLock.tryLock()`) dispatched onto `ioExecutor` (never blocks shared `timers`), `MAX_HA_CONNECTIONS = 8` with leak-free `activeConnections` accounting, and per-IP `AuthRateLimiter` on `HA_AUTH` failures. |
| `P2-1` | P2-Medium | **FIXED** | `aegis-persistence/src/main/resources/db/004_audit_hash_chain.sql:6` and `db/pg/004_audit_hash_chain.sql:5` use `CREATE UNIQUE INDEX IF NOT EXISTS idx_audit_events_seq_no`. `AuditRepo.java:77-148` wraps standalone SQLite/PG `insertOn` in `BEGIN IMMEDIATE` / `BEGIN` + `LOCK TABLE`, cleanly joining existing SQLite transactions when `"within a transaction"` is detected. |
| `P2-2` | P2-Medium | **FIXED** | `WebBridgeServer.java:141-147,456-470,560-780,864-874`: extracted `operatorRequest(...)` catching `IOException \| FrameException` strictly around `client.request(...)` (never around HTTP `sendJson`), plus case-insensitive `extractBearerToken(...)` across operator and admin routes. |
| `P2-3` | P2-Medium | **FIXED** | `AegisServer.java:239-250,526-558`: sets `currentRole = HaRole.PROMOTED` only **after** `startActiveServices(true)` succeeds; `close()` stops `haStandby` under `lifecycleLock` and releases `lifecycleLock` **before** `ioExecutor.awaitTermination(3, TimeUnit.SECONDS)`. |
| `P2-4` | P2-Medium | **FIXED** | `TlsSupport.java:70-101` (`createVerifiedSocket` sets `HTTPS` endpoint identification) is now the sole client socket constructor across `aegis-client/src/main` (`ClientApp.java:295`, `OperatorSession.java:152`, `OperatorCli.java:142`). `AlertClientEngine.java:430-444`, `OperatorSession.java:162-175`, and `OperatorCli.java:149-160` require non-null matching `nonce` and `serverId` on discovered connections. Verified by `ClientMtlsAndDiscoveryTest` P2-4 tests. |
| `P2-5` | P2-Medium | **FIXED** | `StatusFeedServer.java:82-104,217-223` and `WebBridgeServer.java:118-138,223-229,933-937`: default dev origins only added when `bridgeOrigins` is null/blank; case-insensitive lowercase normalization stripping trailing `/`; present-but-blank `Origin:` header rejected with `403 Forbidden`. |
| `P2-6` | P2-Medium | **FIXED** | `scripts/demo-web.sh:253-260,439-488`: skips TLS/Bridge `wait_port` for `--ha-role standby` (waits on HTTP `/healthz`), skips Bridge wait for `--no-bridge`/`--bridge-port -1`, accepts `postgres\|postgresql\|pg`, and prints `http://localhost:$DASH_PORT/?ws=wss://localhost:$WS_PORT` plus CA trust guidance under `--ws-tls`. |
| `P3-1` | P3-Low | **FIXED** | `run:219,259` adds `--archive-port "${AEGIS_ARCHIVE_PORT:-9449}"` to `ha-standby` and help text; `docker-compose.yml:64,118` maps `9449:9449` and `9549:9449`; `ServerMain.java:61-63` displays PostgreSQL URL & pool size in Standby PG mode. |
| `P3-2` | P3-Low | **FIXED** | `ServerStore.java:838-862,922-949`: pre-hashes per-device & operator Argon2id credentials outside `db.beginWrite(c)` and creates `demo-device-secrets.json` atomically with `rw-------` (`0600`) via `Files.newByteChannel(..., PosixFilePermissions.asFileAttribute(...))`. |
| `P3-3` | P3-Low | **FIXED** | `AuditRepo.java:345-372`: `computeEntryHash` uses unambiguous length-prefixed field encoding (`null;` vs `<len>:<value>;`, `<seqNo>;`). |
| `P3-4` | P3-Low | **FIXED** | Bounds-checked `requireArg` (`exit 2`) in `RmiStatsMain.java:106`, `AlertArchiveMain.java:90`, `AuditVerifyMain.java:96`; tightened `RmiStatsMain.java:20-26` JEP 290 `FILTER`; `CapXml.java:260-264` asserts strictly `[Transform.ENVELOPED]`; `AlertArchive.java:93-131` handles TLS connections on bounded virtual threads (`Semaphore(16)`, `10s` `soTimeout`); `aegis-dashboard/src/logic.js:327-405` & `panels.js:1672,1770-1774` add race-safe `adminClient.logout()` and reset `adminState.auditVerify` before re-verify; `scripts/demo-web.sh:255` supports `postgres\|postgresql\|pg`. |

### Empirical Re-Verification Evidence (Host JVM + Python)
Executed in an isolated temporary directory (cleaned up on exit) against the updated `scripts/gen-server-cert.sh`:
- `aegis-server.p12` (`--extra-san dns:node1`): `ExtendedKeyUsages [serverAuth, clientAuth]`, SAN includes `DNSName: AEGIS-BLD-A`, `DNSName: localhost`, `IPAddress: 127.0.0.1`, LAN IP, `DNSName: node1`.
- `aegis-standby.p12` (`--node standby --extra-san dns:node2`): `ExtendedKeyUsages [serverAuth, clientAuth]`, SAN includes `DNSName: aegis-standby`, `DNSName: node2`.
- `client-dev01.p12` (`--client-cert dev01`): `ExtendedKeyUsages [clientAuth]` only.
- JSSE `X509TrustManager` verification against `aegis-truststore.p12`: `JSSE_EKU_OK server(S+C) standby(S+C) client(C_only_rejected_as_S)`.
- Python `ssl.create_default_context(cafile=aegis-ca.crt)`: `PY_SSL_CA_OK {'x509': 1, 'crl': 0, 'x509_ca': 1}`.
- Static audit (`git grep createSocket aegis-client/src/main`): single call site inside `TlsSupport.createVerifiedSocket(...)`.

### Final Verdict
**`PASS`** — All P0, P1, P2, and P3 findings are resolved cleanly with strong regression test coverage and zero newly introduced defects. Ready for `t2-verifier` final gate and coordinator commit.
