# Thiết kế gốc (Plan)

Tài liệu thiết kế ban đầu của đồ án. Các tài liệu khác trích dẫn dưới dạng "blueprint §N".

| File | Nội dung |
|---|---|
| [AEGIS_MASTER_BLUEPRINT.md](AEGIS_MASTER_BLUEPRINT.md) | Blueprint v2.0: SRS, kiến trúc, giao thức, mô hình dữ liệu, kế hoạch, rubric (§15), câu hỏi bảo vệ (§16) |
| [ACCEPTANCE_TEST_MATRIX.csv](ACCEPTANCE_TEST_MATRIX.csv) | 30 test chấp nhận T-01…T-30 (nguồn của `docs/report/TEST-PLAN.md`) |
| [protocol_examples.json](protocol_examples.json) | Mẫu thông điệp EBSP/2.0 dùng làm fixture cho test của `aegis-protocol` |

## Bản nháp và kế hoạch cũ

Các file dưới đây là tài liệu lập kế hoạch giai đoạn đầu, giữ lại để thấy quá trình. Không tài liệu nào khác trích dẫn chúng, và chúng có thể lỗi thời so với hệ thống thật.

| File | Nội dung |
|---|---|
| [PLan-1.md](PLan-1.md) | Kế hoạch ban đầu |
| [EBS_Advanced_SRS_Architecture_Roadmap.md](EBS_Advanced_SRS_Architecture_Roadmap.md) | SRS, kiến trúc và lộ trình nâng cao (bản nháp trước blueprint v2.0) |
| [AEGIS_Command_Center_CONCEPT.html](AEGIS_Command_Center_CONCEPT.html) | Bản phác giao diện Command Center |
| [BACKLOG_ISSUES.csv](BACKLOG_ISSUES.csv) | Danh sách issue dự kiến |
| [002_showcase_expansion.sql](002_showcase_expansion.sql) | Bản nháp migration; migration thật nằm ở `aegis-persistence/src/main/resources/db/` và khác bản nháp này |

Blueprint là **thiết kế đề xuất**; hệ thống thật có thể khác ở một số chi tiết (ví dụ tên bảng). Khi lệch, tài liệu trong `docs/design/` và mã nguồn là bản đúng.
