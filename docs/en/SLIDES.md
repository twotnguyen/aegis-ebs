Language: English | Vietnamese original: docs/report/SLIDES.md

# AEGIS-EBS — Defense Slide Outline (12 Minutes · 10 Core Slides + 6 Q&A Appendices)

**Course:** CMP180 — Computer Network Programming (HUTECH) · **Project:** AEGIS Emergency Broadcast System — **Tier-2 (2A + Hybrid)**  
**Advisor:** Nguyen Van Can (ThS.) · **Team:** AEGIS-EBS (4 members: TV1–TV4)  
**Grading structure:** Computer Networking Fundamentals **70%** (Lessons 1–9) · Completeness, Professionalism & Practical Application **30%**  
**Unified 12.0-minute defense script (1:1 aligned with `SLIDES.pptx`, `docs/report/SLIDES.md`, `docs/report/PRESENTATION-BRIEF.md`, and `docs/guides/MASTER-GUIDE-AND-DEMO.md`):**
- **5.5 min Slides (00:00–05:30):** **10 core slides** (`1, 3, 4, 5, 6, 7, 13, 14, 15, 16`).
- **6.0 min Live 2-Machine + ESP32-S3 + Tier-2 HA Demo (05:30–11:30):** Scene 1+2 combined (**3.5m**) · Scene 3 (**1.5m**) · Scene 4 (**1.0m**).
- **0.5 min Conclusion (11:30–12:00):** **Slide 17** → Invite committee Q&A.
- **Appendix / Q&A (outside the 12-minute core, jump directly during Q&A):** Slides **`2, 8, 9, 10, 11, 12`** (`[Appendix / Q&A]`) and **Slide 18** (`[Demo Backup]`).

**Verified Tier-2 evidence (Current `main` — `695 / 695` automated tests PASS, 0 fail, 0 error, 0 skip):** **`609` Java** (`protocol` 57 · `core` 76 · `persistence` 81 incl. `5/5` native PG 18.3 · `network-lab` 67 · `server` 199 incl. `2/2` native PG 18.3 w/ `pg_try_advisory_lock` + `5/5` HA epoch/failover · `client` 109 · `simulator` 20) + **`61` Dashboard** (Vite 8.3.8 build OK, 7 tabs, `0` console errors / `0` Three.js warnings) + **`25` Python** (`14 task2 + 11 admin-bridge`) + real **ESP32-S3** firmware (`pio run` 0 errors, RAM **17.9%** `58,572 B`, Flash **20.7%** `1,358,911 B`, **12/12 hardware checks H01–H12 + `3.63 s` physical HA `kill -9` failover PASS** in `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`). *(Baseline log note: `docs/evidence/verify/verify-2026-12-25.log` records the `663/663` Tier-2 baseline of `586` Java across `83` surefire XMLs + `52` Dashboard + `25` Python before +32 regression tests in PR #23–#24 brought `main` to `695/695`.)*

> ⚠️ **SIMULATION / TRAINING ONLY.** Every slide and demo carries the simulation label; it does not replace certified fire-alarm or evacuation systems. Every figure comes from a real verified run with runId, commit SHA, machine spec, and timestamp (`docs/evidence/`).

---

## 1. Team Roles & Mapping to the 4 Mandatory Lecturer Questions

| Member | Core Slides | `[Appendix / Q&A]` | Role during 6.0-min Live Demo |
|---|---|---|---|
| **TV1** — Coordinator & Architecture | **1, 3, 6, 7** (2m10s) | 2, 11 | Drives the projected **3D Digital Twin (Eco GPU)** on MacBook, hovers 40-room tooltips, clicks 3D room to target Operator, explains Tier-2 (2A + Hybrid) |
| **TV2** — Features & Command | **4, 5** (1m25s) | 9 | Operates desktop JavaFX `OperatorApp` on **Windows Laptop** (`WARNING` SOP, `Escalate`, `UPDATE`, `ALL-CLEAR`, Admin Enroll/Toggle, Audit Verify) |
| **TV3** — Client & ESP32 Hardware | *(scene handoff)* | 12 | Shows real **ESP32-S3** (pins `aegis-ca.crt`, **12/12 H01–H12 + `3.63 s` HA**) LEDs/buzzer/green `ALL_CLEAR` TFT; triggers physical ACK/SOS & operates `ClientApp` (`F05-B — Business Office`) |
| **TV4** — Strengths, Evaluation & Evidence | **13, 14, 15, 16, 17** (2m25s) | 8, 10 | Leads Scene 3 (Retry/SYNC, Java Fleet 20, Fast channel) & Scene 4 (`./run verify-audit`, `./run rmi`, `./run archive`, `/cap/{id}.xml` XML-DSig, `/metrics`), presents **`695/695` tests** (`663` baseline + 32 PR #23–#24), `500/500 ACK`, HA `1.99 s`/`3.63 s`/`9.998 s`, PG 18.3 & honest Lesson 8 |

**Direct mapping to the 4 lecturer questions:**
1. **What is the project's model?** → **Slide 3** (*TV1 — Tier-2 (2A + Hybrid) 4-plane architecture: zero-Docker Edge SQLite WAL + Active-Standby HA `:9448` [monotonic `haEpoch` + PG `pg_try_advisory_lock`] + optional Enterprise PostgreSQL 18.3 HikariCP across 9 ports*).
2. **What are the core & advanced practical features?** → **Slide 4** (*TV2 — 6/6 assignment requirements backed by `695/695 PASS` & `500/500 ACK`*), **Slide 5** (*TV2 — 4 daily-to-emergency priority tiers, 9 VI+EN SOPs, closed-loop 2-way `SOS → Escalate → Roll-Call → UPDATE rev 2 → ALL-CLEAR` signed with CAP 1.2 XML-DSig*), plus Appendix **Slides 11–12** (*4 Eco GPU interfaces + real ESP32-S3 12/12 H01–H12 & `3.63 s` HA*).
3. **What are the key advantages?** → **Slide 13** (*TV4 — Honest 3-column comparison: Basic Socket/UDP App · Cloud Push / MQTT Broker · AEGIS-EBS Tier-2 2A+Hybrid*).
4. **Self-assessment of completeness (70% Networking · 30% Quality/UX/Real-world)?** → **Slide 14** (*TV4 — 70% CMP180 Lessons 1–9 w/ TLS RMI `:9446`, TLS AlertArchive `:9449`, HA `:9448`, `discoverTrusted()`, honest Lesson 8*), **Slide 15** (*TV4 — 30%: **`695/695` tests**, `500/500 ACK`, HA `1.99 s`/`2.39 s` mTLS/ESP32 `3.63 s`/Mac→Win `9.998 s`, `12/12 HW` ESP32-S3, `7/7` native PG 18.3*), **Slide 16** (*TV4 — 4 honest remaining limitations after Tier-2 & future work*).

---

## 2. Unified 12.0-Minute Schedule (5.5m Slides + 6.0m Demo + 0.5m Conclusion)

| Order | Time Window | Slide / Segment | Duration | Speaker | Tag / Role |
|---|---|---|---:|---|---|
| 1 | 00:00 – 00:20 | **Slide 1:** Tier-2 Cover (`695/695 PASS · HA 1.99 s · 12/12 ESP32`) + 15s opening scenario | 20s | **TV1** | Core (1/10) |
| 2 | 00:20 – 01:00 | **Slide 3:** Tier-2 (2A + Hybrid) Model: 4 Planes, HA `:9448` & Edge/Enterprise DB | 40s | **TV1** | **Question 1** (2/10) |
| 3 | 01:00 – 01:35 | **Slide 4:** Core Features: Meeting 6/6 Assignment Requirements (`695/695`, `500/500 ACK`) | 35s | **TV2** | **Question 2A** (3/10) |
| 4 | 01:35 – 02:25 | **Slide 5:** Advanced Features & Real-World Utility (4 tiers / 9 SOPs + SOS → All-Clear XML-DSig) | 50s | **TV2** | **Question 2B** (4/10) |
| 5 | 02:25 – 03:00 | **Slide 6:** Self-Built Protocol EBSP/2.0 (37 message types + `SERVER_HELLO` nonce/serverId) | 35s | **TV1** | **70% Net** (5/10) |
| 6 | 03:00 – 03:35 | **Slide 7:** 6-Step Alert Flow, Sharded Fanout & 2-Tier ACK (`500/500`, E1 `176.5 ms`, HA `1.99 s`) | 35s | **TV1** | **70% Net** (6/10) |
| 7 | 03:35 – 04:10 | **Slide 13:** Key Advantages of AEGIS-EBS Tier-2 (honest 3-column comparison) | 35s | **TV4** | **Question 3** (7/10) |
| 8 | 04:10 – 04:40 | **Slide 14:** 70% Networking Fundamentals (Lessons 1–9 · 9 ports · JEP 290 · HA · Lesson 8) | 30s | **TV4** | **Question 4A** (8/10) |
| 9 | 04:40 – 05:10 | **Slide 15:** 30% Quality & Measured Evidence (**`695` tests** · `500/500` · HA `1.99 s`/`3.63 s` · `12/12 HW`) | 30s | **TV4** | **Question 4B** (9/10) |
| 10 | 05:10 – 05:30 | **Slide 16:** Honest Remaining Limitations (after Tier-2) & Future Work | 20s | **TV4** | **Question 4C** (10/10) |
| — | **05:30 – 09:00** | **Live Demo Scene 1+2:** `WARNING` Roll-Call `2/2` → ESP32 `SOS` → `Escalate` `CRITICAL` → 3D Eco GPU flash & room click → `UPDATE` rev 2 → `ALL-CLEAR` | **3.5m** | **TV1, TV2, TV3** | **Live Demo** |
| — | **09:00 – 10:30** | **Live Demo Scene 3:** Close `ClientApp` / Java Fleet 20 + Retry `3s/6s/12s` → `FAILED` → Reconnect `SYNC` + `500/500 ACK`, E1/E5 & Lesson 8 | **1.5m** | **TV4, TV3** | **Live Demo** |
| — | **10:30 – 11:30** | **Live Demo Scene 4:** `floor7` `FORBIDDEN` · Admin Search/Enroll/Disable (`3.5 ms`)/Logout + Audit Verify UI · `./run verify-audit` · `./run rmi` · `./run archive` · `/cap/{id}.xml` (XML-DSig) | **1.0m** | **TV2, TV4** | **Live Demo** |
| 11 | **11:30 – 12:00** | **Slide 17:** 3-Pillar Conclusion (70% Net + 30% Tier-2 + Real-World) & Invite Q&A | 30s | **TV4** | **Conclusion** |

### `[Appendix / Q&A]` & `[Demo Backup]` Slides (Jump on Demand)

| # | Slide | Label | Owner | Trigger |
|---|---|---|---|---|
| 2 | Real-World Problem: Sending Text Is Not Enough | `[Appendix / Q&A]` | **TV1** | 4 practical pillars: 40-zone targeting, 2-tier ACK + Roll-Call, Active-Standby HA `1.99 s`/`3.63 s`, Internal CA/mTLS/Audit Chain/XML-DSig |
| 8 | Idempotent Retry, Crash Recovery & Active-Standby HA | `[Appendix / Q&A]` | **TV4** | `3s/6s/12s` backoff, HA `:9448`, monotonic `haEpoch` + anti-split-brain, PG 18.3 `pg_try_advisory_lock` (`7/7`), `1.99 s`/`2.39 s`/`3.63 s` failover |
| 9 | Tier-2 Defense-in-Depth: Internal PKI, mTLS, Audit Chain & XML-DSig | `[Appendix / Q&A]` | **TV2** | Internal Root CA + mTLS, Argon2id `19 MiB`, Operator `8h` TTL + RAM Bearer, SHA-256 Chain `004`, CAP XML-DSig, TLS RMI `:9446` + Archive `:9449` + WSS `:9444` |
| 10 | Honest Lesson 8 E2E Multicast + TLS SYNC Pull Trade-offs | `[Appendix / Q&A]` | **TV4** | Apples-to-apples `TCP_SCOPED_FANOUT` (`102.8 KB`) vs `Scoped 10% E2E` (`163.9 KB`, −84.8% frames / −85.5% B vs `Full 100%`, +150.0% / +59.5% vs `TCP_SCOPED`) vs `TCP_FANOUT` vs `Full 100%` |
| 11 | 4-Interface Ecosystem & Eco GPU 3D Digital Twin | `[Appendix / Q&A]` | **TV1** | **7 tabs**, Eco GPU (`0/2/10/30` vs `60` FPS, `DPR <= 1.5`), **Night Sky Dome**, **`61/61`** dashboard tests (`0` console errors / `0` Three.js warnings), Admin search/floor/logout/Audit Verify UI, HA/DB/mTLS badges |
| 12 | Real Hardware: ESP32-S3 Zone Beacon | `[Appendix / Q&A]` | **TV3** | RAM `17.9%` (`58,572 B`), Flash `20.7%` (`1,358,911 B`), pins `aegis-ca.crt`, strict `SERVER_HELLO` nonce/serverId, **12/12 H01–H12 PASS** + **`3.63 s` physical HA failover PASS** |
| 18 | Backup Demo Cheat Sheet: 2-Machine + ESP32 + Tier-2 HA | `[Demo Backup]` | **TV1–TV4** | Exact live commands for 2-machine + ESP32 + Tier-2 HA + `./run verify-audit` + `./run rmi` + `./run archive` |

---

## 3. Slide-by-Slide Content (1:1 Aligned with the 18 Slides of `SLIDES.pptx`)

### Slide 1 — Cover *(Core 1/10 · TV1 · 00:00–00:20)*
- **Title:** AEGIS — Emergency Broadcast System · Emergency notification & safety command system for office buildings (**Tier-2: 2A + Hybrid**).
- **Headline badge:** **`695/695 PASS · HA 1.99 s · 12/12 ESP32`**.
- **Team AEGIS-EBS (SE 2023–2027):** Nguyen Ngoc Tinh (2380614851 · TV1) · Bui Thanh Long An (2380600103 · TV2) · Nguyen Hoang Tung (2380602485 · TV3) · Vo Thanh Dong (2380600518 · TV4) · Advisor: Nguyen Van Can (ThS.) · 2025–2026.
- **12.0-min schedule:** 10 core slides (**5.5m**) · Live demo (**6.0m**) · Close Slide 17 (**0.5m**).
- **Mandatory disclaimer:** `SIMULATION / TRAINING — does not replace certified fire-alarm systems`.

### Slide 2 `[Appendix / Q&A]` — Real-World Problem *(TV1)*
- **4 real-world pillars:** (1) exact building/floor/room targeting across 40 zones with immutable target snapshot; (2) 2-tier ACK separating durable persistence (`ACK_RECEIVED`) from human action (`ACK_USER`) + Live Safety Roll-Call; (3) Active-Standby HA failover (`1.99 s` process / `3.63 s` physical ESP32-S3) + bounded retry so node crashes lose zero alerts; (4) Internal Root CA + mTLS, scoped RBAC, SHA-256 Audit Hash-Chain, and CAP 1.2 XML-DSig.

### Slide 3 — Tier-2 (2A + Hybrid) Model: 4 Planes & HA *(Core 2/10 · Question 1 · TV1 · 00:20–01:00)*
- **4-plane Modular Monolith — Zero-Docker Edge default + Enterprise Hybrid:**
  - **1. Command Plane:** JavaFX `OperatorApp` (Laptop 2 via TLS/mTLS `:9443`, `HTTPS` SAN + `discoverTrusted()`) + Web 3D Digital Twin & Command v2 (`:5173`, Eco GPU Mode, Audit Verify UI, click-to-target) via built-in Java **`WebBridgeServer` (`127.0.0.1:9445`)** using RAM-only Operator/Admin Bearer (`zero localStorage`).
  - **2. Delivery Plane:** JavaFX `ClientApp` (`HTTPS` SAN, mTLS, HA auto-failover reconnect, SOS) · `JavaFleetManager` / Simulator (**500/500 ACK**, 0 retry, Chaos seed) · real **ESP32-S3 Zone Beacon** (pins `certs/aegis-ca.crt`, LAN offline, `3.63 s` HA rediscovery).
  - **3. Core, HA & Hybrid Persistence Plane:** `AegisServer` Java 24 (Virtual Threads · Sharded `FanoutEngine` 4 workers · **Active-Standby HA TLS `:9448`** with monotonic `haEpoch` + PostgreSQL `pg_try_advisory_lock` fencing · OWASP Argon2id `19 MiB` · Operator `8h` TTL · SHA-256 Audit Chain · CAP 1.2 XML-DSig · `RecoveryScanner` + `closeUser 3.5 ms`) over **exact 26-table parity (`001..004 == db/pg/001..004`)**: **Edge SQLite WAL** (default zero-Docker) or **Enterprise PostgreSQL 18.3 + HikariCP** (`--db-type postgres`).
  - **4. Discovery & Observability Plane (9 ports total):** UDP Discovery `:9999` (`discoverTrusted()`) · Scoped Multicast `239.10.10.10:9998` (Ed25519) · WS/WSS Status `:9444` (`--ws-tls`) · TLS RMI `:9446` (`rmi+tls://`, JEP 290 server/registry/client + mTLS/`--rmi-token`) · HTTP `:9447` (CAP 1.2 XML-DSig, Prometheus `/metrics`, `/healthz`) · TLS `AlertArchive :9449` (Lesson 6, JEP 290 + loopback mTLS).

### Slide 4 — Core Features: Meeting 6/6 Assignment Requirements *(Core 3/10 · Question 2A · TV2 · 01:00–01:35)*
- 6/6 requirements table (**`695/695 PASS`**): (1) Multi-client Sharded `FanoutEngine` (4 workers by `deviceId`) over TLS `:9443` across 40 rooms → **500/500 ACK** (0 retry, publish `32.79 ms`); (2) 4 priority levels + anti-starvation `PriorityScheduler` (`burst <= 8`) → E1 `CRITICAL` **`176.5 ms`** vs 10,000 `INFO` (`10.9 s`); (3) 2-tier ACK (`ACK_RECEIVED` ≠ `ACK_USER`) + Live Roll-Call (`2/2` clean); (4) Exponential retry `3s/6s/12s + jitter` + `SYNC` (`0.27 s`) + Active-Standby HA `:9448` (**`1.99 s`** / **`2.39 s`** mTLS / **`3.63 s`** ESP32 / **`9.998 s`** Mac→Win); (5) Append-only `audit_events` + **SHA-256 Audit Hash-Chain** (`004`, `./run verify-audit`) + **CAP 1.2 XML-DSig** + TLS RMI/Archive; (6) Internal Root CA / mTLS + 5-role server RBAC + **OWASP Argon2id `19 MiB`** + **Operator `8h` TTL** + 1-time Enroll & `closeUser` (`3.5 ms`).

### Slide 5 — Advanced Features & Practical Application *(Core 4/10 · Question 2B · TV2 · 01:35–02:25)*
- **4 daily-to-emergency priority tiers (9 VI+EN SOP templates matching `ServerStore.java`):** `CRITICAL` (`FIRE_EVAC`), `EMERGENCY` (`HAZMAT_LEAK`, `SECURITY_LOCKDOWN`, `MEDICAL_HELP` — live-verified on ESP32 in `232.4 ms`), `WARNING` (`POWER_OUTAGE`, `NET_OUTAGE`, `WATER_LEAK`), `INFO`/`ALL_CLEAR` (`PLANNED_MAINT`, 10-min green `ALL_CLEAR` signed with CAP 1.2 XML-DSig).
- **5-step closed-loop 2-way workflow:** (1) `DEVICE_SOS` from ESP32 (3s hold) or `ClientApp` (location from TLS session, durable 30 min across restarts); (2) 1-click Escalate (anti-false-alarm); (3) Live Safety Roll-Call; (4) `ALERT_UPDATE` rev 2; (5) 1-click `ALL-CLEAR` (compound `CANCEL` tombstone + 10-min `INFO/ALL_CLEAR`, ADR 0002, CAP 1.2 XML-DSig).

### Slide 6 — Self-Built Protocol EBSP/2.0 *(Core 5/10 · 70% Net · TV1 · 02:25–03:00)*
- `4-byte uint32 BE length` + `1..65,536 B strict UTF-8 JSON` (pre-allocation oversize rejection); `DataInputStream.readFully()` (Lesson 2) handles 1-byte fragmentation and coalescing (**57/57 protocol tests PASS**).
- Canonical envelope & anti-spoofing handshake: `SERVER_HELLO` `{serverId, nonce, serverTime}` strictly verified on both Java clients and ESP32-S3 (missing/`null` rejected).
- **37 backward-compatible message types** (`version == 2`): Handshake/Auth (7), Operator Commands (9), Delivery & SOS (10), Admin (6), Observation (5).

### Slide 7 — 6-Step Alert Flow, Sharded Fanout & 2-Tier ACK *(Core 6/10 · 70% Net · TV1 · 03:00–03:35)*
- 6 steps: `1. TLS/mTLS` (CA + `HTTPS` SAN + `SERVER_HELLO` nonce/serverId) → `2. ScopedRBAC` + Operator `8h` TTL → `3. Outbox + SHA-256 Audit Chain` (`BEGIN IMMEDIATE`) → `4. Sharded Fanout` (4 workers by `deviceId` + `PriorityScheduler` burst ≤ 8) → `5. ACK_RECEIVED` (durable local SQLite/LittleFS) → `6. ACK_USER` (human press, Roll-Call).
- **4 measured KPIs:** **`500/500 ACK`** (0 retry, publish `32.79 ms`, DB `p50=428.3 / p95=829.0 / p99=855.1 ms`, `1,003/1,003` valid audit chain) · **E1 `176.5 ms`** (`CRITICAL` vs 10,000 `INFO` `10.9 s`) · **HA `1.99 s` / `2.39 s` mTLS / `3.63 s` ESP32** · **E5 `0.27 s`** (`SYNC` 1,000 historical alerts).

### Slide 8 `[Appendix / Q&A]` — Idempotent Retry, Crash Recovery & Active-Standby HA *(TV4)*
- Attempt timeline `0s → +3s → +6s → +12s → FAILED` with jitter; stable `deliveryId` + atomic `recordAttemptAndMarkSent` + SQL rank guard + tombstone.
- **Active-Standby HA (`:9448`) anti-split-brain:** `HaReplicationServer` streams `VACUUM INTO` snapshots + SHA-256 + TLS heartbeats (`ReentrantLock`, max 8 peers, `AuthRateLimiter`); **persisted monotonic `haEpoch` (`1→2→3`)** in `HA_PROMOTED` payload & `HA_AUTH_OK`/`HA_HEARTBEAT`/`HA_SNAPSHOT` (exposed on `/healthz` & `/api/health`) rejects stale-epoch heartbeats/auth; `everAuthenticated` + `SSLException` promotion guards (`5/5` `HaActiveStandbyIntegrationTest` PASS).
- **Hybrid PostgreSQL 18.3 (`7/7` native PG 18.3 ITs PASS):** `--db-type postgres` (HikariCP, exact 26 tables) + dedicated keeper `Connection` holding **`pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))`** fencing out dual-active Primaries and partitioned Standbys (`5/5` persistence + `2/2` server native PG 18.3 ITs).
- **Live `kill -9` failover:** **`1.99 s`** standard (`smoke-2026-12-25.log`), **`2.39 s`** `--require-mtls` (`smoke-mtls-2026-12-25.log`), **`3.63 s`** physical ESP32-S3 `ONLINE` (`2026-12-25-tier2-zone-beacon.md`), **`9.998 s`** cross-machine Mac→Win (0 lost alerts, **`14/14 VALID`** unbroken audit chain).

### Slide 9 `[Appendix / Q&A]` — Tier-2 Defense-in-Depth: Internal PKI, mTLS, Audit Chain & XML-DSig *(TV2)*
- **6 measured defense tests:** `floor7` `FORBIDDEN`; >10 bad logins `:9443/:9448` `RATE_LIMITED` before Argon2id; `ADMIN_*_TOGGLE` `closeUser/Device` in **`3.5 ms`**; `./run rmi` without client cert under `--require-mtls` → `certificate_required`; 1-byte tamper on `audit_events` → `./run verify-audit` exit `1` (`seq=2`); 1-char tamper on `/cap/{id}.xml` → `verifySignature = false`.
- **Defaults:** **OWASP Argon2id `19 MiB`** (`19,456 KiB`, `t=2, p=1`), `--unique-device-secrets` (`0600`), **Operator `8h` absolute session TTL** + RAM-only Bearer.
- **4 cards:** (1) Internal Root CA (`aegis-ca.crt`/`.p12`) & mTLS + `HTTPS` SAN + strict `SERVER_HELLO` nonce/serverId on Java & ESP32; (2) SHA-256 Audit Chain (`004`, exact 26 tables, length-prefixed encoding, `./run verify-audit` & Admin UI); (3) CAP 1.2 W3C Enveloped XML-DSig (`RSA-SHA256`, strictly `[Transform.ENVELOPED]`, XSD-valid); (4) TLS RMI `:9446` (JEP 290 server/registry/client + mTLS/`--rmi-token`), TLS `AlertArchive :9449` (JEP 290 + loopback mTLS), WSS `:9444` (`--ws-tls`).

### Slide 10 `[Appendix / Q&A]` — Honest Lesson 8 E2E Multicast + TLS SYNC Pull Comparison *(TV4)*
- **Real E2E measurements (`fanout-tier2-scoped10.json` & `fanout-tier2-full100.json`, 16 subs × 100 msgs × 512 B on `239.10.10.10`, TTL=1):**
  - **`TCP_SCOPED_FANOUT`** *(2/16 in-scope, 200 deliveries)*: **`102.8 KB` (`102,762 B`) / `200` frames**.
  - **`Scoped 10% E2E`** *(`MULTICAST_HINT_PLUS_TLS_SYNC`, 2/16 in-scope, 0 out-of-scope TLS fetches, 1,400 hints ignored)*: **`163.9 KB` (`163,901 B`) / `500` frames**
    - **vs unscoped `Full 100% E2E` pull (`3,300` frames / `1,134,238 B`):** **−84.8% frames / −85.5% bytes** (`2,800` avoided TLS SYNC frames — eliminates out-of-scope SYNC storms!).
    - **vs equivalent same-scope `TCP_SCOPED_FANOUT` (`200` frames / `102,762 B`):** **+150.0% frames / +59.5% bytes** (transparently proves scoped multicast is an advisory fast-wake channel over authoritative TLS push, not a replacement for targeted TCP unicast!).
  - **`TCP_FANOUT`** *(16/16 building-wide)*: **`822.1 KB` (`822,144 B`) / `1,600` frames**.
  - **`Full 100% E2E`** *(16/16 pull)*: **`1,134.2 KB` (`1,134,238 B`) / `3,300` frames** (**+106.3% frames / +38.0% bytes** vs `TCP_FANOUT`).
- *(Hint-only datagram layer on `en0` — `fanout-report.json`, excluding TLS pull: `−87.5%` writes / `−97.8%` bytes).*

### Slide 11 `[Appendix / Q&A]` — 4-Interface Ecosystem & Eco GPU 3D Digital Twin *(TV1)*
- Live 3D Digital Twin (`twin-enlarged-live.png`, 10 floors × 4 zones, **7 tabs**, **`61/61` dashboard tests PASS**, `0` console errors / `0` Three.js warnings, Vite 8.3.8 build OK): **Eco GPU Mode** default ON (`0/2/10/30` vs `60` FPS, `DPR <= 1.5`), **Night Sky Dome**, RAM-only Operator/Admin Bearer, Admin 480-device search/floor filter + explicit Logout (`POST /api/admin/logout`) + Audit Verify UI, HA/DB/mTLS status badges, 100% VI/EN i18n, click-to-target 3D rooms, JavaFX `OperatorApp` (3 tabs + device search + `150/N` truncation notice) & `ClientApp` (`PopupActionController` multi-cycle popup `ACK_USER`, AWT-free `javax.sound.sampled`, dedicated SOS row, `HTTPS` SAN, mTLS, HA auto-failover), ESP32-S3.

### Slide 12 `[Appendix / Q&A]` — Real Hardware: ESP32-S3 Zone Beacon *(TV3)*
- `pio run` 0 errors: RAM **17.9%** (`58,572 / 327,680 B`), Flash **20.7%** (`1,358,911 / 6,553,600 B`), pins **`certs/aegis-ca.crt`** (Internal Root CA, `CN=AEGIS-BLD-A`, never `setInsecure()`), strict `SERVER_HELLO` `nonce`/`serverId` validation (rejects missing/null), offline LAN UTC sync.
- **12/12 hardware checks H01–H12 PASS (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`):** newly verified **`EMERGENCY`** (`232.4 ms`), **`Auto-Expiry`** (15 s TTL → `ALERT_EXPIRED` `+867.8 ms` → `CANCEL_PUSH` → `ACK_CANCEL` `200.5 ms`), and **`H10` hard-reset LittleFS durability** (Primary stopped → RTS reset → loaded **15 alerts from flash `3.26 s` before Wi-Fi** with zero server running; post-restart `SYNC` & active `CANCEL` verified; Test A audit chain `20/20 VALID`).
- **Physical Active-Standby `kill -9` HA Failover PASS (`3.63 s`):** Standby promoted `2,910.4 ms` → ESP32 discovered Standby (`:19443`) via UDP `:9999` in `3,052.4 ms` → verified Standby's distinct leaf cert via Internal Root CA in **`282 ms`** → **`ONLINE` in `3,630.7 ms`** → `SYNC_RESULT` in `3,834.2 ms` (0 lost alerts, `14/14 VALID` unbroken audit chain, `./run archive` & `./run rmi` rc=0).

### Slide 13 — Key Advantages of AEGIS-EBS Tier-2 *(Core 7/10 · Question 3 · TV4 · 03:35–04:10)*
- Honest 3-column comparison (*Basic Socket/UDP App* vs *Cloud Push / MQTT Broker* vs **AEGIS-EBS Tier-2 2A+Hybrid**) across: 70% networking mastery (EBSP/2.0, Lessons 1–9, HA TLS `:9448`, TLS RMI/Archive), 100% offline LAN autonomy + Active-Standby HA `1.99 s`/`3.63 s` + Hybrid PG 18.3, 2-tier ACK + Roll-Call + Sharded Fanout `500/500 ACK`, Internal Root CA/mTLS + Argon2id `19 MiB` + SHA-256 Chain + CAP XML-DSig, and 4 Eco GPU interfaces + `12/12` ESP32-S3 + CAP 1.2 & Prometheus.

### Slide 14 — 70% Networking Fundamentals (Lessons 1–9) *(Core 8/10 · Question 4A · TV4 · 04:10–04:40)*
- Concise Lesson 1–9 mapping (`docs/report/COURSE-MAP.md`): (1–2) 9 ports, 4B BE + `readFully()` (**57** protocol tests); (3) Virtual threads + Sharded `FanoutEngine` 4 workers (`500/500 ACK`); (4) `detectLanAddress()` filtering virtual NICs incl. `br-`/`veth`/`virbr`/`podman`/`cni`/`flannel`; (5) TLS `:9443` + Active-Standby HA `:9448` (`haEpoch` + PG lock, `5/5` HA + `2/2` PG server ITs); (6) TLS `AlertArchive :9449` (JEP 290 + loopback mTLS); (7) UDP Discovery `:9999` + `discoverTrusted()` + strict `SERVER_HELLO` nonce/serverId on Java & ESP32; (8) Scoped Ed25519 Multicast (`67` lab tests, honest −84.8%/−85.5% vs Full 100% pull and +150.0%/+59.5% vs `TCP_SCOPED_FANOUT`); (9) TLS RMI `:9446` (JEP 290 server/registry/client + mTLS/`--rmi-token`).

### Slide 15 — 30% Quality & Measured Metrics (Tier-2) *(Core 9/10 · Question 4B · TV4 · 04:40–05:10)*
- **4 headline KPIs:** **`695`** automated tests PASS (`609 Java · 61 Web · 25 Py`; `663` Tier-2 baseline + 32 PR #23–#24) · **`500/500`** 100% ACK, 0 retry (publish `32.8 ms`, DB p95 `829 ms`) · **`1.99 s`** HA `kill -9` failover (`2.39 s` mTLS · **`3.63 s` ESP32-S3** · `9.998 s` Mac→Win) · **`12/12 HW`** ESP32-S3 `H01–H12` + HA PASS.
- **2 summary cards:** Performance/HA/PG 18.3 (`7/7` native ITs, `500/500 ACK`, `1,003/1,003` audit chain, honest Lesson 8, E1 `176.5 ms`, E5 `0.27 s`) and Defense-in-Depth/Verification/Eco GPU (`695/695`, peer-review PASS, Internal Root CA/mTLS/WSS/Argon2id `19 MiB`/8h TTL/SHA-256 Chain/CAP XML-DSig, 7-tab Eco GPU `61/61`, `0` console errors).

### Slide 16 — Honest Remaining Limitations (after Tier-2) & Future Work *(Core 10/10 · Question 4C · TV4 · 05:10–05:30)*
- **4 honest remaining limits:**
  1. **Short RPO window in Edge SQLite HA:** Snapshot replication (`VACUUM INTO`) can lose in-flight commits between intervals on sudden Primary death (eliminated by Hybrid PostgreSQL 18.3 + `pg_try_advisory_lock`). *Future:* Active-Active / multi-site floor relays.
  2. **Internal Root CA lacks OCSP/CRL & external `headHash` anchor:** `--ws-tls` requires trusting `aegis-ca.crt` in the browser; audit chain needs an external immutable `headHash` anchor (+ per-client frame/s quota & central log masking). *Future:* KMS/HSM, OCSP, external anchor.
  3. **Multicast `TTL=1` & honest pull overhead:** IGMP-dependent on LAN; scoped hint+TLS pull costs `+59.5%` bytes vs `TCP_SCOPED_FANOUT` (and full `100%` pull costs `+38.0%` vs `TCP_FANOUT`). *Future:* CPU/RSS/WAL telemetry & multi-switch LAN benchmarks.
  4. **Single ESP32-S3 prototype & academic scope:** All `12/12` H01–H12 + `3.63 s` HA verified, but 16-alert LittleFS inbox cap, single board, no signed OTA, `SIMULATION/TRAINING` only. *Future:* Bulk provisioning, signed OTA & certified life-safety standards.

### Slide 17 — Conclusion & Q&A *(Conclusion · TV4 · 11:30–12:00)*
- **70% Networking:** Complete hand-built EBSP/2.0 across Lessons 1–9, upgraded with TLS RMI `:9446`, TLS AlertArchive `:9449`, Active-Standby HA `:9448` (`haEpoch` + PG lock), and honest Lesson 8 E2E benchmarks.
- **30% Tier-2 Quality:** **`695/695` PASS** (`609` Java + `61` Web + `25` Py), **`12/12` ESP32-S3 + `3.63 s` HA**, **`500/500 ACK`**, HA failover **`1.99 s`/`2.39 s`/`9.998 s`**, PostgreSQL 18.3 Hybrid (`7/7` ITs), SHA-256 Audit Chain, CAP 1.2 XML-DSig, 7-tab Eco GPU 3D (`61/61`, `0` console errors).
- **Real-world utility:** 100% LAN offline PC + ESP32-S3, daily building ops (9 SOPs) + closed-loop `SOS → Escalate → Roll-Call → Update → All-Clear` (OASIS CAP 1.2). CTA: *"We welcome the committee's questions."*

### Slide 18 `[Demo Backup]` — 2-Machine + ESP32 + Tier-2 HA Command Cheat Sheet *(TV1–TV4)*
- MacBook: `./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 && ./run` (or `--ws-tls` / `--require-mtls` / `./run postgres`) · Windows PowerShell: `.\run.cmd operator-ui auto` & `.\run.cmd client DEV-A-F05-B-01 auto` · ESP32-S3 (`aegis-ca.crt`, `DEV-A-F05-A-02`) · Scene 1+2 (`3.5m`) · Scene 3 (`1.5m`) · Scene 4 (`1.0m`: `floor7`, Admin Search/Enroll/Toggle/Logout, Audit Verify UI, `./run verify-audit`, `./run rmi`, `./run archive`, `/cap/{id}.xml` XML-DSig) · Tier-2 HA live failover (`./run ha-primary` & `./run ha-standby` → `kill -9` → `1.99 s` / `3.63 s` ESP32) · CLI `--help` (`verify-audit`/`rmi`/`archive` exit `0`).

---

## 4. Expected Q&A (Post-Presentation)

Grounded in source code and `docs/en/DEFENSE-QA.md` / `docs/report/DEFENSE-QA.md`:
- **Q1 (TCP vs App ACK):** TCP ACK stops at the OS buffer; `ACK_RECEIVED` proves durable local commit (`SQLite WAL` / `LittleFS`); `ACK_USER` proves human acknowledgement.
- **Q2 (Why not MQTT/Firebase?):** 70% CMP180 requires a hand-built socket protocol; moreover AEGIS runs **100% LAN offline** for both PC and ESP32-S3 (UTC from `SERVER_HELLO.serverTime`) with in-LAN Active-Standby HA `:9448`.
- **Q3 (Active-Standby HA & Split-Brain):** Edge HA `:9448` combines `VACUUM INTO` + SHA-256 snapshots, persisted monotonic `haEpoch` (`1→2→3`, rejecting stale-epoch heartbeats/auth), `everAuthenticated`, and `SSLException` guards (`1.99 s` / `2.39 s` mTLS / `3.63 s` ESP32); Hybrid PostgreSQL 18.3 adds session-held `pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))` leader fencing (`7/7` native PG ITs).
- **Q4 (Honest Lesson 8 Multicast):** Scoped Ed25519 `ALERT_HINT` (`scoped10`, `500` frames / `163,901 B`) cuts **−84.8% frames / −85.5% bytes** vs unscoped `full100` pull (`3,300` / `1,134,238 B`, 0 out-of-scope TLS fetches), while costing **+150.0% frames / +59.5% bytes** vs same-scope `TCP_SCOPED_FANOUT` (`200` / `102,762 B`) — honestly proving it is an advisory fast-wake channel complementing authoritative TLS push.
- **Q5 (Internal PKI, mTLS & `SERVER_HELLO`):** 2-tier Internal Root CA (`certs/aegis-ca.crt`/`.p12`) signs Primary, Standby, and mTLS clients; Java clients & `LoopbackEbspClient` enforce `HTTPS` SAN; both Java clients and ESP32-S3 strictly validate `SERVER_HELLO` `nonce` and `serverId` (rejecting missing/`null`).
- **Q6 (OWASP Argon2id, Audit Chain & XML-DSig):** Argon2id defaults to OWASP **`19 MiB` (`19,456 KiB`)**; Operator sessions enforce an **`8h` absolute TTL** with RAM-only Bearer; `004_audit_hash_chain.sql` / `db/pg/004` preserve exact 26-table parity with length-prefixed SHA-256 chaining (`./run verify-audit`); `/cap/{id}.xml` carries W3C Enveloped `RSA-SHA256` XML-DSig (`[Transform.ENVELOPED]`, XSD-valid).
- **Q7 (TLS RMI & TLS AlertArchive):** `EbsStatsServer` (`rmi+tls://127.0.0.1:9446/EbsStats`) enforces JEP 290 filters on server, registry, and client + mTLS/`--rmi-token`; `AlertArchive :9449` enforces JEP 290 + `Semaphore(16)` + forced loopback mTLS under `--require-mtls`.
