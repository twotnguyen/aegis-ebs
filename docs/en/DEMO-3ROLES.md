Language: English | Vietnamese original: docs/guides/DEMO-3ROLES.md

# THREE-ROLE DEMO MODEL — AEGIS-EBS (Tier-2: 2A + Hybrid)

> 🌐 [Vietnamese version](../guides/DEMO-3ROLES.md) · [Language guide](../design/I18N.md)

> **SIMULATION / TRAINING ONLY.** Academic prototype; does not replace certified fire alarm or evacuation public-address systems. Run all commands from the repository root `aegis-ebs/`.

## 1. Overview

The demo is shown across three roles simultaneously so it is crystal clear who observes, who receives alerts, and who commands/administers. All roles share one authoritative TLS 1.3 gateway (`:9443`, anchored by the **Internal Root CA `certs/aegis-ca.p12`/`.crt`**), one status feed (`:9444` `ws://` or `--ws-tls` `wss://`), and one built-in Java **`WebBridgeServer`** (`127.0.0.1:9445`, **no Python bridge at runtime**). Launch with `./run` (macOS/Linux/Git Bash) or `.\run.cmd` (Windows PowerShell); see [`USER-GUIDE.md`](USER-GUIDE.md).

**Verified current `main` figures (no extrapolation):** **`695 / 695` automated tests PASS** (`609` Java + `61` Dashboard + `25` Python; [`docs/evidence/verify/verify-2026-12-25.log`](../evidence/verify/verify-2026-12-25.log) records the `663/663` Tier-2 baseline before +32 PR #23–#24 regression tests), **`500/500` ACK** sharded fanout (`0` retries), Active-Standby HA `kill -9` failover **`1.99 s`** (std) / **`2.39 s`** (mTLS) / **`3.63 s`** (ESP32-S3) / **`9.998 s`** (Mac→Win), **`12/12` ESP32-S3 hardware checks (`H01–H12`) PASS**, 7-tab Eco GPU 3D Twin (`72×50 m`, Night Sky Dome, `0` console errors / `0` Three.js warnings, 100% VI/EN).

## 2. The Three Roles

| Role | Screen / Endpoint | Responsibility in the demo | Does not |
|---|---|---|---|
| **3D Digital Twin** | Three.js Dashboard (`http://localhost:5173`, **7 tabs**: Twin · Incidents · Chaos · Reports · Funnel · Operator · Admin) | Viewing plane on **Twin**: 40 interactive rooms change color from real `status/1` events, Eco GPU Mode, Night Sky Dome, timeline/replay, chaos panel, reports, delivery funnel; click floor/room for fly-to/cutaway/explode/targeting. | Does not mutate business data or act as a second backend. |
| **Zone Client & Beacon** | JavaFX `ClientApp` (`.\run.cmd client DEV-A-F05-B-01 auto`) + optional real **ESP32-S3** (`DEV-A-F05-A-02` pinning `certs/aegis-ca.crt`) | Receives `ALERT_PUSH` for its zone; commits durable inbox (SQLite WAL / LittleFS) **before** `ACK_RECEIVED`; multi-cycle popup (`PopupActionController`) + AWT-free audio chime (or LED/buzzer/TFT on ESP32-S3); human confirms → `ACK_USER`; dedicated SOS status row / 3 s button sends `DEVICE_SOS`; auto-reconnects on HA failover. | Does not receive out-of-scope alerts; never derives `ACK_USER` from `ACK_RECEIVED`; cannot publish. |
| **Operator & Admin Console** | Web **Operator** & **Admin** tabs (`127.0.0.1:9445`, RAM-only Bearer tokens) and/or JavaFX `OperatorApp` (`.\run.cmd operator-ui auto`, 3 tabs + device search + `150/N` notice) | Publishes/updates/cancels/all-clears alerts & escalates `DEVICE_SOS`; manages `PUBLISH` grants (`ADMIN_GRANT_APPROVE`/`REVOKE`), searches 480 devices by query/floor (`ADMIN_QUERY(DEVICES)` `<= 50 KiB` + DB `totalCount`), enrolls/disables devices & users (`3.5 ms` instant TLS close), verifies **SHA-256 Audit Hash-Chain** (`GET /api/admin/audit/verify`), and logs out cleanly (`POST /api/admin/logout`). | Never edits an in-flight revision; scope always comes from DB, never from client payloads; bridge never writes DB directly. |

Note: Grants and hash-chained audit logs use the exact **26-table schema** (`db/001..004` SQLite WAL == `db/pg/001..004` PostgreSQL 18.3, with `004_audit_hash_chain.sql` adding `seq_no`, `prev_hash`, `entry_hash` to `audit_events`). Every Admin mutation executes over TLS `:9443` inside the server as an enabled `SYSTEM_ADMIN` and commits atomically with the SHA-256 hash-chained audit row.

## 3. Five-Step Demo Flow

**Step 1 — Admin approves/inspects `PUBLISH` grants & searches devices.** Sign in as `admin` / `admin-demo-secret` (`SYSTEM_ADMIN`) on the **Admin** tab (RAM-only Bearer token, 8h operator TLS TTL). Inspect or toggle `PUBLISH` grants for `secops` (building) and `floor7` (Floor 7), and search across 480 seeded devices by `query` / `floorNumber`. Without a valid grant, `floor7` targeting Floor 5 returns `FORBIDDEN` and is hash-chain audited.

**Step 2 — Operator publishes F05-B (or escalates SOS).** Operator sends `ALERT_CREATE` + `ALERT_PUBLISH` (idempotent `requestId`) targeting immutable snapshot `F05-B`. Server verifies DB-backed RBAC (`role_grants`) and dispatches via 4-shard `FanoutEngine` (`CRITICAL` first).

**Step 3 — JavaFX `ClientApp` (`DEV-A-F05-B-01`) & ESP32-S3 (`DEV-A-F05-A-02`) 2-Layer ACK.** Target endpoints commit their durable local inbox **before** sending `ACK_RECEIVED`, trigger popup + AWT-free chime (or LEDs/buzzer/TFT), and wait for human confirmation → `ACK_USER` (tracked separately as `userAcknowledged` on the authenticated device session). Out-of-scope devices receive nothing; retries (`3s/6s/12s`, max 3 → `FAILED`) target only unacked deliveries.

**Step 4 — 3D Digital Twin updates live.** Dashboard consumes `status/1` over `:9444` (`ws://` or `wss://`); zone `F05-B` flashes red on the Eco GPU 3D Twin (`72×50 m`); delivery funnel advances `SENT → RECEIVED` from `ACK_RECEIVED` while Safety Roll-Call tracks human `ACK_USER` separately.

**Step 5 — Admin verifies the SHA-256 Audit Chain & logs out.** On the **Admin** tab, filter `audit_events` (including `PUBLISH`, `FORBIDDEN`, `DEVICE_SOS`, `HA_PROMOTED`, `SESSION_TTL_EXPIRED`), click **Verify Audit Chain (SHA-256)** (`GET /api/admin/audit/verify` — equivalent to `./run verify-audit`), and click **Logout** (`POST /api/admin/logout`) to tear down the session immediately.

## 4. Tailscale: What Works and What Does Not

- **Works:** Tailscale is an L3 overlay (`100.x`). TCP/TLS/HTTP/WS channels (`:9443`, `:9444`, `:9447`, `:9448`, `:5173`, and `:9445` `WebBridgeServer` — loopback by default unless explicitly widened with ACLs) work over it when clients trust `certs/aegis-truststore.p12` (Internal Root CA) and the server leaf cert carries the target SAN (`--extra-san ip:100.x.y.z`).
- **Does not work:** Lesson 8 multicast (`239.10.10.10:9998`, TTL=1). TTL=1 is link-local and Tailscale's L3 overlay does not forward multicast between hosts.
- **Alternatives:** Use a physical LAN (2+ machines + ESP32-S3) for real multicast and UDP discovery; on a single host `aegis-network-lab` falls back to unicast automatically (see [`USER-GUIDE.md`](USER-GUIDE.md) §9 and [`ARCHITECTURE.md`](ARCHITECTURE.md)).

## 5. Links

- Vietnamese version: [`docs/guides/DEMO-3ROLES.md`](../guides/DEMO-3ROLES.md)
- Operation guide: [`USER-GUIDE.md`](USER-GUIDE.md) · 12-minute defense runbook: [`DEMO-RUNBOOK.md`](DEMO-RUNBOOK.md) · ESP32-S3 hardware: [`ZONE-BEACON.md`](ZONE-BEACON.md)
