Language: English | Vietnamese original: docs/README.md

# English documentation index — AEGIS-EBS

This is the entry point for the English parallel documentation of the CMP180 capstone project **AEGIS-EBS — Emergency Broadcast System**. Every file below mirrors a Vietnamese original; figures, runIds, commit SHAs, ports, commands, identifiers and paths are preserved from that original. The language-switch guide is [`docs/design/I18N.md`](../design/I18N.md).

> ⚠️ SIMULATION / TRAINING ONLY. This is an academic prototype; it does not replace certified fire alarm, evacuation or life-safety systems.

## Start here

| English | Vietnamese original | Contents |
|---|---|---|
| [`README.en.md`](../../README.en.md) | [`README.md`](../../README.md) | Root overview: Tier-2 (`2A + Hybrid`), 9 network services + Vite `:5173`, `695/695` tests, quickstart, evidence |
| [`en/USER-GUIDE.md`](USER-GUIDE.md) | [`../guides/USER-GUIDE.md`](../guides/USER-GUIDE.md) | Operation guide: web-only demo, server/client/simulator, troubleshooting |
| [`en/BUILD.md`](BUILD.md) | [`../guides/BUILD.md`](../guides/BUILD.md) | Reproducible build, fresh install < 30 minutes, per-module tests |
| [`en/DEMO-3ROLES.md`](DEMO-3ROLES.md) | [`../guides/DEMO-3ROLES.md`](../guides/DEMO-3ROLES.md) | 3-role live demo: 3D Digital Twin, JavaFX Zone Client, Admin Console |
| *(VI)* [`../guides/VISUAL-DEMO-PLAYBOOK.md`](../guides/VISUAL-DEMO-PLAYBOOK.md) | [`../guides/VISUAL-DEMO-PLAYBOOK.md`](../guides/VISUAL-DEMO-PLAYBOOK.md) | **Visual Step-by-Step Demo & Feature Playbook (50 real screenshots · Synchronized 4-View)** — 10 core steps with side-by-side 2×2 grids across Mac 3D Twin, Windows JavaFX `OperatorApp` & `ClientApp`, ESP32-S3 simulator, cross-machine HA failover & CLI/CAP/Audit proofs |

## Protocol, architecture & data

| English | Vietnamese original | Contents |
|---|---|---|
| [`en/PROTOCOL.md`](PROTOCOL.md) | [`../design/PROTOCOL.md`](../design/PROTOCOL.md) | EBSP/2.0 shared wire contract (immutable) |
| [`en/API.md`](API.md) | [`../design/API.md`](../design/API.md) | Message catalog, envelope, JSON examples, error codes |
| [`en/ARCHITECTURE.md`](ARCHITECTURE.md) | [`../design/ARCHITECTURE.md`](../design/ARCHITECTURE.md) | 4 planes, deployment, concurrency, publish→fanout→ACK→recovery |
| [`en/ERD.md`](ERD.md) | [`../design/ERD.md`](../design/ERD.md) | ERD: exact **26 tables** (`db/001..004` SQLite WAL == `db/pg/001..004` PostgreSQL 18.3, incl. `004_audit_hash_chain.sql`) |
| [`en/ADR.md`](ADR.md) | [`../design/ADR.md`](../design/ADR.md) | 8 foundational architecture decision records (ADR-001..ADR-008) |
| *(VI)* [`../adr/0003-tier2-ha-hybrid-trust-audit.md`](../adr/0003-tier2-ha-hybrid-trust-audit.md) | [`../adr/`](../adr/) | Extended ADRs: [`0001`](../adr/0001-unified-tls-command-plane.md) Unified TLS Command Plane, [`0002`](../adr/0002-all-clear-compound-pattern.md) All-Clear pattern, **[`0003`](../adr/0003-tier2-ha-hybrid-trust-audit.md) Tier-2 (`2A + Hybrid`: HA `haEpoch`/PG lock, Internal Root CA + mTLS/WSS, Sharded Fanout, Audit Hash-Chain, XML-DSig, Eco GPU)** |
| *(VI)* [`../../GLOSSARY.md`](../../GLOSSARY.md) | [`../../GLOSSARY.md`](../../GLOSSARY.md) | Unified bilingual domain glossary |

## Security

| English | Vietnamese original | Contents |
|---|---|---|
| [`en/SECURITY.md`](SECURITY.md) | [`../design/SECURITY.md`](../design/SECURITY.md) | Threat model, controls, RBAC matrix, truststore guide, OWASP checklist |
| [`en/SECURITY-ASSESSMENT.md`](SECURITY-ASSESSMENT.md) | [`../design/SECURITY-ASSESSMENT.md`](../design/SECURITY-ASSESSMENT.md) | Independent assessment: implemented ✅ / demo 🟡 / designed 🔧 |

## Operations, testing & defense

| English | Vietnamese original | Contents |
|---|---|---|
| [`en/DEMO-RUNBOOK.md`](DEMO-RUNBOOK.md) | [`../guides/DEMO-RUNBOOK.md`](../guides/DEMO-RUNBOOK.md) | 12-minute demo runbook (blueprint §14) |
| [`en/TEST-PLAN.md`](TEST-PLAN.md) | [`../report/TEST-PLAN.md`](../report/TEST-PLAN.md) | 30 acceptance tests + chaos C01–C16 mapped to modules/commands |
| [`en/CHAOS-DESIGN.md`](CHAOS-DESIGN.md) | [`../design/CHAOS-DESIGN.md`](../design/CHAOS-DESIGN.md) | Extended chaos design C17–C28 (design, not measured) |
| [`en/DEFENSE-QA.md`](DEFENSE-QA.md) | [`../report/DEFENSE-QA.md`](../report/DEFENSE-QA.md) | 29 grounded defense questions and answers (Q21–Q26: Lesson 6/9, signed multicast, CAP, rate limit, metrics; Q27–Q29: the ESP32 hardware device) |
| [`en/ZONE-BEACON.md`](ZONE-BEACON.md) | [`../hardware/ZONE-BEACON.md`](../hardware/ZONE-BEACON.md) | ESP32-S3 hardware device: pin map, behaviour by priority, flashing, real-hardware test results |
| [`en/SLIDES.md`](SLIDES.md) | [`../report/SLIDES.md`](../report/SLIDES.md) | 16-slide / 12-minute defense outline + Q&A + backup slides |
| [`en/PERFORMANCE.md`](PERFORMANCE.md) | [`../design/PERFORMANCE.md`](../design/PERFORMANCE.md) | Static performance analysis, proposals B1–B12/F1–F7, benchmark plan |

## Report

| English | Vietnamese original | Contents |
|---|---|---|
| [`en/BAO-CAO-SUMMARY.md`](BAO-CAO-SUMMARY.md) | [`../report/BAO-CAO.md`](../report/BAO-CAO.md) | **Condensed English summary, not a full translation** — 4-chapter structure, conclusions, limitations and key figures; the Vietnamese report is authoritative |

## Evidence, reviews & historical blueprints

| Artifact | Summary |
|---|---|
| [`../evidence/verify/verify-2026-12-25.log`](../evidence/verify/verify-2026-12-25.log) | Tier-2 baseline verification (`663/663` PASS); current `main` is **`695/695` PASS** (`609` Java + `61` Dashboard + `25` Python) after PR #23–#24 |
| [`../evidence/hardware/2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md) | Real ESP32-S3 Tier-2 hardware verification: **`12/12` PASS (`H01–H12`)**, `EMERGENCY` `232.4 ms`, `Auto-Expiry` `200.5 ms`, `H10` LittleFS durability, and Active-Standby HA `kill -9` failover (`3.63 s`, `14/14 VALID`) |
| [`../evidence/benchmark/tier2-500client-bench.json`](../evidence/benchmark/tier2-500client-bench.json) | 500-client Sharded TLS Fanout (`500/500` ACK, `0` retries, publish `32.79 ms`, DB `p50=428.30/p95=828.97/p99=855.13 ms`, `1,003/1,003 VALID`) |
| [`../reviews/tier2-hybrid-review.md`](../reviews/tier2-hybrid-review.md) · [`../reviews/final-council-verdict.md`](../reviews/final-council-verdict.md) | Independent Tier-2 peer review (`PASS`) & blind council verdict (`10.00 / 10.00`) |
| [`../plan/README.md`](../plan/README.md) | **Historical original blueprints** (Blueprint v2.0, initial drafts) — archived for traceability only; `docs/design/`, `docs/adr/`, and source code are authoritative |

## Language & navigation

- UI language switch: **VI | EN** button in the dashboard header; preference stored in `localStorage` as `aegis.lang` — see [`docs/design/I18N.md`](../design/I18N.md).
- Vietnamese-only material without an English parallel: [`docs/report/COURSE-MAP.md`](../report/COURSE-MAP.md) (Lesson 1–9 → class → test → demo), [`docs/guides/MASTER-GUIDE-AND-DEMO.md`](../guides/MASTER-GUIDE-AND-DEMO.md), [`docs/guides/DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md), [`docs/guides/DEMO-VIDEO-SCRIPT.md`](../guides/DEMO-VIDEO-SCRIPT.md), [`docs/NHAT-KY-DU-AN.md`](../NHAT-KY-DU-AN.md), [`docs/reviews/`](../reviews/), [`docs/evidence/`](../evidence/), [`Agents.md`](../../Agents.md), [`aegis-network-lab/src/main/resources/lab-guide.md`](../../aegis-network-lab/src/main/resources/lab-guide.md).
- Every English file starts with `Language: English | Vietnamese original: <path>`; when a Vietnamese source changes, update its English parallel together.
