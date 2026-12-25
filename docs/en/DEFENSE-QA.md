Language: English | Vietnamese original: docs/report/DEFENSE-QA.md

# PROJECT DEFENSE QUESTIONS — AEGIS-EBS (Tier-2 Source-Grounded Answers)

> 32 common review questions for a computer-networking project defense, grounded 100% in the **Tier-2 (2A + Hybrid)** codebase (**`695 / 695` automated tests PASS** on current `main`: `609` Java + `61` Dashboard + `25` Python — with `docs/evidence/verify/verify-2026-12-25.log` recording the `663/663` Tier-2 baseline of `586` Java / `83` XML + `52` Dashboard + `25` Python before +32 PR #23–#24 regression tests — plus `ESP32-S3 pio run` 0 errors and **12/12 physical ESP32-S3 hardware checks `H01–H12` & `3.63 s` HA failover PASS**).

## A. Foundation questions (blueprint §16)

**Q1. TCP is already reliable — why do we need an application-level ACK?**
A TCP ACK only proves bytes reached the receiver's transport layer; it does not prove the application processed or durably stored them, and it does not identify which device received them. `ACK_RECEIVED` is sent only AFTER the client commits its durable inbox (`AlertClientEngine.handleAlert`: SQLite WAL `inbox.store` → ACK; ESP32-S3 atomic LittleFS `/inbox.tmp` → `rename`), proving the message was persisted; `ACK_USER` is a separate human confirmation. The server needs to know *which device* received the alert in order to retry the right target.

**Q2. Why not MQTT/Firebase?**
The CMP180 course objective (70% rubric) is to build the protocol and manage connections ourselves with Java Sockets. Using a ready-made broker would remove the graded parts (framing, multithreading, ACK/retry, recovery, Active-Standby HA sockets, UDP/multicast, TLS RMI/Archive). Furthermore, when a building loses Internet connectivity, cloud push stops working completely, whereas AEGIS-EBS operates **100% LAN offline** for both PCs and ESP32-S3.

**Q3. Does retry guarantee exactly-once?**
No. Exactly-once is impossible over a network; we implement **bounded at-least-once** (retry `3s/6s/12s + jitter`, max 4 attempts then `FAILED`) + **idempotent processing**: stable `deliveryId`, `(alertId, revision)`, client dedup (`DedupIndex`) → effectively-once UI (no duplicate popups). UNIQUE `requestId` prevents duplicate alert creation.

**Q4. Why is multicast only a hint, and what do the honest E2E measurements show?**
UDP multicast is unreliable, unauthenticated, and does not guarantee delivery to every receiver. Using it as the primary alert channel is a safety risk. `MulticastHintPublisher` sends an advisory, Ed25519-signed `ALERT_HINT{alertId,revision,serverId,issuedAt,sig,floorNumber?,zoneCode?}` covering scope fields (Q23); `MulticastWakeup` and ESP32-S3 drop out-of-scope hints before issuing `SYNC_REQUEST`, and only display authoritative content fetched over authenticated TLS.
- **Hint-only datagram layer on `en0`** (`docs/evidence/benchmark/fanout-report.json`, 8 subs × 200 msgs × 512 B): **−87.5% writes / −97.8% publisher bytes** vs TCP fanout *(excluding TLS pull)*.
- **Honest E2E `MULTICAST_HINT_PLUS_TLS_SYNC` benchmark** (`fanout-tier2-scoped10.json` & `fanout-tier2-full100.json`, 16 subs × 100 msgs × 512 B on `239.10.10.10`): in **`scoped10`** (2/16 in-scope), multicast+TLS pull costs **`500 frames / 163,901 B`** (**0 out-of-scope TLS fetches**, 1,400 hints ignored) — **−84.8% frames / −85.5% bytes** vs unscoped `full100` pull (`3,300 frames / 1,134,238 B`, avoiding 2,800 out-of-scope TLS SYNC frames), while costing **+150.0% frames / +59.5% bytes** vs equivalent same-scope **`TCP_SCOPED_FANOUT`** (`200 frames / 102,762 B`), and `full100` costs **+106.3% / +38.0%** vs `TCP_FANOUT` (`1,600 / 822,144 B`). This transparently proves scoped multicast is an advisory fast-wake channel that prevents SYNC storms, not a replacement for targeted TCP unicast.

**Q5. What if the server dies (`kill -9`)? Is it still a Single Point of Failure?**
Tier-2 **removed the single-node SPOF** with **Active-Standby HA over Java TLS Socket `:9448`** (`HaReplicationServer` ↔ `HaStandbyAgent`, `VACUUM INTO` snapshot + SHA-256 verification + atomic swap + heartbeat):
- **Live `kill -9` failover:** Standby promotes to `UP/PROMOTED` in **`1.99 s`** (`smoke-2026-12-25.log`) / **`2.39 s`** under `--require-mtls` (`smoke-mtls-2026-12-25.log`) / **`9.998 s`** cross-machine Mac→Win, **0 lost alerts**. On the **physical ESP32-S3 hardware** (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`), Standby promoted in **`2,910.4 ms`**, ESP32 discovered Standby (`:19443`) via UDP `:9999` in **`3,052.4 ms`**, verified Standby's distinct leaf cert via the Internal Root CA in **`282 ms`**, reached **`ONLINE` in `3,630.7 ms`**, and finished `SYNC_RESULT` in **`3,834.2 ms`** (**0 lost alerts**, `14/14 VALID` unbroken audit chain across Primary→`RECOVERY`→`HA_PROMOTED`→Standby).
- **Anti-split-brain & crash recovery:** combines `everAuthenticated`/`SSLException` guards + **monotonic persisted `haEpoch` (`1→2→3`)** rejecting returning stale leaders + **PostgreSQL `pg_try_advisory_lock`** fencing (Q32). `TransactionalPublisher` + `RecoveryScanner` also preserve in-flight deliveries, and `StatusFeedService.init()` restores `DEVICE_SOS` reports from `audit_events` within a **30-minute** window. Honest remaining caveat: Edge SQLite HA has a small RPO window between snapshots (eliminated by Hybrid PostgreSQL shared DB).

**Q6. Why SQLite — and is PostgreSQL supported?**
Tier-2 uses **Hybrid Persistence** with exact **26-table parity** (`db/001..004` == `db/pg/001..004`):
- **Default zero-Docker Edge mode:** **SQLite WAL** (`BEGIN IMMEDIATE` + `busy_timeout` + short transactions), paired with 4-shard `FanoutEngine` proven at **500/500 ACK (0 retries)**, publish `32.79 ms`, DB `p50=428.30 / p95=828.97 / p99=855.13 ms` (`tier2-500client-bench.json`).
- **Optional Enterprise Hybrid mode (`--db-type postgres` / `./run postgres`):** switches cleanly to **PostgreSQL 17/18 + HikariCP** with `pg_try_advisory_lock` leader fencing — verified by **7/7 native PostgreSQL 18.3 integration tests PASS** (`5/5` `PostgresHybridIntegrationTest` + `2/2` `ServerPostgresIntegrationTest`).

**Q7. How are latency percentiles measured?**
The server uses a monotonic clock: `ackReceipt - dispatchStart` per delivery (`MetricsRegistry` nearest-rank p50/p95/p99). Timeouts and `FAILED` deliveries are separated from successful samples to avoid bias. Every run includes `runId`, commit SHA, and machine info (see `docs/evidence/benchmark/*/summary.json` and `tier2-500client-bench.json`).

**Q8. Is the CAP export standards-compliant and digitally signed?**
**Yes.** `/cap/{id}.xml` exports **OASIS CAP 1.2** validated by `CapXmlTest` against the official OASIS **`CAP-v1.2.xsd`** (namespace, required fields, vocabulary), AND signed with **W3C Enveloped XML-DSig (`RSA-SHA256`, strictly `[Transform.ENVELOPED]`)** with XXE/DTD disabled and `secureValidation=true` (1-character tamper and wrong-key tests rejected). Agency-specific profiles such as IPAWS-OPEN are not claimed. Details: Q24.

## B. Deep technical questions

**Q9. How is the race between ACK and dispatch handled?**
The **Sharded `FanoutEngine`** (4 workers keyed by `deviceId`) commits `recordAttemptAndMarkSent` (`recordAttempt` + `updateDispatchState(SENT)`) atomically in ONE transaction BEFORE offering the frame to the writer queue; `updateDispatchState` enforces a rank guard (`WHERE state IN ('PENDING','SENT','RETRY_SCHEDULED')`), so an ACK is never overwritten back to `SENT` (`ACK-only-advances`).

**Q10. Idempotency of duplicate ACKs?**
`DeliveryRepo.recordAck` uses `ON CONFLICT(device_id,alert_id,revision,ack_kind) DO NOTHING`, returning an `inserted` flag and verifying `device_id` ownership against cross-device ACKs; the router sets `duplicate=!inserted` + audits `DUPLICATE`. Duplicates are not errors and create no duplicate rows.

**Q11. Does recovery exceed the retry budget?**
No. `settled()` includes `FAILED`; recovering a `FAILED` delivery untracks it without another attempt (`attemptCount` stays `= maxAttempts`). Test `recoveredFailedDeliveryGetsNoNewAttempts`.

**Q12. What is the transactional outbox in this project?**
Persisted deliveries ARE the durable dispatch queue: alert/revision/targets/deliveries + SHA-256 hash-chained `audit_events` are inserted in ONE transaction, and only then enqueued to the network. A crash in between loses no work; `RecoveryScanner` redelivers. No separate outbox table is needed.

**Q13. Slow-client backpressure?**
`BoundedWriterQueue` 256/session, priority eviction (`CRITICAL` keeps its place), client beyond the threshold → disconnect + `SLOW_CLIENT_DISCONNECT` audit + `aegis_slow_client_drops_total` metric. One slow client does not block the others.

**Q14. How do Internal Root CA, TLS pinning, `HTTPS` SAN, and mTLS work?**
Tier-2 upgrades the entire trust chain from a single self-signed cert to a **2-tier Internal Root CA** (`scripts/gen-server-cert.sh`):
- **Root CA (`certs/aegis-ca.p12` / `certs/aegis-ca.crt`):** signs distinct leaf certs for **Primary** (`aegis-server.p12`, `CN=AEGIS-BLD-A`, `EKU=serverAuth,clientAuth`), **Standby HA** (`aegis-standby.p12`), and mTLS clients (`client-*.p12`, `EKU=clientAuth`-only — rejected if presented as a server). `certs/aegis-truststore.p12` anchors the Root CA so clients seamlessly trust both Primary and Standby.
- **100% of production Java clients (`ClientApp`, `OperatorApp`, `OperatorCli`, `AlertClientEngine`, `LoopbackEbspClient`) & `aegis-network-lab`:** use `TlsSupport.createVerifiedSocket` with **`HTTPS` hostname/SAN verification**, `TrustedDiscovery`/`discoverTrusted()` verifying `CN == AEGIS-BLD-A`, and strict `SERVER_HELLO` `nonce` + `serverId` echo validation (rejecting missing/null fields).
- **ESP32-S3:** pins `certs/aegis-ca.crt` (never a single leaf cert, never `setInsecure()`), verifies `CN=AEGIS-BLD-A`, and strictly verifies `SERVER_HELLO` `nonce`/`serverId` (rejecting missing/null → `LinkResult::BadCert`).
- **Mutual TLS (`--require-mtls`):** supported across `:9443` (EBSP), `:9446` (TLS RMI), `:9448` (HA Replication), and `:9449` (TLS AlertArchive, forced loopback + `setNeedClientAuth(true)`).

**Q15. Where is scoped RBAC enforced?**
Server-side on every command: `RbacService.grantsFor` reads `role_grants` from the DB and strictly isolates building-wide grants (`floorId == null`) from floor-scoped grants; `ScopedRBAC.canPublish(role,grants,building,floor)` enforces least privilege; `MessageRouter.revoked()` re-checks `users.enabled` in DB on every command. `FLOOR_MANAGER` can only act on the granted floor; client-supplied role/floor is never trusted. The target snapshot is immutable at activation.

**Q16. How does framing handle oversize/fragmentation?**
`FrameCodecImpl` reads `uint32 BE`, blocks `L > 65536` BEFORE allocation; `readFully` handles partial reads; coalesced frames are read sequentially at correct boundaries; strict UTF-8 (`REPORT`) + single JSON object + nesting limit (`32`) + version/type validation (**57 protocol tests PASS**). In addition, `ADMIN_QUERY(DEVICES)` enforces a **`<= 50 KiB`** wire budget with DB-backed `totalCount`/`query`/`floorNumber` filters and a `truncated` indicator (surfaced as a `150/N` truncation notice in `OperatorApp`) so querying 480 devices never exceeds the `64 KiB` frame cap.

**Q17. How does revision dedup work?**
`DedupIndex.seen(alertId,revision,deviceId)`: revision ≤ highest seen → duplicate/stale (suppress display, still re-ACK); higher revision → deliver. Seeded from the durable inbox including tombstones. Cancel tombstones prevent old alerts from reappearing.

**Q18. Why fixed-width timestamps?**
SQLite compares TEXT lexicographically (and must stay consistent with PostgreSQL in Hybrid mode); variable-width ISO instants (`.5Z` vs `.500Z`) sort incorrectly. `Sql.TS`/`Json.ts` use `appendInstant(9)` with fixed-width nanoseconds → correct ordering/expiry on both SQLite and PostgreSQL.

**Q19. What is the threading model?**
Accept loop + one reader per connection + one bounded writer thread per session + **Sharded `FanoutEngine` (4 workers keyed by `deviceId` preserving per-device ordering)** + virtual threads for the simulator fleet and `AlertArchive` (`Semaphore(16)`). Multiple threads never interleave bytes on one socket. Global `PriorityScheduler` (`MAX_BURST = 8`) + `BoundedWriterQueue(256)` per session — proven at **500/500 ACK (0 retries)** across 500 concurrent TLS clients.

**Q20. How was multicast vs TCP measured, and what were the results?**
`FanoutBenchmark` reports both complementary views transparently:
1. **Hint-only datagram layer on `en0`** (`docs/evidence/benchmark/fanout-report.json`, 8 subs × 200 msgs × 512 B): TCP `1,600 writes / 823,872 B` (36 ms) vs Multicast `200 writes / 17,892 B` (25 ms) → **−87.5% writes / −97.8% bytes** on the source link *(excluding TLS fetch)*.
2. **Honest E2E including TLS SYNC pull** (`fanout-tier2-scoped10.json` & `fanout-tier2-full100.json`, 16 subs × 100 msgs × 512 B on `239.10.10.10`, **67 `aegis-network-lab` tests PASS**):
   - **`scoped10` (2/16 in-scope):** `MULTICAST_HINT_PLUS_TLS_SYNC` = `500 frames / 163,901 B` (0 out-of-scope TLS fetches, 1,400 hints ignored). Compared to unscoped `full100` pull (`3,300 frames / 1,134,238 B`), it saves **−84.8% frames / −85.5% bytes** (2,800 avoided TLS SYNC frames). Compared to equivalent same-scope **`TCP_SCOPED_FANOUT`** (`200 frames / 102,762 B`), it costs **+150.0% frames / +59.5% bytes**.
   - **`full100` (16/16):** `3,300 frames / 1,134,238 B` vs `TCP_FANOUT` (`1,600 frames / 822,144 B`) = **+106.3% frames / +38.0% bytes**.
   - *Honest takeaway:* Scoped Ed25519 multicast eliminates out-of-scope SYNC storms as an advisory fast-wake channel over authoritative TLS push, rather than replacing targeted TCP unicast.

## C. Questions about the additions (Lesson 6, Lesson 9, beyond-curriculum & Tier-2)

Full Lesson 1–9 → class → test → demo table: `docs/report/COURSE-MAP.md`.

**Q21. Where is Lesson 6 (object serialization)? Why does the main channel use JSON?**
`AlertArchive` (`aegis-network-lab`, production-integrated into `AegisServer` on **TLS `:9449`**): the server calls `ObjectOutputStream.writeObject(ArrayList<AlertContent>)` inside **`Semaphore(16)`**-bounded virtual threads (`10 s` `soTimeout`), and the client reads via `ObjectInputStream.readObject()` with a **JEP 290 `ObjectInputFilter`** allowing only `ArrayList`, `AlertContent`, and `java.lang.*` (blocking `HashMap`/`PriorityQueue`/`EvilGadget` before `readObject` runs). Under `--require-mtls` (even with `--lan-status`), `:9449` forces **loopback-only + `setNeedClientAuth(true)`** (`./run archive --client-keystore ...`, `./run archive --help` exits 0). The main channel uses JSON for cross-platform interop across JavaFX, Web 3D browser, and **C++ ESP32-S3**, while avoiding Java deserialization gadget chains.

**Q22. How is Lesson 9 (RMI) used, and is it safe?**
`EbsStatsService extends Remote` exposes three read-only methods: `overview()`, `activeAlerts()`, `recentAudit(n)`. In Tier-2, `EbsStatsServer` runs **TLS Java RMI (`rmi+tls://127.0.0.1:9446/EbsStats`)**, loopback-only (`127.0.0.1`), with `HTTPS` endpoint ID on the client socket factory, **JEP 290 `ObjectInputFilter` on all three surfaces — server (`SERVER_FILTER`), registry (`sun.rmi.registry.registryFilter`), and client (`RmiStatsMain`)** — plus optional **`--rmi-token`** (constant-time) and **`--require-mtls`** (`--client-keystore`). With no write methods, callers can only observe (`RmiStatsIntegrationTest` 5/5 runs the CLI in a separate JVM and proves live wire `ForeignGadget` rejection). Demo: `./run rmi` (`./run rmi --help` exits 0).

**Q23. Multicast is UDP and anyone can send it. How are forgeries and `SYNC_REQUEST` storms stopped?**
Every `ALERT_HINT` is Ed25519-signed (RFC 8032) over `ALERT_HINT|alertId|revision|serverId|issuedAt` (building-wide) or `...|floorNumber|zoneCode` (scoped — byte-identical across Java `HintSigner` and C++ ESP32 `hint_listener.cpp`). The public key reaches devices only in `AUTH_RESULT` inside the TLS session, never over UDP. `MulticastWakeup` and ESP32-S3 drop unsigned, foreign-key, tampered, >30 s old (replay), or out-of-scope (`floorNumber`/`zoneCode` mismatch) hints before spending even one `SYNC_REQUEST` (**0 out-of-scope TLS fetches**, **−84.8% frames / −85.5% bytes** vs unscoped `full100` pull).

**Q24. What is CAP 1.2, how is it exported, signed with XML-DSig, and validated?**
The OASIS standard for emergency alert exchange (used by FEMA IPAWS and Google Public Alerts). `CapXml` builds `<alert>` with DOM (all strings escaped): drills use `status=Exercise`, updates `msgType=Update` with `references`, cancellations `Cancel`, all-clear `<responseType>AllClear</responseType>`. In Tier-2, `/cap/{id}.xml` is signed with **W3C Enveloped XML-DSig (`RSA-SHA256`, strictly `[Transform.ENVELOPED]`)**, with XXE/DTD disabled and `secureValidation=true`. `CapXmlTest` validates all three message types against the **official OASIS `CAP-v1.2.xsd`** and verifies that a 1-character tamper or wrong public key is rejected.

**Q25. How is password guessing and credential theft prevented?**
- **OWASP Argon2id `19 MiB` (`19,456 KiB`, `t=2, p=1`, RFC 9106)** is the **default** (`ServerConfig.java`), wiping password buffers (`wipeArray`).
- **`AuthRateLimiter`:** per-source-IP token bucket on both **`:9443` and HA `:9448`**, 10 failures then 1 attempt every 3 s. Only **failed** logins consume tokens and the check runs **before** Argon2id so attackers cannot burn server CPU; attempt 11 gets `RATE_LIMITED` + `*_THROTTLED` audit.
- **`--unique-device-secrets`:** atomically generates per-device random secrets (`0600`) for seeded devices (alongside `ADMIN_DEVICE_ENROLL` one-time secrets).
- **Operator `8h` absolute session TTL** (`SESSION_TTL_EXPIRED`) + **RAM-only Operator Bearer** (zero `localStorage`, password stripped from command payloads).

**Q26. How is the system monitored and how does Eco GPU work?**
- `GET /metrics` (Prometheus text 0.0.4): counters, gauges, and p50/p95/p99 latency summary.
- `GET /healthz`: returns `200`/`503` with `status`, `role` (`PRIMARY`/`STANDBY`/`PROMOTED`), `db`, and optional `haEpoch`/`lastSyncAt`; `GET /api/health` (`:9445`) exposes `ok`, `mode`, `tlsPort`, `tlsOpen`, `bridgePort`, `fleetCount`, `haRole`, `haEpoch`, `dbDialect`, `wsTls`, `mtlsRequired`, and `auditHeadHash?` (PostgreSQL fencing state is tracked in-process via `AegisServer.haFenced()`).
- WebSocket `status/1` (`:9444`) supports **`--ws-tls` (`wss://`)** and strict `Origin` allowlisting (lowercase, `403` on blank `Origin`).
- The Web 3D Digital Twin (**7 tabs**: Twin · Incidents · Chaos · Reports · Funnel · Operator · Admin) includes **Eco GPU Mode** ON by default (`0/2/10/30` vs `60` FPS, `DPR <= 1.5`), **Night Sky Dome**, **`0` console errors / `0` Three.js warnings**, **100% VI/EN** parity (**`61/61` dashboard tests PASS**), Admin 480-device search/floor filter + explicit Logout (`POST /api/admin/logout`) + **Verify Audit Chain (SHA-256)** button, and the `#admin-audit-action` filter covering all 46 actions (including `HA_PROMOTED`, `RECOVERY`, `SESSION_TTL_EXPIRED`).

## D. Hardware device (ESP32-S3 Zone Beacon) & Tier-2 Hardening

**Q27. Is the ESP32 a real client of the system or just a decorative model?**
It is a full EBSP/2.0 client running C++ firmware in `firmware/zone-beacon` (`pio run` 0 errors, **RAM `17.9%` = `58,572 / 327,680 B`**, **Flash `20.7%` = `1,358,911 / 6,553,600 B`**): it discovers the server with `DISCOVER_EBS` (UDP `:9999`), verifies the **Internal Root CA (`certs/aegis-ca.crt`)** over TLS, strictly verifies `SERVER_HELLO` `nonce`/`serverId` and syncs UTC from `SERVER_HELLO.serverTime`, authenticates via `AUTH_DEVICE`, sends heartbeats, receives `ALERT_PUSH`/`CANCEL_PUSH`, runs `SYNC_REQUEST`, and sends `DEVICE_SOS`. Physical board testing achieved **12/12 hardware checks `H01–H12` PASS** — including `EMERGENCY` (`GAS_LEAK`, `232.4 ms`), `Auto-Expiry` (`15 s` TTL → `ALERT_EXPIRED` `+867.8 ms` → `ACK_CANCEL` `200.5 ms`), and `H10` hard-reset LittleFS durability — **plus live physical Active-Standby HA `kill -9` failover PASS** (`ONLINE` on Standby in **`3,630.7 ms`**, `SYNC` `3,834.2 ms`, `282 ms` Standby TLS, 0 lost alerts, `14/14 VALID` unbroken audit chain; `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`).

**Q28. A microcontroller has no root certificate store or Internet NTP — how does TLS trust and HA failover work?**
The firmware embeds the **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`)** at build time via `python3 tools/gen_server_cert_h.py ../../certs/aegis-ca.crt` (**never `setInsecure()`**). Because it anchors the Root CA rather than a single leaf cert, when Primary is `kill -9`'d and Standby promotes with its own distinct leaf cert (`aegis-standby.p12`), ESP32-S3 automatically rediscovers Standby via UDP `:9999` after `TLS_FAILS_BEFORE_REDISCOVER = 2` consecutive TLS failures and verifies Standby's certificate in **`282 ms`** without reflashing! Without Internet NTP, `clock_utc.cpp` seeds build-time UTC for the initial mbedTLS validity check, then **strictly verifies `SERVER_HELLO` `nonce` and `serverId`** (rejecting missing/null fields → `LinkResult::BadCert`) and syncs accurate UTC from `SERVER_HELLO.serverTime`. Remaining caveat: rotating the Internal Root CA itself requires reflashing.

**Q29. What if the network drops or power is cut on the ESP32-S3?**
`ACK_USER` and the alert inbox (up to 16 alerts) are written atomically to **LittleFS (`/inbox.tmp` → `rename` → `/inbox.json`)** **before** sending `ACK_RECEIVED` or `ACK_USER`:
- **Network loss (`H09`, PASS):** pressing `ACK_USER` while the server is down keeps the unsent flag; `resendPending()` delivers exactly one `USER` row upon reconnect (`2026-12-22-zone-beacon.md`).
- **Power loss / hard reset completely offline (`H10`, PASS — `2026-12-25-tier2-zone-beacon.md`):** with Primary stopped (`:9443` closed), triggering a hard reset (`rst:0x1 POWERON`) prints **`[inbox] loaded 15 alert(s) from flash` `3.26 s` BEFORE Wi-Fi** with zero servers running; upon reconnect, `SYNC_RESULT: 0 active` and `POST /api/cancel` printing `[alert] CANCELLED ...` prove the active alert survived in flash (`Test A` audit chain `20/20 VALID`).

**Q30. If Admin disables an active operator account, is the session terminated immediately?**
**Yes.** `ADMIN_USER_TOGGLE {username, enabled: false}` updates `enabled=0` + hash-chained audit in one transaction and immediately calls `SessionRegistry.closeUser(userId)` to close open TLS sockets (**measured `3.5 ms`**), matching `SessionRegistry.closeDevice()`. In `WebBridgeServer`, Operator Bearer tokens are **strictly RAM-only** (zero `localStorage`, **`8h` absolute server session TTL** → `SESSION_TTL_EXPIRED`), active admin sessions are capped at `<= 32`, `POST /api/admin/logout` explicitly tears down sessions, `/api/fleet/*` requires authentication, and `LoopbackEbspClient` enables `HTTPS` endpoint identification.

**Q31. How does the SHA-256 Audit Hash-Chain (`004_audit_hash_chain.sql`) detect database tampering?**
Beyond the two append-only triggers (`003`, blocking normal `UPDATE`/`DELETE`), migration `004` (preserving **exactly 26 tables** across SQLite and PostgreSQL) adds `seq_no` (`UNIQUE INDEX idx_audit_events_seq_no`), `prev_hash`, and `entry_hash`. `AuditRepo` computes SHA-256 over unambiguous length-prefixed fields (`<len>:<val>;` / `null;`) in the same transaction as the domain write. Even if an attacker opens the DB directly, drops trigger `003`, and alters 1 byte at `seq_no=2`, **`./run verify-audit`** (supporting `--db`, `--pg-*`, `--help`) and the Web Admin **Verify Audit Chain** button immediately catch the exact broken sequence (exit `1`, `entry_hash mismatch`, proven live in `smoke-2026-12-25.log`).

**Q32. How does Active-Standby HA prevent split-brain during partitions or returning primary nodes?**
Three layers work together (`HaActiveStandbyIntegrationTest` **5/5 PASS** + `ServerPostgresIntegrationTest` **2/2 native PG 18.3 PASS**):
1. **Cold-start & Auth/TLS guard:** Standby only promotes after `everAuthenticated` and never promotes on `SSLException`/bad secret.
2. **Monotonic persisted `haEpoch` (`1→2→3`):** each promotion records `HA_PROMOTED {epoch, previousPrimary, recoveredDeliveries}`, exchanges epoch on `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT`, and exposes it on `/healthz` & `/api/health`; stale-epoch heartbeats/auth from a returning Primary are rejected.
3. **Shared-PostgreSQL leader fencing:** in Hybrid PostgreSQL mode, a dedicated keeper `Connection` (`tcpKeepAlive=true`, unlocked and closed last in `AegisServer.close()`) holds `SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))`, preventing a second Primary from starting or a partitioned Standby from promoting while Primary still holds the lock.
