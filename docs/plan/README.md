# Thiết kế gốc (Plan — Lưu trữ lịch sử / Historical Original Blueprints)

> [!NOTE]
> **Tài liệu lưu trữ lịch sử (Historical Blueprints — KHÔNG phải đặc tả hiện hành).** Các tệp trong `docs/plan/` ghi lại bản thiết kế và lộ trình ở các giai đoạn lập kế hoạch ban đầu của đồ án, được giữ lại để đối chiếu các trích dẫn dạng `"blueprint §N"` và lịch sử phát triển.
>
> Để đọc **kiến trúc, giao thức, schema 26 bảng (`db/001..004` == `db/pg/001..004`) và tính năng Tier-2 (`2A + Hybrid`) hiện hành**, xem [`README.md`](../../README.md), [`docs/design/ARCHITECTURE.md`](../design/ARCHITECTURE.md), [`docs/design/PROTOCOL.md`](../design/PROTOCOL.md), [`docs/adr/0003-tier2-ha-hybrid-trust-audit.md`](../adr/0003-tier2-ha-hybrid-trust-audit.md) và mã nguồn thật.

| File | Nội dung |
|---|---|
| [AEGIS_MASTER_BLUEPRINT.md](AEGIS_MASTER_BLUEPRINT.md) | Blueprint v2.0 (gốc): SRS, kiến trúc, giao thức, mô hình dữ liệu, kế hoạch, rubric (§15), câu hỏi bảo vệ (§16) |
| [ACCEPTANCE_TEST_MATRIX.csv](ACCEPTANCE_TEST_MATRIX.csv) | 30 test chấp nhận T-01…T-30 (nguồn của [`docs/report/TEST-PLAN.md`](../report/TEST-PLAN.md)) |
| [protocol_examples.json](protocol_examples.json) | Mẫu thông điệp EBSP/2.0 dùng làm fixture cho test của `aegis-protocol` |
| [ROADMAP-CORE.md](ROADMAP-CORE.md) | Kế hoạch hoàn thiện lõi 6 yêu cầu (23/12/2026 — L1–L7, W1–W8, E1–E5 đã hoàn tất; giữ lại để đối chiếu) |

## Bản nháp và kế hoạch giai đoạn đầu

Các file dưới đây là bản nháp trước Blueprint v2.0, giữ lại để thấy quá trình hình thành ý tưởng. Không tài liệu hiện hành nào dùng chúng làm chuẩn và nội dung đã lỗi thời so với bản Tier-2 thật.

| File | Nội dung |
|---|---|
| [PLan-1.md](PLan-1.md) | Kế hoạch ban đầu |
| [EBS_Advanced_SRS_Architecture_Roadmap.md](EBS_Advanced_SRS_Architecture_Roadmap.md) | SRS, kiến trúc và lộ trình nâng cao (bản nháp trước blueprint v2.0) |
| [AEGIS_Command_Center_CONCEPT.html](AEGIS_Command_Center_CONCEPT.html) | Bản phác giao diện Command Center |
| [BACKLOG_ISSUES.csv](BACKLOG_ISSUES.csv) | Danh sách issue dự kiến ban đầu |
| [002_showcase_expansion.sql](002_showcase_expansion.sql) | Bản nháp migration; migration thật gồm `001..004` (26 bảng) nằm ở `aegis-persistence/src/main/resources/db/` và `db/pg/` |

Khi có sai khác giữa thư mục này và hệ thống thật, **tài liệu trong `docs/design/`, `docs/adr/` và mã nguồn luôn là bản đúng**.
