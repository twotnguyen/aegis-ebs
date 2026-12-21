# EBS Command Center — Advanced Project Plan

**Course:** CMP180 — Lập trình mạng máy tính  
**Architecture:** Java 21 Modular Monolith + JavaFX Clients; TCP/TLS; SQLite WAL  
**Suggested team:** 3 students; **duration:** 10 weeks; **status:** design proposal, not an implemented system.

> Educational simulation only. Not a certified life-safety/fire alerting system. No testing against real occupants or external networks without prior authorization.

## 1. Scope and grounding

The attached CMP180 learning material covers I/O streams, Thread/Runnable, Socket/ServerSocket, concurrent server, DatagramSocket/DatagramPacket, MulticastSocket and Java RMI (lessons 2, 3, 5–9). These provide the educational foundation. TLS, RBAC, durable delivery, CAP metadata, fault injection and load testing are supplementary research/design features.

**P0/core:** login, device registration, RBAC, building/floor scope, creating and broadcasting alerts, RECEIVED vs USER ACK, retry and duplicate suppression, reconnect sync, durable log.

**P1/advanced:** TLS, UDP discovery, multicast lab, floor-map dashboard, priority handling, CAP-inspired metadata, crash recovery, load/fault tests.

**P2/stretch:** CAP 1.2 XML export, dual-operator approval, multi-building analytics, historical reports.

## 2. SRS

### 2.1 Actors and permission scopes

- `SYSTEM_ADMIN`: manage configuration, roles and users; manage all building alerts.
- `SECURITY_OPERATOR`: create/cancel/view alerts only in granted building scopes; whole-building permission explicitly granted.
- `FLOOR_MANAGER`: create/view/cancel alerts only in assigned floor scopes.
- `EMPLOYEE`: receive and acknowledge alerts relevant to the device; cannot publish.
- `DEVICE`: authenticated endpoint for alerts, durable receipt acknowledgment and heartbeat.
- `SYSTEM`: dispatch, retries, expiry and logging.

Enforce each sensitive operation server-side. Client UI visibility is not authorization.

### 2.2 Functional requirements

| ID | Requirement | Priority | Acceptance evidence |
|---|---|---|---|
| FR-01 | Authenticate operator accounts | P0 | Valid vs invalid credentials; rate limit |
| FR-02 | Register and authenticate devices | P0 | Unauthorized device denied |
| FR-03 | Manage buildings/floors/device assignments | P0 | Scoped target selection |
| FR-04 | Create alert category, priority, body, scope, expiration | P0 | Persisted alert |
| FR-05 | Send to target snapshot of selected devices | P0 | All eligible targets assigned |
| FR-06 | Record ACK_RECEIVED after durable client storage | P0 | Server delivery status updated |
| FR-07 | Record ACK_USER only after user action | P0 | Distinct timestamps/status |
| FR-08 | Retry timed-out deliveries with deduplication | P0 | Lost-ACK test passes |
| FR-09 | Heartbeat, reconnect and pending sync | P0 | Offline→online recovery |
| FR-10 | Enforce RBAC and scope | P0 | All denial cases pass |
| FR-11 | Audit all significant operations | P0 | Searchable audit history |
| FR-12 | Priority queue / preempt lower-priority UI | P1 | Critical notification not blocked by INFO |
| FR-13 | Dashboard + device state | P1 | Per-floor counters agree with DB |
| FR-14 | UDP discovery without trust from UDP alone | P1 | Client validates TLS server identity |
| FR-15 | Multicast lab, notification hint only | P1 | No action solely on multicast datagram |
| FR-16 | TLS certificate validation | P1 | Invalid certificate rejected |
| FR-17 | 2D building floor visualization | P1 | Correct status counts |
| FR-18 | CAP-inspired urgency, severity, certainty | P1 | Fields mapped/documented, no false CAP compliance |
| FR-19 | Recover persisted delivery state after server restart | P1 | Controlled restart test |
| FR-20 | CAP XML export, analytics and load runner | P2 | Export validator/test results |

### 2.3 Nonfunctional requirements (proposed, to verify)

- NFR-01: 100 concurrently connected clients in controlled LAN setup; evaluate 200 as stress goal.
- NFR-02: p95 server-issue-to-client-ACK_RECEIVED latency ≤2s for 100 online clients under documented LAN test load; not proof of human perception.
- NFR-03: no duplicate user-facing display for the same `(alertId, revision)` following retry and restart.
- NFR-04: reconnect ≤15s after network returns under controlled setup; synchronization of still-active alerts follows.
- NFR-05: persistent alerts/deliveries survive orderly restart and simulated process crash once committed.
- NFR-06: every unauthorized publish/cancel denied and logged.
- NFR-07: TLS server identity validation, authenticated sessions, maximum frame size 64KiB, rate limits and bounded per-device queue.
- NFR-08: reproducible test environment, fresh install instructions and evidence logs.

### 2.4 Business rules and state

- Scope authorization is evaluated against `role_grants`; the eligible device set is snapshotted at activation.
- `SENT` is a write attempt, not receipt. `RECEIVED` requires ACK after client durable persistence. `ACKNOWLEDGED` requires explicit user action.
- Resending the same `(alertId, revision, deliveryId)` never triggers duplicate UI; a duplicate still generates ACK_RECEIVED.
- `CRITICAL > EMERGENCY > WARNING > INFO` for outbound scheduling, with fairness/bounded queues to prevent starvation.
- Alert states: `DRAFT -> ACTIVE -> CANCELLED/EXPIRED`. Cancellation is a new, acknowledged semantic operation, not just a database flag.
- Delivery states: `PENDING -> SENT -> RECEIVED -> ACKNOWLEDGED`; timeout leads to `RETRYING`; exhausted active attempts lead to `FAILED`; expired or cancelled mark non-actionable states. On reconnect still-valid FAILED deliveries may be rescheduled with an explicit record.
- CAP metadata `urgency`, `severity`, `certainty` are independent fields; do not identify EBS's single `priority` as an official CAP severity level.

## 3. Architecture and modules

**Recommended:** one EBS Server process with independently packaged modules; one EBS Operator Dashboard app, one EBS Employee Client app; a headless simulation CLI. Single server has no high-availability guarantee.

```text
EBS Operator JavaFX ---- TLS TCP ----\
                                    EBS Central Server --- SQLite WAL
EBS Employee JavaFX ---- TLS TCP ----/     | 
                                     Auth/RBAC/Scope
                                     Alert + Dispatch
                                     Delivery/ACK/Retry
                                     Registry + Sync
                                     Audit/Metrics
UDP discovery -------- untrusted hint ----|
UDP multicast -------- untrusted alertId hint --> Clients fetch verified alert over TLS
```

**Modules:**

| Module | Responsibility | Notable classes |
|---|---|---|
| `ebs-protocol` | Shared DTO, types, frame encoder/decoder | `FrameCodec`, `ProtocolMessage` |
| `ebs-server-network` | TLS accept, reader/writer loops, backpressure | `TcpGateway`, `ClientSession`, `WriterQueue` |
| `ebs-auth` | Device/operator authentication and RBAC | `AuthService`, `PermissionEvaluator` |
| `ebs-alerts` | Create, approve/cancel, target snapshot | `AlertService`, `TargetResolver` |
| `ebs-delivery` | Priority fanout, ACK/Retry, dedup, expiry | `Dispatcher`, `DeliveryService`, `RetryScheduler` |
| `ebs-presence` | Heartbeat, reconnect, sync | `PresenceTracker`, `SyncService` |
| `ebs-database` | SQLite repos, migrations, transaction management | `AlertRepository`, `DeliveryRepository` |
| `ebs-client` | Durable inbox, popup/audio, ACK & reconnect | `ClientEngine`, `AlertInbox`, `NotificationView` |
| `ebs-dashboard` | Role-aware operator UI and analytics | `BuildingView`, `AlertComposer`, `DeliveryMonitor` |
| `ebs-discovery` | UDP discovery and multicast hint lab | `DiscoveryServer`, `MulticastPublisher` |
| `ebs-simulator` | 100–200 headless clients, fault injection | `SimulatedClient`, `ScenarioRunner` |

**Concurrency:** accept loop + per-connection reader and bounded writer queue, workers scheduled via ExecutorService / virtual threads (Java 21). Never allow several threads to write interleaved bytes to a single socket. Avoid single blocking action freezing all outbound sessions. DB write transactions should be short; SQLite WAL still has one concurrent writer.

**Deployment ports (configurable examples):** 9443/TCP for TLS application protocol; 9999/UDP discovery; 9998/UDP multicast; multicast group 239.10.10.10 limited to authorized LAN/test segment. TLS certs in a client truststore (or a locally trusted test CA). Never auto-trust discovered certs.

## 4. Data model

Use supplied `ebs_schema.sql` as the starting migration (SQL syntax validated with sqlite3). All IDs UUID text generated by the application. All timestamps UTC ISO-8601. SQLite foreign keys enabled per connection; WAL, busy_timeout, controlled checkpoint and backups.

**Entities:**

- `buildings` 1:N `floors` 1:N `devices`
- `users` 1:N `role_grants` (building/floor-scoped)
- `users` 1:N `alerts` (created_by)
- `alerts` 1:N `alert_targets` (immutable snapshot after activation)
- `alert_targets` 1:N `deliveries` by revision
- `deliveries` 1:N `delivery_attempts`
- `devices` + `alerts` 1:N `device_acks`
- `audit_events` append-only application log
- `alert_approvals` optional dual approval

**Transactional release:** insert alert/target snapshot/deliveries in one transaction; only enqueue dispatch after commit. Recovery scans unfinished `deliveries` after server restart. `ACK_RECEIVED` updates delivery and adds ACK event transactionally. UI counts derive from DB rather than only memory.

**Indexes:** `deliveries(state,next_retry_at)`, `deliveries(device_id,state)`, `alerts(state,expires_at)`, `audit_events(occurred_at)`, `devices(floor_id)`.

## 5. EBSP/1.0 — TCP application protocol

### 5.1 Framing

```text
+--------------------+------------------------------------------+
| 4-byte uint32 BE   | UTF-8 JSON payload (1..65536 bytes)     |
+--------------------+------------------------------------------+
```

TCP is an ordered byte stream, not message-based. Read exactly four header bytes, validate unsigned length <=64KiB, read exactly that many payload bytes; reject 0/oversized frames, invalid UTF-8/JSON, unsupported protocol version. Avoid Java native `ObjectInputStream` for untrusted network input.

### 5.2 Envelope

```json
{
  "version": 1,
  "type": "ALERT_PUSH",
  "messageId": "bbadfdc8-6e55-4078-802e-53443f363d70",
  "correlationId": "0d62369c-4bc9-4cb4-bd05-e0603af1dfa3",
  "sentAt": "2026-11-21T00:00:00Z",
  "payload": {
    "alertId": "ALT-000128",
    "deliveryId": "b1b56e7a-f4a9-433d-b391-6f737c4fc4f8",
    "revision": 1,
    "category": "FIRE",
    "priority": "CRITICAL",
    "title": "Fire drill - floor 5",
    "body": "SIMULATION ONLY. Follow supervisor instructions.",
    "targetFloors": [4,5,6],
    "expiresAt": "2026-11-21T01:00:00Z",
    "urgency": "Immediate",
    "severity": "Severe",
    "certainty": "Observed"
  }
}
```

**Message types:** `HELLO`, `AUTH_REQUEST`, `AUTH_RESULT`, `HEARTBEAT`, `CREATE_ALERT`, `CREATE_ALERT_RESULT`, `ALERT_PUSH`, `ACK_RECEIVED`, `ACK_USER`, `SYNC_REQUEST`, `SYNC_RESULT`, `ALERT_CANCEL`, `ACK_CANCEL`, `ERROR`.

- Connection `HELLO -> AUTH_REQUEST -> AUTH_RESULT`; server must deny unauthenticated application messages.
- Operator `CREATE_ALERT`: server verifies token/session and scope, and checks idempotency `requestId` to avoid creating duplicated alerts from retries.
- Server writes alert and target snapshot to DB, then enqueues `ALERT_PUSH` on each eligible client writer queue.
- Client durably stores alert before `ACK_RECEIVED`. A failure to persist must NOT generate success ACK.
- Server updates delivery `RECEIVED`. If user later presses acknowledgment, client sends `ACK_USER` and server stores a separate event.
- If ACK timeout, server sends same alert semantic identity. Each network attempt has a new `messageId` but same `deliveryId`, `alertId`, and `revision`.
- Replay after reconnect: `SYNC_REQUEST` contains deviceId and local received alert/revisions; server decides outstanding valid deliveries; this must not grant new authorization based on client-provided target IDs.
- Cancel requires permission and is an independently acknowledged event; cancellation is not allowed to resurrect stale content on retry.

**Retry defaults for demo:** 3s, 6s, 12s delays after each failed ACK wait, maximum 3 retries (4 send attempts total); policy configurable. Exhaustion marks FAILED, logs the reason and surfaces to dashboard; still-valid outstanding work may be rescheduled on reconnect.

**Heartbeat:** every 10s; mark connection suspected/disconnected after 3 missed intervals, accounting for lag. This is only presence evidence, not certainty about the physical device or human state.

**Error handling:** `UNAUTHORIZED`, `BAD_REQUEST`, `UNSUPPORTED_VERSION`, `FRAME_TOO_LARGE`, `RATE_LIMITED`, `NOT_FOUND`, `CONFLICT`, `INTERNAL_ERROR`. Correlation ID included without leaking credentials.

### 5.3 UDP extension

Discovery request (UDP broadcast or approved multicast on a test LAN): `DISCOVER_EBS {nonce,version}`. Reply contains `serverHost`, `tlsPort`, `nonce`, `serverId`; client uses configured trusted TLS identity to validate endpoint. Ignore unexpected broadcast replies, impose size/rate limits.

Multicast group hint (no trusted commands): `ALERT_HINT {alertId,revision,serverId}`; app must fetch alert via authenticated TLS before displaying it as a verified alert. Restrict TTL/interface, never expose this experiment as the certified alert channel.

## 6. Repository layout

```text
ebs-command-center/
  pom.xml
  ebs-protocol/
  ebs-server/
    src/main/java/.../{network,auth,alert,delivery,presence,persistence,audit}/
  ebs-client/
    src/main/java/.../{network,storage,ui,notifications}/
  ebs-dashboard/
    src/main/java/.../{view,controller,network}/
  ebs-discovery/
  ebs-simulator/
  docs/
    SRS.md ARCHITECTURE.md PROTOCOL.md DATABASE.md TEST_PLAN.md
  scripts/
    ebs_schema.sql seed_demo.sql
  .github/workflows/ci.yml
```

**Technology:** Java 21, JavaFX, Maven, SQLite JDBC, Jackson, SLF4J/Logback, JUnit 5, optional Testcontainers, optional Argon2id password-hashing library. Use only an up-to-date TLS protocol configuration, validate certificates, and never ship hardcoded secrets.

## 7. Team allocation (3 students)

| Owner | Core modules | Integration responsibility |
|---|---|---|
| A: Technical Lead / Server | TCP/TLS gateway, codec, dispatcher, ACK/retry, concurrency | Main sequence tests, simulator |
| B: Client / Network | JavaFX employee app, durable inbox, ACK_USER, reconnect, UDP discovery, multicast lab | Cross-machine client demo |
| C: Admin / Data | RBAC, SQLite repositories, operator dashboard, floor map, audit, CAP metadata/export | Schema migration, permission tests |

**Shared:** Week 1 use-case/SRS and protocol freeze; weekly integration; each PR reviewed by a teammate; one person responsible for release/build reproducibility, another for demonstration and recorded evidence. With only 2 members, combine A+C database backend and B dashboard/client, remove P2 and possibly multicast.

## 8. 10-week roadmap and gates

| Week | Milestone | Evidence/Definition of Done | Owner |
|---|---|---|---|
| 1 | M1: SRS and system design | Reviewed FR/NFR, use cases, ERD, protocol draft, starter repo | All |
| 2 | M2: TCP/TLS foundation | 2 clients login, framed messages, reconnect skeleton | A+B |
| 3 | M3: Multi-client and DB | 20 clients, device registry, alert/target transactions, RBAC | A+C |
| 4 | M4: Reliable delivery | ACK_RECEIVED/ACK_USER, retry, idempotency; lost ACK tests | A+B |
| 5 | M5: Functional MVP | Floor-specific broadcast, durable client inbox, history, first end-to-end demo | All |
| 6 | M6: Desktop UIs | Operator dashboard, employee alert popup, per-floor monitor, audit view | B+C |
| 7 | M7: Advanced networking | UDP discovery, multicast hints, CAP metadata; no implicit trust | A+B+C |
| 8 | M8: Hardening | TLS auth checks, rate/frame limits, restart recovery, invalid payload tests | All |
| 9 | M9: Performance and QA | 100-client test, attempt 200, p50/p95, reconnection/fault tests; fix blockers | All |
| 10 | M10: Release and defense | CI green, demo script, setup instructions, screenshots, slides, final report | All |

**Weekly cadence:** Monday scope/planning; midweek integration; Friday merge freeze/demo and objective evidence. Do not wait until Week 9 to start automated tests.

**Critical path:** framing + TLS → auth + device registry → durable alert creation → dispatch → ACK/retry → reconnect → dashboard → fault tests. UDP, multicast and CAP export must not block this path.

## 9. Acceptance tests and fault injection

| Test ID | Scenario | Expected result |
|---|---|---|
| T-01 | Operator attempts another building | DENIED + audit |
| T-02 | Publish to 3 chosen floors only | Exact target snapshot, no unintended recipients |
| T-03 | Client goes offline before send | PENDING/FAILED shown, sync on reconnect if active |
| T-04 | ACK_RECEIVED intentionally dropped | Retry; exactly one visible alert; persisted ACK eventually |
| T-05 | Duplicate ALERT_PUSH received | No duplicate display; ACK resent |
| T-06 | Kill/restart server while delivery pending | Unfinished deliveries recovered from DB |
| T-07 | Send INFO then CRITICAL | CRITICAL prioritized; other work preserved |
| T-08 | Forged/invalid TLS cert | Client refuses connection |
| T-09 | Invalid frame length, malformed JSON, burst | Rejected with stable server and logged error |
| T-10 | 100 concurrent clients | Metrics captured, NFR evaluated |
| T-11 | UDP spoofed discovery response | No trusted action; TLS validation required |
| T-12 | Cancel an alert in flight | Cancellation propagated with ACK; no stale redisplay |

**Dashboard metrics:** connected/registered clients; targeted, received, user-ack, failed counts by alert and by floor; retry count; p50/p95 latency; active alert totals; authentication denials. Show whether each metric is measured from server timestamps or client clocks; synchronized clocks are needed for cross-device latency measurement.

## 10. Major risks and mitigation

1. **Scope overrun:** freeze MVP by Week 5, maintain P0/P1/P2 backlog and defer P2.
2. **SQLite single writer bottleneck:** short commits, WAL, bounded async persistence queue, measured load; switch to PostgreSQL only if tests justify it.
3. **Network flakiness/multicast restrictions:** use test LAN/VLAN and fallback to explicit server address; UDP features optional.
4. **Duplicate/reordered events:** durable idempotency key, revision and delivery identity; monotonic server state transitions.
5. **False delivery confidence:** distinguish socket write, ACK_RECEIVED and user ACK; never claim real-world receipt of instructions.
6. **TLS and credentials:** validate server identity, store password hashes, unique device credentials, scrub logs.
7. **GUI takes time:** prioritize a minimal client and CLI simulator, then add graphical presentation.
8. **Single-server outage:** explicitly document as known limitation; no high availability or safety certification.

## 11. Final deliverables

- GitHub repository with Maven modules and tagged `v1.0` release.
- SRS and architecture diagram, ERD, protocol spec and state diagrams.
- SQLite migration and optional demo seed; packaged server, operator and client applications.
- Automated unit/integration tests, fault test evidence, load charts.
- Security checklist, installation instructions and repeatable LAN demo steps.
- Final report and 10–12-minute demonstration (publish, scope, ACK, retry, reconnect, unauthorized attempt, restart recovery, 100-client simulation).

## 12. External references

- CMP180.md / CMP180.pdf, course materials supplied for this project.
- OASIS CAP 1.2: https://docs.oasis-open.org/emergency/cap/v1.2/CAP-v1.2.html
- OASIS MQTT 5.0 (QoS 1 semantics): https://docs.oasis-open.org/mqtt/mqtt/v5.0/mqtt-v5.0.html
- Java 21 SSLServerSocket/SSLSocket: https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/net/ssl/SSLServerSocket.html
- Java 21 Executors: https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/Executors.html
- OWASP WebSocket Security Cheat Sheet (general real-time security guidance): https://cheatsheetseries.owasp.org/cheatsheets/WebSocket_Security_Cheat_Sheet.html
- OWASP Password Storage Cheat Sheet: https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html
- SQLite WAL: https://www.sqlite.org/wal.html
