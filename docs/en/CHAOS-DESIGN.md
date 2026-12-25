Language: English | Vietnamese original: docs/design/CHAOS-DESIGN.md

# EXTENDED CHAOS DESIGN — AEGIS-EBS (C17+ & Tier-2 Resilience)

> Supplemental to C01–C16 (blueprint §12, mapped and verified in [`TEST-PLAN.md`](TEST-PLAN.md)). C17–C28 below remain a **DESIGN specification** (not invented results), paired with real Tier-2 HA failover and 500-client baseline references. Each scenario specifies injection method, expected invariant, metric + threshold, and seed reproducibility.

## Existing Tier-2 injection & resilience foundation
- `aegis-simulator.FaultInjector` / `FaultProfile`: `dropRate`, `delayBaseMs`/`delayJitterMs`, `duplicateRate`/`duplicateCount`, `disconnectRate`; each decision consumes exactly 4 RNG draws (fixed) → **fault decisions** repeat deterministically with the same seed. Client/server retry jitter and simulator wall-clock deadlines are outside that seed; compare fault counts, not exact timestamps.
- Scenarios: `clean` / `lossy` / `delayed` / `duplicate` / `flaky` / `mixed` + per-rate overrides.
- Server & HA resilience (Tier-2 `2A + Hybrid`): 4-shard `FanoutEngine` (keyed by `deviceId`), `RetryPolicy` (`3s/6s/12s + jitter`, max 3 retries → `FAILED`), `BoundedWriterQueue` 256 + `aegis_slow_client_drops_total`, `RecoveryScanner`, Hybrid SQLite WAL / PostgreSQL 18.3 + HikariCP (`db/001..004` == `db/pg/001..004`, exact 26 tables), **Active-Standby HA TLS `:9448`** (`VACUUM INTO` + SHA-256 + monotonic `haEpoch` `1→2→3` + PG `pg_try_advisory_lock` leader fencing), Internal Root CA + `--require-mtls`, scoped Ed25519 `ALERT_HINT` (`floorNumber`/`zoneCode`), and SHA-256 audit hash-chain (`004_audit_hash_chain.sql` + `./run verify-audit`).
- **Already-measured Tier-2 fault & scale anchors (real evidence):**
  - **500-client Sharded Fanout (`docs/evidence/benchmark/tier2-500client-bench.json`):** `500/500 ACK`, `0` retries, publish `32.79 ms`, DB `p50=428.30 / p95=828.97 / p99=855.13 ms`, audit `1,003/1,003 VALID`.
  - **Active-Standby HA `kill -9` failover (`smoke-2026-12-25.log`, `smoke-mtls-2026-12-25.log`, `2026-12-25-tier2-zone-beacon.md`):** **`1.99 s`** (std) / **`2.39 s`** (mTLS) / **`3.63 s`** (physical ESP32-S3) / **`9.998 s`** (cross-machine Mac→Win), **`0` lost alerts**, unbroken SHA-256 audit chain; 1-byte tamper at `seq=2` caught by `./run verify-audit` (exit `1`).
  - **Core E1 / E5 / Revoke (`cdc4c40107b1.json`):** E1 `CRITICAL` `176.5 ms` vs 10,000 `INFO` (`10.9 s`); E5 `SYNC` `0.27 s`; instant `closeUser()` revocation `3.5 ms`.

## Extended scenarios (C17–C28 — Design Spec)
| ID | Scenario | Injection method | Expected invariant | Metric + threshold | Reproduction |
|---|---|---|---|---|---|
| C17 | Burst of 1000 alerts | operator publishes 1000 consecutive distinct `requestId`s, fleet of 100 | no committed alert lost; `CRITICAL` priority does not starve; queue does not OOM | p95 dispatch < load threshold; queue depth high-water ≤ 256/session; 0 alerts lost | fixed seed + burst script |
| C18 | Clock skew | shift client clock ±5 s (simulator overrides `sentAt`) | server uses its own monotonic clock, does not trust client clock; expiry computed by server | measured latency remains correct (server monotonic); no mis-expiry | simulator timestamp override |
| C19 | Extreme DB write contention | many concurrent writers on SQLite WAL (low `busy_timeout`) vs Hybrid PostgreSQL 18.3 (`--db-type postgres`) | short transactions + BUSY retry (SQLite) / HikariCP pool (PG); no corruption; FK clean; audit `seq_no` chain intact | `foreign_key_check=0`; `./run verify-audit` VALID; 0 overflow `SQLITE_BUSY` | concurrent publish script |
| C20 | Simulated network partition | simulator disconnects the whole fleet mid-run (or partitions Standby from Primary in HA mode) then reconnects | active alerts sync correctly; tombstones not resurrected; pending ACKs resent; HA Standby stays fenced while Primary holds `pg_try_advisory_lock` / stale `haEpoch` rejected | reconnect ≤ 15 s; correct revision sync; 0 duplicate popups; 0 split-brain promotions | `disconnectRate=1.0` timed / HA partition test |
| C21 | Retry storm | drop ACK 100% for many alerts at once | retry bounded at max 3 then `FAILED`; no infinite loop; no CPU spike | `attemptCount ≤ 4`; `FAILED` correct; measurable CPU | `dropRate=1.0` |
| C22 | Cancel during retry | cancel an alert currently `RETRY_SCHEDULED` | cancel tombstone blocks retry resurrection; `ACK_CANCEL` independent | 0 cancelled alerts redisplayed; correct operation receipt | timed cancel script |
| C23 | Duplicate `requestId` flood | send the same `requestId` N times with identical/different payloads | identical → return original alert (idempotent); different → `CONFLICT`; no duplicate creation | alert count exactly 1; correct `CONFLICT` | flood same `requestId` |
| C24 | Slow-reader backpressure | slow-reading client (sleep before read) | bounded queue eviction; other clients not blocked; slow client disconnect + audit + `aegis_slow_client_drops_total` | other sessions' p95 stable; `SLOW_CLIENT_DISCONNECT` audit | simulator slow-read override |
| C25 | Memory pressure | fleet of 500+ + large payloads (`tier2-500client-bench.json` establishes 500-client clean baseline) | `64 KiB` frame cap + `ADMIN_QUERY` `<= 50 KiB` cap block oversize; bounded queue limits; no OOM | measurable RSS; 0 unbounded allocation; stable GC | fleet 500 + max payload |
| C26 | Forged multicast hint with high revision | send fake high-revision `ALERT_HINT` | scoped Ed25519 signature (`floorNumber`/`zoneCode`) rejects forged/unsigned/out-of-scope/>30 s skewed hints **before** `SYNC_REQUEST`; display follows TLS truth | 0 fake popups; **0** TLS refetches on forged hints | multicast forge script |
| C27 | Pre-auth & auth-flood | open many unauthenticated connections + bad logins on `:9443` / `:9448` | pre-auth TTL 10 s + `maxConnections` cap (512 TLS / 8 HA) + `AuthRateLimiter` before Argon2id `19 MiB` | `PRE_AUTH_EXPIRED` & `RATE_LIMITED` audit; connection count ≤ cap | raw socket flood |
| C28 | Oversize/malformed fuzz | send huge frame length + invalid UTF-8 + deep JSON (`>32`) + tampered audit/CAP XML | reject before allocation; server does not crash; `./run verify-audit` & `CapXml.verifySignature` reject 1-byte tampering | 0 crashes; `INVALID_FRAME`/`MESSAGE_TOO_LARGE`; stable RSS | fuzz script |

## Global invariants that must hold
1. ACK-only-advances (rank guard) — no state regression.
2. Idempotency: `requestId`/`deliveryId`/revision — no duplicate processing.
3. No starvation: `CRITICAL` has priority (`MAX_BURST = 8`) while lower tiers are still served.
4. Recovery respects the retry budget, never exceeding `maxAttempts`.
5. Cancel/expire tombstones are never resurrected.
6. Bounded memory: `64 KiB` frame cap + `50 KiB` `ADMIN_QUERY` cap + 256 writer queue cap.
7. Multicast/UDP is never a reliable command; only pinned Internal Root CA TLS is authoritative.
8. Audit integrity & HA monotonicity: SHA-256 hash-chain (`004`) stays valid across Primary → Standby failover (`haEpoch` strictly increasing, no split-brain).

## How to measure & report
Each scenario runs through `scripts/chaos-run.sh` (or simulator overrides), exporting `docs/evidence/chaos/<scenario>.json` containing: config + seed, sim summary (`parse_sim_summary`), db_stats (latency percentiles, ACK rate, retries), audit_rows (denied/disconnect/recovery + `./run verify-audit` status), runId/commit SHA/machine. Compare baseline (`clean`) vs fault to demonstrate fault tolerance. **Do not invent numbers** — report only results from real runs.
