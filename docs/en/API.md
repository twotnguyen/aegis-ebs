Language: English | Vietnamese original: docs/design/API.md

# API REFERENCE — EBSP/2.0 (Emergency Broadcast System Protocol)

> Custom application protocol over TCP/TLS 1.3 (optional `--require-mtls`), anchored by an Internal Root CA (`certs/aegis-ca.crt`/`.p12`), with **37 backward-compatible message types** (`version == 2`). Exact reference: `aegis.protocol` + [`PROTOCOL.md`](PROTOCOL.md) + `docs/plan/protocol_examples.json`.

## 1. Framing (wire contract)
```
+---------------------+----------------------------------------+
| uint32 BE length L  | L bytes strict UTF-8 JSON              |
+---------------------+----------------------------------------+
```
- `L` ∈ [1, 65536] bytes (measured in bytes, not Java chars). Reject oversize **before** allocation.
- `ADMIN_QUERY(DEVICES)` additionally enforces a **`<= 50 KiB`** wire budget inside the `64 KiB` limit, returning DB-backed `totalCount`, `truncated`, and server-side `query` / `floorNumber` filters.
- TCP is a byte stream: read the full 4-byte header (`readFully`) then exactly `L` bytes of payload; handle partial reads and multiple coalesced frames.
- Reject: invalid UTF-8 (`REPORT`), JSON that is not a single object, nesting depth > 32 (`maxStringLength=65536`, `maxNumberLength=64`), `version != 2`, `type` outside `MessageType`, missing required fields.

## 2. Envelope
```json
{
  "version": 2,
  "type": "ALERT_PUSH",
  "messageId": "d08b9a90-239d-4701-a931-e8a01ad2e13b",
  "correlationId": "90d8df2d-10a0-4428-819b-6aafbc429461",
  "sentAt": "2026-11-21T00:00:00.000000000Z",
  "payload": { }
}
```
| Field | Required | Meaning |
|---|---|---|
| version | ✅ | `2` |
| type | ✅ | `MessageType` (37 values) |
| messageId | ✅ | unique UUIDv4 per send (new on every retry attempt) |
| correlationId | ✅ | points to the `messageId` of the request being answered |
| sentAt | ✅ | UTC ISO-8601, fixed-width 9-digit nanoseconds (`Sql.TS` / `Json.ts`) |
| payload | ✅ | JSON object depending on `type` |

## 3. Message catalog (37 backward-compatible types)

### Handshake / Identity (7)
| Type | Direction | Main payload |
|---|---|---|
| `HELLO` | C→S | `clientType` (`DEVICE`/`OPERATOR`/`DASHBOARD`), `deviceId?`, `supportedVersions[]`, `nonce` (non-blank ≤ 128 chars) |
| `SERVER_HELLO` | S→C | `version`, `serverId` (`AEGIS-BLD-A`), echoed `nonce`, `sessionId`, `heartbeatIntervalMs`, `maxMissedHeartbeats`, `serverTime` (fixed-width UTC ISO-8601), `statusFeed` (`ws://` or `wss://` when `--ws-tls`); Java clients (`HTTPS` SAN) & ESP32-S3 strictly validate non-null string `nonce` + `serverId` |
| `AUTH_DEVICE` | C→S | `deviceCode`, `credential` (verified with OWASP Argon2id `19 MiB` / `19,456 KiB` after `AuthRateLimiter`) |
| `AUTH_OPERATOR` | C→S | `username`, `password` (OWASP Argon2id `19 MiB`; operator TLS sessions enforce **8h absolute TTL** → `SESSION_TTL_EXPIRED`) |
| `AUTH_RESULT` | S→C | `ok`, `sessionId`, `permissions`, `reason?`; devices (`ok=true`): `deviceId`, `deviceCode`, `buildingId`, `floorId`, `floorNumber`, `zoneCode`, `zoneLabel`, `hintPublicKey` (Base64 X.509 Ed25519 key delivered only inside TLS), `heartbeatIntervalMs`; throttled: `code=RATE_LIMITED`, `retryAfterSeconds` |
| `LOGOUT` | C→S | — |
| `ERROR` | S→C | `code`, `message` (sanitized, no internal stack/SQL details) |

### Operator Command (9)
| Type | Main payload |
|---|---|
| `INCIDENT_CREATE` | `requestId`, `buildingId`, `kind`, `summary`, `simulation` |
| `INCIDENT_TRANSITION` | `incidentId`, `state` (`OPEN`/`INVESTIGATING`/`CONTAINED`/`RESOLVED`/`CLOSED`/`ABORTED`) |
| `ALERT_CREATE` | `requestId`, `incidentId`, `category`, `priority`, `title`, `instruction`, `target{buildingId,floors[],zones[]}`, `expiresAt`, `urgency`/`severity`/`certainty` |
| `ALERT_PUBLISH` | `alertId`, `revision` |
| `ALERT_UPDATE` | `requestId`, `alertId`, new `revision`, content |
| `ALERT_CANCEL` | `requestId`, `alertId`, `reason` |
| `ALERT_STATUS` | `alertId` → live Safety Roll-Call (up to 200 unconfirmed devices, `ACK_RECEIVED` vs `ACK_USER`) |
| `TEMPLATE_LIST` | `{}` → returns 9 bilingual (VI + EN) SOP templates and 40 realistic zone labels |
| `COMMAND_RESULT` | `ok`, `alertId`/`incidentId`, `duplicate?`, `code?` |

### Admin Commands — `SYSTEM_ADMIN` only (6)
All admin mutations execute atomically inside the server with SHA-256 hash-chained `audit_events` (`004_audit_hash_chain.sql` / `db/pg/004`).

| Type | Main payload |
|---|---|
| `ADMIN_GRANT_APPROVE` | `username`, `buildingId?`, `floorId?`, `scope?=PUBLISH` → `COMMAND_RESULT{ok, grant, duplicate, auditId}` |
| `ADMIN_GRANT_REVOKE` | `grantId` → `COMMAND_RESULT{ok, grant, auditId}` |
| `ADMIN_QUERY` | `kind` (`OVERVIEW \| USERS \| GRANTS \| DEVICES \| AUDIT`), `onlyEnabled?`, `query?`, `floorNumber?`, `limit?`, `action?`, `outcome?`; credential hashes stripped; `DEVICES` caps frame size at **`<= 50 KiB`** and returns DB `totalCount` + `truncated` |
| `ADMIN_DEVICE_ENROLL` | `deviceCode`, `floorNumber`, `zoneCode` → issues one-time Argon2id (`19 MiB`) secret |
| `ADMIN_DEVICE_TOGGLE` | `deviceCode`, `enabled` → immediately calls `SessionRegistry.closeDevice()` when disabled |
| `ADMIN_USER_TOGGLE` | `username`, `enabled` → immediately calls `SessionRegistry.closeUser()` when disabled (measured **`3.5 ms`**) |

### Delivery / Client (10)
| Type | Direction | Main payload |
|---|---|---|
| `ALERT_PUSH` | S→C | `incidentId`, `alertId`, `revision`, `deliveryId`, `buildingId`, `priority`, `category`, `title`, `instruction`, `urgency`/`severity`/`certainty`, `expiresAt`, `simulation` |
| `ACK_RECEIVED` | C→S | `alertId`, `deliveryId`, `revision`, `deviceId`, `ackAt` (sent ONLY after durable local SQLite/LittleFS commit) |
| `ACK_USER` | C→S | `alertId`, `deliveryId`, `revision`, `deviceId`, `action=ACKNOWLEDGE` (human confirmation tracked separately via `userAcknowledged` on authenticated device session; `userId` payload field ignored under shared lab secret) |
| `CANCEL_PUSH` | S→C | `alertId`, `revision`, `operationId`, `reason`, `simulation` |
| `ACK_CANCEL` | C→S | `alertId`, `operationId`, `deliveryId`, `deviceId` |
| `SYNC_REQUEST` | C→S | `deviceId`, `knownRevisions{alertId:revision}` |
| `SYNC_RESULT` | S→C | `alerts[]` (active latest revision), `tombstones[]` (cancelled/expired) |
| `HEARTBEAT` | C→S / S→C | `ts` |
| `HEARTBEAT_ACK` | reply | `ts` |
| `DEVICE_SOS` | C→S | `deviceId`, `note?`, `kind?` (device sessions only; verified floor/zone bound server-side, persisted in `audit_events` and reloaded within 30 min across restarts) |

### Auxiliary Network Channels (9 Server Ports + Vite `:5173`)
| Port / Channel | Transport & Auth | Endpoints / Payload |
|---|---|---|
| **`:9444` Status Feed** | WebSocket (`ws://` or `--ws-tls` `wss://`), loopback default (`--lan-status`), strict `Origin` (`403` on foreign/blank) | Feed `status/1`: `STATUS_SUBSCRIBE`, `STATUS_SNAPSHOT`, `STATUS_DELTA`, `INCIDENT_EVENT`, `METRIC_SAMPLE` (5 types) |
| **`:9445` Java `WebBridgeServer`** | HTTP loopback (`127.0.0.1` only; **NO Python bridge at runtime**), RAM-only Bearer tokens (8h operator TLS TTL / 30m bridge idle, max 32 sessions), forwards over pinned loopback TLS `:9443` (`LoopbackEbspClient` with `HTTPS` SAN) | `GET /api/health` (`ok`, `mode`, `tlsPort`, `tlsOpen`, `bridgePort`, `fleetCount`, `haRole`, `haEpoch`, `dbDialect`, `wsTls`, `mtlsRequired`, `auditHeadHash?`); Operator: `POST /api/operator/login`, `POST /api/operator/logout`, `POST /api/publish`, `/api/update`, `/api/cancel`, `/api/all-clear`, `/api/alert-status`, `/api/fleet/*`; Admin: `POST /api/admin/login`, `POST /api/admin/logout`, `GET /api/admin/overview`, `/users`, `/grants`, `/devices?onlyEnabled=&query=&floorNumber=&limit=`, `/audit?limit=&action=&outcome=`, **`GET /api/admin/audit/verify`**, `POST /api/admin/grants/approve`, `/grants/revoke`, `/devices/enroll`, `/devices/toggle`, `/users/toggle` |
| **`:9446` TLS RMI** | `rmi+tls://127.0.0.1:9446/EbsStats` (Lesson 9, loopback only, 3-sided JEP 290 `ObjectInputFilter`, optional `--rmi-token` & `--require-mtls`) | Read-only `EbsStatsService`: `overview()`, `activeAlerts()`, `recentAudit(n)` |
| **`:9447` HTTP API** | HTTP GET/HEAD (loopback default, `--lan-status` for LAN) | `/cap/active` (Atom), `/cap/{id}.xml` (**OASIS CAP 1.2** validated against `CAP-v1.2.xsd` and signed with **W3C Enveloped XML-DSig `RSA-SHA256`**), `/metrics` (Prometheus 0.0.4), `/healthz` (`status`, `role`, `db`, `haEpoch?`, `lastSyncAt?` or `503`) |
| **`:9448` Active-Standby HA** | TCP/TLS (optional `--require-mtls`, `AuthRateLimiter`, max 8 peers) | `HaReplicationServer` ↔ `HaStandbyAgent`: `HA_AUTH`/`HA_AUTH_OK`, `VACUUM INTO` snapshots + SHA-256 (`HA_SNAPSHOT`), `HA_HEARTBEAT` carrying monotonic `haEpoch` (`1→2→3`, rejecting stale epochs) + Shared-PostgreSQL `pg_try_advisory_lock` leader fencing |
| **`:9449` TLS `AlertArchive`** | TCP/TLS (Lesson 6, `ObjectOutputStream`/`ObjectInputStream`, `Semaphore(16)` + JEP 290; forces loopback + mTLS under `--require-mtls`) | Returns serialized `ArrayList<AlertContent>` (`./run archive`) |
| **`:9999` UDP Discovery** | UDP broadcast (Lesson 7, untrusted hint) | `DISCOVER_EBS{nonce,version}` → `{serverHost,tlsPort,nonce,serverId}` — must be re-verified via pinned Internal Root CA + TLS `SERVER_HELLO` `nonce`/`serverId` |
| **`239.10.10.10:9998` Multicast** | UDP multicast, TTL=1 (Lesson 8, untrusted advisory) | Scoped Ed25519 `ALERT_HINT{alertId,revision,serverId,issuedAt,sig,floorNumber?,zoneCode?}` signed over `ALERT_HINT\|alertId\|revision\|serverId\|issuedAt[\|floorNumber\|zoneCode]` |
| **`:5173` Web Dashboard** | Vite 8.3.8 + Three.js dev server | 3D Digital Twin & Command Center (**7 tabs**: Twin · Incidents · Chaos · Reports · Funnel · Operator · Admin; Eco GPU, Night Sky Dome, 100% VI/EN) |

## 4. Examples (from `docs/plan/protocol_examples.json`)
**ALERT_PUSH**
```json
{"version":2,"type":"ALERT_PUSH","messageId":"msg-alert-001","correlationId":"req-001","sentAt":"2026-11-21T00:00:01Z","payload":{"incidentId":"INC-TEST-001","alertId":"ALT-TEST-001","revision":1,"deliveryId":"DLV-TEST-001","buildingId":"B01","category":"FIRE","priority":"CRITICAL","title":"SIMULATION — Fire Drill","instruction":"Training only. Do not take real-world action.","simulation":true,"urgency":"Immediate","severity":"Severe","certainty":"Observed","expiresAt":"2026-11-21T01:00:00Z"}}
```
**ACK_RECEIVED**
```json
{"version":2,"type":"ACK_RECEIVED","messageId":"msg-ack-001","correlationId":"msg-alert-001","sentAt":"2026-11-21T00:00:02Z","payload":{"alertId":"ALT-TEST-001","deliveryId":"DLV-TEST-001","revision":1,"deviceId":"DEV-B01-F05-01","ackAt":"2026-11-21T00:00:02Z"}}
```
**ACK_USER**
```json
{"version":2,"type":"ACK_USER","messageId":"msg-user-ack-001","correlationId":"msg-alert-001","sentAt":"2026-11-21T00:00:05Z","payload":{"alertId":"ALT-TEST-001","deliveryId":"DLV-TEST-001","revision":1,"deviceId":"DEV-B01-F05-01","action":"ACKNOWLEDGE"}}
```
**CANCEL_PUSH**
```json
{"version":2,"type":"CANCEL_PUSH","messageId":"msg-cancel-001","correlationId":"req-cancel-001","sentAt":"2026-11-21T00:00:06Z","payload":{"alertId":"ALT-TEST-001","revision":2,"operationId":"OP-TEST-001","reason":"Training exercise ended","simulation":true}}
```

## 5. Error codes
`AUTH_REQUIRED`, `NOT_AUTHENTICATED`, `ACCESS_DENIED`, `INVALID_SCOPE`, `INVALID_FRAME`, `INVALID_VERSION`, `MESSAGE_TOO_LARGE`, `RATE_LIMITED`, `CONFLICT`, `EXPIRED`, `SESSION_TTL_EXPIRED`, `SERVER_BUSY`, `INTERNAL_ERROR`, `NOT_FOUND`, `PRE_AUTH_EXPIRED`, `FORBIDDEN`, `BAD_REQUEST`.

## 6. Semantic conventions
- **Two-layer ACK:** `ACK_RECEIVED` (client persisted durably to SQLite WAL or ESP32-S3 LittleFS) ≠ `ACK_USER` (human gesture). Neither implies the other.
- **Idempotency:** CREATE uses `requestId` (`UNIQUE` + SHA-256 `payload_hash` conflict guard); each delivery has a stable `deliveryId` + `alertId`/`revision`; each attempt has a new `messageId`. Duplicate ACKs are harmless (`ON CONFLICT DO NOTHING`).
- **Retry:** wait `3s / 6s / 12s + jitter` for an ACK, at most 3 retries then `FAILED`. ACK only advances state (rank guard), never regresses.
- **Sync:** on reconnect send `knownRevisions`; the server returns active latest revisions + tombstones; cancelled/expired alerts are not resurrected.
- **Heartbeat & TTL:** 10 s heartbeat, suspect after 3 misses; operator TLS sessions additionally enforce an 8-hour absolute TTL (`SESSION_TTL_EXPIRED`).
- **Priority:** `CRITICAL > EMERGENCY > WARNING > INFO` (application-level scheduling, fairness burst 8, 4-shard `FanoutEngine` keyed by `deviceId`).
- **Multicast/UDP:** advisory hint only, never a reliable command; clients verify the scoped Ed25519 signature (`floorNumber`/`zoneCode`, ≤ 30 s skew) and fetch verified content over TLS before display.
