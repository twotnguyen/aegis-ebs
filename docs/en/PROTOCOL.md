Language: English | Vietnamese original: docs/design/PROTOCOL.md

# EBSP/2.0 wire contract (shared — do not change without a version bump)

Framing: `uint32 BE length L` + `L bytes strict UTF-8 JSON`, L in 1..65536. Reject oversized frames BEFORE allocation. Use readFully; handle partial/coalesced reads. Validate UTF-8, JSON, version==2, the type enum, and role-authorized messages.

Envelope: `{version:2, type, messageId, correlationId, sentAt(UTC ISO-8601), payload}`.

Idempotency: CREATE uses requestId; each delivery has a stable deliveryId + alertId + revision; each transport attempt uses a new messageId. ACK only advances state. Cancel/expire tombstones prevent stale redisplay. ACK_RECEIVED (durable local store) != ACK_USER (human gesture).

Retry demo: 3s/6s/12s + jitter, max 3 retries then FAILED. Heartbeat 10s, suspect after 3 missed heartbeats.

Primary channel: TCP/TLS. Multicast/UDP = advisory hint only; the client must fetch verified content over authenticated TLS before display.

Message catalog: see aegis.protocol.MessageType. Fixtures: docs/plan/protocol_examples.json.

## Additive extensions (2026-12, backward compatible, still version 2)

- `AUTH_RESULT` (device, ok=true) adds `hintPublicKey`: Base64 X.509 Ed25519 public key used to verify multicast hints. Delivered only inside the pinned TLS session.
- `AUTH_RESULT` ok=false may carry `code: "RATE_LIMITED"` + `retryAfterSeconds` (per-source-IP token bucket on failed AUTH_OPERATOR/AUTH_DEVICE: 10 failures, then 1 per 3 s). Checked before password hashing.
- `ADMIN_GRANT_APPROVE {username, buildingId?, floorId?, scope?="PUBLISH"}` and `ADMIN_GRANT_REVOKE {grantId}`: SYSTEM_ADMIN operator sessions only (else `COMMAND_RESULT{ok:false, code:"FORBIDDEN"}`). Reply `COMMAND_RESULT {ok, grant{grantId, username, role, buildingId, floorId, scope, grantedAt}, duplicate, auditId}`; rule violations return `code:"BAD_REQUEST"`. Grant row + audit event commit in one transaction.
- `ACK_USER.userId` is optional; omitted = device-level acknowledgement.
- Multicast `ALERT_HINT` datagram (239.10.10.10:9998, TTL 1) may add `issuedAt` (epoch ms) + `sig` (Base64 Ed25519 over `ALERT_HINT|alertId|revision|serverId|issuedAt`). The production server always signs; clients drop unsigned, foreign-key, tampered or >30 s skewed hints before issuing SYNC_REQUEST. A hint still carries no content.
