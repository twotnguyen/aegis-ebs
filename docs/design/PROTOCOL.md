# EBSP/2.0 wire contract (shared — do not change without version bump)

Framing: `uint32 BE length L` + `L bytes strict UTF-8 JSON`, L in 1..65536. Reject oversized BEFORE allocation. Use readFully; handle partial/coalesced reads. Validate UTF-8, JSON, version==2, type enum, role-authorized message.

Envelope: `{version:2, type, messageId, correlationId, sentAt(UTC ISO-8601), payload}`.

Idempotency: CREATE uses requestId; each delivery has stable deliveryId + alertId + revision; each transport attempt new messageId. ACK only advances state. Cancel/expire tombstones prevent stale redisplay. ACK_RECEIVED (durable local store) != ACK_USER (human gesture).

Retry demo: 3s/6s/12s + jitter, max 3 retries then FAILED. Heartbeat 10s, suspect after 3 missed.

Primary channel TCP/TLS. Multicast/UDP = advisory hint only; client must fetch verified content over authenticated TLS before display.

Message catalog: see aegis.protocol.MessageType. Fixtures: docs/plan/protocol_examples.json.

## Additive extensions (2026-12, backward compatible, still version 2)

- `AUTH_RESULT` (device, ok=true) adds `hintPublicKey`: Base64 X.509 Ed25519 public key used to verify multicast hints. Delivered only inside the pinned TLS session.
- `AUTH_RESULT` ok=false may carry `code: "RATE_LIMITED"` + `retryAfterSeconds` (per-source-IP token bucket on failed AUTH_OPERATOR/AUTH_DEVICE: 10 failures, then 1 per 3 s). Checked before password hashing.
- `ADMIN_GRANT_APPROVE {username, buildingId?, floorId?, scope?="PUBLISH"}` and `ADMIN_GRANT_REVOKE {grantId}`: SYSTEM_ADMIN operator sessions only (else `COMMAND_RESULT{ok:false, code:"FORBIDDEN"}`). Reply `COMMAND_RESULT {ok, grant{grantId, username, role, buildingId, floorId, scope, grantedAt}, duplicate, auditId}`; rule violations return `code:"BAD_REQUEST"`. Grant row + audit event commit in one transaction.
- `ACK_USER.userId` is ignored: the acknowledgement belongs to the device.
- Multicast `ALERT_HINT` datagram (239.10.10.10:9998, TTL 1) may add `issuedAt` (epoch ms) + `sig` (Base64 Ed25519 over `ALERT_HINT|alertId|revision|serverId|issuedAt`). The production server always signs; clients drop unsigned, foreign-key, tampered or >30 s skewed hints before issuing SYNC_REQUEST. A hint still carries no content.
- `DEVICE_SOS {deviceId, note?}` (device sessions only; else `ERROR{code:"FORBIDDEN"}`). A person holds the physical beacon's button for 3 s. Location is taken from the authenticated session, never from the payload; `deviceId` must equal the session's device. Repeats from the same device within 30 s are one report (`duplicate:true`, same `sosId`). Reply `COMMAND_RESULT {ok, duplicate, sosId}`; audited as `DEVICE_SOS`. The status feed adds `sosReports[] {sosId, deviceId, deviceCode, floorNumber, zoneCode, at}` (last 10, 30 min) to `STATUS_SNAPSHOT`, and as a full replacement list in `STATUS_DELTA` when it changes. Devices can only report; broadcasting stays an operator command.
- Content limits: `title` ≤ 120 and `instruction`/cancel `reason` ≤ 1000 characters (code points); `category`, `urgency`, `severity`, `certainty` ≤ 64. Longer values get `COMMAND_RESULT{ok:false, code:"BAD_REQUEST"}` and nothing is stored.
- `SYNC_RESULT` may be split: several frames with the same `correlationId`, each payload ≤ 48 KiB, all but the last with `more:true`. Active alerts come highest priority first, then oldest first. Tombstones are returned only for alert IDs listed in the request's `knownRevisions`.
- A disabled user or device is refused on already open sessions (`COMMAND_RESULT{ok:false, code:"FORBIDDEN"}`); a role change applies to the next command.
- `ALERT_STATUS {alertId}` (operator, same scope rule as cancel) replies `COMMAND_RESULT {ok, alertId, revision, state, targeted, received, userAcked, failed, truncated, unconfirmed[{deviceCode, floorNumber, zoneCode, zoneLabel, state, received, attempts}]}`; `unconfirmed` = no `ACK_USER` yet, at most 200 entries.
- `AUTH_RESULT` (device, ok=true) adds `floorNumber`, `zoneCode`, `zoneLabel` (real office room label); `STATUS_SNAPSHOT`/`STATUS_DELTA` `sosReports[]` adds `note` and `zoneLabel`.
- `TEMPLATE_LIST {}` (operator sessions) replies `COMMAND_RESULT {ok, templates[{templateCode, category, priority, titleVi, instructionVi, titleEn, instructionEn, defaultExpirySeconds}], zones[{zoneCode, floorNumber, zoneLabel, deviceCount}]}`.
- `ADMIN_QUERY {section?}` (`SYSTEM_ADMIN` only; else `FORBIDDEN`; `section` in `all|overview|users|grants|devices|audit`) replies `COMMAND_RESULT {ok, overview, users, grants, devices, audit}` with all `password_hash`/`credential_hash` fields stripped at `ServerStore`.
- `ADMIN_DEVICE_ENROLL {deviceCode, zoneCode, displayName?}` (`SYSTEM_ADMIN` only) creates a new enabled device in one transaction, hashes a generated random secret with Argon2id, writes an audit event, and returns `{ok, deviceId, deviceCode, zoneCode, zoneLabel, secret}` **once** (secret is never logged or persisted in plaintext).
- `ADMIN_DEVICE_TOGGLE {deviceId|deviceCode, enabled}` and `ADMIN_USER_TOGGLE {userId|username, enabled}` (`SYSTEM_ADMIN` only; blocks self-disable) update `enabled` + audit in one transaction; disabling immediately disconnects active sessions of that device/user.
- CAP 1.2 XML (`/cap/{id}.xml`) emits `<responseType>` (`AllClear` for `ALL_CLEAR`, `Evacuate` for `FIRE`/`HAZMAT`, `Shelter` for `SECURITY`, `Prepare` for infrastructure outages/maintenance), validated against official `CAP-v1.2.xsd`.
- The status feed (9444), built-in Java HTTP bridge (9445, strict Origin allowlist, forwards over pinned loopback TLS 9443), and HTTP API (9447) listen on loopback (`127.0.0.1`) unless explicitly configured (`--lan-status` for 9444/9447).
