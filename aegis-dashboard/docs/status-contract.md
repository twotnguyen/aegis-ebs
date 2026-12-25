# Aegis EBS — Status Feed (`status/1`) & Dashboard Bridge Contract

Transport: **WebSocket** (`ws://localhost:9444`, or **`wss://localhost:9444`** when `aegis-server` runs with `--ws-tls`), text frames, strict JSON.
The Java server (`aegis-server` → `StatusFeedServer` + `StatusFeedService`) bridges EBSP/2.0 device/alert/SOS state into this feed.
The dashboard (`src/data.js` → `CONTRACT`, `src/ws.js`, `src/logic.js`) is the reference client.

> This contract is separate from the EBSP/2.0 TCP/TLS wire envelope
> (`{version:2, type, messageId, correlationId, sentAt, payload}`, see [`../../docs/design/PROTOCOL.md`](../../docs/design/PROTOCOL.md)).
> The WS bridge translates EBSP state into the flat shapes below.

## WebSocket Transport & Security (`StatusFeedServer`, `:9444`)

- **Bind:** `127.0.0.1:9444` by default (`--lan-status` enables LAN bind).
- **TLS (`--ws-tls`):** serves `wss://` using the server's Internal Root CA leaf certificate; open the dashboard with `?ws=wss://localhost:9444`.
- **Strict `Origin` check:** if a browser sends an `Origin` header outside the allow-list (`http://localhost:5173`, `http://127.0.0.1:5173` by default, configurable via `--bridge-origins`), the server rejects the upgrade with **`HTTP 403 Forbidden`**.
- **Resource bounds:** max `64` HTTP header lines / `16 KiB` upgrade headers (`431`), max `64` concurrent subscribers (`503`).
- **Resync:** sending a `"resync"` text frame triggers an immediate fresh `STATUS_SNAPSHOT`.

## Envelope (every `status/1` message)

| Field        | Type   | Notes                                                    |
| ------------ | ------ | -------------------------------------------------------- |
| `version`    | number | Status-feed contract version, currently `1`              |
| `type`       | string | `"STATUS_SNAPSHOT"`, `"STATUS_DELTA"`, or `"INCIDENT_EVENT"` |
| `buildingId` | string | e.g. `"AEGIS-BLD-A"`                                     |
| `ts`         | string | UTC ISO-8601, e.g. `2026-12-25T10:00:00Z`                |

## `STATUS_SNAPSHOT` — full state

Sent **immediately after a client connects** (and after any `"resync"`).

```json
{
  "version": 1,
  "type": "STATUS_SNAPSHOT",
  "buildingId": "AEGIS-BLD-A",
  "ts": "2026-12-25T10:00:00Z",
  "floors": [
    {
      "floorNumber": 5,
      "zones": [
        {
          "zoneCode": "F05-A",
          "zoneLabel": "Phòng Kỹ thuật & Hành lang A",
          "devicesTotal": 12,
          "online": 10,
          "received": 30,
          "acknowledged": 27,
          "userAcknowledged": 21,
          "failed": 1,
          "severity": "warning"
        }
      ]
    }
  ],
  "activeAlerts": [
    {
      "alertId": "a1db6d73-f56f-4cdd-9ba9-4a4e385f1fa2",
      "severity": "critical",
      "priority": "CRITICAL",
      "category": "FIRE_DRILL",
      "scopeFloorNumber": 5,
      "scopeZoneCode": "F05-A",
      "floorNumber": 5,
      "zoneCode": "F05-A",
      "targeted": 12,
      "received": 11,
      "acknowledged": 11,
      "userAcknowledged": 4,
      "failed": 1,
      "unacked": 0,
      "message": "CẢNH BÁO CHÁY — SƠ TÁN KHẨN CẤP · 1 FAILED · 0 unacked",
      "ts": "2026-12-25T09:59:50Z"
    }
  ],
  "metrics": {
    "connected": 431,
    "p50": 42,
    "p95": 181,
    "p99": 356,
    "retryCount": 27
  },
  "sosReports": [
    {
      "sosId": "sos-01",
      "deviceId": "a06b0014-d282-47bc-bc01-7d55de397e1d",
      "deviceCode": "DEV-A-F05-A-02",
      "floorNumber": 5,
      "zoneCode": "F05-A",
      "zoneLabel": "Phòng Kỹ thuật & Hành lang A",
      "kind": "BUTTON",
      "note": "Khói tại hành lang A",
      "at": "2026-12-25T09:58:00Z"
    }
  ]
}
```

### Fields

- `floors[]` — floors `1..10` for `AEGIS-BLD-A`.
  - `floorNumber` — number, 1-based.
  - `zones[]` — 4 zones per floor, `zoneCode` = `F{floor:02d}-{A|B|C|D}` (unique per building).
    - `zoneLabel` *(optional)* — human room name (40 real office room labels matching `ServerStore.officeZoneLabel()` and `ZONE_LABELS` in `src/logic.js`).
    - `devicesTotal` — enabled provisioned devices in the zone.
    - `online` — devices currently connected, `0..devicesTotal`.
    - `received` — transport pushes written for the zone (since server start).
    - `acknowledged` — **`ACK_RECEIVED`** count: the device durably stored the alert; `0..received`, **monotonic**. It is NOT a human acknowledgement.
    - `userAcknowledged` — **`ACK_USER`** count: a person confirmed reading the alert; `0..acknowledged`, monotonic.
    - `failed` — deliveries `FAILED` after max retries (EBSP: 3 retries, `3s / 6s / 12s + jitter`).
    - `severity` — `"online" | "warning" | "critical" | "offline"` (normative rules below).
- `activeAlerts[]` — current non-expired alerts (EBSP tombstones are honored: cancelled/expired alerts never appear).
  - Required core fields: `alertId` (stable), `severity` (`"critical" | "warning"`), `floorNumber`, `zoneCode`, `message`, `ts`.
  - Live `StatusFeedService` fields (used by `resolveZoneVisualState()` in `src/logic.js` and the Funnel tab):
    - `priority` — `"CRITICAL" | "EMERGENCY" | "WARNING" | "INFO"`.
    - `category` — e.g. `"FIRE"`, `"FIRE_DRILL"`, `"GAS_LEAK"`, `"ALL_CLEAR"`.
    - `scopeFloorNumber` — `0` for building-wide, `1..10` for floor-scoped.
    - `scopeZoneCode` — `""` for building/floor-wide, or `"F05-A"` for zone-scoped.
    - `targeted`, `received`, `acknowledged`, `userAcknowledged`, `failed`, `unacked` — exact per-alert delivery counts from the DB.
- `metrics`
  - `connected` — device sockets currently connected.
  - `p50`, `p95`, `p99` — end-to-end delivery latency percentiles, **milliseconds**.
  - `retryCount` — transport retries since server start.
- `sosReports[]` *(optional in mock; always present in live server snapshots)* — newest-first list of recent field SOS reports (max `10`, `30`-minute TTL, persisted across server restarts via `audit_events`).
  - `{ sosId, deviceId?, deviceCode, floorNumber, zoneCode?, zoneLabel?, kind?, note?, at }`.

### Severity rules (normative)

```text
offline  ⇔ online === 0
critical ⇔ failed > 0 && (failed / max(received,1) >= 0.2 || acknowledged / max(received,1) < 0.6)
warning  ⇔ online < devicesTotal || failed > 0 || acknowledged < received
online   ⇔ otherwise
```

In the 3D Digital Twin (`resolveZoneVisualState` in `src/logic.js`), active alerts covering a zone refine the rendered visual state:
- Unconfirmed `CRITICAL` / `EMERGENCY` → `critical` (`#ef4444`, pulsing + strobe + beacon).
- Unconfirmed `WARNING` → `warning` (`#facc15` + beacon).
- Unconfirmed `INFO` → `info` (`#38bdf8` + beacon).
- `category === "ALL_CLEAR"` or all covering alerts fully confirmed (`userAcknowledged >= targeted && failed === 0`) → calm `online` (`#22c55e`, no pulse/strobe) if the zone has online devices (`offline` `#64748b` stays `offline`).

## `STATUS_DELTA` — partial update

Same envelope; **only changed parts** are included.

```json
{
  "version": 1,
  "type": "STATUS_DELTA",
  "buildingId": "AEGIS-BLD-A",
  "ts": "2026-12-25T10:00:02Z",
  "floors": [
    {
      "floorNumber": 7,
      "zones": [
        { "zoneCode": "F07-C", "online": 8, "failed": 10, "severity": "critical" }
      ]
    }
  ],
  "metrics": { "connected": 429, "retryCount": 30 }
}
```

### Merge semantics (client behavior, `applyDelta` in `src/data.js`)

1. Match floors by `floorNumber`, zones by `zoneCode`; unknown floors/zones are ignored.
2. Zone scalar fields present in the delta overwrite; absent fields keep their previous value (`zoneLabel` updates if non-empty).
3. If `severity` is omitted, the client recomputes it from counters using the rules above. Servers SHOULD still send `severity` explicitly.
4. `activeAlerts`, when present, **replaces the whole list** (send `[]` to clear).
5. `sosReports`, when present, **replaces the whole list** (send `[]` to clear).
6. `metrics`, when present, merges field-wise.
7. Deltas with a different `buildingId` are ignored.
8. A delta received before any snapshot is dropped — the server must send `STATUS_SNAPSHOT` first.

## Client reconnect / mock behavior (`src/ws.js`)

- Exponential backoff: `1s → 2s → 4s → 8s → cap 15s`, plus `0–250ms` jitter.
- After **3 consecutive failures** the client enters **MOCK mode** (local snapshot + deltas every 2s, badge `MOCK FEED`) so the UI works offline.
- The client keeps probing the real endpoint while mocking; on a successful live connection the mock feed stops and live data takes over (badge `LIVE`).
- Endpoint override: `http://localhost:5173/?ws=wss://localhost:9444` or `?ws=ws://host:port`.

## `INCIDENT_EVENT` — incident timeline feed

`INCIDENT_EVENT` is an EBSP/2.0 `MessageType` (see `aegis-protocol`); the WS feed may push incident timeline events on the **same socket** using the standard envelope plus fields mirroring `incident_events` (`incident_id, occurred_at, event_kind, actor_id, correlation_id, payload_json`). The dashboard reference client lives in `src/events.js` (`EVENT_CONTRACT`); the timeline/replay UI is the **Incidents** tab.

```json
{
  "version": 1,
  "type": "INCIDENT_EVENT",
  "buildingId": "AEGIS-BLD-A",
  "ts": "2026-12-25T10:00:00Z",
  "incidentId": "INC-AL-F07-C",
  "eventKind": "DELIVERY_FAILED",
  "actorId": "system",
  "correlationId": "req-123",
  "payload": {
    "zoneCode": "F07-C",
    "floorNumber": 7,
    "count": 2,
    "counters": { "online": 9, "received": 40, "acknowledged": 18, "failed": 11 }
  }
}
```

### Fields

- `incidentId` — `incidents.id`. Mock convention: `INC-<alertId>`, `INC-DEMO-xxx`, `INC-CHAOS`.
- `eventKind` — one of: `INCIDENT_OPENED`, `INCIDENT_TRANSITION`, `ALERT_PUBLISHED`, `ALERT_UPDATED`, `ALERT_CANCELLED`, `DELIVERY_SENT`, `ACK_RECEIVED`, `ACK_USER`, `RETRY_SCHEDULED`, `DELIVERY_FAILED`, `DEVICE_OFFLINE`, `DEVICE_ONLINE`, `CHAOS_COMMAND`.
- `actorId` — user id, `device:<code>`, `operator`, or `system`; nullable.
- `correlationId` — requestId / command id linking related events; nullable.
- `payload` — kind-specific JSON. **Replay convention:** events carrying `{zoneCode, counters:{online,received,acknowledged,failed}}` let the dashboard repaint the 3D twin deterministically. `INCIDENT_TRANSITION` carries `state ∈ {DRAFT, OPEN, INVESTIGATING, CONTAINED, RESOLVED, CLOSED, ABORTED}`.
- `seq` is **client-assigned** arrival order (not on the wire).

### Client behavior (mock-first)

- Live `INCIDENT_EVENT` frames are appended to the timeline as-is (`src/ws.js` routes them to `onEvent`).
- In MOCK mode the timeline is seeded with a deterministic scripted incident (`makeMockIncident`, `FIRE_DRILL` floor 5 per [`docs/guides/DEMO-RUNBOOK.md`](../../docs/guides/DEMO-RUNBOOK.md)), and every `STATUS_DELTA` derives events from counter/alert changes (`eventsFromDelta`).
- **Replay** (`src/replay.js`) re-applies event payload counters onto a base snapshot: play/pause, step, scrub, `1×/2×/4×` speed; the twin is repainted from replay state (badge `REPLAY`) and the touched zone is highlighted. Stopping replay restores live state.

## Companion HTTP Bridge Contract (`WebBridgeServer`, `127.0.0.1:9445`)

While `status/1` (`:9444`) is the read-only real-time telemetry feed, the dashboard's **top-bar cluster health pills**, **Operator tab**, and **Admin tab** communicate with the loopback Java **`WebBridgeServer`** at `http://127.0.0.1:9445` (override via `?bridge=http://host:port`; strict `Origin` CORS allow-list, no Python bridge at runtime).

### `GET /api/health` — Cluster, HA, DB & Security Metadata

Parsed by `extractHealthBadges()` in `src/logic.js` to render top-bar and Admin badges:

```json
{
  "ok": true,
  "tlsOpen": true,
  "bridgePort": 9445,
  "fleetCount": 0,
  "haRole": "PRIMARY",
  "haEpoch": 1,
  "dbDialect": "SQLITE",
  "wsTls": false,
  "mtlsRequired": false,
  "auditHeadHash": "523f3ed22e7b66994e19180c363fd60db17218a6523b05be1caee466f2059afc"
}
```

- `haRole`: `"STANDALONE" | "PRIMARY" | "STANDBY" | "PROMOTED"` *(the companion `/healthz` endpoint on `:9447` also returns `{status, role, db, haEpoch}`)*
- `haEpoch`: monotonic HA fencing epoch (`1 → 2 → 3`).
- `dbDialect`: `"SQLITE" | "POSTGRESQL"`.
- `wsTls`: `true` when `:9444` is running `wss://` (`--ws-tls`).
- `mtlsRequired`: `true` when `--require-mtls` is enabled.
- `auditHeadHash`: latest SHA-256 hash-chain head from `audit_events` (omitted when empty).

### Operator & Admin Endpoints (RAM-only Bearer, 8h TTL)

Tokens are kept strictly in browser JS memory (`createOperatorSessionClient` / `createAdminSessionClient` in `src/logic.js`) and never persisted to `localStorage`/`sessionStorage`. Every write/admin request is forwarded over loopback TLS to `:9443` (`EBSP/2.0`).

- **Operator (`POST`):** `/api/operator/login`, `/api/operator/logout`, `/api/publish`, `/api/update`, `/api/all-clear`, `/api/cancel`, `/api/alert-status`, `/api/fleet/start`, `/api/fleet/stop`; **Read (`GET`):** `/api/templates`, `/api/fleet/stats`.
- **Admin Auth (`POST`):** `/api/admin/login`, `/api/admin/logout` (explicit session revocation).
- **Admin Queries (`GET`):** `/api/admin/overview`, `/api/admin/users`, `/api/admin/grants`, `/api/admin/devices?onlyEnabled=&limit=&query=&floor=` (DB-filtered within the `<= 50 KiB` EBSP `ADMIN_QUERY` frame budget; returns `{ devices, totalCount, truncated }`), `/api/admin/audit?action=&outcome=&limit=`, **`/api/admin/audit/verify`** (`{ valid, totalRows, chainedRows, headHash, firstBrokenSeq?, firstBrokenId?, reason? }`).
- **Admin Mutations (`POST`):** `/api/admin/grants/approve`, `/api/admin/grants/revoke`, `/api/admin/devices/enroll`, `/api/admin/devices/toggle`, `/api/admin/users/toggle`.

## Chaos commands (mock-only)

`status/1` defines **no chaos opcode**. The Chaos tab executes commands against the local mock simulation and logs them as `INCIDENT_EVENT` frames with `eventKind: "CHAOS_COMMAND"`, `incidentId: "INC-CHAOS"`, `actorId: "operator"`, `correlationId: <command id>`. Scenarios mirror [`docs/report/TEST-PLAN.md`](../../docs/report/TEST-PLAN.md):

| Command      | Scenario | Effect on mock deltas                                        |
| ------------ | -------- | ------------------------------------------------------------ |
| `DROP_ACK`   | C01      | `acknowledged` frozen; ≥3 unacked for 2+ ticks ⇒ `failed`+1, `retryCount`+3 |
| `DELAY_ACK`  | C02      | p50 +0.4·ms, p95 +ms, p99 +1.6·ms (ms slider 100–2000)        |
| `DISCONNECT` | C04      | `online` reduced by pct% (5–50) on touched zones; severity recomputed |

Enabling a scenario pins the feed to MOCK (`feed.forceMock()`); *"Return to live feed"* (`releaseMock()`) resumes probing `:9444`. Real retry testing (`3s/6s/12s → FAILED`) is done via the **Operator** tab (*Retry demo*).

## Reports & delivery funnel

- **Reports** tab: every snapshot/delta is sampled into a rolling window (≤900 samples); table of current/min/avg/max for `connected`, `p50/p95/p99`, `retryCount` + sparklines; CSV/JSON export.
- **Funnel** tab: per-alert `targeted/received/acknowledged/failed` (`src/funnel.js`). Uses exact per-alert counts provided by `StatusFeedService` in `activeAlerts[]` when present, falling back to clamped zone-counter increments in mock mode. Closed alerts are retained as history, with CSV/JSON export.
