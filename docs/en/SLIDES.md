Language: English | Vietnamese original: docs/report/SLIDES.md

# AEGIS-EBS — Defense Slide Outline (12 Minutes · 10 Core Slides + 6 Q&A Appendices)

**Course:** CMP180 — Computer Network Programming (HUTECH) · **Project:** AEGIS Emergency Broadcast System (Command Center v2)  
**Advisor:** Nguyen Van Can (ThS.) · **Team:** AEGIS-EBS (4 members: TV1–TV4)  
**Grading structure:** Computer Networking Fundamentals **70%** (Lessons 1–9) · Completeness, Professionalism & Practical Application **30%**  
**Unified 12.0-minute defense script (1:1 aligned with `SLIDES.pptx`, `docs/report/SLIDES.md`, `docs/report/PRESENTATION-BRIEF.md`, and `docs/guides/DEMO-DEFENSE-2MACHINES.md`):**
- **5.5 min Slides (00:00–05:30):** **10 core slides** (`1, 3, 4, 5, 6, 7, 13, 14, 15, 16`).
- **6.0 min Live 2-Machine + ESP32-S3 Demo (05:30–11:30):** Scene 1+2 combined (**3.5m**) · Scene 3 (**1.5m**) · Scene 4 (**1.0m**).
- **0.5 min Conclusion (11:30–12:00):** **Slide 17** → Invite committee Q&A.
- **Appendix / Q&A (outside the 12-minute core, jump directly during Q&A):** Slides **`2, 8, 9, 10, 11, 12`** (`[Appendix / Q&A]`) and **Slide 18** (`[Demo Backup]`).

**Verified evidence baseline (2026-12-24, `docs/evidence/verify/verify-2026-12-24.log`):** **579/579 automated tests PASS** (0 fail, 0 error, 0 skip): **511 Java** across **76 surefire XML** reports + **43 Dashboard** (`8 i18n + 35 logic`, Vite 8.3.8 build OK) + **25 Python** (`11 admin-bridge + 14 task2`) + real **ESP32-S3** firmware (`RAM 17.9% / 58,556 B`, `Flash 20.7% / 1,358,187 B`, TLS `325 ms`, offline LAN UTC sync).

> ⚠️ **SIMULATION / TRAINING ONLY.** Every slide and demo carries the simulation label; it does not replace certified fire-alarm or evacuation systems. Every figure comes from a real verified run with runId, commit SHA, machine spec, and timestamp (`docs/evidence/`).

---

## 1. Team Roles & Mapping to the 4 Mandatory Lecturer Questions

| Member | Core Slides | `[Appendix / Q&A]` | Role during 6.0-min Live Demo |
|---|---|---|---|
| **TV1** — Coordinator & Architecture | **1, 3, 6, 7** (2m10s) | 2, 11 | Drives the projected **3D Digital Twin** (MacBook), hovers 40-room tooltips, clicks 3D room to target Operator |
| **TV2** — Features & Command | **4, 5** (1m25s) | 9 | Operates desktop JavaFX `OperatorApp` on **Windows Laptop** (`WARNING` SOP, `Escalate`, `UPDATE`, `ALL-CLEAR`, Admin Enroll/Toggle) |
| **TV3** — Client & ESP32 Hardware | *(scene handoff)* | 12 | Shows real **ESP32-S3** LEDs/buzzer/green `ALL_CLEAR` TFT; triggers physical ACK/SOS & operates `ClientApp` (`F05-B — Business Office`) |
| **TV4** — Strengths, Evaluation & Evidence | **13, 14, 15, 16, 17** (2m25s) | 8, 10 | Leads Scene 3 (Retry/SYNC, Java Fleet 20, Fast channel) & Scene 4 (`./run rmi`, `/cap/active`, `/metrics`), presents **579 tests** & E1–E5 |

**Direct mapping to the 4 lecturer questions:**
1. **What is the project's model?** → **Slide 3** (*TV1 — 4-plane Client–Server Modular Monolith, 100% Java end-to-end over a single pinned TLS EBSP/2.0 `:9443` channel*).
2. **What are the core & advanced practical features?** → **Slide 4** (*TV2 — 6/6 assignment requirements*), **Slide 5** (*TV2 — 4 daily-to-emergency priority tiers, 9 bilingual SOP templates, 40 real room labels, closed-loop 2-way `SOS → Escalate → Roll-Call → Update → All-Clear`, durable SOS across server restarts*), plus Appendix **Slides 11–12** (*4 interfaces + real ESP32-S3*).
3. **What are the key advantages?** → **Slide 13** (*TV4 — 3-column comparison: Basic Socket/UDP App · Cloud Push / MQTT Broker · AEGIS-EBS*).
4. **Self-assessment of completeness (70% Networking · 30% Quality/UX/Real-world)?** → **Slide 14** (*TV4 — 70% CMP180 Lessons 1–9*), **Slide 15** (*TV4 — 30%: **579/579 tests**, E1 `CRITICAL` 176.5 ms vs `INFO` 10.9 s, E2 150 clients p95 0.50 s, E5 SYNC 0.27 s, ESP32 TLS 325 ms*), **Slide 16** (*TV4 — Honest limitations & future work*).

---

## 2. Unified 12.0-Minute Schedule (5.5m Slides + 6.0m Demo + 0.5m Conclusion)

| Order | Time Window | Slide / Segment | Duration | Speaker | Tag / Role |
|---|---|---|---:|---|---|
| 1 | 00:00 – 00:20 | **Slide 1:** Title cover + 15s opening scenario (Floor 5 power outage & smoke) | 20s | **TV1** | Core (1/10) |
| 2 | 00:20 – 01:00 | **Slide 3:** Project Model: 4-Plane Client–Server (100% Java) | 40s | **TV1** | **Question 1** (2/10) |
| 3 | 01:00 – 01:35 | **Slide 4:** Core Features: Meeting 6/6 Assignment Requirements | 35s | **TV2** | **Question 2A** (3/10) |
| 4 | 01:35 – 02:25 | **Slide 5:** Advanced Features & Real-World Utility (4 tiers + SOS → All-Clear) | 50s | **TV2** | **Question 2B** (4/10) |
| 5 | 02:25 – 03:00 | **Slide 6:** Self-Built Protocol EBSP/2.0 (37 message types) | 35s | **TV1** | **70% Net** (5/10) |
| 6 | 03:00 – 03:35 | **Slide 7:** Alert Lifecycle & Two-Layer ACK (E1 `176.5 ms`) | 35s | **TV1** | **70% Net** (6/10) |
| 7 | 03:35 – 04:10 | **Slide 13:** Key Advantages of AEGIS-EBS (3-column comparison) | 35s | **TV4** | **Question 3** (7/10) |
| 8 | 04:10 – 04:40 | **Slide 14:** 70% Networking Fundamentals (CMP180 Lessons 1–9) | 30s | **TV4** | **Question 4A** (8/10) |
| 9 | 04:40 – 05:10 | **Slide 15:** 30% Quality & Measured Evidence (**579 tests** · E1–E5 · ESP32) | 30s | **TV4** | **Question 4B** (9/10) |
| 10 | 05:10 – 05:30 | **Slide 16:** Honest Limitations & Future Work | 20s | **TV4** | **Question 4C** (10/10) |
| — | **05:30 – 09:00** | **Live Demo Scene 1+2:** `WARNING` Roll-Call `2/2` → ESP32 `SOS` → `Escalate` `CRITICAL` → 3D flash & room click → `UPDATE` rev 2 → `ALL-CLEAR` | **3.5m** | **TV1, TV2, TV3** | **Live Demo** |
| — | **09:00 – 10:30** | **Live Demo Scene 3:** Close `ClientApp` / Java Fleet 20 + Retry `3s/6s/12s` → `FAILED` → Reconnect `SYNC` + E1/E2/E5 & `en0` Multicast | **1.5m** | **TV4, TV3** | **Live Demo** |
| — | **10:30 – 11:30** | **Live Demo Scene 4:** `floor7` `FORBIDDEN` · Admin 1-time Enroll + disable user (`closeUser()` 3.5 ms) · `./run rmi` · `/cap/active` & `/metrics` | **1.0m** | **TV2, TV4** | **Live Demo** |
| 11 | **11:30 – 12:00** | **Slide 17:** 3-Pillar Conclusion & Invite Committee Q&A | 30s | **TV4** | **Conclusion** |

### `[Appendix / Q&A]` & `[Demo Backup]` Slides (Jump on Demand)

| # | Slide | Label | Owner | Trigger |
|---|---|---|---|---|
| 2 | Real-World Problem: Sending Text Is Not Enough | `[Appendix / Q&A]` | **TV1** | Deep motivation & 4 gaps in plain broadcast |
| 8 | Idempotent Retry & Crash Recovery (E3/E5 + Durable SOS) | `[Appendix / Q&A]` | **TV4** | `3s/6s/12s` backoff, `kill -9` recovery, 30-min SOS reload, `SYNC` 0.27 s |
| 9 | Scoped RBAC, Device Admin & Defense-in-Depth Security | `[Appendix / Q&A]` | **TV2** | RBAC isolation, `closeUser()` 3.5 ms, JEP 290 RMI, WS/bridge hardening |
| 10 | UDP Discovery & Scoped Multicast (Lessons 7–8) | `[Appendix / Q&A]` | **TV4** | Real `en0` benchmark (−87.5% writes / −97.8% bytes) & scoped Ed25519 hints |
| 11 | 4-Interface Role Ecosystem (3D Digital Twin & Command v2) | `[Appendix / Q&A]` | **TV1** | 3D Twin flash/HUD/5-state legend/100% VI-EN, JavaFX apps |
| 12 | Real Hardware: Zone Beacon on ESP32-S3 | `[Appendix / Q&A]` | **TV3** | RAM 17.9%, Flash 20.7%, TLS 325 ms, offline LAN UTC sync, `H01–H09, H11–H12` |
| 18 | 2-Machine + ESP32-S3 Live Demo Cheat Sheet | `[Demo Backup]` | **TV1–TV4** | Live commands & 15s Wi-Fi fallback |

---

## 3. Slide-by-Slide Content (1:1 Aligned with `SLIDES.pptx`)

### Slide 1 — Cover *(Core 1/10 · TV1 · 00:00–00:20)*
- **Title:** AEGIS — Emergency Broadcast System · Emergency notification & safety command system for office buildings.
- **Team AEGIS-EBS (SE 2023–2027):** Nguyen Ngoc Tinh (2380614851 · TV1) · Bui Thanh Long An (2380600103 · TV2) · Nguyen Hoang Tung (2380602485 · TV3) · Vo Thanh Dong (2380600518 · TV4) · Advisor: Nguyen Van Can (ThS.) · 2025–2026.
- **Mandatory disclaimer:** `SIMULATION / TRAINING — does not replace certified fire-alarm systems`.

### Slide 2 `[Appendix / Q&A]` — Real-World Problem *(TV1)*
- 4 practical gaps in plain broadcast: (1) exact building/floor/room targeting across 40 rooms with immutable snapshot; (2) separating machine persistence (`ACK_RECEIVED`) from human action (`ACK_USER`) + Safety Roll-Call; (3) surviving drops/disconnects/restarts without duplicates or resurrecting cancelled alerts; (4) strict floor RBAC + two-way SOS reporting.

### Slide 3 — Project Model: 4-Plane Client–Server *(Core 2/10 · Question 1 · TV1 · 00:20–01:00)*
- **100% Java end-to-end Modular Monolith** across 4 planes:
  - **1. Command Plane:** JavaFX `OperatorApp` (Laptop 2 via TLS `:9443`, `--host auto`) + Web 3D Digital Twin & Command Center v2 (`:5173`, click 3D room to target) via built-in Java **`WebBridgeServer` (`127.0.0.1:9445`)** (heartbeat keeps Admin alive, auth `/api/fleet/*`, `adminSessions <= 32`, `POST /api/admin/logout`, HMAC-checked Roll-Call session reuse; no Python bridge at runtime).
  - **2. Delivery Plane:** JavaFX `ClientApp` (dark Hero Card + SOS) · `JavaFleetManager` / Simulator (20–150+ virtual-thread devices) · real **ESP32-S3 Zone Beacon** (100% LAN offline).
  - **3. Core & Persistence Plane:** `AegisServer` (Java 24 Virtual Threads · `TlsGateway :9443` · `AuthRateLimiter` + `ScopedRBAC` · `PriorityScheduler` + `FanoutEngine` · `AdminService` + `closeUser()` 3.5 ms) + **SQLite WAL (26 tables)** (transactional outbox + append-only audit + durable 30-min SOS reload).
  - **4. Discovery & Observability Plane:** UDP Discovery `:9999` · Scoped Multicast `239.10.10.10:9998` (Ed25519 `floorNumber`/`zoneCode`) · WS Status `:9444` (bounded headers & RFC 6455 control frames) · RMI `:9446` (loopback, JEP 290 server+client filter) · HTTP `:9447` (OASIS CAP 1.2 XSD + Prometheus `/metrics`).

### Slide 4 — Core Features: 6/6 Assignment Requirements *(Core 3/10 · Question 2A · TV2 · 01:00–01:35)*
- 6-row mapping: (1) Multi-client TLS `:9443` fanout across 40 room labels; (2) 4 priority levels + starvation-free `PriorityScheduler` (E1: `CRITICAL` 176.5 ms vs 10,000 `INFO` 10.9 s); (3) Two-layer ACK (`ACK_RECEIVED` ≠ `ACK_USER`) + Live Roll-Call (`2/2` clean); (4) Idempotent backoff `3s/6s/12s + jitter` (4 attempts → `FAILED`) + Reconnect `SYNC` + Crash recovery; (5) Append-only `audit_events` + `./run rmi` + CAP 1.2 & Prometheus; (6) 5-role server-enforced RBAC + 1-time Argon2id Device Enrollment + `closeUser()`/`closeDevice()` closing TLS sockets in **3.5 ms**.

### Slide 5 — Advanced Features & Practical Application *(Core 4/10 · Question 2B · TV2 · 01:35–02:25)*
- **4 daily-to-emergency tiers (9 bilingual SOP templates matching `ServerStore.java`):** `CRITICAL` (`FIRE_EVAC`), `EMERGENCY` (`HAZMAT_LEAK`, `SECURITY_LOCKDOWN`, `MEDICAL_HELP`), `WARNING` (`POWER_OUTAGE`, `NET_OUTAGE`, `WATER_LEAK`), `INFO`/`ALL_CLEAR` (`PLANNED_MAINT`, `ALL_CLEAR` 10-min green screen + CAP `AllClear`).
- **Closed-loop 2-way workflow:** (1) `DEVICE_SOS` from ESP32 (3s hold) or `ClientApp` (location from TLS session; durable across server restarts for 30 min via `audit_events`); (2) 1-click Escalate (anti-false-alarm); (3) Live Safety Roll-Call; (4) `ALERT_UPDATE` rev 2; (5) 1-click `ALL-CLEAR` (compound `CANCEL` tombstone + `INFO/ALL_CLEAR` 10 min, ADR 0002).

### Slide 6 — Self-Built Protocol EBSP/2.0 *(Core 5/10 · 70% Net · TV1 · 02:25–03:00)*
- `4-byte uint32 BE length` + `1..65,536 B strict UTF-8 JSON` (reject oversize before allocation; `DataInputStream.readFully()` handles 1-byte fragmentation and coalescing; 57 protocol tests).
- Envelope `{version: 2, type, messageId, correlationId, sentAt, payload}` covering **37 backward-compatible message types** across 5 categories (Handshake/Auth 7, Operator Commands 9, Delivery & SOS 10, Admin 6, Observation 5).

### Slide 7 — Alert Lifecycle & Two-Layer ACK *(Core 6/10 · 70% Net · TV1 · 03:00–03:35)*
- 6-step flow: TLS login → DB-backed RBAC → `BEGIN IMMEDIATE` SQLite WAL outbox → Priority fanout (burst ≤ 8, queue 256) → `ACK_RECEIVED` (durable local SQLite/LittleFS commit) → `ACK_USER` (human press, Live Roll-Call).
- **3 anchor numbers (measured 2026-12-23, `cdc4c40107b1`, 100 devices):** **`176.5 ms`** (E1 `CRITICAL` median vs 10.9 s `INFO`), **`2-layer ACK`**, **`0.27 s`** (E5 `SYNC` 1,000 historical alerts).

### Slide 8 `[Appendix / Q&A]` — Idempotent Retry & Crash Recovery *(TV4)*
- Attempt timeline `0s → +3s → +6s → +12s → FAILED` with jitter; stable `deliveryId` + `DedupIndex` + monotonic SQL rank guard + `AND state='ACTIVE'` update/cancel guard + O(k) `resumeDevice` immediate retry push; `RecoveryScanner` survives `kill -9` (E3) and `StatusFeedService.init()` reloads `DEVICE_SOS` reports from `audit_events` within 30 min across restarts.

### Slide 9 `[Appendix / Q&A]` — Scoped RBAC, Device Admin & Security *(TV2)*
- Access control table: `floor7` Floor 7 OK vs Floor 5 `FORBIDDEN`, strict building-wide (`floorId == null`) vs floor-only isolation in `RbacService`, `employee` `FORBIDDEN`, >10 bad logins `RATE_LIMITED` before Argon2id, `ADMIN_*_TOGGLE` closes open TLS sockets in **3.5 ms**.
- 4 security layers: Leaf-cert TLS pinning (production `discoverUntrusted()` + truststore pin; lab `discoverTrusted()` adds hostname/SAN + `CN==serverId` + TLS nonce echo) · 1-time Argon2id Enrollment + hash scrubbing + `adminSessions <= 32` + `/api/admin/logout` · Scoped Ed25519 multicast · RMI JEP 290 server+client filter + bounded WS upgrade headers (64 lines / 16 KiB) & RFC 6455 control frames (`<= 125 B`).

### Slide 10 `[Appendix / Q&A]` — UDP Discovery & Scoped Multicast *(TV4)*
- Real `en0` benchmark (`docs/evidence/benchmark/fanout-report.json`, 2026-12-24, 8 sub × 200 msg × 512 B): **1,600 → 200 writes (−87.5%)**, **823.9 KB → 17.9 KB (−97.8%)**, 1,600/1,600 delivered (25 ms vs 36 ms wall).
- Scoped Ed25519 `ALERT_HINT` (`floorNumber`/`zoneCode`) filters out-of-scope hints before `SYNC_REQUEST`; UDP `:9999` discovery (`--host auto`) + ESP32 `AEGIS_FALLBACK_HOST`.

### Slide 11 `[Appendix / Q&A]` — 4-Interface Role Ecosystem *(TV1)*
- Live 3D Digital Twin (`twin-enlarged-live.png`, 10 floors × 4 zones, 241k triangles, **43/43 dashboard tests PASS**, Vite 8.3.8): active-alert red flash + beacon, 40-room tooltips, click-to-target, independent HUD `aria-pressed` toggles, unified 5-state Legend with `INFO #38bdf8`, 100% VI/EN localization, `OperatorApp` (`"— Toàn tầng —"`), `ClientApp` (priority popup & Hero Card sync), ESP32-S3.

### Slide 12 `[Appendix / Q&A]` — Real Hardware: ESP32-S3 Zone Beacon *(TV3)*
- C++ EBSP/2.0 client (RAM **17.9%** `58,556 B`, Flash **20.7%** `1,358,187 B`): UDP `:9999` discovery + `AEGIS_FALLBACK_HOST`, pinned TLS handshake **325 ms** (never `setInsecure()`), **offline LAN UTC sync from `SERVER_HELLO.serverTime`**, durable LittleFS `/inbox.json`, TFT with `zoneLabel` + full evacuation guidance + green `ALL_CLEAR`, 3 LEDs, buzzer, ACK/SOS buttons. Verified **`H01–H09, H11–H12 (H10 not tested)`** (50/50 scoped Ed25519 multicast packets with IGMP snooping disabled).

### Slide 13 — Key Advantages *(Core 7/10 · Question 3 · TV4 · 03:35–04:10)*
- 3-column comparison (*Basic Socket/UDP App* vs *Cloud Push / MQTT Broker* vs **AEGIS-EBS**) across: 70% networking mastery (EBSP/2.0, Lessons 1–9, RMI JEP 290), 100% offline LAN autonomy (PC + ESP32 UTC from `SERVER_HELLO`), two-layer ACK + Roll-Call, LAN defense-in-depth (TLS pin, scoped Ed25519, Argon2id, `closeUser` 3.5 ms, durable SOS), and 100% Java + 4 interfaces + ESP32 + CAP 1.2.

### Slide 14 — 70% Networking Fundamentals (Lessons 1–9) *(Core 8/10 · Question 4A · TV4 · 04:10–04:40)*
- Concise Lesson 1–9 table mapped directly to classes, tests, and demo commands (`docs/report/COURSE-MAP.md`), honestly noting Lesson 4 uses `InetAddress`/`NetworkInterface` (no `URL`/`URLConnection` on primary channel), Lesson 6 `AlertArchive` uses `ObjectInputFilter`, Lesson 8 uses scoped Ed25519 multicast, and Lesson 9 RMI uses JEP 290 `ObjectInputFilter` on both server and client.

### Slide 15 — 30% Quality & Measured Evidence *(Core 9/10 · Question 4B · TV4 · 04:40–05:10)*
- 4 headline KPIs: **`579`** automated tests, 0 failures (**511 Java / 76 XML · 43 Web · 25 Python**) · **`177 ms`** E1 `CRITICAL` median vs 10.9 s `INFO` · **`100%`** E2 `ACK_RECEIVED` at 100 & 150 clients (p95 0.50 s) · **`325 ms`** real ESP32-S3 TLS handshake (RAM 17.9%, Flash 20.7%).
- Supporting cards: E3/E5 (`kill -9` recovery, 30-min durable SOS reload, `SYNC` 1,000 alerts in 0.27 s), real `en0` multicast (−87.5% writes / −97.8% bytes), P2 server/WS/bridge hardening & `closeUser` 3.5 ms, Chaos C01–C05 + C06–C16, 100% VI/EN 3D Twin & OASIS CAP 1.2 + Prometheus.

### Slide 16 — Honest Limitations & Future Work *(Core 10/10 · Question 4C · TV4 · 05:10–05:30)*
- 4 honest limits: (1) Single-node server (crash recovery + durable SOS ≠ HA → active-passive + PostgreSQL); (2) Lab-level self-signed leaf-cert TLS pin (`discoverUntrusted()` without raw-socket LAN hostname check; shared seed fleet secret vs 1-time Argon2id Enroll → internal PKI/mTLS + Argon2id ≥19 MiB); (3) LAN-scoped multicast (TTL=1, IGMP-dependent; main load benchmarks single-host + real `en0` → multi-switch LAN benchmarks); (4) Hardware prototype (16-alert LittleFS cap, H10 untested, no OTA; `SIMULATION/TRAINING` only).

### Slide 17 — Conclusion & Q&A *(Conclusion · TV4 · 11:30–12:00)*
- Navy summary slide highlighting 70% Networking (Lessons 1–9), 30% Quality & Professionalism (100% Java, 4 interfaces, offline ESP32-S3, **579/579 tests PASS**, durable SOS & P2 hardening), and real-world 2-way utility (`SOS → Escalate → Roll-Call → Update → All-Clear`, CAP 1.2). CTA: *"We welcome the committee's questions."*

### Slide 18 `[Demo Backup]` — 2-Machine + ESP32-S3 Live Demo Commands *(TV1–TV4)*
- One-page runbook: MacBook `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run`, Windows `run.cmd operator-ui auto` & `run.cmd client DEV-A-F05-B-01 auto`, ESP32 COM power-on, Scene 1+2 (3.5m), Scene 3 (1.5m), Scene 4 (1.0m), and 15s localhost fallback (`./run operator-ui 127.0.0.1` & `./run client DEV-A-F05-A-01 127.0.0.1`).

---

## 4. Expected Q&A (Post-Presentation)

Grounded in source code and `docs/en/DEFENSE-QA.md` / `docs/report/DEFENSE-QA.md`:
- **Q1 (TCP vs App ACK):** TCP ACK stops at the OS receive buffer; `ACK_RECEIVED` proves durable local commit (`SQLite WAL` / `LittleFS`); `ACK_USER` proves human acknowledgement.
- **Q2 (Why not MQTT/Firebase?):** 70% CMP180 requires hand-built socket protocol; moreover AEGIS runs **100% LAN offline** for both PC and ESP32-S3 (UTC from `SERVER_HELLO.serverTime`) when Internet fails.
- **Q3 (Exactly-once?):** No — bounded at-least-once (4 attempts, `3s/6s/12s + jitter` → `FAILED`) + dedup/tombstones → effectively-once UI display.
- **Q4 (Multicast hint & SYNC storm):** Untrusted UDP advisory signed with Ed25519 over `floorNumber`/`zoneCode` (30 s window); clients drop out-of-scope/forged hints before `SYNC_REQUEST`.
- **Q5 (Server restart & SOS):** `RecoveryScanner` replays committed deliveries AND `StatusFeedService.init()` reloads `DEVICE_SOS` reports persisted in `audit_events` within a 30-minute window (unchanged 26-table schema); still single-node / no HA.
- **Q6 (LAN TLS pinning vs lab `discoverTrusted()`):** Production LAN clients use `discoverUntrusted()` + single leaf-cert pinning in truststore (blocks rogue servers lacking private key while supporting dynamic LAN IPs); `aegis-network-lab`'s `DiscoveryClient.discoverTrusted()` adds strict hostname/SAN + `CN==serverId` + TLS nonce echo verification.
- **Q7 (Immediate lockout & RMI safety):** `ADMIN_USER_TOGGLE(false)` calls `SessionRegistry.closeUser()` closing open TLS sockets in **3.5 ms**; `EbsStatsServer` binds `127.0.0.1:9446` with JEP 290 `ObjectInputFilter` on both server and client.
