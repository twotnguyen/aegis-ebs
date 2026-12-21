# AEGIS — EBS COMMAND CENTER / SHOWCASE EDITION
## Enterprise-grade Emergency Broadcast & Incident Command Platform — CMP180 Capstone Blueprint v2.0

**Loại tài liệu:** SRS + Software Architecture + Protocol Specification + Data Model + Delivery Plan + Verification & Validation

**Tình trạng:** Thiết kế đề xuất, chưa phải ứng dụng được triển khai hoặc chứng nhận. **Mục đích:** nghiên cứu, mô phỏng học thuật; không thay thế hệ thống báo cháy, sơ tán hay cảnh báo an toàn sinh mạng.

**Giả định kế hoạch:** 3 thành viên; 12 tuần; Java 21; một server chạy trong LAN; 100 clients là mục tiêu kiểm thử bắt buộc, 200–500 simulated clients là mục tiêu mở rộng tùy tài nguyên. Các chỉ số đều là acceptance targets chưa được đo.

## 0. Executive thesis

Bản nâng cấp không chỉ broadcast; đó là nền tảng **incident command + reliable distribution + digital twin + observable network fault lab**. Trục đánh giá môn CMP180 là **tự xây dựng giao thức ứng dụng qua TCP/UDP trong Java**, không sử dụng cloud push hoặc broker làm hệ thống truyền tải chính. Kiến trúc modular monolith giúp giữ độ sâu kỹ thuật trong 12 tuần. Nguồn giáo trình CMP180 bao gồm I/O, thread, Socket/ServerSocket, TCP multi-client, UDP DatagramSocket, MulticastSocket, Java RMI. Các thành phần TLS, RBAC, CAP metadata, fault injection, digital twin, network observability là thiết kế mở rộng có dẫn chứng ngoại bộ; không có trong học liệu như yêu cầu bắt buộc.

### 0.1 Những gì khiến giảng viên ấn tượng

1. **Live digital twin**: sơ đồ 10 tầng, thiết bị và sự cố đổi màu từ sự kiện thật của server; không chỉ animation vô nghĩa.
2. **Scenario orchestrator**: xử lý một incident gồm nhiều cảnh báo cho nhiều zone và nhiều giai đoạn; không nhầm lẫn severity với broadcast priority.
3. **Proven reliability**: ACK_RECEIVED vs ACK_USER, retry, idempotency, reconnect, crash recovery; dashboard đo số liệu.
4. **Network Chaos Lab**: tiêm lỗi có thể bật/tắt (drop/delay ACK, force disconnect, reorder ở tầng mô phỏng message, restart server) và tự sinh báo cáo.
5. **Secure Control Plane**: TLS truststore, RBAC + phạm vi tầng, identity cho device, audit trace, rate limits.
6. **Protocol engineering**: EBSP/2.0, length-prefix framing, correlation id, idempotency key, version negotiation, stale revision suppression.
7. **Standards awareness**: CAP 1.2 metadata và XML export có schema validation (stretch); tránh tuyên bố tương thích CAP khi chưa validate.

### 0.2 Giới hạn và các giả định cứng

- Không điều khiển còi, thang máy, cửa, hệ thống báo cháy/khóa thật; kịch bản chỉ tác động các client demo được cấp quyền.
- Không gửi cảnh báo giả trên mạng công cộng hoặc môi trường người dùng thật. UI và nội dung luôn hiển thị dấu **SIMULATION / TRAINING**.
- Một node server có single point of failure. Crash recovery trên node không tương đương high availability; cluster/floor relay chỉ ở mục nghiên cứu tùy chọn.
- UDP discovery/multicast không được coi là nguồn tin đã xác thực. Chỉ TCP/TLS được xác thực mới kích hoạt hiển thị cảnh báo.
- Trạng thái client RECEIVED chỉ xác nhận lưu cục bộ; ACK_USER chỉ xác nhận thao tác ứng dụng, không chứng minh tuân thủ hướng dẫn an toàn.

## 1. Product scope & personas

### 1.1 Personas

- **System Administrator:** quản lý tòa nhà, thiết bị, user, role grants, retention/audit và policies.
- **Emergency Operations Controller:** tạo incident; điều phối alert theo tầng/zone; xem delivery và timeline.
- **Security Operator:** phát/thu hồi trong phạm vi được cấp, theo chính sách; không đổi được quyền của chính mình.
- **Floor Manager:** chỉ phát tới tầng thuộc scope; không thể mở rộng target bằng payload tùy ý.
- **Employee:** nhận cảnh báo và ACK_USER trên client; yêu cầu xác thực cá nhân nếu cần quy trách nhiệm.
- **Device Agent:** định danh thiết bị, lưu cục bộ, ACK_RECEIVED, heartbeat, sync, display one-instance.
- **Instructor/Observer:** mở demonstration mode để xem mô phỏng hoặc báo cáo mà không phát alert thực.

### 1.2 Tòa nhà và khu vực

`Campus -> Building -> Floor -> Zone -> Device`; ví dụ 2 tòa nhà, mỗi tòa 10 tầng, mỗi tầng 3 zone và mỗi zone 5–20 giả lập thiết bị. `Zone` mô tả phòng/khu vực nhóm; mapping thiết bị có thể đổi nhưng **target snapshot bất biến** sau khi activate alert. Các màn hình aggregate dùng target snapshot, không dùng số client online để làm mẫu số ACK.

### 1.3 Phân tầng ưu tiên

- P0 **Core Reliability**: transport, auth, publish, delivery, ACK, retry, recovery, logs, basic GUI.
- P1 **Showcase**: 2D digital twin, incident timeline, scenario simulator, chaos panel, comparative dashboard.
- P2 **Research**: UDP discovery, multicast hint, CAP export, analysis of TCP vs UDP tests, optional 3D floor visualization.
- P3 **Only if time**: floor edge relay, active/passive recovery experiment, multi-region; **không bắt buộc**.

## 2. SRS — Functional Requirements

Mỗi FR có chủ sở hữu (ở backlog) và test tương ứng. `P0/P1/P2` là mức độ thực hiện, không phải priority alert.

| ID | Tier | Requirement | Acceptance condition |
|---|---|---|---|
| FR-001 | P0 | TLS TCP server accepts authenticated device/operator sessions | Failed cert or unauthenticated app message rejected |
| FR-002 | P0 | Versioned EBSP/2.0 framing and validation | Fragmented/coalesced frames parse correctly |
| FR-003 | P0 | Device enrolment, disable and credential rotation | Disabled device cannot auth |
| FR-004 | P0 | Operator session login/logout, session expiry | Session revoke works |
| FR-005 | P0 | Building/floor/zone data management | Target selector reflects DB state |
| FR-006 | P0 | Scoped RBAC + policy enforcement | Out-of-scope publish denied and audited |
| FR-007 | P1 | Create incident with category, severity, context, timeline | Stored with incidentId |
| FR-008 | P0 | Create alert with title, instructions, priority and expiry | Draft created, validated |
| FR-009 | P0 | Resolve exact device target snapshot at activation | No out-of-scope devices included |
| FR-010 | P0 | Broadcast via TCP to targeted sessions | Each targeted device gets delivery record |
| FR-011 | P0 | Durable client inbox before ACK_RECEIVED | Fail client disk write -> no success ACK |
| FR-012 | P0 | Explicit user ACK independent of transport ACK | Separate actor and time |
| FR-013 | P0 | Timed retry with configurable exponential/backoff | Lost ACK causes bounded retransmission |
| FR-014 | P0 | Dedup for alertId/revision/device, stable deliveryId | No duplicate visible popup after retry |
| FR-015 | P0 | Client reconnect and catch-up sync | Pending current alerts restored |
| FR-016 | P0 | Idempotent operator CREATE_ALERT requestId | Retransmit does not create new alert |
| FR-017 | P0 | Cancel/revise alerts with semantic notification ACK | Stale alerts not revived on retry |
| FR-018 | P0 | Persist all target/delivery operations and attempt history | Survives process crash after commit |
| FR-019 | P0 | Heartbeat and presence state | Offline/suspect/online labeled by criteria |
| FR-020 | P0 | Append-only audit event with actor, scope, outcome | Denied publish visible in audit view |
| FR-021 | P1 | Operator command dashboard | Form creates real command to server |
| FR-022 | P1 | 2D building digital twin with zone drill-down | Counts computed from actual deliveries |
| FR-023 | P1 | Incident orchestration (one incident, multiple alert versions) | Scenario triggers scoped alert sequence |
| FR-024 | P1 | Incident timeline/replay from event log | Chronological trace matches audit/delivery |
| FR-025 | P1 | Per-alert delivery funnel (targeted/written/received/user ack) | No double-counting after retries |
| FR-026 | P1 | Observability for active sessions, queues, latency p50/p95/p99 | Dashboard updates during demo |
| FR-027 | P1 | Chaos runner: drop ACK, delay, duplicate, disconnect, reboot | Seeded deterministic scripts reproducible |
| FR-028 | P1 | Alert templates and translations (Vietnamese/English) | Preview and audited template use |
| FR-029 | P1 | Priority scheduling with bounded fairness and backpressure | CRITICAL prioritized; lower tier not lost |
| FR-030 | P1 | Export incident report CSV/JSON | Reconciles against DB records |
| FR-031 | P2 | UDP discover server in isolated LAN | TLS identity still verified |
| FR-032 | P2 | Multicast hint lab as untrusted advisory | Client fetches signed-in TLS content |
| FR-033 | P2 | CAP 1.2 metadata, optional validated XML export | Schema test passes when claimed |
| FR-034 | P2 | 2D/3D presentation toggle | Both display same source status |
| FR-035 | P3 | Floor relay experiment | Main direct TCP mode unaffected |
| FR-036 | P3 | Controlled backup/restore/failover drill | Explicit recovery time, no HA claim |

## 3. NFR & measurable objectives

| ID | Target / Method |
|---|---|
| NFR-001 | 100 simulated clients continuously connected for 15 minutes on declared hardware; no unexpected disconnects during normal path |
| NFR-002 | Stretch 200–500 simulated clients; report max achieved, test limits and environment |
| NFR-003 | 100 online clients: p95 of SERVER Dispatch timestamp -> SERVER ACK_RECEIVED timestamp ≤2s on stated LAN setup; not safety guarantee |
| NFR-004 | 100 online clients: >99% ACK_RECEIVED within 10s excluding explicitly fault-injected targets; report actual measured numerator/denominator |
| NFR-005 | Exactly one visible popup per (deviceId, alertId, revision) despite duplicate transport messages |
| NFR-006 | No loss of alert/target/delivery rows committed before abrupt application stop; recover outstanding work on restart |
| NFR-007 | Reconnect attempt within ≤15s of network recovery under controlled LAN, with bounded exponential backoff and jitter |
| NFR-008 | P0 unauthorized publish/cancel scenarios: all denied and audit recorded |
| NFR-009 | Full server identity validation via TLS truststore (no trust-all code in production/demo defaults) |
| NFR-010 | Frame max 64KiB; malformed data never allocates unbounded memory |
| NFR-011 | Per-client bounded outgoing queue (e.g. 256 messages), quotas, timeout policies and metrics |
| NFR-012 | Bounded event/metric retention: e.g. delivery attempts retained throughout demo; export/rotate afterward |
| NFR-013 | All DB writes transactionally valid; FOREIGN KEY enforcement enabled on every SQLite connection |
| NFR-014 | Resource monitoring: CPU, RSS, thread count, DB WAL size, queue depth (measured, no fixed unsupported performance promise) |
| NFR-015 | Reproducible demo with seed file and scripts; new team member can boot up with README in <30 minutes on documented environment |
| NFR-016 | No secrets, passwords, raw tokens in application logs; permission-specific incident report visibility |
| NFR-017 | Control plane errors use typed error codes, correlationId and sanitized details |
| NFR-018 | All test evidence and report metrics are real captures with run id, machine profile, commit SHA and timestamps |

## 4. Core use cases

### UC-01 — Create a scoped alert
**Pre:** operator authenticated, permission grant includes requested building/zone, incident OPEN. **Flow:** open incident -> compose alert -> server verifies scope, data, requestId -> calculate immutable target snapshot -> atomic insert alerts/targets/deliveries -> commit -> queue dispatch -> dashboard shows target counts. **Post:** persist immutable activation record; repeat same requestId returns existing alert (or CONFLICT if payload differs). **Negative:** unauthorized floor -> DENIED + audit; target set empty -> clear error.

### UC-02 — Durable client receipt
On ALERT_PUSH, client checks `(alertId, revision)` and target authorization context from trusted server; writes to local inbox DB atomically; only then sends ACK_RECEIVED. Duplicate message: no duplicated UI, ACK_RECEIVED can be re-emitted. Popup delivery is best-effort OS notification; app manages active alarm view.

### UC-03 — Lost ACK and reconnect
Network fault injector drops first ACK; server retry sends same logical delivery ID with fresh transport messageId; client deduplicates, re-ACKs. Reconnect creates a new authenticated session, server queries pending active delivery; invalid/expired alerts excluded; latest revision wins.

### UC-04 — Cancel an active incident alert
Operator checks permission and requests cancel. Server persists state transition, emits `ALERT_CANCEL` semantic event with its own operationId/revision and delivery records. Client records cancellation, hides/marks obsolete alert, replies `ACK_CANCEL`. Retries of old ALERT_PUSH must not resurrect cancelled revision. Closing incident is not equivalent to force-acknowledging devices.

### UC-05 — Controlled simulation / replay
Instructor chooses canned `FIRE_DRILL` scene, only simulated clients are targeted. Scenario engine emits state transitions, not physical actuations. Dashboard displays heatmap and measurable metrics. Replay reads immutable incident events without re-broadcasting any alerts.

## 5. State machines and invariants

**Incident:** DRAFT -> OPEN -> INVESTIGATING -> CONTAINED -> RESOLVED -> CLOSED; may be ABORTED in SIMULATION. An incident is business grouping, not a network message.

**Alert:** DRAFT -> ACTIVE -> (CANCELLED | EXPIRED | SUPERSEDED). If an approval workflow is enabled, separate `approval_state` gates activation without overloading delivery state. `revision` strictly increases per alert. Keep alert content immutable per revision.

**Delivery:** PENDING -> SENT -> RECEIVED -> ACKNOWLEDGED; possible RETRY_SCHEDULED, FAILED, EXPIRED, CANCELLED. ACK only advances state (no RECEIVED->SENT regression after retry); application event history stores retransmissions separately.

**Critical invariants:**
- Every target device in activation snapshot has at most one `deliveries` record per `(alertId,revision,deviceId)`.
- Each send attempt has distinct `messageId`; it reuses stable `deliveryId`.
- Received ACK is accepted only for the correct authenticated device, alert, revision and deliveryId.
- ACK_USER is never inferred from ACK_RECEIVED.
- `CREATE_ALERT` requestId is globally unique per authorized operation, and payload fingerprint prevents conflicting reuse.
- Client never trusts multicast/UDP as operator command.
- Expired/cancelled/superseded alerts are never redisplayed as new active alerts after sync.
- Each bounded writer queue has a slow-client policy; one slow client cannot stall all others.
- Alert priority and CAP `severity`/`urgency`/`certainty` are separate semantics.

## 6. Physical, deployment and logical architecture

### 6.1 Four-plane conceptual model

1. **Command plane**: dashboard login; user and scope validation; create/edit/cancel incident and alert.
2. **Delivery plane**: authenticated Java Socket sessions, queued writers, framed EBSP, retry, delivery ACK.
3. **Persistence/observability plane**: SQLite WAL (single writer bottleneck acknowledged), incident event log, audit, metrics, replay.
4. **Discovery/experiment plane**: UDP discovery/multicast hints on explicitly isolated demo LAN.

### 6.2 Recommended deployment

```
[Operator JavaFX] --EBSP/2.0 TLS 9443/TCP--+
[Floor Agents x N] --EBSP/2.0 TLS 9443/TCP+--> [Java AEGIS Server]
[Simulator] -------same authenticated EBSP--+         |-- SQLite WAL
                                                    |-- Metrics Snapshot
[UDP discovery 9999] --untrusted server hint-------|
[Multicast 239.10.10.10:9998] --hint only----------|
```

`Simulator` MUST operate in explicit simulation mode, with non-production credentials and test-only identifiers. Dashboard may be a JavaFX app with dedicated live status subscription over the same TLS protocol. JavaFX Canvas/WebView can render digital twin without another backend.

### 6.3 Recommended packages

```
aegis-ebs/
  pom.xml
  aegis-protocol/                 # FrameCodec, DTO, enum, validation
  aegis-server/                   # Gateway, SessionRegistry, app services
  aegis-auth/                     # DeviceAuth, OperatorAuth, ScopedRBAC
  aegis-incidents/                # IncidentService, ScenarioEngine, templates
  aegis-delivery/                 # SnapshotFanout, PriorityScheduler, ACK/Retry
  aegis-persistence/              # SQLite schema, transaction manager, repos
  aegis-client/                   # DurableInbox, Display, Reconnect, ACK
  aegis-command-center/           # JavaFX admin, map, metrics, timeline
  aegis-network-lab/              # UDP, Multicast hint, latency experiments
  aegis-simulator/                # 100+ headless agents + fault injection
  aegis-reporter/                 # Test report, export, CAP experiment
  docs/
  scripts/
  .github/workflows/ci.yml
```

### 6.4 Internal module contracts

| Module | Input | Output / Contract | Dependencies |
|---|---|---|---|
| Protocol | bytes, envelope | validated Frame + typed message | Jackson, Java I/O |
| Gateway | TLS socket | AuthenticatedSession events | Protocol, Auth |
| Identity | credential/session | principal + scope | DB, Crypto |
| Incident | create/transition | durable event stream | DB, Policy |
| Alert | create/publish/cancel | immutable revision + target snapshot | Auth, DB |
| Fanout | target snapshot | per-device bounded queue entry | DB, Registry |
| Delivery | ACK/timeouts | state update, retry task | DB, Fanout |
| Presence | heartbeats/connect | status + sync trigger | Session Registry |
| Client | frames | local DB commit + UI events + ACK | Protocol, ClientStore |
| Dashboard | live status events | charts, map, commands | Auth/TLS |
| Chaos Lab | scenario & seed | fault events + results | Simulator/Gateway adapters |

A `SessionWriter` owns writes to a particular stream. Several executor tasks must never mix bytes from different frames in one Socket. DB writes should avoid long-running network operations inside transactions. Use bounded queues to prevent unbounded memory growth.

## 7. EBSP/2.0 — network protocol

### 7.1 Framing (exact byte contract)

```
0                    3 4
+---------------------+----------------------------------------+
| uint32 BE length L  | L bytes strict UTF-8 JSON             |
+---------------------+----------------------------------------+
L between 1 and 65536 inclusive, measured in bytes not Java chars.
```

A single TCP read may return partial bytes or multiple frames; use `DataInputStream.readFully()` for 4 bytes and then payload, carefully catch EOF/timeout. Reject oversized frame before allocation, invalid UTF-8, invalid enum, too-deep or malformed JSON. Set read timeout and per-connection quota. Strictly validate API message types against authenticated role.

### 7.2 EBSP envelope v2

```json
{
  "version": 2,
  "type": "ALERT_PUSH",
  "messageId": "d08b9a90-239d-4701-a931-e8a01ad2e13b",
  "correlationId": "90d8df2d-10a0-4428-819b-6aafbc429461",
  "sentAt": "2026-11-21T00:00:00Z",
  "payload": {
    "incidentId": "INC-2026-00012", "alertId": "ALT-2026-00072",
    "revision": 2, "deliveryId": "DLV-3f0ea4", "buildingId": "B01",
    "priority": "CRITICAL", "eventCategory": "FIRE", "templateId": "TRAINING-FIRE-V2",
    "title": "SIMULATION: Smoke reported", "instruction": "Training only; no real evacuation instruction.",
    "urgency": "Immediate", "severity": "Severe", "certainty": "Observed",
    "expiresAt": "2026-11-21T01:00:00Z", "simulation": true
  }
}
```

The server derives the allowed target scope from DB, never from client supplied role/floor metadata. `simulation` is not a security boundary; server demo mode and separate device allowlist are security controls.

### 7.3 Message catalog

**Handshake/Identity:** `HELLO`, `SERVER_HELLO`, `AUTH_OPERATOR`, `AUTH_DEVICE`, `AUTH_RESULT`, `LOGOUT`, `ERROR`.

**Commands:** `INCIDENT_CREATE`, `INCIDENT_TRANSITION`, `ALERT_CREATE`, `ALERT_PUBLISH`, `ALERT_UPDATE`, `ALERT_CANCEL`, `COMMAND_RESULT`.

**Delivery/Client:** `ALERT_PUSH`, `ACK_RECEIVED`, `ACK_USER`, `CANCEL_PUSH`, `ACK_CANCEL`, `SYNC_REQUEST`, `SYNC_RESULT`, `HEARTBEAT`, `HEARTBEAT_ACK`.

**Dashboard:** `STATUS_SUBSCRIBE`, `STATUS_SNAPSHOT`, `STATUS_DELTA`, `INCIDENT_EVENT`, `METRIC_SAMPLE`.

**Errors:** `AUTH_REQUIRED`, `ACCESS_DENIED`, `INVALID_SCOPE`, `INVALID_FRAME`, `INVALID_VERSION`, `MESSAGE_TOO_LARGE`, `RATE_LIMITED`, `CONFLICT`, `EXPIRED`, `SERVER_BUSY`, `INTERNAL_ERROR`.

### 7.4 Handshake + reconnect sequence

```
CLIENT -> SERVER: TLS Handshake (verify server truststore and expected hostname)
CLIENT -> SERVER: HELLO {version:2, deviceId, clientType, nonce}
SERVER -> CLIENT: SERVER_HELLO {version:2, serverId, challenge}
CLIENT -> SERVER: AUTH_DEVICE {deviceId, challengeResponse or valid credential}
SERVER -> CLIENT: AUTH_RESULT {sessionId, permissions, accepted:true}
CLIENT -> SERVER: SYNC_REQUEST {knownLatestRevisionByAlert}
SERVER -> CLIENT: SYNC_RESULT {authoritative active work + cancel tombstones}
CLIENT -> SERVER: HEARTBEAT every interval
```

Avoid sending passwords or static device secrets to an unverified server; authenticate session after TLS verification. Store device secret securely/hashed as appropriate; rotate/revoke on demand. `sessionId` is not itself proof of authorization outside the authenticated connection.

### 7.5 Delivery protocol and ACK semantics

1. Operator authorized creates request with requestId, server validates and snapshots targets in one DB transaction.
2. Dispatcher writes individual `delivery` record and queues `ALERT_PUSH` with stable deliveryId.
3. Client validates payload, commits local inbox `alertId + revision`, avoids duplicate popup, sends `ACK_RECEIVED`.
4. Server validates identity and delivery, commits ACK and `device_acks` record. If ACK missing, retries with new transport `messageId` but same logical identifiers.
5. Client user action may create `ACK_USER`; authenticated human identity is required if claiming *who* acknowledged.
6. Cancellation and update are new semantic operations with new operationId and independent receipt tracking; `revision` prevents stale redisplay.
7. After reconnect client requests authoritative status, including cancellation tombstones, then compares against local inbox.

**Retry defaults for educational test:** ACK wait 3s/6s/12s (+bounded jitter), 3 retries after initial send, then FAILED. After reconnect, still-active FAILED records may be rescheduled using explicit recovery event. Expired/cancelled work is never enqueued as a fresh active alert.

### 7.6 Broadcast Priority and backpressure

- Four priority classes `CRITICAL > EMERGENCY > WARNING > INFO` in **application-level** scheduling, not Java thread priority.
- Use per-session bounded queue with capacity 256 entries; reserve a small number of slots for cancellation/critical control messages.
- Scheduler fairness example: process up to 8 high-tier items, then evaluate lower-tier pending work; avoid starvation.
- At saturation, never silently drop critical jobs. Mark `QUEUE_BLOCKED` and escalate to monitoring/retry; INFO may be delayed/coalesced only according to explicitly recorded policy.
- Keep network I/O outside DB transaction and retry scheduling idempotent.

### 7.7 UDP and multicast experimental protocols

`DISCOVER_EBS` UDP includes `nonce`, protocolVersion, clientType. Discovery response includes serverId, host, tlsPort and echoed nonce. Client then validates TLS server identity; do not trust host response just because it came from LAN.

`ALERT_HINT {alertId, revision, serverId}` via multicast is advisory and **cannot display an official verified alert directly**. It only triggers authenticated sync. Set group TTL/interface, rate limiting and disable by default outside a controlled lab. UDP does not provide built-in delivery guarantees or congestion control (RFC 8085 guidance).

## 8. Database architecture v2

### 8.1 Source of truth

SQLite WAL is adequate for 1 server and demo-scale. WAL improves concurrency of reads/writes but **only one writer commits at a time**. `PRAGMA foreign_keys=ON` each connection, controlled `busy_timeout`, bounded worker pool and short transactions. All timestamps persisted as UTC ISO-8601; use server monotonic clock for local RTT/ACK latency.

Existing v1 tables: `buildings, floors, users, role_grants, devices, alerts, alert_targets, deliveries, delivery_attempts, device_acks, audit_events, alert_approvals`.

v2 additive migration creates: `zones, zone_devices, incidents, incident_events, incident_alerts, alert_revisions, alert_templates, alert_templates_locales, alert_operations, operation_receipts, network_fault_runs, network_fault_events, metrics_samples, demo_scenarios`.

### 8.2 High-level entity graph

```
Building -> Floor -> Zone -> ZoneDevice -> Device
Incident -> IncidentEvent
Incident -> IncidentAlert -> Alert -> AlertRevision
Alert -> AlertTargets -> Deliveries -> DeliveryAttempts
Alert -> AlertOperations -> OperationReceipts
User -> RoleGrants ; User -> AuditEvents
FaultRun -> FaultEvent ; MetricSample -> Server/Incident Context
```

### 8.3 Transactions and recovery

**Publish:** (1) validate permission; (2) `BEGIN IMMEDIATE`; (3) insert alert revision, immutable snapshot, per-device delivery rows, incident event/outbox if used; (4) commit; (5) enqueue to network. On startup scan PENDING/SENT/RETRY_SCHEDULED/FAILED active jobs and rebuild scheduler. This is effectively a **transactional outbox pattern** even if no generic outbox table is used, because persisted deliveries are the durable dispatch queue.

**ACK:** check authenticated device identity; transactionally insert idempotent ack row and advance delivery state by conditional update. Duplicate ACK must be harmless. A missing ACK may cause harmless duplicate delivery on retry.

**Cancel:** write cancellation as a separate operation and per-device receipt requirement; hide previously active alert on client. Cancellation does not erase historical alert or delivery events.

**Event replay:** reading incident event history is read-only. Do not call Publish when user clicks the replay timeline.

## 9. Security and privacy

**Threats:** rogue LAN actor spoofing discovery, stolen device credentials, session replay, role escalation, out-of-scope broadcast, malformed frames, slow client resource exhaustion, privileged operator misuse, database and log data exposure.

**Controls:** TLS server verification; session auth and scoped RBAC at every command; per-device identity and credential revocation; requestId idempotency; strict DTO validation; max frame and max depth; connection limits; bounded queues; session expiration; masked secrets in logs; sanitized errors; password hashing using an established algorithm such as Argon2id; PII minimization; audit of high-risk operations.

**Dual operator approval:** optional for non-time-critical training workflows, not a rule for real emergency alerts without an approved safety process. In demo mode, 2 approvals may be required before publishing a simulation scenario to broad target set.

**Tamper evidence stretch:** append `previous_hash` and `event_hash` to incident event log; this can detect accidental/unauthorized alterations when chain head is anchored outside DB. A hash chain *alone* is not immutable nor proof against an administrator rewriting the entire DB.

## 10. Digital Twin UI / product UX

### 10.1 Main Command Center screen

- Header: `AEGIS / SIMULATION`, server TLS status, connection count, current time, active incident count.
- Left: campus/building/floor tree; per-floor color from actual alert delivery status and incident severity.
- Center: selected building cross-section (10 floors, clickable zones), client presence heatmap.
- Right: incident card with priority, scope, time, delivery funnel, operator actions.
- Bottom: event timeline, active retries, alerts requiring intervention and network metrics.

Suggested theme: dark graphite background, blue operational states, amber warnings, red critical simulation, green ACK success. State legend clearly distinguishes `sent`, `received`, `user acknowledged`, `offline`, `failed`.

### 10.2 Critical screens

1. **Overview/Control Room:** live building map, incidents, devices, throughput.
2. **Incident Composer:** choose category, CAP-like metadata, target zone, template, expiry, preview and policy validation.
3. **Broadcast Tracker:** per-delivery trace, attempts timeline, ACK state, retry button (permission-gated).
4. **Digital Twin:** click floors, view scoped equipment/clients and gradients.
5. **Chaos Lab:** choose scenario fault profile, seeded run, compare baseline vs faulty run.
6. **Audit & Timeline:** chronological incident replay with read-only semantics.
7. **Security Console:** user grants, device enrolment, denied commands, TLS health.
8. **Reports:** summary, p50/p95/p99, export CSV/JSON, caveats.

### 10.3 Client experience

- Light idle tray/desktop app showing TLS connection and current floor/zone.
- Critical simulation panel can be foregrounded within app capabilities, with explicit `TRAINING ONLY` mark.
- User acknowledgment is separate from `ACK_RECEIVED` and requires user gesture; if user identity is tracked, require auth.
- Offline queued alerts are synced on reconnect, only if still active/latest revision; stale alerts archived.

## 11. Observability: what to measure and how

| Metric | Definition |
|---|---|
| Connected clients | Authenticated sessions, not distinct enrolled devices |
| Eligible targets | Immutable target snapshot per alert revision |
| Socket write attempts | Frames handed to socket writer; NOT client receipt |
| Delivery received | Unique devices with validated ACK_RECEIVED |
| Human ACK | Unique device/user pairs with valid ACK_USER (scope defined) |
| Retry volume | Sum of attempts after first per delivery |
| End-to-end ACK latency | Server monotonic `ackReceipt - dispatchStart` per delivery, for same process lifetime |
| p50/p95/p99 | Percentiles of successfully observed deliveries; report omissions and timeouts separately |
| Failed delivery rate | Failed / eligible target count at measurement cutoff |
| Queue depth | Size by priority and session; high-water mark |
| Incident time to close | Incident `closedAt - openedAt` (process metric, not network reliability) |

Benchmark run metadata: runId, git SHA, machine CPU/RAM/OS, JDK version, client count, LAN topology, fault profile and durations. Metrics are not legitimate until captured from executable tests.

## 12. Chaos Engineering scenarios

| ID | Injected fault | Expected system property | Evidence |
|---|---|---|---|
| C01 | Drop ACK_RECEIVED once | Retry; same alert visible once | Event log + screen |
| C02 | Delay ACK 5s | Retry/backoff correct | Delivery attempts |
| C03 | Duplicate ALERT_PUSH | Idempotent local inbox; re-ACK | Local DB unique key |
| C04 | Disconnect 20% agents | Remaining target not blocked | Queue and status graph |
| C05 | Reconnect 20% clients | Active sync, stale suppression | Sync trace |
| C06 | Kill server after DB commit, before send | Pending work recovered | Restart report |
| C07 | Kill server after socket write, before ACK commit | Resent but no duplicated display | Retry and inbox |
| C08 | Unauthorized floor manager publish | DENIED + audit | Auth log |
| C09 | Tamper/unknown TLS certificate | Connection rejected | Security trace |
| C10 | Oversized length frame, invalid UTF-8/JSON | Reject, no crash or unbounded alloc | Fuzz test |
| C11 | 100 clients receiving CRITICAL during INFO burst | Critical expedited; fairness preserved | p95 per class |
| C12 | Cancel while target client offline | Tombstone delivered on reconnect | Client UI state |
| C13 | UDP forged server response | No trust without TLS verification | Trace |
| C14 | Multicast blocked/unsupported | TCP primary still functions | Comparison lab |
| C15 | SQLite temporary writer contention | Bounded retry; alert persistence coherent | DB health |
| C16 | Slow-reading client / full writer queue | Others continue; slow target visible | Queue depth graph |

## 13. Delivery plan — 12 weeks, 3 owners

**Owner A:** Java Server/EBSP, concurrency, dispatch, ACK/retry; lead protocol spec and benchmark engine.

**Owner B:** JavaFX client, local durable inbox, reconnect, simulator, UDP lab, cross-machine demo.

**Owner C:** SQLite migration, incident/RBAC, JavaFX command dashboard, digital twin, reports and audit.

All three jointly own shared DTO contracts, security review, integration, unit and acceptance evidence. Every protocol change needs compatibility review and test fixture update.

| Week | Stage | Exit gate |
|---|---|---|
| 1 | Vision, SRS, architecture ADRs | FR/NFR agreed; data and protocol draft reviewed; repo CI initialized |
| 2 | EBSP framing/TLS/auth skeleton | Two real clients exchange typed messages, fragmented frames tested |
| 3 | Multi-client + DB v1 + scoped RBAC | 20 headless agents connect, authorized alert snapshots consistent |
| 4 | ACK/retry/dedupe pipeline | Lost ACK and duplicate tests green; first end-to-end trace |
| 5 | MVP freeze | Alert publish, floor target, offline sync, basic logs and client UI demo |
| 6 | Incident model / v2 migrations | Scenario incident with multiple alerts and event timeline |
| 7 | Digital Twin + dashboards | Floor map connected to true server state and stored counters |
| 8 | Chaos Lab + metrics | C01–C08 scripted tests and baseline vs chaos report |
| 9 | TLS hardening / cancellation / revision | C09–C16 test harness; backlog triaged |
| 10 | UDP/Multicast lab + CAP metadata | Isolated LAN demo, security invariants unchanged |
| 11 | Performance / usability / bug bash | 100-client target tested; 200+ stretch measured; no P0 blockers |
| 12 | Release v2.0 + defense | Fresh-install proven, demo runbook, evidence, final report and slide deck |

**Fallback if late:** drop 3D, floor relays, CAP XML, approval workflows, fancy animation, multi-building admin. Never drop persistent targets, robust ACK/retry, auth and fault tests.

### Team workflow

- Monday 30m planning; Wednesday integration checkpoint; Friday 30m live test on `main`.
- PR requires passing build/tests and peer review; no direct push to `main`.
- Every Issue links a FR and a test ID. Every milestone has a runnable artifact.
- Strict interface freeze Week 2 for EBSP envelope; incompatible changes bump version and fixtures.
- Weekly risk review with owners: slipping work moves from P2 to out-of-scope before affecting P0.

## 14. Demo runbook: 12-minute cinematic + technical defense

1. **0:00–1:00 — System reveal:** AEGIS Dashboard displays 10-floor simulated building, green connections, TLS and version information.
2. **1:00–2:00 — Command authority:** Operator and unauthorized Floor Manager in split windows; show real scoped permission denial and audit entry.
3. **2:00–3:30 — Incident launch:** Create a FIRE_DRILL simulated incident; choose Floor 5 plus adjacent zone, CAP metadata, preview and publish.
4. **3:30–4:30 — Digital twin live:** floor/zone statuses update; three actual desktop windows and 100+ simulated clients reflect target selection.
5. **4:30–6:00 — Fault injection:** disable ACK on a selected client; show retransmission and idempotent popup, matching attempt trace.
6. **6:00–7:15 — Offline recovery:** force disconnect and reconnect; pending still-active alert arrives while expired old revision stays hidden.
7. **7:15–8:15 — Priority preemption:** issue INFO burst then CRITICAL training alert; show queue classes and response distribution.
8. **8:15–9:15 — Server restart:** restart after known durable commit; delivery state reconstructed from DB, no falsely claimed exactly-once network.
9. **9:15–10:15 — LAN lab:** compare TCP reliable push vs UDP/multicast hint (if test VLAN supports it); explain tradeoffs.
10. **10:15–11:15 — Results:** real p50/p95, retries, throughput, CPU and observed limitations.
11. **11:15–12:00 — Technical summary:** point to implementation of Socket, Stream, Thread, UDP and Multicast in CMP180 and clear non-certified disclaimer.

**Fallback demo:** prerecorded screen capture from actual test runs + locally executable deterministic simulator if venue LAN blocks multicast or power/network is unreliable. Clearly label recording vs live execution.

## 15. Evaluation rubric proposal

| Criterion | Suggested weight |
|---|---:|
| Java Socket/TCP/UDP fundamentals demonstrably self-implemented | 25% |
| Reliability, concurrency and correctness under faults | 25% |
| System architecture, SRS, schema, protocol discipline | 15% |
| Security and authorization | 10% |
| Dashboard, simulation UX, explainability | 10% |
| Measurement, tests, reproducible demos | 10% |
| Documentation / presentation | 5% |

This is a proposal for how to focus effort, **not** the instructor's actual grading rubric.

## 16. Suggested oral defense Q&A

- **Why TCP if application ACK is needed?** TCP ACK means bytes at transport level; app ACK proves local durable business receipt and identifies targets; human ACK is separate.
- **Why not MQTT/Firebase?** CMP180 learning objective requires direct protocol and socket implementation; MQTT is useful reference, not the main transport dependency.
- **Does retry guarantee exactly-once?** No: retry implements best-effort at-least-once attempts within a bounded policy; dedup creates effectively-once UI action for `(alertId, revision)` within local storage assumptions.
- **Why multicast only hints?** UDP multicast is not a reliable, authenticated wide-area emergency delivery mechanism; primary verified payload uses TLS TCP.
- **What if the central server dies?** Committed work survives and replays after restart; no availability until it recovers, so no HA claim.
- **Why SQLite?** Simplicity and reliable transactions at intended demo load; WAL still serializes writes; move to PostgreSQL only with actual bottleneck evidence.
- **How is percentile latency measured?** Server dispatch & server receipt monotonic timestamps for each delivery; report timeouts separately to avoid misleading successful-sample bias.
- **What makes CAP export compliant?** Correct XML namespaces/required fields/vocabulary/schema validation and profile checking; metadata resemblance alone is not compliance.

## 17. Source and standards separation

**Course-derived:** CMP180 lessons: TCP/IP, I/O byte streams, `Thread` / `Runnable`, `Socket`/`ServerSocket`, multi-client Java, `DatagramSocket`, `MulticastSocket`, Java RMI.

**External references that informed improvements:**
- OASIS CAP 1.2 — https://docs.oasis-open.org/emergency/cap/v1.2/CAP-v1.2.html
- Oracle Java SE 21 SSL Socket — https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/net/ssl/SSLSocket.html
- Oracle Java SE 21 SSLServerSocket — https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/net/ssl/SSLServerSocket.html
- SQLite WAL — https://www.sqlite.org/wal.html
- OWASP Authorization — https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html
- OWASP Session Management — https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html
- IETF RFC 8085, UDP Guidelines — https://datatracker.ietf.org/doc/rfc8085/

**AEGIS custom proposals (not claimed standards):** EBSP/2.0, priority/fairness policy, retry intervals, digital twin, fault injection, demo blueprint, acceptance targets, multi-zone orchestration and classroom evaluation rubric.
