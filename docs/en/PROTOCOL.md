Language: English | Vietnamese original: docs/design/PROTOCOL.md

# EBSP/2.0 wire contract (shared — do not change without a version bump)

Framing: `uint32 BE length L` + `L bytes strict UTF-8 JSON`, L in 1..65536. Reject oversized frames BEFORE allocation. Use readFully; handle partial/coalesced reads. Validate UTF-8, JSON, version==2, the type enum, and role-authorized messages.

Envelope: `{version:2, type, messageId, correlationId, sentAt(UTC ISO-8601), payload}`.

Idempotency: CREATE uses requestId; each delivery has a stable deliveryId + alertId + revision; each transport attempt uses a new messageId. ACK only advances state. Cancel/expire tombstones prevent stale redisplay. ACK_RECEIVED (durable local store) != ACK_USER (human gesture).

Retry demo: 3s/6s/12s + jitter, max 3 retries then FAILED. Heartbeat 10s, suspect after 3 missed heartbeats.

Primary channel: TCP/TLS. Multicast/UDP = advisory hint only; the client must fetch verified content over authenticated TLS before display.

Message catalog: see aegis.protocol.MessageType. Fixtures: docs/plan/protocol_examples.json.

## Additive extensions (2026-12, backward compatible, still version 2)

- `HELLO {nonce?}` → `SERVER_HELLO` includes `version`, `serverId` (`config.buildingId()`, e.g., `AEGIS-BLD-A`), echoed `nonce` (non-blank ≤ 128 chars), `sessionId`, `heartbeatIntervalMs`, `maxMissedHeartbeats`, `serverTime` (fixed-width UTC ISO-8601), and `statusFeed` (`ws://` or `wss://` when `--ws-tls` is enabled). All Java clients (`TlsSupport.createVerifiedSocket` with `HTTPS` SAN verification) and `DiscoveryClient.discoverTrusted()` require non-null matching `nonce` + `serverId` on discovered connections; ESP32-S3 validates `nonce` + `serverId` before syncing UTC from `SERVER_HELLO.serverTime` for 100% offline LAN operation (pinned to `certs/aegis-ca.crt`, never `setInsecure()`).
- `AUTH_RESULT` (device, ok=true) includes `deviceId`, `deviceCode`, `buildingId`, `floorId`, `floorNumber`, `zoneCode`, `zoneLabel`, `hintPublicKey` (Base64 X.509 Ed25519 public key delivered only inside the pinned TLS session), `sessionId`, and `heartbeatIntervalMs`.
- `AUTH_RESULT` ok=false may carry `code: "RATE_LIMITED"` + `retryAfterSeconds` (per-source-IP token bucket on failed `AUTH_OPERATOR`/`AUTH_DEVICE`: 10 failures, then 1 per 3 s). Checked before OWASP Argon2id (19 MiB / `19456 KiB`, `t=2`, `p=1`) password hashing.
- Operator TLS sessions enforce an **absolute session TTL** (`--operator-ttl-ms`, default **8 hours** = `28,800,000 ms`) alongside heartbeat checks; expired sessions are rejected and closed.
- `ADMIN_GRANT_APPROVE`, `ADMIN_GRANT_REVOKE`, `ADMIN_QUERY` (`OVERVIEW | USERS | GRANTS | DEVICES | AUDIT`, credential hashes stripped), `ADMIN_DEVICE_ENROLL` (one-time Argon2id secret), `ADMIN_DEVICE_TOGGLE`, `ADMIN_USER_TOGGLE` (immediate `closeDevice()`/`closeUser()`, live-measured 3.5 ms): `SYSTEM_ADMIN` only, committed atomically with SHA-256 hash-chained audit events (`004_audit_hash_chain.sql` / `db/pg/004`).
- `ACK_USER.userId` is ignored: the human acknowledgement belongs to the authenticated device (`userAcknowledged` tracked separately from `ACK_RECEIVED`).
- `DEVICE_SOS {deviceId, note?, kind?}` (device sessions only): persisted as structured JSON in `audit_events` and reloaded by `StatusFeedService.init()` within a 30-minute window across restarts (exact 26-table schema preserved).
- `TEMPLATE_LIST {}` and `ALERT_STATUS {alertId}` (Safety Roll-Call with up to 200 unconfirmed devices) run over the same unified TLS `:9443` command plane (ADR 0001).
- Multicast `ALERT_HINT` datagram (`239.10.10.10:9998`, TTL 1) carries `{alertId, revision, serverId, issuedAt, sig, floorNumber?, zoneCode?}` signed with Ed25519 (`ALERT_HINT|alertId|revision|serverId|issuedAt[|floorNumber|zoneCode]`). Clients drop unsigned, foreign-key, tampered, >30 s skewed, or out-of-scope hints before issuing `SYNC_REQUEST`. **Measured trade-off (`MULTICAST_HINT_PLUS_TLS_SYNC`, 16 subs × 100 msgs × 512 B):** scoped 10% (`targetRatio=0.10`, 2/16 in-scope, 0 out-of-scope TLS fetches) saves **−68.8% frames / −80.1% bytes** vs `TCP_FANOUT` (`500 / 163,901 B` vs `1,600 / 822,144 B`), whereas building-wide 100% (`targetRatio=1.00`, 16/16 in-scope) costs **+106.3% frames / +38.0% bytes** (`3,300 / 1,134,241 B`) due to per-subscriber TLS SYNC round-trips on top of the hint.
- CAP 1.2 XML (`/cap/{id}.xml`) emits `<responseType>` (`AllClear`/`Evacuate`/`Shelter`/`Prepare`), signs with **W3C Enveloped XML-DSig (RSA-SHA256)** (`[Transform.ENVELOPED]`), and validates against official `CAP-v1.2.xsd`.
- **Tier-2 auxiliary ports:** `:9443` EBSP/2.0 TLS (optional `--require-mtls`) · `:9444` WS/WSS status feed (`--ws-tls`, strict lowercase `Origin`, `403` on blank `Origin:`) · `:9445` loopback Java `WebBridgeServer` (in-memory Operator/Admin Bearer tokens, `/api/admin/audit/verify`, `/api/health`) · `:9446` loopback **TLS RMI** (`rmi+tls://`, JEP 290 server/registry/client filters, optional `--rmi-token`/mTLS) · `:9447` HTTP CAP/Prometheus/`/healthz` · **`:9448` Active-Standby HA TLS replication** (`HaReplicationServer`/`HaStandbyAgent`, `AuthRateLimiter`, max 8 peers, split-brain guards) · **`:9449` TLS `AlertArchive`** (Lesson 6, bounded virtual threads + JEP 290, `./run archive`).
