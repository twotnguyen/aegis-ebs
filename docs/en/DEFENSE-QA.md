Language: English | Vietnamese original: docs/report/DEFENSE-QA.md

# PROJECT DEFENSE QUESTIONS — AEGIS-EBS (with answers grounded in source code)

> 18+ common review questions for a computer-networking project defense, answered from the actual source code.

## A. Foundation questions (blueprint §16)

**Q1. TCP is already reliable — why do we need an application-level ACK?**
A TCP ACK only proves bytes reached the receiver's transport layer; it does not prove the application processed or durably stored them, and it does not identify which device received them. `ACK_RECEIVED` is sent only AFTER the client commits its durable inbox (`AlertClientEngine.handleAlert`: inbox.store → ACK), proving the message was stored; `ACK_USER` is a separate human confirmation. The server needs to know *which device* received the alert in order to retry the right target.

**Q2. Why not MQTT/Firebase?**
The CMP180 course objective is to build the protocol and manage connections ourselves with Java Sockets. Using a ready-made broker would remove the graded parts (framing, multithreading, ACK/retry, recovery). MQTT QoS1 is only a reference for the at-least-once principle; we implement it ourselves on `Socket`/`ServerSocket`/`SSLSocket`.

**Q3. Does retry guarantee exactly-once?**
No. Exactly-once is impossible over a network; we implement **bounded at-least-once** (retry 3s/6s/12s, max 3) + **idempotent processing**: stable `deliveryId`, `alertId/revision`, client dedup (`DedupIndex`) → effectively-once UI (no duplicate popups). UNIQUE `requestId` prevents duplicate alert creation.

**Q4. Why is multicast only a hint?**
UDP multicast is unreliable, unauthenticated, and does not guarantee delivery to every receiver. Using it as the primary alert channel is a safety risk. `MulticastHintPublisher` sends an advisory, Ed25519-signed `ALERT_HINT{alertId,revision,serverId,issuedAt,sig}` (Q23); `VerifiedAlertSubscriber` only displays content fetched over authenticated TLS. Multicast is still measured for real (~87.5% fewer packets / ~97.8% fewer bytes than TCP fanout).

**Q5. What if the server dies?**
Single-node, no HA (limitation stated explicitly). However, **crash recovery** preserves both alerts and SOS reports: `TransactionalPublisher` commits alert+target+deliveries before enqueueing (transactional outbox), and on restart `RecoveryScanner` scans deliveries in PENDING/SENT/RETRY_SCHEDULED/FAILED to redeliver them. In addition, `DEVICE_SOS` reports persist structured JSON in `audit_events` (unchanged 26-table SQLite schema) and `StatusFeedService.init()` automatically reloads them within a 30-minute window (`SOS_TTL`) after restart while preserving `FLOOR_MANAGER` floor filtering — SOS reports are no longer lost on server restart.

**Q6. Why SQLite?**
Simple, with reliable transactions at demo load. WAL allows concurrent reads but **one writer**; we use BEGIN IMMEDIATE + busy_timeout + short transactions. Switch to PostgreSQL only with real evidence of contention (measure, do not guess).

**Q7. How are latency percentiles measured?**
The server uses a monotonic clock: `ackReceipt - dispatchStart` per delivery (`MetricsRegistry` nearest-rank p50/p95/p99). Timeouts are separated from successful samples to avoid bias. Every run includes runId/commit SHA/measurement machine (see `docs/evidence/benchmark/*/summary.json`).

**Q8. Is the CAP export standards-compliant?**
Yes, at schema level: `/cap/{id}.xml` exports CAP 1.2 and `CapXmlTest` validates it against the official OASIS `CAP-v1.2.xsd` (namespace, required fields, vocabulary). Profile-specific checks such as IPAWS-OPEN are not done, so no profile compliance is claimed. Details: Q24.

## B. Deep technical questions

**Q9. How is the race between ACK and dispatch handled?**
`FanoutEngine.sendPush` commits `recordAttempt` + `updateDispatchState(SENT)` BEFORE offering the frame to the writer queue; `updateDispatchState` has a rank guard (WHERE state IN PENDING/SENT/RETRY_SCHEDULED), so a late ACK is not overwritten back to SENT (ACK-only-advances). The test `ackReceivedStopsRetryCycle` is stable.

**Q10. Idempotency of duplicate ACKs?**
`DeliveryRepo.recordAck` uses `ON CONFLICT(device_id,alert_id,revision,ack_kind) DO NOTHING`, returning an inserted flag; the router sets `duplicate=!inserted` + audits DUPLICATE. Duplicates are not errors and create no duplicate rows.

**Q11. Does recovery exceed the retry budget?**
No. `settled()` includes FAILED; recovering a FAILED delivery untracks it without another attempt (attemptCount stays = maxAttempts). Test `recoveredFailedDeliveryGetsNoNewAttempts`.

**Q12. What is the transactional outbox in this project?**
Persisted deliveries ARE the durable dispatch queue: alert/revision/targets/deliveries are inserted in ONE transaction, and only then enqueued to the network. A crash in between loses no work; recovery redelivers. No separate outbox table is needed.

**Q13. Slow-client backpressure?**
`BoundedWriterQueue` 256/session, priority eviction (CRITICAL keeps its place), client beyond the threshold → disconnect + SLOW_CLIENT_DISCONNECT audit. One slow client does not block the others.

**Q14. How does TLS pinning work?**
It is important to distinguish **production LAN clients** from the **lab verification client**:
- **Production LAN clients (`ClientApp`, `OperatorApp`, `OperatorCli`, `AlertClientEngine`):** call `DiscoveryClient.discoverUntrusted()` to resolve the dynamic LAN IP/port, then open a raw `SSLSocket` via `TlsSupport.clientContext()` pinned to the **single self-signed leaf certificate** in `aegis-truststore.p12` (no trust-all; any rogue server without the private key fails TLS with `PKIX path building failed`). Endpoint hostname verification (`HTTPS`) is not enabled on raw LAN sockets so clients work across changing hotspot/LAN IPs without reissuing the demo cert.
- **Lab verification client (`aegis-network-lab`):** `DiscoveryClient.discoverTrusted()` additionally verifies hostname/SAN, `CN == serverId`, and nonce echo in `SERVER_HELLO` over that same TLS session (`DiscoveryTrustTest`).

**Q15. Where is scoped RBAC enforced?**
Server-side on every command: `RbacService.grantsFor` reads `role_grants` from the DB and strictly isolates building-wide grants (`floorId == null`) from floor-scoped grants; `ScopedRBAC.canPublish(role,grants,building,floor)` enforces least privilege. `FLOOR_MANAGER` can only act on the granted floor; client-supplied role/floor is never trusted. The target snapshot is immutable at activation.

**Q16. How does framing handle oversize/fragmentation?**
`FrameCodecImpl` reads uint32 BE, blocks L>65536 BEFORE allocation; `readFully` handles partial reads; coalesced frames are read sequentially at correct boundaries; strict UTF-8 (REPORT) + single JSON object + version/type validation. Tests cover fragment/coalesce/oversize/invalid.

**Q17. How does revision dedup work?**
`DedupIndex.seen(alertId,revision,deviceId)`: revision ≤ highest seen → duplicate/stale (suppress display, still re-ACK); higher revision → deliver. Seeded from the durable inbox including tombstones. Cancel tombstones prevent old alerts from reappearing.

**Q18. Why fixed-width timestamps?**
SQLite compares TEXT lexicographically; variable-width ISO instants (`.5Z` vs `.500Z`) sort incorrectly. `Sql.TS`/`Json.ts` use appendInstant(9) with fixed-width nanoseconds → correct ordering/expiry.

**Q19. What is the threading model?**
Accept loop + one reader per connection + one bounded writer thread per session; `ExecutorService`/virtual threads for the simulator fleet. Multiple threads never interleave bytes on one socket. Global PriorityScheduler + per-session queue.

**Q20. How was multicast vs TCP measured, and what was the result?**
`FanoutBenchmark`: TCP fanout sends full content NxM times; multicast sends M hints (one copy on the source link, replicated by kernel/switch). Measured publisher packets/bytes vs received copies + latency. Real result (8 subscribers x 200 messages): multicast −87.5% packets / −97.8% bytes; macOS loopback latency was higher than unicast (honest caveat: multicast wins on copies/bytes on a real link, not on loopback latency).

## C. Questions about the additions (Lesson 6, Lesson 9, beyond-curriculum techniques)

Full Lesson 1–9 → class → test → demo table: `docs/report/COURSE-MAP.md`.

**Q21. Where is Lesson 6 (object serialization)? Why does the main channel use JSON?**
`AlertArchive` (aegis-network-lab): the server calls `ObjectOutputStream.writeObject(ArrayList<AlertContent>)`, the client `ObjectInputStream.readObject()` with an `ObjectInputFilter` that only allows `ArrayList`, `AlertContent`, `java.lang.*` and bounds depth/bytes. `AlertArchiveTest` proves the round trip and that foreign classes are rejected (`InvalidClassException`). The main channel uses JSON because Python and the browser must read it, and deserializing Java objects from the network is the classic gadget-chain hole. Demo: `LabMain archive-serve` then `archive-fetch`.

**Q22. How is Lesson 9 (RMI) used, and is it safe?**
`EbsStatsService extends Remote` has three read-only methods: `overview()`, `activeAlerts()`, `recentAudit(n)`. `EbsStatsServer` calls `LocateRegistry.createRegistry(9446, …)` and `UnicastRemoteObject.exportObject` on the same port, loopback only; `RmiStatsMain` looks up `EbsStats`. With no write methods, a remote caller can only observe. The client installs an `ObjectInputFilter` that must also allow `jdk.proxy*`, because the RMI stub is a dynamic proxy (`RmiStatsIntegrationTest` runs the CLI in a separate JVM to catch exactly that). Demo: `./run rmi`.

**Q23. Multicast is UDP and anyone can send it. How are forgeries stopped?**
Every `ALERT_HINT` is Ed25519-signed (RFC 8032) over `ALERT_HINT|alertId|revision|serverId|issuedAt`. The public key reaches devices only in `AUTH_RESULT` inside the pinned TLS session, never over UDP. `MulticastWakeup` drops unsigned, foreign-key, tampered or >30 s old (replay) hints before spending even one SYNC. A valid hint still carries no content: the client pulls authoritative content over TLS. Tests: `HintSignerTest`, `MulticastWakeupTest`, `UdpChannelsIntegrationTest` (real signatures from a real server).

**Q24. What is CAP 1.2, how is it exported, and how do you know it is valid?**
The OASIS standard for exchanging emergency alerts, used by FEMA IPAWS and Google Public Alerts. `CapXml` builds `<alert>` with DOM (every string escaped): drills are `status=Exercise`, later revisions `msgType=Update` with `references`, cancellations `Cancel`. `HttpApiServer` serves `/cap/active` (Atom) and `/cap/{id}.xml`. `CapXmlTest` validates all three message kinds against the **official OASIS CAP-v1.2.xsd**, plus a test proving the validator really rejects XML with missing fields.

**Q25. How is password guessing stopped?**
`AuthRateLimiter`: per-source-IP token bucket, 10 failures then one attempt every 3 s. Only **failed** logins consume tokens, so 150 devices behind one NAT still log in normally. The check runs before Argon2id, so attackers cannot burn server CPU. The 11th attempt gets `RATE_LIMITED` with `retryAfterSeconds`, even with the right password, and is audited as `*_THROTTLED`. Tests: `AuthRateLimiterTest` (fake clock), `AuthRateLimitIntegrationTest`.

**Q26. How is the system monitored?**
`GET /metrics` in Prometheus text format 0.0.4: `_total` counters (published, ACK, retry, failed, slow client, signed hints), gauges (devices online, open sessions), a p50/p95/p99 latency summary. `GET /healthz` returns 200/503 by database reachability, for orchestrators. Plus RMI (`./run rmi`) and the WebSocket feed for the dashboard. Test: `HttpApiIntegrationTest`.

## D. Hardware device (ESP32-S3 Zone Beacon)

**Q27. Is the ESP32 a real client of the system or just a decorative model?**
It is a full EBSP/2.0 client running C++ firmware in `firmware/zone-beacon`: it finds the server with `DISCOVER_EBS` (UDP 9999), does the TLS handshake, `AUTH_DEVICE`, heartbeats, receives `ALERT_PUSH`/`CANCEL_PUSH`, and sends `SYNC_REQUEST` after reconnecting. The server treats it like any other device: `device_acks` holds `RECEIVED` and `USER` rows for the board and the log shows `SOS from device … floor 5 zone F05-A` (see `docs/evidence/hardware/`, Vietnamese).

**Q28. A microcontroller has no root certificate store. How does it know it is talking to the right server?**
The firmware trusts exactly one certificate, embedded at build time by `tools/gen_server_cert_h.py` (the same idea as the pinned truststore of the JavaFX client). The board dials the discovered IP but verifies the name written in the certificate; an X.509 failure is `BadCert` and the board refuses, never downgrading to an unencrypted connection. A forged UDP reply cannot redirect the device. Limitation: replacing the server certificate means reflashing the firmware.

**Q29. What if the network drops exactly when the user presses acknowledge?**
`ACK_USER` and the alert inbox are written to flash (**LittleFS `/inbox.json`**) **before** sending; if sending fails the "unsent" flag stays and `resendPending()` resends after reconnecting, and the server dedups by `deliveryId`. Tested for real: stop the server, press acknowledge on the board, restart the server; the database holds exactly one `USER` row timestamped after the restart (`docs/evidence/hardware/2026-12-22-zone-beacon.md`, H09).

**Q30. If Admin disables an active operator account, is the session terminated immediately?**
**Yes.** `ADMIN_USER_TOGGLE {username, enabled: false}` updates `enabled=0` + audit in one transaction and immediately calls `SessionRegistry.closeUser(userId)` to close open TLS sockets (measured **3.5 ms** in `verify-2026-12-24.log`), matching `closeDevice()` for devices. In `WebBridgeServer`, active admin sessions are capped at `<= 32`, `POST /api/admin/logout` explicitly tears down sessions, `/api/fleet/*` requires authentication, and Roll-Call read sessions are reused behind a constant-time HMAC password check.
