# Nhật ký dự án: những gì đã làm (18–25/12/2026)

Tổng hợp từ các phiên làm việc trên máy phát triển, đối chiếu với lịch sử git và tài liệu trong repo đến ngày 25/12/2026 (`main`, sau PR #22–#24). Giờ ghi theo GMT+7. Bản ghi phiên thô không đưa vào repo vì có thông tin riêng.

Phần mềm AEGIS-EBS đã có từ trước (tới PR #11, ngày 01/12). Tài liệu này giữ nguyên các mốc lịch sử theo ngày và bổ sung đầy đủ giai đoạn hoàn thiện Tier-1, kiến trúc Tier-2 (`2A + Hybrid`) và đợt QA 3 thiết bị thật.

## 1. Bối cảnh

- **Đề tài:** hệ thống thông báo khẩn cấp cho tòa nhà văn phòng: mức ưu tiên, xác nhận đã nhận, gửi lại khi thất bại, ghi nhật ký, phân quyền người phát.
- **Chấm điểm:** nền tảng Lập trình mạng 70%, mức độ hoàn thiện và chuyên nghiệp (giao diện, chức năng) 30%. Được kết hợp kỹ thuật ngoài môn.
- Bảng đối chiếu từng yêu cầu nằm ở [README](../README.md).

## 2. Quyết định chính

| Quyết định | Lý do |
|---|---|
| Làm tiếp AEGIS-EBS, không viết lại | Đã phủ đủ yêu cầu đề tài và Bài 1–9 |
| Thêm ESP32-S3 làm thiết bị thật (Zone Beacon), cùng giao thức EBSP/2.0 | Điểm "ứng dụng thực tế": trước đó mọi thiết bị đều là phần mềm |
| Chỉ mua một ESP32 | Tiết kiệm chi phí; demo đúng khu vực bằng ESP32 và client trên máy khác |
| Màn hình TFT 2.4" cảm ứng ILI9341 | Màu theo mức ưu tiên, chạm để xác nhận |
| Đưa giáo trình, slide, CMP381 và ghi chú ôn thi vào repo | Quyết định của chủ dự án, sau khi đã được cảnh báo repo public |
| Giấy phép MIT | Không áp dụng cho `docs/course/` và ảnh sản phẩm |
| Dùng bản mô phỏng HTML thay ảnh chụp board | Chủ dự án chọn; tài liệu ghi rõ là hình minh họa |

## 3. Dòng thời gian

### 18/12: khảo sát và firmware đầu tiên
- Rà bộ tài liệu môn học, sửa 4 lỗi nhỏ (số trang, một dòng không phải sai lệch).
- Build và chạy AEGIS-EBS trên Windows: 407 test Java, 0 lỗi.
- Cài PlatformIO, tự kiểm tra board (16 MB flash, 8 MB PSRAM, Wi-Fi, đèn RGB, nút BOOT).
- Firmware `zone-beacon`, ba giai đoạn:
  1. Tự tìm server bằng UDP broadcast.
  2. TLS, đăng nhập thiết bị, heartbeat.
  3. Lưu cảnh báo vào flash rồi mới `ACK_RECEIVED`, `ACK_USER`, hủy cảnh báo, SOS.
- Thêm thông điệp `DEVICE_SOS` vào protocol, server và dashboard. Test: 408 Java, 23 dashboard.
- PR #12 đã merge. Làm sạch database và flash của ESP32 để chuẩn bị demo.

### 21/12: linh kiện và lắp ráp
- Mua đợt 2 (217.000₫). Viết danh mục linh kiện kèm thông số, ảnh từ hai shop.
- Viết hướng dẫn cắm từng lỗ (Markdown và HTML), sơ đồ breadboard, 5 firmware thử trong `firmware/hw-test`.
- Kết quả thử: LED, nút, còi, màn hình và cảm ứng, thử tổng hợp đều đạt.

### Đêm 21/12 đến rạng sáng 22/12: tích hợp và hoàn thiện
- Nối LED, còi, màn hình, nút XÁC NHẬN và SOS vào `zone-beacon`.
- Thử với server thật: CRITICAL, WARNING, INFO, xác nhận bằng nút và bằng chạm, SOS, hủy, tắt rồi bật server (xác nhận lúc offline được gửi bù). Chi tiết: [bằng chứng H01–H09](evidence/hardware/2026-12-22-zone-beacon.md).
- Sắp lại `docs/` theo mục đích, thêm mục đối chiếu đề tài và tiêu chí vào README, sửa số test đã lệch.
- Thêm job CI build firmware, bổ sung báo cáo và slide, đưa tài liệu thiết kế gốc vào [plan/](plan/README.md), thêm bản mô phỏng thiết bị và LICENSE.
- PR #13 đã merge vào `main`, CI đạt.

### Tối 22/12: multicast trên ESP32
- Thêm `hint_listener` vào firmware, đã nạp lên board. Kết quả H11 và H12 đạt, chi tiết ở [bằng chứng phần cứng](evidence/hardware/2026-12-22-zone-beacon.md).
- Ban đầu gói `239.10.10.10` không tới board vì router để Multicast Mode = Snooping; đổi sang Disable thì tới được.

### Khuya 22/12: chạy thử toàn hệ thống và chuẩn bị nộp
- Sửa client JavaFX còn hiện cảnh báo đã hủy sau khi kết nối lại, và `ACK_CANCEL` thiếu `deliveryId`.
- Sửa web bridge thỉnh thoảng mất `HELLO` (hai luồng Python cùng đọc và ghi một socket TLS). Đo: [verify ngày 22/12](evidence/verify/verify-2026-12-22.md).
- Tạo [báo cáo Word](report/BAO-CAO.docx) và [slide](report/SLIDES.pptx). Sửa file `.md` không tự cập nhật hai file này.
- Cất database cũ vào `backups/`, hủy hai cảnh báo còn kẹt trên board trước khi bỏ database đó.

### 23–24/12 (PR #15–#21): Hoàn thiện lõi 6 yêu cầu, 3D Twin 40 phòng & Song ngữ VI/EN
- Hợp nhất mặt phẳng điều hành trên kênh TLS ([`ADR-0001`](adr/0001-unified-tls-command-plane.md)) và mẫu lệnh kép **All-Clear** ([`ADR-0002`](adr/0002-all-clear-compound-pattern.md)).
- Sửa 7 lỗi lõi L1–L7 (trần khung `SYNC_RESULT`, ưu tiên hóa `SYNC`, chặn xóa `audit_events`, cắt phiên tức thì khi thu hồi quyền trong `3,5 ms`); đo thật E1 `CRITICAL` `176,5 ms` vượt 10.000 `INFO` (`10,9 s`) và E5 `SYNC` `0,27 s` ([`cdc4c40107b1.json`](evidence/core/cdc4c40107b1.json)).
- Bền hóa `DEVICE_SOS` 30 phút qua restart, hoàn thiện JavaFX `OperatorApp` & `ClientApp`, nâng cấp bản sao số 3D lên 40 phòng thật và đồng bộ 100% song ngữ VI/EN.
- Hợp nhất cẩm nang sử dụng A–Z ([`MASTER-GUIDE-AND-DEMO.md`](guides/MASTER-GUIDE-AND-DEMO.md)) và kịch bản bảo vệ 2 máy + ESP32-S3 ([`DEMO-DEFENSE-2MACHINES.md`](guides/DEMO-DEFENSE-2MACHINES.md)).

### 25/12 (PR #22): Kiến trúc Tier-2 (`2A + Hybrid`), Phần cứng thật 12/12 & Thẩm định 10/10
- Triển khai [`ADR-0003`](adr/0003-tier2-ha-hybrid-trust-audit.md) giữ mặc định chạy không cần Docker (Edge SQLite WAL + **Active-Standby HA 2 nút** trên Java TLS Socket `:9448` với `VACUUM INTO` + SHA-256 + `haEpoch` đơn điệu `1 → 2 → 3`), đồng thời mở chế độ **Enterprise Hybrid PostgreSQL 18.3 + HikariCP** (`--db-type postgres`, chung đúng **26 bảng** `db/001..004` == `db/pg/001..004`, khóa lãnh đạo `pg_try_advisory_lock`).
- Nâng cấp bảo mật chiều sâu: **PKI 2 tầng Internal Root CA** (`certs/aegis-ca.p12`/`.crt`) + tùy chọn `--require-mtls` & `--ws-tls` (`wss://` kèm kiểm `Origin` `403`), **OWASP Argon2id `19 MiB`**, **SHA-256 Audit Hash-Chain** (`004_audit_hash_chain.sql` + `./run verify-audit`), **CAP 1.2 W3C Enveloped XML-DSig**, **TLS RMI `:9446`** (JEP 290 3 phía + `--rmi-token`), **TLS `AlertArchive :9449`** (`Semaphore(16)` + JEP 290), **Sharded `FanoutEngine` 4 shard**, **Scoped Ed25519 Multicast** (`floorNumber`/`zoneCode`), **Eco GPU Mode** trên 3D Twin (`0/2/10/30/60` FPS), và thay cầu nối Python lúc chạy bằng **Java `WebBridgeServer :9445`** (RAM-only Bearer, TTL 8h).
- Kiểm chứng phần cứng thật **ESP32-S3 Zone Beacon** ([`2026-12-25-tier2-zone-beacon.md`](evidence/hardware/2026-12-25-tier2-zone-beacon.md)): đạt **`12/12` PASS (`H01–H12`)**, đóng toàn bộ mục chưa thử của ngày 22/12 (`EMERGENCY` `232,4 ms`, `Auto-Expiry` 15s → `ACK_CANCEL` `200,5 ms`, `H10` hard-reset offline nạp 15 tin LittleFS trong `3,26 s`) và **HA `kill -9` Failover vật lý `3,63 s`** (`14/14 VALID`, `0` mất tin).
- Thực đo chịu tải **500 client TLS** đạt `500/500 ACK`, `0` retry, publish `32,79 ms`, DB `p50=428,30/p95=828,97/p99=855,13 ms`, audit `1.003/1.003 VALID` ([`tier2-500client-bench.json`](evidence/benchmark/tier2-500client-bench.json)); HA phần mềm `1,99 s` (chuẩn) / `2,39 s` (mTLS) / `9,998 s` (xuyên máy Mac→Win, `402/402 VALID`).
- Baseline kiểm định Tier-2 đạt **`663/663` PASS** ([`verify-2026-12-25.log`](evidence/verify/verify-2026-12-25.log)), peer-review độc lập **`PASS`** ([`tier2-hybrid-review.md`](reviews/tier2-hybrid-review.md)), hội đồng thẩm định đạt **`10,00 / 10,00`** ([`final-council-verdict.md`](reviews/final-council-verdict.md)).

### 25/12 (PR #23 & PR #24): Live GUI Hotfix & Tổng duyệt QA 3 thiết bị thật (`695/695` PASS)
- **PR #23 (`5e9eb0b`):** Ép ngân sách phản hồi `ADMIN_QUERY` `<= 50 KiB` (nằm an toàn dưới trần `64 KiB` của EBSP/2.0) + lọc/đếm trực tiếp trên DB (`totalCount`/`query`/`floorNumber`), gỡ deadlock AWT trên `ClientApp` JavaFX (dùng thuần `javax.sound.sampled`), hoàn thiện giao diện JavaFX Windows.
- **PR #24 (`2fc92f0`) & cập nhật README (`07f4eb6`):** Khắc phục dứt điểm mọi phát hiện trong đợt tổng duyệt 3 thiết bị (MacBook + Laptop Windows + ESP32-S3): tái sử dụng `PopupActionController` cho lần ACK thứ 2+, thêm tìm kiếm thiết bị/lọc tầng/nút đăng xuất (`POST /api/admin/logout`) và nút Verify Audit (`GET /api/admin/audit/verify`) trên tab Admin, bổ sung **Night Sky Dome** cho 3D Twin (`0` console error / `0` Three.js warning), sửa stdout JSON trên PostgreSQL, và thêm `+32` test hồi quy đưa tổng bộ test tự động lên **`695 / 695` PASS** (`609` Java + `61` Dashboard + `25` Python).

## 4. Lỗi đã gặp và cách xử lý

Hữu ích khi trả lời câu hỏi bảo vệ.

| Hiện tượng | Nguyên nhân | Cách xử lý |
|---|---|---|
| ESP32 không so được fingerprint chứng chỉ | Thư viện TLS không giữ chứng chỉ sau bắt tay | Nhúng chứng chỉ server làm trust anchor duy nhất, đồng bộ giờ NTP trước khi nối |
| Board tự khởi động lại sau bắt tay TLS | Bộ đệm thiếu 1 byte cho ký tự kết thúc chuỗi | Cấp phát `len + 5` |
| p50/p95/p99 khoảng 1,5 tỷ ms | Cảnh báo cũ từ 01/12 được xác nhận muộn | Tạo database mới |
| Cảnh báo cũ kẹt trên ESP32 sau khi reset database | Server mới không biết chúng nên không gửi hủy | Hủy chúng trên database cũ khi board đang nối, hoặc xóa flash ESP32 rồi nạp lại |
| Client Java còn hiện cảnh báo đã hủy | Dòng tombstone không có nội dung làm hỏng lượt xử lý `SYNC_RESULT` | Kiểm cờ đã hủy trước khi đọc nội dung |
| Phát cảnh báo từ web thỉnh thoảng lỗi 500 | Đọc và ghi một socket TLS từ hai luồng | Socket không chặn, mọi thao tác TLS qua một khóa |
| Còi không kêu | Chân 5V của board không ra điện khi cấp qua cổng COM | Chuyển còi sang 3V3 |
| Bản HTML hướng dẫn vẫn ghi 5V | HTML sinh từ `html_guide.py`, không đọc file `.md` | Sửa bộ sinh rồi sinh lại |
| Gửi cảnh báo tiếng Việt bằng `curl` bị lỗi JSON | Mã hóa dòng lệnh trên Windows | Gửi bằng script Python UTF-8 |
| LED đỏ còn sáng sau khi xác nhận WARNING | Không phải lỗi: CRITICAL trước đó chưa bị hủy | Hủy CRITICAL |
| `ADMIN_QUERY` trả 480 thiết bị vượt trần khung `64 KiB` làm đóng socket | Serialized JSON vượt `MAX_FRAME_BYTES` | Ép trần `<= 50 KiB` + trả `totalCount`/`truncated` và đẩy lọc `query`/`floorNumber` xuống DB (PR #23) |
| `ClientApp` JavaFX treo/deadlock khi phát âm thanh trên macOS/Windows | Gọi AWT Toolkit trên luồng JavaFX | Bỏ phụ thuộc AWT, dùng trực tiếp `javax.sound.sampled` (PR #23) |
| Popup `ClientApp` không bấm được ACK ở cảnh báo thứ 2 | `PopupActionController` chỉ gắn 1 chu kỳ | Tái sử dụng an toàn controller qua nhiều chu kỳ cảnh báo (PR #24) |
| Nguy cơ split-brain nếu Primary cũ sống lại sau failover | Hai nút cùng nhận là Primary | `haEpoch` đơn điệu (`1 → 2 → 3`) ở chế độ Edge SQLite và `pg_try_advisory_lock` ở chế độ Hybrid PostgreSQL (PR #22) |

## 5. Trạng thái hiện tại và giới hạn trung thực

**Hiện có (`main@07f4eb6`, sau PR #22–#24):**
- **Kiểm thử tự động:** **`695 / 695` PASS** = **609 Java** (`aegis-protocol` 57 · `aegis-core` 76 · `aegis-persistence` 81 · `aegis-network-lab` 67 · `aegis-server` 199 · `aegis-client` 109 · `aegis-simulator` 20) + **61 Dashboard** (`node --test`, Vite build OK) + **25 Python** (`test-task2.py` 14 · `test-admin-bridge.py` 11); GitHub Actions CI xanh. *(Lưu ý: [`verify-2026-12-25.log`](evidence/verify/verify-2026-12-25.log) ghi baseline Tier-2 `663/663`; PR #23–#24 bổ sung `+32` test hồi quy → `695/695`.)*
- **Phần cứng & tổng duyệt thực tế:** Đã hoàn tất **`12/12` bài thử phần cứng thật `H01–H12`** trên ESP32-S3 (gồm `EMERGENCY`, `Auto-Expiry`, `H10` LittleFS qua mất điện/reset cứng và **Active-Standby HA `kill -9` `3,63 s`**) cũng như tổng duyệt đa thiết bị MacBook + Laptop Windows + ESP32-S3 (`0` console error / `0` Three.js warning). Xem chi tiết đối chiếu tại [README](../README.md) và [`2026-12-25-tier2-zone-beacon.md`](evidence/hardware/2026-12-25-tier2-zone-beacon.md).

**Giới hạn trung thực & việc ngoài phạm vi đồ án:**
- **Phần cứng phòng lab:** Chỉ dùng 1 board ESP32-S3 vật lý trong demo (các đầu cuối khác chạy JavaFX trên laptop và Java Fleet Simulator); firmware C++ chưa có unit test tự động (CI chỉ kiểm tra biên dịch `pio run`).
- **Mạng & chứng chỉ phòng lab:** Dùng **Internal Root CA** tự quản lý (chưa tích hợp OCSP/CRL hay CA thương mại), có tài khoản mật khẩu demo phục vụ chấm bài; neo `auditHeadHash` ra kho bất biến ngoài DB (WORM/S3) là bước nâng cấp cho sản xuất.
- **Multicast phụ thuộc router LAN:** Nếu đổi mạng demo mà router chặn multicast (IGMP Snooping/AP isolation), hệ thống tự động giữ nguyên giao nhận chính xác qua kênh TLS uy quyền `:9443`.
- **Chụp/quay trực tiếp board thật & ý tưởng mở rộng:** Phần trình bày board hiện dùng trình mô phỏng tương tác + video demo 12 phút; các ý tưởng ngoài đề tài (ứng dụng di động, leo thang tự động khi quá hạn ACK) để mở cho giai đoạn sau.

**Lưu ý trước khi demo:**
- Nếu tạo lại Root CA (`certs/aegis-ca.crt`), chạy lại `firmware/zone-beacon/tools/gen_server_cert_h.py ../../certs/aegis-ca.crt`, nạp lại firmware ESP32-S3 và chép `certs/aegis-truststore.p12` sang máy Windows.
- Trước khi reset database demo (`./run demo reset ...`), hủy hết cảnh báo đang hoạt động (hoặc xóa flash ESP32) để không còn bản ghi cũ kẹt trên board.
- Cắm cáp vào cổng ghi **COM** trên board ESP32-S3. Chi tiết nạp và chạy: [ZONE-BEACON](hardware/ZONE-BEACON.md), [DEMO-DEFENSE-2MACHINES](guides/DEMO-DEFENSE-2MACHINES.md), [BUILD](guides/BUILD.md).

**Lưu ý về repo public:** giáo trình, slide và ảnh sản phẩm đang công khai (không nằm trong giấy phép MIT). Nếu bị yêu cầu gỡ thì phải xóa cả trong lịch sử git.

## 6. Tài liệu liên quan

Mục lục đầy đủ: [docs/README.md](README.md). Mẫu báo cáo gốc của HUTECH: [report/MauBCMH.pdf](report/MauBCMH.pdf).
