# API REFERENCE — EBSP/2.0 (Emergency Broadcast System Protocol)

> Giao thức ứng dụng tự thiết kế trên TCP/TLS. Tham chiếu chính xác theo `aegis.protocol` + `docs/design/PROTOCOL.md` + `docs/plan/protocol_examples.json`.

## 1. Framing (wire contract)
```
+---------------------+----------------------------------------+
| uint32 BE length L  | L bytes strict UTF-8 JSON              |
+---------------------+----------------------------------------+
```
- `L` ∈ [1, 65536] byte (đo theo byte, không phải Java char). Chặn oversize **trước** cấp phát.
- TCP là byte stream: đọc đủ 4 byte header (`readFully`) rồi đúng L byte payload; xử lý partial read + nhiều frame dính nhau.
- Reject: UTF-8 lỗi, JSON không phải single object, version≠2, type không thuộc enum, field bắt buộc thiếu.

## 2. Envelope
```json
{
  "version": 2,
  "type": "ALERT_PUSH",
  "messageId": "d08b9a90-239d-4701-a931-e8a01ad2e13b",
  "correlationId": "90d8df2d-10a0-4428-819b-6aafbc429461",
  "sentAt": "2026-11-21T00:00:00.000Z",
  "payload": { }
}
```
| Field | Bắt buộc | Ý nghĩa |
|---|---|---|
| version | ✅ | =2 |
| type | ✅ | MessageType |
| messageId | ✅ | UUID duy nhất mỗi lần gửi (mới mỗi retry attempt) |
| correlationId | ✅ | trỏ messageId của request được trả lời |
| sentAt | ✅ | UTC ISO-8601 fixed-width |
| payload | ✅ | object theo type |

## 3. Message catalog
### Handshake / Identity
| Type | Hướng | Payload chính |
|---|---|---|
| HELLO | C→S | clientType (DEVICE/OPERATOR/DASHBOARD), deviceId?, supportedVersions[], nonce |
| SERVER_HELLO | S→C | version, `serverId` (`AEGIS-BLD-A`), echoed `nonce` (bắt buộc khớp trên Java & ESP32-S3 khi discovery), sessionId, heartbeatIntervalMs, maxMissedHeartbeats, `serverTime` (UTC ISO-8601 — ESP32 dùng đồng bộ giờ LAN offline), statusFeed (`ws://` hoặc `wss://`) |
| AUTH_DEVICE | C→S | deviceCode, credential (Argon2id `19 MiB` / `19.456 KiB`, `t=2`, `p=1`) |
| AUTH_OPERATOR | C→S | username, password (Argon2id `19 MiB`; phiên Operator có **absolute TTL 8 giờ** — quá hạn ghi audit `SESSION_TTL_EXPIRED`) |
| AUTH_RESULT | S→C | ok, sessionId, heartbeatIntervalMs; operator: `userId`, `role`; thiết bị: `deviceId`, `deviceCode`, `buildingId`, `floorId`, `floorNumber`, `zoneCode`, `zoneLabel`, `hintPublicKey` (Ed25519, Base64); bị chặn: `code=RATE_LIMITED`, `retryAfterSeconds` |
| LOGOUT | C→S | — |
| ERROR | S→C | code, message (sanitized) |

### Command (operator)
| Type | Payload chính |
|---|---|
| INCIDENT_CREATE | requestId, buildingId, kind, summary, simulation |
| INCIDENT_TRANSITION | incidentId, state (OPEN/INVESTIGATING/CONTAINED/RESOLVED/CLOSED/ABORTED) |
| ALERT_CREATE | requestId, incidentId, category, priority, title, instruction, target{buildingId,floors[],zones[]}, expiresAt, urgency/severity/certainty |
| ALERT_PUBLISH | alertId, revision |
| ALERT_UPDATE | requestId, alertId, revision mới, nội dung |
| ALERT_CANCEL | requestId, alertId, reason |
| ALERT_STATUS | alertId — điểm danh an toàn (`targeted`, `received`, `userAcked`, `failed`, `unconfirmed[]` tối đa 200 thiết bị) |
| TEMPLATE_LIST | `{}` — trả `buildingId`, `templates[{code,category,priority,titleVi,bodyVi,titleEn,bodyEn}]`, `floors[{floorId,floorNumber,label}]`, `zones[{floorNumber,floorId,zoneCode,label}]`, `truncated` (ngân sách khung UTF-8 `<= 50 KiB`) |
| COMMAND_RESULT | ok, alertId/incidentId, duplicate?, code?, message?, trường mở rộng theo lệnh |
| ADMIN_GRANT_APPROVE | username, buildingId?, floorId?, floorNumber?, scope?=PUBLISH — chỉ `SYSTEM_ADMIN`; trả `COMMAND_RESULT{ok, grant, duplicate, auditId}` |
| ADMIN_GRANT_REVOKE | grantId — chỉ `SYSTEM_ADMIN`; trả `COMMAND_RESULT{ok, grant, auditId}` |
| ADMIN_QUERY | `kind` (`OVERVIEW\|USERS\|GRANTS\|DEVICES\|AUDIT`), `onlyEnabled?`, `limit?`, `query?` (lọc không phân biệt hoa/thường theo `device_code`/`zone_code`/`zone_label`), `floorNumber?` (1–10), `action?`, `outcome?` — chỉ `SYSTEM_ADMIN`; lọc sạch `password_hash`/`credential_hash`; `DEVICES` ưu tiên **online trước → disabled trước (khi `onlyEnabled=false`) → tầng/zone/mã**, trả `totalCount` (tổng khớp DB trước `LIMIT`), `returnedCount`, `truncated`, áp ngân sách UTF-8 payload mảng **`<= 50 KiB`** (`MAX_REPLY_ARRAY_BYTES = 50_000`, tổng payload `<= 56_000 B`) giữ toàn khung `<= 64 KiB` |
| ADMIN_DEVICE_ENROLL | `deviceCode`, `buildingId?`, `floorNumber?`, `zoneCode` — chỉ `SYSTEM_ADMIN`; trả `{ok, device, oneTimeSecret, auditId}` (secret 1 lần duy nhất) |
| ADMIN_DEVICE_TOGGLE | `deviceId\|deviceCode`, `enabled` — chỉ `SYSTEM_ADMIN`; tắt sẽ gọi `SessionRegistry.closeDevice()` ngắt socket ngay |
| ADMIN_USER_TOGGLE | `userId\|username`, `enabled` — chỉ `SYSTEM_ADMIN` (chặn tự khóa); tắt sẽ gọi `SessionRegistry.closeUser()` ngắt socket operator ngay (đo 3,5 ms) |

### Delivery / Client
| Type | Hướng | Payload chính |
|---|---|---|
| ALERT_PUSH | S→C | incidentId, alertId, revision, deliveryId, buildingId, priority, category, title, instruction, urgency/severity/certainty, expiresAt, simulation |
| ACK_RECEIVED | C→S | alertId, deliveryId, revision, deviceId, ackAt |
| ACK_USER | C→S | alertId, deliveryId, revision, deviceId, userId? (bỏ trống = xác nhận mức thiết bị), action=ACKNOWLEDGE |
| CANCEL_PUSH | S→C | alertId, revision, operationId, reason, simulation |
| ACK_CANCEL | C→S | alertId, operationId, deliveryId, deviceId |
| SYNC_REQUEST | C→S | deviceId, knownRevisions{alertId:revision} |
| SYNC_RESULT | S→C | alerts[] (active latest revision), tombstones[] (cancelled/expired) |
| HEARTBEAT | C→S / S→C | ts |
| HEARTBEAT_ACK | trả lời | ts |
| DEVICE_SOS | C→S | `deviceId`, `note?`, `kind?` — chỉ phiên thiết bị; vị trí lấy từ phiên TLS, khử trùng 30s, lưu bền `audit_events` (tải lại cửa sổ 30 phút sau restart); trả `COMMAND_RESULT{ok, duplicate, sosId}` |

### Các kênh phụ trợ ngoài khung EBSP (`:9444`–`:9449`, UDP `:9998`–`:9999`)
| Kênh | Giao thức & Nội dung |
|---|---|
| HTTP `:9445` (loopback Java `WebBridgeServer`) | Tích hợp sẵn trong `aegis-server` (**không chạy cầu nối Python** ở runtime); kiểm `Origin` chặt (`403` nguồn lạ/rỗng); token Bearer Operator & Admin **chỉ lưu RAM** (TTL 30m, cap 32; phiên TLS nền TTL tuyệt đối 8h `SESSION_TTL_EXPIRED`); chuyển tiếp qua `LoopbackEbspClient` TLS `:9443` (bật `HTTPS` SAN + hỗ trợ mTLS). **GET:** `/api/health` (`ok, mode, tlsPort, tlsOpen, bridgePort, fleetCount, haRole, haEpoch, dbDialect, wsTls, mtlsRequired, auditHeadHash`), `/api/templates`, `/api/fleet/stats`, `/api/admin/overview`, `/api/admin/users`, `/api/admin/grants`, `/api/admin/devices` (`query`, `floor`/`floorNumber`, `onlyEnabled`, `limit` → `totalCount`, `returnedCount`, `truncated`), `/api/admin/audit` (`action`, `outcome`, `limit`), `/api/admin/audit/verify` (kiểm định SHA-256 hash-chain). **POST:** `/api/operator/login`, `/api/operator/logout`, `/api/admin/login`, `/api/admin/logout`, `/api/publish`, `/api/update`, `/api/cancel`, `/api/all-clear`, `/api/alert-status`, `/api/fleet/start`, `/api/fleet/stop`, `/api/admin/grants/approve`, `/api/admin/grants/revoke`, `/api/admin/devices/enroll`, `/api/admin/devices/toggle`, `/api/admin/users/toggle`. |
| **TLS RMI `:9446`** (loopback) | `rmi+tls://127.0.0.1:9446/EbsStats` (Bài 9): `overview()`, `activeAlerts()`, `recentAudit(n)` — **TLS bắt buộc**, chỉ nghe `127.0.0.1`, JEP 290 `ObjectInputFilter` cả **3 phía** (server `SERVER_FILTER` + registry + client), tùy chọn `--rmi-token` và `--require-mtls` |
| HTTP `:9447` (GET/HEAD, loopback / `--lan-status`) | `/cap/active` (Atom 1.0), `/cap/{id}.xml` (**OASIS CAP 1.2 ký W3C Enveloped XML-DSig `RSA-SHA256`**, `<responseType>`, hợp lệ `CAP-v1.2.xsd`), `/metrics` (Prometheus 0.0.4), `/healthz` (`{"status":"UP\|DOWN\|STANDBY","role":"...","db":true\|false,"haEpoch":...,"lastSyncAt?":...}` hoặc `503`) |
| **HA TLS `:9448`** (`--ha-role primary`) | Nhân bản **Active-Standby HA** (`HaReplicationServer` ↔ `HaStandbyAgent`): `HA_AUTH`/`HA_AUTH_OK`, `VACUUM INTO` snapshot + SHA-256 (`HA_SNAPSHOT`), `HA_HEARTBEAT` mang **`haEpoch` đơn điệu bền vững (`1→2→3`)**, bảo vệ bằng `AuthRateLimiter`, giới hạn 8 kết nối, tùy chọn `--require-mtls`, kết hợp `pg_try_advisory_lock` khi dùng PostgreSQL |
| **TLS `AlertArchive` `:9449`** (loopback / `--lan-status`) | Lưu trữ đối tượng Java tuần tự hóa (Bài 6, `./run archive`) trên **TLS**, `Semaphore(16)` virtual threads + timeout 10 s + JEP 290 `ObjectInputFilter`; dưới `--require-mtls` ép loopback-only + `setNeedClientAuth(true)` |
| UDP `:9999` discovery | `DISCOVER_EBS{nonce,version}` → `{serverHost,tlsPort,nonce,serverId}` (bắt buộc xác minh lại qua TLS Internal Root CA + `SERVER_HELLO` `nonce`/`serverId` trên cả Java & ESP32-S3) |
| Multicast `239.10.10.10:9998` (TTL 1) | `ALERT_HINT{alertId,revision,serverId,issuedAt,sig,floorNumber?,zoneCode?}`, ký Ed25519 bao phủ phạm vi; client lọc ngoài tầng/zone hoặc lệch >30 s trước khi `SYNC_REQUEST` |

### Dashboard status feed (WS `ws://` hoặc `--ws-tls` `wss://host:9444/`, feed `status/1`)
*Mặc định nghe loopback (`--lan-status` mở LAN); kiểm header `Origin` theo RFC 6455 nghiêm ngặt (`403 Forbidden` cho nguồn lạ hoặc `Origin:` rỗng).*
| Type | Payload |
|---|---|
| STATUS_SUBSCRIBE | buildingId (RBAC trên TLS: chặn EMPLOYEE/DEVICE, scope theo grant; snapshot có cờ `truncated` nếu cắt theo ngân sách khung `<= 56 KiB`) |
| STATUS_SNAPSHOT | buildingId, floors[{floorNumber, zones[{zoneCode, devicesTotal, online, received, acknowledged, failed, severity}]}], activeAlerts[], sosReports[], metrics{connected,p50,p95,p99,retryCount} |
| STATUS_DELTA | floors thay đổi một phần, activeAlerts?, sosReports?, metrics? (merge) |
| INCIDENT_EVENT | incidentId, eventKind, actorId, correlationId, payload |
| METRIC_SAMPLE | metricName, value, unit, tags |

## 4. Ví dụ (từ protocol_examples.json)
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
{"version":2,"type":"ACK_USER","messageId":"msg-user-ack-001","correlationId":"msg-alert-001","sentAt":"2026-11-21T00:00:05Z","payload":{"alertId":"ALT-TEST-001","deliveryId":"DLV-TEST-001","revision":1,"deviceId":"DEV-B01-F05-01","userId":"USER-TEST-001","action":"ACKNOWLEDGE"}}
```
**CANCEL_PUSH**
```json
{"version":2,"type":"CANCEL_PUSH","messageId":"msg-cancel-001","correlationId":"req-cancel-001","sentAt":"2026-11-21T00:00:06Z","payload":{"alertId":"ALT-TEST-001","revision":2,"operationId":"OP-TEST-001","reason":"Training exercise ended","simulation":true}}
```

## 5. Mã lỗi
`AUTH_REQUIRED, NOT_AUTHENTICATED, ACCESS_DENIED, INVALID_SCOPE, INVALID_FRAME, INVALID_VERSION, MESSAGE_TOO_LARGE, RATE_LIMITED, CONFLICT, EXPIRED, SERVER_BUSY, INTERNAL_ERROR, NOT_FOUND, PRE_AUTH_EXPIRED, SESSION_TTL_EXPIRED, FORBIDDEN, BAD_REQUEST, BAD_PAYLOAD, NO_TARGETS`.

## 6. Quy ước ngữ nghĩa
- **ACK 2 tầng**: `ACK_RECEIVED` (client lưu durable) ≠ `ACK_USER` (người bấm). Không suy ra lẫn nhau.
- **Idempotency**: CREATE dùng `requestId` (UNIQUE); mỗi delivery có `deliveryId` ổn định + `alertId/revision`; mỗi attempt `messageId` mới. Duplicate ACK harmless (ON CONFLICT DO NOTHING).
- **Retry**: chờ ACK 3s/6s/12s + jitter, tối đa 3 retry rồi FAILED. ACK chỉ tiến trạng thái (rank guard), không lùi.
- **Sync**: reconnect gửi `knownRevisions`; server trả active latest revision + tombstone; alert hủy/hết hạn không hồi sinh.
- **Heartbeat**: 10s; suspect sau 3 miss; client-initiated HEARTBEAT + server HEARTBEAT_ACK.
- **Priority**: CRITICAL > EMERGENCY > WARNING > INFO (application scheduling, fairness burst 8).
- **Multicast/UDP**: chỉ hint, không phải lệnh tin cậy; client kiểm chữ ký Ed25519 bao phủ phạm vi `floorNumber`/`zoneCode` (cửa sổ 30 s) rồi fetch nội dung qua TLS đã xác thực Internal Root CA trước khi hiển thị.
