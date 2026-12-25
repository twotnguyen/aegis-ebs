Language: English | Vietnamese original: docs/guides/DEMO-RUNBOOK.md

# DEMO RUNBOOK — 12-Minute Live Defense Script (Tier-2: 2A + Hybrid)

> **SIMULATION / TRAINING ONLY.** Aligned 1:1 with [`SLIDES.md`](SLIDES.md) (5.5 min 10 core slides + 6.0 min live demo + 0.5 min close), [`DEMO-3ROLES.md`](DEMO-3ROLES.md), and `docs/guides/DEMO-DEFENSE-2MACHINES.md`.

## Preparation
- **2-Machine LAN + ESP32-S3 (recommended for defense):**
  - **Machine 1 (macOS — Primary Server + Java `WebBridgeServer :9445` + 7-Tab 3D Twin `:5173`):**
    `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run`
  - **Copy public truststore only:** copy `certs/aegis-truststore.p12` (Internal Root CA public cert, no private keys) to Machine 2.
  - **Machine 2 (Windows PowerShell — 2 windows):**
    `.\run.cmd operator-ui auto` (JavaFX `OperatorApp`: 3 tabs + device search + `150/N` truncation notice) and
    `.\run.cmd client DEV-A-F05-B-01 auto` (JavaFX `ClientApp`: multi-cycle popup `ACK_USER`, AWT-free audio, SOS row, HA reconnect).
  - **Hardware Beacon:** power **ESP32-S3 (`DEV-A-F05-A-02`)** pinned to `certs/aegis-ca.crt` → auto-discovers over UDP `:9999` → `ONLINE`.
- **1-Machine fallback (zero Docker):** `./run` (macOS/Linux) or `.\run.cmd` (Windows PowerShell) → `http://localhost:5173` (no Python bridge at runtime).

## 12-Minute Timeline (Slides + Live Demo)
- **00:00 – 05:30 — 10 Core Slides (`SLIDES.md`):** Tier-2 (2A + Hybrid) 4-plane model, 9 ports + `:5173`, EBSP/2.0 (37 types), Sharded Fanout (`500/500 ACK`), Active-Standby HA (`:9448`, `haEpoch` + PG `pg_try_advisory_lock`), Internal Root CA / mTLS, OWASP Argon2id `19 MiB`, SHA-256 Audit Chain (`004`), CAP 1.2 XML-DSig, and honest limitations.
- **05:30 – 09:00 — Scene 1+2 (Live 3D Twin + Closed-Loop 2-Way Incident · 3.5 min):**
  - Reveal **7-tab Eco GPU 3D Digital Twin** (Twin · Incidents · Chaos · Reports · Funnel · Operator · Admin; Night Sky Dome, 40 interactive rooms, `0` console errors / `0` Three.js warnings, 100% VI/EN).
  - Publish `WARNING` SOP from Windows `OperatorApp` → observe **2/2 Roll-Call** (`ACK_RECEIVED` ≠ `ACK_USER`) on `ClientApp` + ESP32-S3; notice scoped Ed25519 multicast Fast channel hints on `239.10.10.10:9998`.
  - Hold **ESP32-S3 SOS button 3 s** (or `ClientApp` SOS) → `DEVICE_SOS` appears in Operator SOS Inbox → 1-click **Escalate** to `CRITICAL` → 3D floor flashes red, click room on Twin, `ClientApp` multi-cycle popup + ESP32 red LED/5-beep siren → `UPDATE rev 2` → 1-click **`ALL-CLEAR`** (green screen, buzzer silenced, CAP 1.2 `<responseType>AllClear</responseType>`).
- **09:00 – 10:30 — Scene 3 (Retry, Offline `SYNC`, Fleet & Performance · 1.5 min):**
  - Start Java Fleet (20) or close `ClientApp` → trigger **Retry demo** (`3s/6s/12s + jitter` → `FAILED` after 3 retries, same `deliveryId`, new `messageId`); reconnect `ClientApp` → `SYNC_REQUEST` (`0.27 s`) restores active alerts and suppresses cancelled/expired tombstones with zero duplicate popups.
  - Cite real measured benchmarks: **`500/500 ACK`** (`0` retries, publish `32.79 ms`, DB `p50=428.30/p95=828.97/p99=855.13 ms`), **E1 `CRITICAL` `176.5 ms`** vs 10,000 `INFO` (`10.9 s`), and honest Lesson 8 scoped multicast trade-off (`−84.8%` frames / `−85.5%` bytes vs Full 100% pull; `+150.0%` / `+59.5%` vs `TCP_SCOPED_FANOUT`).
- **10:30 – 11:30 — Scene 4 (RBAC, Admin Console, Audit Chain, HA & Standards · 1.0 min):**
  - `floor7` publishing to Floor 5 → **`FORBIDDEN`** + audited; in Web **Admin** tab (RAM-only Bearer), search across 480 devices by query/floor (`ADMIN_QUERY <= 50 KiB`), enroll/disable user (`3.5 ms` instant TLS close), click **Verify Audit Chain (SHA-256)** (`GET /api/admin/audit/verify`), and test explicit **Logout** (`POST /api/admin/logout`).
  - Run CLI proofs: `./run verify-audit` (SHA-256 hash-chain), `./run rmi` (`:9446` TLS RMI + 3-sided JEP 290), `./run archive` (`:9449` TLS AlertArchive + JEP 290), and open `http://localhost:9447/cap/{id}.xml` (**W3C Enveloped CAP 1.2 XML-DSig `RSA-SHA256`**) + `/metrics` + `/healthz`.
  - *(Optional live HA failover or backup evidence)* `./run ha-primary` + `./run ha-standby <ip>:9448` → `kill -9` Primary → Standby promotes in **`1.99 s`** (std) / **`2.39 s`** (mTLS) / **`3.63 s`** (ESP32-S3) / **`9.998 s`** (Mac→Win), `0` lost alerts.
- **11:30 – 12:00 — Slide 17 Conclusion & Q&A:** Summarize Lessons 1–9 (`docs/report/COURSE-MAP.md`), **`695/695` automated tests PASS** (`663/663` baseline in `verify-2026-12-25.log` + 32 PR #23–#24 tests), **`12/12` ESP32-S3 hardware checks PASS**, and simulation disclaimer.

## Fallback
If the venue network blocks multicast or Wi-Fi drops, use the deterministic Java simulator (`--seed 42`, unicast fallback), the interactive browser beacon simulator (`docs/hardware/zone-beacon-simulator.html`), and the recorded 12-minute real run (`docs/evidence/video/aegis-ebs-demo.mp4`).
