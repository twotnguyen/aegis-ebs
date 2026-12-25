# aegis-dashboard

Web **3D Digital Twin & Command Center** for **AEGIS-EBS** (CMP180 capstone — simulation/training only).
Built with **Vite 8 + Three.js (`^0.187.0`)**: renders **AEGIS Tower B01** (10 floors × 4 named zones = 40 interactive rooms), streams live building telemetry over WebSocket (`ws://localhost:9444` or `wss://localhost:9444` with `--ws-tls`, `status/1` contract), and executes real Operator & Admin commands through the loopback Java **`WebBridgeServer`** (`http://127.0.0.1:9445`, RAM-only Bearer tokens, 8h TTL — no Python bridge at runtime).

- **100% bilingual VI | EN** toggle in the top header (`localStorage` key `aegis.lang`).
- **0 console errors / 0 Three.js warnings** (inline SVG favicon, no deprecated `THREE.Clock` or `PCFSoftShadowMap`).

## Run & Test

Requires Node ≥ 20.19 (or ≥ 22.12).

```bash
npm install
npm run dev      # http://localhost:5173 (hot reload)
npm run build    # production bundle → dist/
npm run preview  # serve the production build locally
npm test         # 61/61 PASS via node --test (pure logic + i18n parity + CSS/HTML checks)
```

No Java server yet? After 3 consecutive connection failures the dashboard automatically enters **MOCK mode** (badge `MOCK FEED`): a local snapshot + deltas every 2s. When a server appears at `ws://localhost:9444`, it switches to **LIVE** automatically.

Endpoint overrides:
- WebSocket / WSS: `http://localhost:5173/?ws=wss://localhost:9444` (or `?ws=ws://host:port`).
- Java WebBridge HTTP: `http://localhost:5173/?bridge=http://127.0.0.1:9445`.

## 3D Scene, Visual States & Eco GPU Mode

| Visual state | Color | Meaning |
| --- | --- | --- |
| `online` | green `#22c55e` | all devices online & acked, or calm safe state after `ALL_CLEAR` / full `ACK_USER` confirmation |
| `info` | cyan `#38bdf8` | active unconfirmed `INFO` alert |
| `warning` | yellow `#facc15` | degraded (`online < devicesTotal` / unacked / failed) or active `WARNING` alert |
| `critical` | red `#ef4444` (pulses + strobe/beacon) | active `CRITICAL`/`EMERGENCY` alert or heavy delivery failures |
| `offline` | gray `#64748b` | no devices online in the zone |

**Controls & Views (`src/three/ui.js`, `camera.js`, `lighting.js`, `environment.js`):**
- Drag to orbit, scroll to zoom, hover any zone floor plate for room name and live counters (`online/total`, `received`, `acknowledged`, `userAcknowledged`, `failed`), click a room to highlight and target it in the **Operator** tab.
- View toggles: **Overview**, **Cutaway**, **Explode**, **Night** (cross-fades lights, fog, distant terrain, lamp glow, and the **Night Sky Dome** gradient `env-sky-dome`), and **⚡ Eco GPU** (`localStorage` key `aegis.ecoGpu`, default ON).
- **Eco GPU Adaptive Frame Pacing (`computeTargetFps` / `computePixelRatio` in `src/logic.js`):**
  - `0` FPS when browser tab is hidden (`document.hidden`, skips `renderer.render()`).
  - `2` FPS when an overlay tab covers the 3D scene while idle.
  - `10` FPS in idle Twin view with no active alerts.
  - `30` FPS while interacting, replaying, or when active alerts are present.
  - `60` FPS when Eco GPU is switched OFF.
  - Pixel ratio capped at `1.5` in Eco mode (`2.0` when OFF).

## Views (7 tabs, keys `1–7`)

The 3D twin keeps rendering behind every panel (throttled to `2` FPS in Eco GPU mode while covered).

| Key | Tab | What it does |
| :---: | --- | --- |
| `1` | **Twin** | Full 3D Digital Twin + HUD: top-bar cluster/security health pills (`haRole`, `dbDialect`, `wsTls`, `mtlsRequired` from `GET /api/health`), live metrics (`connected`, `p50/p95/p99`, `retryCount`), active alerts (with `ACK_USER` progress, click to open Funnel), and real-time **SOS from devices** panel with 1-click **Escalate**. |
| `2` | **Incidents** | Incident timeline fed by `INCIDENT_EVENT` frames + delta-derived events. Interactive replay (`1×/2×/4×`, play/pause/step/scrub, badge `REPLAY`) repaints the 3D twin and highlights touched zones. Export CSV/JSON. |
| `3` | **Chaos** | **UI Mock-only** simulator (`C01 Drop ACK`, `C02 Delay ACK`, `C04 Disconnect`) clearly badged as mock-only (pins feed to `MOCK`; *"Return to live feed"* resumes probing). For real network retry tests (`3s/6s/12s → FAILED`), use **Retry demo** in the **Operator** tab. |
| `4` | **Reports** | Rolling window stats (≤ 900 samples: current/min/avg/max) for `connected`, `p50/p95/p99`, `retryCount`, SVG sparklines, CSV/JSON export. |
| `5` | **Funnel** | Per-alert delivery funnel `targeted → received → acknowledged (+failed)` using server-provided per-alert counts (or zone counter deltas in mock mode), with pending/ack-rate/fail-rate and CSV/JSON export. |
| `6` | **Operator** | **Real EBSP/2.0 TLS commands** via Java `WebBridgeServer` (`127.0.0.1:9445`, RAM-only Bearer from `POST /api/operator/login`, `POST /api/operator/logout`, 8h TTL): 9 bilingual SOP templates, publish/update/all-clear/cancel, real **Retry demo** (`F01-A + silent`), Java fleet start/stop, and live **Safety Roll-Call** (`ALERT_STATUS`, 5s auto-poll while active). |
| `7` | **Admin** | **Real `SYSTEM_ADMIN` console** via Java `WebBridgeServer` (`POST /api/admin/login`, explicit **`POST /api/admin/logout`** button, single-flight login + 401 retry): system overview + Tier-2 health badges (`haRole`, `haEpoch`, `dbDialect`, `wsTls`, `mtlsRequired`, `auditHeadHash`), RBAC user toggle & scoped grant approve/revoke, **Device Enrollment & Management** with **DB search (`query`) + floor filter (`floor`) + `onlyEnabled` toggle + `totalCount`/truncation summary** across 480+ devices, and append-only **Audit Log** with action/outcome filters (incl. `HA_PROMOTED`, `RECOVERY`, `SESSION_TTL_EXPIRED`) + **`Verify Audit Chain (SHA-256)`** (`GET /api/admin/audit/verify`). |

## Contracts

- **Status feed (`status/1`) & Java `WebBridgeServer` HTTP contract:** [`docs/status-contract.md`](docs/status-contract.md) (machine-readable WS schema in `src/data.js` → `CONTRACT`).
- **3D modular building contract:** [`src/three/CONTRACT.md`](src/three/CONTRACT.md).

## Layout

```text
index.html               HUD shell + WebGL canvas + 7-tab bar + panel views (inline SVG favicon)
src/main.js              Three.js scene assembly, Eco GPU render loop, HUD/SOS/health pills, WS wiring
src/data.js              status/1 CONTRACT, severity rules, applyDelta(), mock generator
src/logic.js             Pure headless logic: 40 room labels, visual state resolver, Eco GPU FPS/DPR,
                         Operator & Admin Bearer session clients, health badges, Audit verify, device search URLs
src/i18n.js              100% bilingual VI/EN dictionary + DOM translator (aegis.lang)
src/ws.js                WebSocket client (ws:// or wss://): backoff reconnect + mock fallback + INCIDENT_EVENT
src/events.js            INCIDENT_EVENT contract, event store, delta→events, scripted demo incident
src/replay.js            Incident replay engine (play/pause/step/seek/speed, 3D twin repaint)
src/chaos.js             Mock-only chaos engine (DROP_ACK / DELAY_ACK / DISCONNECT)
src/funnel.js            Per-alert delivery funnel (targeted/received/acknowledged/failed)
src/reports.js           Rolling metrics history, window stats, CSV/JSON export, sparklines
src/panels.js            7-tab UI wiring: Incidents · Chaos · Reports · Funnel · Operator · Admin
src/styles.css           Dark HUD & day-mode contrast styles, responsive
src/three/               Modular 3D AEGIS Tower B01 (see src/three/CONTRACT.md):
                         config.js, materials.js, structure.js, facade.js, interior.js, safety.js,
                         environment.js (Night Sky Dome), lighting.js, statusViz.js, camera.js, ui.js,
                         roofMech.js, decals.js, cityContext.js, weather.js (optional/unwired)
test/logic.test.js       Pure logic, Eco GPU, Bearer session, Admin search/verify, Night Sky Dome & CSS tests
test/i18n.test.js        VI/EN key parity & placeholder interpolation tests (61 tests total with logic.test.js)
docs/status-contract.md  Full status/1 WS/WSS contract + companion Java WebBridgeServer HTTP API
```
