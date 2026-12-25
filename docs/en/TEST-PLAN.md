Language: English | Vietnamese original: docs/report/TEST-PLAN.md

# TEST PLAN — Automated Verification, Acceptance, Chaos & Hardware Evidence

> **Current `main` Automated Suite (`695 / 695` PASS — 0 fail, 0 error, 0 skip):**
> - **609 Java tests** (`mvn -B -ntp verify` / `bash scripts/test.sh`): `aegis-protocol` **57** · `aegis-core` **76** · `aegis-persistence` **81** *(incl. 5/5 native PostgreSQL 18.3)* · `aegis-network-lab` **67** · `aegis-server` **199** *(incl. 2/2 native PostgreSQL 18.3 w/ `pg_try_advisory_lock` + 5/5 HA epoch/failover)* · `aegis-client` **109** · `aegis-simulator` **20**.
> - **61 Dashboard tests** (`cd aegis-dashboard && npm test && npm run build`, Vite 8.3.8 build OK).
> - **25 Python tests** (`test-task2.py` **14** + `test-admin-bridge.py` **11**).
> - *Baseline log note:* [`docs/evidence/verify/verify-2026-12-25.log`](../evidence/verify/verify-2026-12-25.log) records the **`663 / 663` Tier-2 baseline** (`586` Java across `83` surefire XMLs + `52` Dashboard + `25` Python) before +32 regression tests in PR #23–#24 (`+10` server, `+13` client, `+9` dashboard) brought `main` to **`695 / 695`**.
> - **Physical ESP32-S3 Hardware:** **`12 / 12` PASS (`H01–H12`) + `3.63 s` Active-Standby HA `kill -9` failover PASS** ([`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md)).

Run full Java tests: `mvn -B -ntp verify` (whole reactor). Surefire XML reports in `<module>/target/surefire-reports/` provide exact per-class figures.

## 1. Acceptance matrix (`docs/plan/ACCEPTANCE_TEST_MATRIX.csv`, 30 tests)
| Test | Scenario | Responsible module | Command / verify |
|---|---|---|---|
| T-01..04 | Framing fragment/coalesce/oversize/invalid UTF-8/depth | `aegis-protocol` | `mvn -pl aegis-protocol test` (`FrameCodecStreamTest`, `FrameCodecValidationTest`) |
| T-05,06 | Fake TLS cert / Internal Root CA / mTLS / device disabled | `aegis-server`, `aegis-client` | `TlsLoopbackIntegrationTest`, `ClientMtlsAndDiscoveryTest`, `Tier2SecurityAndFeaturesTest` |
| T-07 | RBAC out-of-scope (`floor7` → `FORBIDDEN`) | `aegis-core`, `aegis-server` | `ScopedRBACTest` + `RbacServiceTest` + `ServerSecurityFixesTest` |
| T-08 | Immutable target snapshot (floors 4–6) | `aegis-core`, `aegis-persistence` | `TargetResolverTest` + `TransactionalPublisherTest` |
| T-09,10 | `requestId` idempotency / `CONFLICT` on payload mismatch | `aegis-persistence`, `aegis-server` | `TransactionalPublisherTest`, `AlertService` |
| T-11,12 | Durable inbox / `ACK_RECEIVED` ≠ `ACK_USER` | `aegis-client` | `InboxStoreTest`, `ClientEngineTest`, `ClientAppLogicTest` |
| T-13,14 | Retry (`3s/6s/12s`) on dropped ACK / dedup | `aegis-core`, `aegis-server` | `RetryPolicyTest`, `FanoutEngineTest`, integration |
| T-15,16,17 | Reconnect `SYNC` (`0.27 s`) / expire / cancel tombstone | `aegis-server`, `aegis-client` | `TlsLoopbackIntegrationTest`, `ClientEngineTest` |
| T-18,19 | Crash recovery & Active-Standby HA failover | `aegis-persistence`, `aegis-server` | `RecoveryScannerTest`, `HaActiveStandbyIntegrationTest` |
| T-20,21 | 100 → 500 clients / latency (`500/500 ACK`, `0` retries) | `aegis-simulator`, `aegis-server` | `tier2-500client-bench.json`, `Sim100SmokeTest` |
| T-22 | Priority burst (`CRITICAL` `176.5 ms` vs 10,000 `INFO` `10.9 s`) | `aegis-core`, `aegis-server` | `PrioritySchedulerTest`, `cdc4c40107b1.json` |
| T-23 | Slow client bounded queue (256) + eviction + metric | `aegis-server` | `BoundedWriterQueueTest`, `TlsLoopbackIntegrationTest` |
| T-24,25 | UDP spoof / scoped Ed25519 multicast / unicast fallback | `aegis-network-lab` | `DiscoveryTrustTest`, `AlertHintScopeTest`, `FanoutBenchmarkTest` |
| T-26,27 | 7-tab Eco GPU 3D digital twin counts / replay / Admin | `aegis-dashboard`, `aegis-server` | `npm test` (`61/61` PASS, Vite build OK, `0` console errors) |
| T-28 | Zero secrets in logs + sanitized errors | `aegis-server` | Log scan + `ServerSecurityFixesTest` |
| T-29 | Deterministic chaos (`--seed 42`) | `aegis-simulator` | `FaultInjectorTest` + seeded runs |
| T-30 | Fresh install < 30 min | `scripts/`, CI | Cold-clone PASS (`451 s`) + GitHub Actions CI green |

## 2. Tier-2 & PR #23–#24 Automated Suites (Beyond the Original Matrix)
| Capability | Tests | What is verified |
|---|---|---|
| **Active-Standby HA & Anti-Split-Brain (`:9448`)** | `HaActiveStandbyIntegrationTest` (5/5), `ClientFailoverTest` | `VACUUM INTO` + SHA-256 snapshot, monotonic persisted `haEpoch` (`1→2→3`), stale-epoch rejection, `everAuthenticated`/`SSLException` guards, client auto-reconnect |
| **Hybrid PostgreSQL 18.3 + HikariCP (26 tables)** | `PostgresHybridIntegrationTest` (5/5), `ServerPostgresIntegrationTest` (2/2) | Exact 26-table parity (`db/pg/001..004`), SHA-256 hash-chain, `pg_try_advisory_lock` leader fencing refusing dual-active Primary & fencing partitioned Standby |
| **SHA-256 Audit Hash-Chain (`004`)** | `AuditHashChainTest`, `AuditVerifyMain` | Length-prefixed SHA-256 digest (`seq_no`, `prev_hash`, `entry_hash`), `UNIQUE idx_audit_events_seq_no`, 1-byte tamper detection (exit `1`), `/api/admin/audit/verify` |
| **Tier-2 Security, Internal CA, mTLS, WSS & TTL** | `Tier2SecurityAndFeaturesTest`, `ClientMtlsAndDiscoveryTest`, `AuthRateLimitIntegrationTest` | OWASP Argon2id `19 MiB`, `--unique-device-secrets` (`0600`), Operator `8h` absolute TTL (`SESSION_TTL_EXPIRED`), `--require-mtls`, `--ws-tls` + strict `Origin` (`403`), `HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId` |
| **`ADMIN_QUERY` `<= 50 KiB` Budget & Polish (PR #23–#24)** | `AdminFrameBudgetTest`, `ServerPolishRegressionTest`, `AdminCommandsIntegrationTest` | `ADMIN_QUERY(DEVICES)` `<= 50 KiB` cap + DB `totalCount`/`query`/`floorNumber` + `truncated`, `POST /api/admin/logout`, `closeUser()`/`closeDevice()` (`3.5 ms`), RAM-only Bearer |
| **JavaFX UI & Audio Hardening (PR #23–#24)** | `ClientAppLogicTest`, `OperatorAppLogicTest`, `OperatorSessionTest`, `OperatorCliTest` | `PopupActionController` multi-cycle popup `ACK_USER`, AWT-free `javax.sound.sampled`, dedicated SOS row, `OperatorApp` 3 tabs + device search + `150/N` truncation notice (all headless) |
| **Lesson 6 (`AlertArchive :9449`) & Lesson 9 (`TLS RMI :9446`)** | `AlertArchiveTest` (10/10), `RmiStatsIntegrationTest` (5/5) | TLS + `Semaphore(16)` + 3-sided JEP 290 `ObjectInputFilter` (live `ForeignGadget` / `InvalidClassException` rejection), `--rmi-token`, forced loopback mTLS under `--require-mtls` |
| **CAP 1.2 XML-DSig & HTTP (`:9447`)** | `CapXmlTest`, `HttpApiIntegrationTest` | `CAP-v1.2.xsd` compliance (`Alert`/`Update`/`Cancel`/`AllClear`), W3C Enveloped `RSA-SHA256` XML-DSig (`[Transform.ENVELOPED]`), 1-char tamper rejection, `/metrics`, `/healthz` |
| **Scoped Ed25519 Multicast & Honest E2E Bench (Lesson 8)** | `HintSignerTest`, `AlertHintScopeTest`, `MulticastWakeupTest`, `FanoutBenchmarkTest`, `UdpChannelsIntegrationTest` | Scoped `floorNumber`/`zoneCode` signature verification, out-of-scope drop (`0` wasted TLS fetches), apples-to-apples `TCP_SCOPED_FANOUT` vs `MULTICAST_HINT_PLUS_TLS_SYNC` |
| **Web Dashboard (7 Tabs, Eco GPU, Night Sky, Admin)** | `aegis-dashboard/test/{logic,i18n}.test.js` (`61/61`) + `npm run build` | 7 tabs, Eco GPU FPS, Night Sky Dome, Admin search/floor/logout/Audit Verify, 100% VI/EN, `0` console errors / `0` Three.js warnings |
| **Python Integration & Bridge Suites** | `scripts/test-task2.py` (14) + `scripts/test-admin-bridge.py` (11) | End-to-end EBSP/2.0 TLS flows and bridge admin forwarding (`25/25` PASS) |

## 3. Chaos C01–C16 & Tier-2 HA Failover
C01 drop ACK · C02 delay ACK · C03 duplicate · C04 disconnect 20% · C05 reconnect · C06 kill after commit / HA failover · C07 kill after write · C08 unauthorized · C09 fake cert · C10 oversize fuzz · C11 priority burst · C12 cancel offline · C13 forged UDP · C14 multicast block/scoped bench · C15 DB contention · C16 slow client.

| ID | Result | Evidence |
|---|---|---|
| C01 | **MEASURED** — lossy: 15 ACKs dropped → 15 retries, ACK 49/50 (98%), 1 `FAILED` at attempt 4; `p50/p95/p99 = 493/6026/13575 ms`; seed 42, runId `e1943406` | `docs/evidence/chaos/lossy.json`, `docs/evidence/chaos/runs/lossy-e1943406/` |
| C02 | **MEASURED** — delayed: 50 ACKs delayed, ACK 50/50, 0 retries; `1585/2703/2707 ms`; runId `d04af662` | `docs/evidence/chaos/delayed.json` |
| C03 | **MEASURED** — duplicate: 22 duplicate ACKs deduped, ACK 100%; `189/301/306 ms`; runId `04c97420` | `docs/evidence/chaos/duplicate.json` |
| C04 | **MEASURED** — flaky: 21 disconnects → 21 reconnects, ACK 100%; `599/1016/1033 ms`; runId `8e92ca3c` | `docs/evidence/chaos/flaky.json` |
| C05 | **MEASURED** — mixed: 13 reconnects, ACK 100%, 12 retries; `1286/3506/5008 ms`; runId `3fe99b11` | `docs/evidence/chaos/mixed.json` |
| C06 | **MEASURED + PASS** — Crash recovery + live Active-Standby HA `kill -9` failover: **`1.99 s`** (std) / **`2.39 s`** (mTLS) / **`3.63 s`** (ESP32-S3) / **`9.998 s`** (Mac→Win), **`0` lost alerts**, unbroken SHA-256 audit chain | `smoke-2026-12-25.log`, `smoke-mtls-2026-12-25.log`, `2026-12-25-tier2-zone-beacon.md`, `HaActiveStandbyIntegrationTest` |
| C07 | PASS — pending ACK resent after reconnect (Java & ESP32-S3 LittleFS), server dedup | `ClientEngineTest`, `2026-12-22-zone-beacon.md` (`H09`), `2026-12-25-tier2-zone-beacon.md` (`H10`) |
| C08 | PASS — deny-by-default + `3.5 ms` instant revoke + hash-chained audit | `ScopedRBACTest`, `RbacServiceTest`, `ServerSecurityFixesTest`, `AdminCommandsIntegrationTest` |
| C09 | PASS — Internal Root CA PKIX + `--require-mtls` rejects untrusted certs | `ClientTlsSmokeTest`, `DiscoveryTrustTest`, `ClientMtlsAndDiscoveryTest` |
| C10 | PASS — oversize (`>64 KiB` & `ADMIN_QUERY >50 KiB`) rejected before allocation; strict UTF-8 / depth 32 | `FrameCodecValidationTest`, `FrameCodecStreamTest`, `AdminFrameBudgetTest` |
| C11 | **MEASURED + PASS** — E1 `CRITICAL` **`176.5 ms`** ahead of 10,000 `INFO` (`10.9 s`); `PriorityScheduler` burst 8 | `cdc4c40107b1.json`, `PrioritySchedulerTest`, `BoundedWriterQueueTest` |
| C12 | PASS — cancel/expire tombstone never revives old alert on `SYNC` (`0.27 s`) | `TlsLoopbackIntegrationTest`, `ClientEngineTest`, `cdc4c40107b1.json` |
| C13 | PASS — UDP nonce echo + `CN==serverId` + Internal CA pin + strict `SERVER_HELLO` `nonce`/`serverId` (Java & ESP32) | `DiscoveryTrustTest`, `DiscoveryNonceEchoTest`, `ClientMtlsAndDiscoveryTest` |
| C14 | **MEASURED + PASS** — Unicast fallback + honest Lesson 8 E2E benchmark (16 subs × 100 msgs × 512 B): **Scoped 10%** (`500` frames / `163,901 B`) saves **`−84.8%` / `−85.5%`** vs Full 100% pull (`3,300` / `1,134,238 B`), while adding `+150.0%` / `+59.5%` vs `TCP_SCOPED_FANOUT` (`200` / `102,762 B`); hint-only datagram layer (`en0`): `−87.5%` packets / `−97.8%` bytes | `fanout-tier2-scoped10.json`, `fanout-tier2-full100.json`, `fanout-report.json`, `FanoutBenchmarkTest` |
| C15 | **MEASURED + PASS** — 500-client SQLite WAL + 4-shard fanout (`500/500 ACK`, `0` retries, DB `p50=428.30/p95=828.97/p99=855.13 ms`, `1,003/1,003 VALID` audit) + **7/7 native PostgreSQL 18.3** ITs PASS | `tier2-500client-bench.json`, `DbTest`, `PostgresHybridIntegrationTest`, `ServerPostgresIntegrationTest` |
| C16 | PASS — priority eviction + `SLOW_CLIENT_DISCONNECT` audit + `aegis_slow_client_drops_total` metric | `BoundedWriterQueueTest`, `TlsLoopbackIntegrationTest` |

## 4. Physical ESP32-S3 Hardware Verification (`H01–H12` + HA Failover)
Verified on physical board `DEV-A-F05-A-02` (`firmware/zone-beacon`, RAM `17.9%` `58,572 B`, Flash `20.7%` `1,358,911 B`, pinned to `certs/aegis-ca.crt`, strict `SERVER_HELLO` `nonce`/`serverId`, `TLS_FAILS_BEFORE_REDISCOVER = 2`) — full logs in [`2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md) and [`2026-12-22-zone-beacon.md`](../evidence/hardware/2026-12-22-zone-beacon.md):
- **`H01–H12`: `12 / 12` PASS** — bring-up, UDP discovery + pinned CA TLS + `AUTH_DEVICE`, `CRITICAL`/`EMERGENCY` (`232.4 ms` DB latency)/`WARNING`/`INFO`/`ALL_CLEAR`, physical button & touch `ACK_USER`, 3 s hold `DEVICE_SOS`, `CANCEL_PUSH`, `Auto-Expiry` (`15 s` TTL → `ACK_CANCEL` `200.5 ms`), `H09` offline ACK resend, `H10` offline hard-reset LittleFS durability (15 alerts loaded `3.26 s` before Wi-Fi), and `H11–H12` scoped Ed25519 multicast `239.10.10.10:9998` (forged/replayed/tampered dropped).
- **Physical Active-Standby HA `kill -9` Failover: PASS (`3.63 s`):** Standby promoted in `2,910.4 ms` → ESP32 rediscovered Standby via UDP `:9999` in `3,052.4 ms` → verified Standby leaf cert via `aegis-ca.crt` in `282 ms` → **`ONLINE` in `3,630.7 ms`** → `SYNC_RESULT` in `3,834.2 ms`, **`0` lost alerts**, **`14/14 VALID`** audit chain.

C01–C05: fleet 50, seed 42, ports 29443/29444, Apple M3 Pro/Java 24.0.1; all runs `failed=[]`. Extended chaos design scenarios (C17–C28): [`CHAOS-DESIGN.md`](CHAOS-DESIGN.md). Do not claim PASS without evidence.
