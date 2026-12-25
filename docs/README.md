# Tài liệu AEGIS-EBS

Mục lục tài liệu, sắp theo việc bạn đang muốn làm. Bản tiếng Anh của các tài liệu chính nằm ở [`en/`](en/README.md).

Bắt đầu từ đâu cũng được, hoặc đọc [NHAT-KY-DU-AN.md](NHAT-KY-DU-AN.md) để biết đã làm gì, vì sao, và còn thiếu gì.

## Muốn chạy thử hoặc demo

| Tài liệu | Nội dung |
|---|---|
| [guides/MASTER-GUIDE-AND-DEMO.md](guides/MASTER-GUIDE-AND-DEMO.md) | **Cẩm nang Sử dụng Toàn diện (A–Z) & Kịch bản Demo Bảo vệ 12 phút** (tệp chính hợp nhất 1 cửa) |
| [guides/VISUAL-DEMO-PLAYBOOK.md](guides/VISUAL-DEMO-PLAYBOOK.md) | **Sổ tay Thực hành & Đối chiếu Trực quan 50 Ảnh Chụp Thực Tế (Đồng bộ 4 khung hình)** (10 bước cốt lõi đối chiếu song song Mac 3D Twin + Windows JavaFX `OperatorApp` & `ClientApp` + ESP32-S3 + HA Failover + CLI/CAP/Audit) |
| [guides/BUILD.md](guides/BUILD.md) | Build tái lập, cài mới trong dưới 30 phút |
| [guides/USER-GUIDE.md](guides/USER-GUIDE.md) | Hướng dẫn vận hành |
| [guides/DEMO-DEFENSE-2MACHINES.md](guides/DEMO-DEFENSE-2MACHINES.md) | **Kịch bản demo bảo vệ 2 máy thật + ESP32-S3** (MacBook Server/3D Twin + Laptop Windows `OperatorApp`/`ClientApp`) |
| [guides/DEMO-CORE.md](guides/DEMO-CORE.md) | Kịch bản kiểm chứng 6 yêu cầu cốt lõi của đề tài qua CLI |
| [guides/DEMO-RUNBOOK.md](guides/DEMO-RUNBOOK.md) | Kịch bản demo 12 phút |
| [guides/DEMO-3ROLES.md](guides/DEMO-3ROLES.md) | Demo 3 vai trò: digital twin, zone client JavaFX, admin console |
| [guides/ZONE-CLIENT.md](guides/ZONE-CLIENT.md) | Client JavaFX nhận cảnh báo theo zone |
| [guides/DEMO-VIDEO-SCRIPT.md](guides/DEMO-VIDEO-SCRIPT.md) | Kịch bản quay video demo |

## Muốn hiểu thiết kế

| Tài liệu | Nội dung |
|---|---|
| [../GLOSSARY.md](../GLOSSARY.md) | Từ điển thuật ngữ nghiệp vụ thống nhất (domain glossary) |
| [design/ARCHITECTURE.md](design/ARCHITECTURE.md) | Kiến trúc 4 mặt phẳng, triển khai, đồng thời |
| [design/PROTOCOL.md](design/PROTOCOL.md) | Giao thức EBSP/2.0: framing, envelope, ACK, gửi lại |
| [design/API.md](design/API.md) | Tham chiếu API và thông điệp |
| [design/ERD.md](design/ERD.md) | Mô hình dữ liệu **đúng 26 bảng** (`db/001..004` SQLite WAL == `db/pg/001..004` PostgreSQL 18.3, gồm `004_audit_hash_chain.sql`) |
| [design/ADR.md](design/ADR.md) | Các quyết định kiến trúc nền tảng (ADR-001..ADR-008) |
| [adr/](adr/) | Các ADR mở rộng: [`0001`](adr/0001-unified-tls-command-plane.md) kênh TLS hợp nhất · [`0002`](adr/0002-all-clear-compound-pattern.md) mẫu lệnh kép All-Clear · **[`0003`](adr/0003-tier2-ha-hybrid-trust-audit.md) kiến trúc Tier-2 (`2A + Hybrid`: Active-Standby HA `haEpoch`/PG lock, Internal Root CA + mTLS/WSS, Sharded Fanout, Audit Hash-Chain, XML-DSig, Eco GPU)** |
| [design/SECURITY.md](design/SECURITY.md) | Threat model, RBAC, truststore, OWASP |
| [design/SECURITY-ASSESSMENT.md](design/SECURITY-ASSESSMENT.md) | Đánh giá an toàn độc lập |
| [design/PERFORMANCE.md](design/PERFORMANCE.md) | Phân tích hiệu năng |
| [design/CHAOS-DESIGN.md](design/CHAOS-DESIGN.md) | Thiết kế mở rộng chaos lab |
| [design/I18N.md](design/I18N.md) | Chuyển ngôn ngữ và tài liệu song song |

## Phần cứng (ESP32-S3 Zone Beacon)

| Tài liệu | Nội dung |
|---|---|
| [hardware/ZONE-BEACON.md](hardware/ZONE-BEACON.md) | Tổng quan thiết bị, sơ đồ chân, hành vi, nạp firmware, kết quả thử |
| [hardware/parts/INDEX.md](hardware/parts/INDEX.md) | Danh mục linh kiện kèm link mua |
| [hardware/parts/so-do-noi-day.md](hardware/parts/so-do-noi-day.md) | Sơ đồ nối chân và lý do chọn chân |
| [hardware/parts/huong-dan-lap-rap.md](hardware/parts/huong-dan-lap-rap.md) | Hướng dẫn cắm từng lỗ breadboard (bản bấm từng bước: [.html](hardware/parts/huong-dan-lap-rap.html)) |

## Báo cáo, bảo vệ và kiểm thử

| Tài liệu | Nội dung |
|---|---|
| [report/PRESENTATION-BRIEF.md](report/PRESENTATION-BRIEF.md) | **Hồ sơ thuyết trình bảo vệ** theo 4 câu hỏi giảng viên (Mô hình, Chức năng, Ưu điểm, Đánh giá 70%/30%) |
| [report/BAO-CAO.md](report/BAO-CAO.md) | Báo cáo đồ án theo mẫu HUTECH MauBCMH |
| [report/BAO-CAO.docx](report/BAO-CAO.docx) | Bản Word để nộp (ký Lời cam đoan và điền ngày trước khi in) |
| [report/MauBCMH.pdf](report/MauBCMH.pdf) | Mẫu báo cáo đồ án học phần của HUTECH |
| [guides/DEMO-MACBOOK.md](guides/DEMO-MACBOOK.md) | Checklist demo ở trường trên MacBook |
| [report/SLIDES.md](report/SLIDES.md) | Dàn ý slide bảo vệ 12 phút |
| [report/SLIDES.pptx](report/SLIDES.pptx) | Slide trình chiếu, có ghi chú người nói và thao tác demo |
| [report/DEFENSE-QA.md](report/DEFENSE-QA.md) | Câu hỏi bảo vệ kèm trả lời bám mã nguồn |
| [report/COURSE-MAP.md](report/COURSE-MAP.md) | Bản đồ học phần Bài 1–9 sang lớp, test, lệnh demo |
| [report/TEST-PLAN.md](report/TEST-PLAN.md) | 30 acceptance test và 16 kịch bản chaos |

## Thiết kế gốc (Lịch sử — Historical Blueprints)

| Thư mục | Nội dung |
|---|---|
| [plan/](plan/README.md) | **Lưu trữ thiết kế gốc ban đầu** (Blueprint v2.0 — nguồn trích dẫn "blueprint §N", ma trận 30 test chấp nhận, mẫu thông điệp, bản nháp cũ). Không phải tài liệu hiện hành; khi lệch, `docs/design/`, `docs/adr/` và mã nguồn là bản chuẩn |

## Bằng chứng, rà soát và quy trình

| Thư mục / Tệp | Nội dung |
|---|---|
| [evidence/](evidence/) | Kết quả đo thật: [`verify-2026-12-25.log`](evidence/verify/verify-2026-12-25.log) (baseline Tier-2 `663/663`; `main` hiện tại **`695/695`** sau PR #23–#24), [`tier2-500client-bench.json`](evidence/benchmark/tier2-500client-bench.json) (`500/500` ACK), [`fanout-tier2-scoped10.json`](evidence/benchmark/fanout-tier2-scoped10.json) & [`fanout-tier2-full100.json`](evidence/benchmark/fanout-tier2-full100.json), **[thử phần cứng Tier-2 & HA `3,63 s`](evidence/hardware/2026-12-25-tier2-zone-beacon.md)** (`12/12` `H01–H12`), [thử phần cứng Tier-1](evidence/hardware/2026-12-22-zone-beacon.md), chaos, simulator, dashboard, video |
| [reviews/](reviews/) | Báo cáo peer-review độc lập từng module, **[peer-review Tier-2 (`PASS`)](reviews/tier2-hybrid-review.md)** và **[thẩm định hội đồng (`10,00/10,00`)](reviews/final-council-verdict.md)** |
| [../Agents.md](../Agents.md) | Quy trình phát triển đa agent, bản đồ sở hữu module và tổng hợp bằng chứng kiểm định |

## Tài liệu học phần

| Thư mục | Nội dung |
|---|---|
| [course/](course/README.md) | Giáo trình CMP180 và CMP381, slide Bài 1–4, mục lục tra cứu, ghi chú Bài 1–4 |
