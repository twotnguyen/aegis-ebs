# Hồ sơ Thuyết trình & Bảo vệ Đồ án AEGIS-EBS

> **Học phần:** CMP180 — Lập trình mạng máy tính (HUTECH)  
> **Giảng viên hướng dẫn:** ThS. Nguyễn Văn Cẩn  
> **Nhóm thực hiện:** Nguyễn Ngọc Tình · Bùi Thanh Long Ẩn · Nguyễn Hoàng Tùng · Võ Thành Đông  
> **Cấu trúc chấm điểm:** Nền tảng Lập trình mạng **70%** · Mức độ hoàn thiện, chuyên nghiệp (giao diện, chức năng & tính ứng dụng thực tế) **30%**
>
> ⚠️ **SIMULATION / TRAINING ONLY.** Nguyên mẫu học thuật phục vụ môn học; không thay thế hệ thống PCCC hoặc thiết bị an toàn sinh mạng đã được chứng nhận.

Tài liệu này tổng hợp ngắn gọn, bám sát đúng **4 câu hỏi trọng tâm giảng viên yêu cầu trình bày** khi thuyết trình bảo vệ, kèm dẫn chứng mã nguồn và số liệu đo thật.

---

## 1. Mô hình của dự án là gì?

**AEGIS-EBS** được xây dựng theo **mô hình Client–Server tập trung dạng Modular Monolith 4 mặt phẳng** trên mạng cục bộ tòa nhà (LAN), sử dụng **giao thức ứng dụng tự thiết kế EBSP/2.0** chạy trực tiếp trên **Java Socket (`SSLServerSocket` / `SSLSocket`)**, không dùng message broker hay cloud push làm kênh chính.

```mermaid
flowchart TB
  subgraph P1["1. Command Plane (Điều hành & Quản trị)"]
    OP_FX["Desktop JavaFX OperatorApp<br/>(Laptop 2 · Operator + SOS + Admin)"]
    WEB_UI["Web Command Center + 3D Twin<br/>(Trình duyệt :5173)"]
    BRIDGE["Java WebBridgeServer<br/>(Loopback 127.0.0.1:9445)"]
    WEB_UI -->|HTTP Loopback + Origin Check| BRIDGE
  end

  subgraph CORE["AegisServer — Modular Monolith (Java 24 · Virtual Threads)"]
    GW["TlsGateway :9443<br/>EBSP/2.0 (4B Length + UTF-8 JSON)"]
    RTR["MessageRouter + AuthRateLimiter + ScopedRBAC"]
    ENG["AlertService · PriorityScheduler · FanoutEngine · AdminService"]
    DB[("SQLite WAL · 26 bảng<br/>Transactional Outbox + Audit")]
    OBS["WS Status :9444 · RMI :9446 · CAP 1.2 / Prometheus :9447"]
    GW --> RTR --> ENG --> DB
    ENG --> OBS
  end

  subgraph P2["2. Delivery Plane (Đầu cuối nhận cảnh báo)"]
    CL_FX["Desktop JavaFX ClientApp<br/>(Máy trạm nhân viên + SOS)"]
    ESP["ESP32-S3 Zone Beacon<br/>(Màn hình · 3 LED · Còi · ACK/SOS)"]
    SIM["Java Fleet Simulator<br/>(20–150+ agent + Chaos Faults)"]
  end

  subgraph P4["4. Discovery & Advisory Plane (UDP — Không tin cậy)"]
    UDP["UDP Broadcast :9999 (Tìm Server)<br/>Multicast 239.10.10.10:9998 (ALERT_HINT ký Ed25519)"]
  end

  OP_FX <-->|TLS :9443 (Pinned)| GW
  BRIDGE <-->|TLS :9443 (Pinned)| GW
  GW <-->|TLS :9443 + ACK 2 tầng| CL_FX
  GW <-->|TLS :9443 + ACK 2 tầng| ESP
  GW <-->|TLS :9443| SIM
  ENG -.->|Ký Ed25519| UDP
  UDP -.->|Hint đánh thức → SYNC qua TLS| CL_FX
  UDP -.->|Hint đánh thức → SYNC qua TLS| ESP
  OBS -->|WS status/1| WEB_UI
```

### Ba nguyên tắc bất biến của mô hình

1. **TLS (`:9443`) là kênh tin cậy duy nhất:** Mọi lệnh phát, cập nhật, hủy, xác nhận, báo SOS và quản trị đều đi qua một cổng TLS ghim chứng chỉ. UDP Discovery (`:9999`) và Multicast (`239.10.10.10:9998`) chỉ đóng vai trò **Advisory Hint** (được ký số Ed25519) — thiết bị không bao giờ hiển thị nội dung lấy từ UDP mà luôn tải bản tin chính thức qua TLS.
2. **Durable-first & At-least-once Idempotent:** Server ghi trạng thái xuống SQLite WAL trước khi phát ra mạng; thiết bị lưu bền vững vào hộp thư cục bộ (`SQLite WAL` trên PC, `LittleFS` trên ESP32) trước khi gửi `ACK_RECEIVED`. Tách bạch **máy đã nhận** (`ACK_RECEIVED`) khỏi **người đã xác nhận** (`ACK_USER`).
3. **100% Java từ Server tới 2 đầu Client:** Toàn bộ chuỗi vận hành chính (Server, `WebBridgeServer`, `JavaFleetManager`, Desktop `OperatorApp`, Desktop `ClientApp`, `RmiStatsMain`, `LabMain`) chạy thuần Java 24, không còn lệ thuộc cầu nối Python khi demo; giao diện Web giữ đúng vai trò chiếu **Digital Twin 3D** và điều khiển dự phòng.

*(Chi tiết định nghĩa thuật ngữ xem [`GLOSSARY.md`](../../GLOSSARY.md); quyết định kiến trúc xem [`docs/design/ADR.md`](../design/ADR.md) và [`docs/adr/`](../adr/).)*

---

## 2. Các chức năng chính và nâng cao — Tính thực tế & Ứng dụng cao

Thay vì đóng khung vào một công cụ "báo cháy chỉ dùng 1 năm 1 lần", AEGIS-EBS được định vị theo **mô hình 3 lớp thực tế thống nhất cho một tòa nhà văn phòng hiện đại**:

1. **Lớp 1 — Vận hành & An toàn tòa nhà hằng ngày (4 mức ưu tiên):** Dùng xuyên suốt từ thông báo bảo trì, sự cố hạ tầng (cúp điện, rớt mạng, rò rỉ nước) đến sơ tán khẩn cấp.
2. **Lớp 2 — Diễn tập số & Điểm danh an toàn (`Drill` & `Safety Roll-Call`):** Gắn nhãn `Exercise`, đo thời gian phản hồi thực của từng tầng/phòng và xuất báo cáo diễn tập.
3. **Lớp 3 — Kiến trúc doanh nghiệp & Chuẩn mở:** Tương thích chuẩn cảnh báo quốc tế **OASIS CAP 1.2** và chuẩn giám sát **Prometheus**.

### Bảng 4 mức ưu tiên gắn với tình huống tòa nhà thực tế (9 mẫu SOP song ngữ VI/EN)

| Mức ưu tiên | Tình huống tòa nhà thực tế (SOP Templates) | Hành vi tại Máy trạm (`ClientApp`) & Đèn còi (`ESP32-S3`) |
|---|---|---|
| **`CRITICAL`** | Cháy/khói sơ tán (`FIRE_EVAC`), rò rỉ hóa chất/khí gas (`HAZMAT_LEAK`), phong tỏa an ninh (`SECURITY_LOCKDOWN`) | Chiếm quyền ưu tiên hàng đợi ngay lập tức; thẻ đỏ nổi bật + popup; đèn đỏ nhấp nháy + còi liên hồi tới khi có `ACK_USER` |
| **`EMERGENCY`** | Cấp cứu y tế tại tầng (`MEDICAL_HELP`) | Ưu tiên cao; thẻ cam đỏ; đèn đỏ/vàng + còi khẩn nhịp trung |
| **`WARNING`** | Cúp điện cục bộ (`POWER_OUTAGE`), sự cố mạng LAN (`NET_OUTAGE`), rò rỉ nước (`WATER_LEAK`) | Thẻ vàng; đèn vàng + bíp cảnh báo nhẹ, không gây hoảng loạn |
| **`INFO`** | Bảo trì định kỳ (`PLANNED_MAINT`), **Báo an toàn (`ALL_CLEAR`)** | Thẻ xanh dương / xanh lá (`ALL_CLEAR`); tự hết hạn sau 10 phút, tắt còi và đóng popup khẩn cấp ngay |

### A. Chức năng chính (đáp ứng 6/6 yêu cầu cốt lõi của đề tài)

- **Phát cảnh báo đa đích chính xác:** Theo tòa nhà, theo tầng hoặc tới từng khu vực thực tế trong **40 nhãn phòng** (`10 tầng × 4 zone`, ví dụ `F05-A: Phòng Kỹ thuật & Hành lang A`), đóng băng danh sách đích (`target snapshot`) tại thời điểm phát.
- **Phân cấp ưu tiên chống nghẽn:** Hàng đợi `PriorityScheduler` ưu tiên `CRITICAL > EMERGENCY > WARNING > INFO` có cơ chế chống đói (anti-starvation).
- **Xác nhận 2 tầng & Điểm danh an toàn (`Safety Roll-Call`):** Phân biệt `ACK_RECEIVED` (đã lưu đĩa) và `ACK_USER` (người bấm xác nhận); màn hình điều hành liệt kê đích danh từng thiết bị & tên phòng **chưa xác nhận** theo thời gian thực.
- **Gửi lại bền bỉ & Khôi phục sự cố:** Retry lũy thừa `3s / 6s / 12s + jitter` (tối đa 4 lần thử rồi `FAILED`), `deliveryId` ổn định chống trùng, tự đồng bộ `SYNC_REQUEST` khi rớt mạng nối lại và khôi phục phiên gửi dở dang sau khi server sập (`RecoveryScanner`).
- **Phân quyền RBAC theo không gian:** 4 vai trò (`SYSTEM_ADMIN`, `BUILDING_OPERATOR`, `FLOOR_OPERATOR`, `EMPLOYEE`), kiểm soát chặt ở server từng lệnh trên wire; duyệt/thu hồi quyền và khóa tài khoản có hiệu lực tức thời.
- **Nhật ký truy vết bất biến (`Audit Trail`):** Ghi append-only trong cùng transaction DB với mọi lệnh phát, xác nhận, báo SOS và thao tác quản trị.

### B. Chức năng nâng cao tạo giá trị ứng dụng thực tế

- **Vòng ứng phó khép kín 2 chiều (`SOS → Escalate → Roll-Call → Update → All-Clear`):** Nhân viên bấm nút vật lý trên ESP32-S3 (giữ 3 giây) hoặc nút `🆘 BÁO SỰ CỐ / SOS` trên `ClientApp` → trung tâm chỉ huy nhận tức thời kèm đúng phòng xác thực từ phiên TLS → **1-click Escalate** thành cảnh báo toàn tầng/tòa nhà → **Update** chỉ dẫn mới (revision 2) → **1-click All-Clear** (lệnh kép `ALERT_CANCEL` + `INFO/ALL_CLEAR` 10 phút, tắt còi & đóng popup ngay).
- **Cặp giao diện chỉ huy chuyên nghiệp:** Desktop **JavaFX `OperatorApp`** 3 tab (điều hành, hộp thư SOS, quản trị Admin) chạy từ laptop thứ hai qua TLS `--host auto`, kết hợp **Dashboard Web 3D Digital Twin** (Three.js 10 tầng × 4 zone đổi màu từ trạng thái thật, Timeline/Replay, Chaos Lab, Delivery Funnel).
- **Cấp phát thiết bị mới an toàn (`Device Enrollment`) & Ngắt phiên tức thời:** Admin đăng ký thiết bị mới vào phòng bất kỳ, hệ thống sinh mật khẩu ngẫu nhiên Argon2id trả về **đúng 1 lần duy nhất**; vô hiệu hóa thiết bị hoặc người dùng sẽ ngắt kết nối socket hiện tại ngay lập tức.
- **Thiết bị phần cứng thật ESP32-S3 (`Zone Beacon`):** Vi điều khiển chạy chung giao thức EBSP/2.0 TLS ghim chứng chỉ, hộp thư bền vững LittleFS, màn hình cảm ứng, 3 LED, còi và nút ACK/SOS vật lý — chứng minh giao thức không phụ thuộc JVM.
- **Chuẩn công nghiệp & Khả năng tích hợp:** Xuất cảnh báo chuẩn **OASIS CAP 1.2** (`/cap/active`, `/cap/{id}.xml` có `<responseType>AllClear</responseType>` / `Evacuate`, đã kiểm định bằng XSD chính thức), xuất chỉ số **Prometheus** (`/metrics`, `/healthz`) và dịch vụ thống kê **Java RMI** (`./run rmi`).

---

## 3. Ưu điểm nổi bật của dự án

### So sánh trực diện với các hướng làm phổ biến

| Tiêu chí | App Socket Chat / UDP Broadcast cơ bản | App dùng Cloud Push (Firebase) / MQTT Broker | **AEGIS-EBS (Dự án này)** |
|---|---|---|---|
| **Nền tảng LTM (70%)** | Thường chỉ dừng ở TCP text hoặc UDP không tin cậy | Broker che khuất toàn bộ cơ chế socket, framing, retry | **Tự cài đặt trọn vẹn EBSP/2.0** trên `Socket`/`ServerSocket`/`DatagramSocket`/`MulticastSocket`/`ObjectOutputStream`/RMI |
| **Hoạt động khi mất Internet / sự cố điện lưới** | Hoạt động trong LAN nhưng dễ mất gói, không có retry/tombstone | **Tê liệt** khi mất Internet (Cloud Push) hoặc phụ thuộc broker ngoài | **Chạy độc lập 100% trong LAN**, tự khôi phục sau rớt mạng/sập server nhờ SQLite WAL + `SYNC` |
| **Ngữ nghĩa xác nhận** | Không có hoặc chỉ dừng ở TCP ACK (mới tới OS, chưa tới người) | MQTT QoS 1/2 chỉ biết broker/client đã nhận, không biết người đã đọc | **ACK 2 tầng tách biệt** (`ACK_RECEIVED` ≠ `ACK_USER`) + **Điểm danh chưa xác nhận** theo phòng thật |
| **Chống giả mạo & Bảo mật LAN** | Gửi bản rõ, ai trong LAN cũng có thể phát broadcast giả | Phụ thuộc cấu hình broker/cloud | **TLS ghim chứng chỉ**, **Ed25519 ký multicast**, **Argon2id**, **Rate-limit theo IP**, **RBAC kiểm ở server** |
| **Tính thực tế & Khả năng mở rộng** | Thường chỉ có 1 màn hình console | Thường thiếu tương tác hiện trường vật lý | **4 giao diện theo vai trò + phần cứng ESP32-S3 thật** + chuẩn **OASIS CAP 1.2** & **Prometheus** |

### Sáu ưu điểm cốt lõi dễ kiểm chứng trực tiếp khi bảo vệ

1. **Làm chủ hoàn toàn giao thức tầng ứng dụng:** Tự thiết kế khung `4-byte length + strict UTF-8 JSON` chống gói tách/dính và chống cấp phát quá bộ nhớ (chặn frame > 64 KiB trước khi cấp phát).
2. **Độ tin cậy được kiểm chứng bằng số liệu đo thật, không chỉ lý thuyết:** Chứng minh được bằng thí nghiệm `CRITICAL` vượt 10.000 lượt `INFO` trong 176,5 ms và chịu tải 150 client p95 ~0,5 s không rơi gói.
3. **An toàn theo chiều sâu trong mạng nội bộ:** Chặn giả mạo máy chủ (truststore pinning), chặn giả mạo gói multicast (chữ ký Ed25519 + cửa sổ 30 giây), chặn dò mật khẩu trước bước băm Argon2id, khóa tài khoản/thiết bị cắt phiên ngay.
4. **Tính thực tế cao ở cả vận hành thường nhật lẫn khẩn cấp:** Không chờ hỏa hoạn mới dùng; nhân viên báo sự cố hai chiều (`SOS`), điều hành viên phản hồi chỉ bằng 1 chạm (`Escalate` → `Update` → `All-Clear`).
5. **Tương tác đa nền tảng & Phần cứng thật:** Một giao thức EBSP/2.0 phục vụ đồng thời JavaFX trên macOS/Windows, trình duyệt Web 3D và vi điều khiển C++ ESP32-S3.
6. **Kỷ luật kỹ thuật & Khả năng kiểm thử cao:** 488 bài kiểm thử tự động (chạy xanh 100% trên CI), tách biệt logic lõi không I/O (`aegis-core`), peer-review chéo từng module và bằng chứng đo đạc lưu vết kèm commit SHA.

---

## 4. Tự đánh giá mức độ hoàn thiện (Thang 70% Nền tảng · 30% Hoàn thiện)

### A. Đánh giá Kiến thức nền tảng Lập trình mạng (70%)

Phủ trọn vẹn **9/9 bài của giáo trình CMP180** (chi tiết từng lớp và test xem [`COURSE-MAP.md`](COURSE-MAP.md)):

| Bài CMP180 | Hiện thực trọng tâm trong AEGIS-EBS | Chứng minh trực tiếp |
|---|---|---|
| **Bài 1 — Mô hình Client–Server, TCP/UDP, Cổng** | 7 cổng phân tầng rõ ràng (`9443` TLS, `9444` WS, `9445` Bridge, `9446` RMI, `9447` HTTP, `9998` Multicast, `9999` Discovery) | Banner `./run` + `TlsLoopbackIntegrationTest` |
| **Bài 2 — Luồng I/O, `DataInputStream.readFully`** | `FrameCodecImpl` đọc tiền tố 4 byte BE, xử lý partial/coalesced stream & strict UTF-8 | `FrameCodecStreamTest` (tách từng 1 byte) |
| **Bài 3 — Đa luồng, đồng bộ hóa, Producer–Consumer** | Virtual threads mỗi phiên + `BoundedWriterQueue` (256, slow-client eviction), `PriorityScheduler`, `AckLedger` | `BoundedWriterQueueTest`, `PrioritySchedulerTest` |
| **Bài 4 — `InetAddress`, `NetworkInterface`** | Tự động duyệt card mạng IPv4 LAN (`detectLanAddress`), kiểm địa chỉ multicast lớp D | `MulticastLoopbackTest` |
| **Bài 5 — `Socket` / `ServerSocket`** | `TlsGateway` (`SSLServerSocket`), `OperatorSession`/`AlertClientEngine` (`SSLSocket`), `AlertArchive` (`ServerSocket`) | `ClientTlsSmokeTest`, `OperatorSessionTest` |
| **Bài 6 — Đa client & Tuần tự hóa đối tượng** | Đa client tương tranh; `AlertArchive` truyền `ArrayList<AlertContent>` qua `ObjectOutputStream` + `ObjectInputFilter` allow-list | `AlertArchiveTest` (chặn class lạ) |
| **Bài 7 — `DatagramSocket` & Broadcast** | `DiscoveryServer`/`DiscoveryClient` (`DISCOVER_EBS` cổng 9999 kèm nonce echo) → dùng ngay cho `--host auto` | `DiscoveryTrustTest`, `run.cmd operator-ui auto` |
| **Bài 8 — `MulticastSocket`, lớp D, TTL** | Phát 1 gói `ALERT_HINT` tới `239.10.10.10:9998` (TTL 1) ký Ed25519; benchmark TCP vs Multicast | `MulticastWakeupTest`, dòng **Fast channel** |
| **Bài 9 — Java RMI** | `EbsStatsService` / `EbsStatsServer` (`rmi://127.0.0.1:9446/EbsStats`) chỉ đọc + `ObjectInputFilter` | `RmiStatsIntegrationTest`, `./run rmi` |

### B. Đánh giá Mức độ hoàn thiện, Chuyên nghiệp & Tính ứng dụng (30%)

| Khía cạnh | Mức độ hoàn thiện hiện tại (đã kiểm chứng) | Bằng chứng cụ thể |
|---|---|---|
| **Chức năng & Độ ổn định** | **488/488 test tự động PASS** (0 fail, 0 skip): 444 test Java (`mvn verify` trên 7 module) + 23 test Dashboard (`npm test` + Vite build) + 21 test kịch bản Python; firmware ESP32-S3 build PlatformIO sạch (Flash 20,6%, RAM 17,9%). | GitHub Actions CI + `docs/reviews/` + `docs/evidence/verify/` |
| **Giao diện & Trải nghiệm (UX)** | **4 giao diện chuyên biệt theo vai trò:** (1) Dashboard 3D Digital Twin + Command Center Web song ngữ VI/EN; (2) Desktop JavaFX `OperatorApp` dark-mode 3 tab (Command & Roll-Call, SOS Inbox, Admin Console); (3) Desktop JavaFX `ClientApp` với Hero Card đổi màu theo ưu tiên, tên phòng thật, tự đóng popup khi All-Clear & nút SOS; (4) Giao diện màn hình cảm ứng + 3 LED + còi trên ESP32-S3. | Chạy live 2 máy thật + ESP32-S3 ([`DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md)) |
| **Hiệu năng & Bằng chứng đo thật** | Đo thật ngày 2026-12-23 trên Apple Silicon (`runId: cdc4c40107b1`, `12299999843e`):<br/>• **E1 (Ưu tiên):** 100 client, 100 `INFO` + 1 `CRITICAL` → trung vị `CRITICAL` **176,5 ms** (max 316,5 ms) vs `INFO` **10.939,5 ms**.<br/>• **E2 (Quy mô):** 100 client p95 **297–322 ms**; 150 client p95 **432–505 ms** (100% `ACK_RECEIVED`, 0 retry).<br/>• **E3 (Lỗi & Restart):** 4 attempt → `FAILED`; reconnect → `SYNC` → `RECEIVED`; `kill -9` giữa retry → khởi động lại gửi tiếp.<br/>• **E5 (Lịch sử dài):** 1.000 cảnh báo cũ + 100 đang hoạt động → `SYNC` trong **0,27 s**.<br/>• **Multicast (2026-11-21):** 8 subscriber × 200 tin → giảm **87,5%** lượt gửi / **97,8%** byte nguồn.<br/>• **ESP32-S3 (H01–H12):** bắt tay TLS ~309–355 ms, kiểm thử đủ CRITICAL/WARNING/INFO, ACK offline, SOS, hủy, tắt/bật server. | `docs/evidence/core/cdc4c40107b1.json`, `docs/evidence/benchmark/`, `docs/evidence/hardware/` |

### C. Giới hạn trung thực & Hướng phát triển (Trung thực học thuật)

Nhóm chủ động nêu rõ các giới hạn hiện tại khi bảo vệ để chứng minh hiểu sâu hệ thống:

1. **Một nút server duy nhất (Single-node):** Có crash recovery nhờ SQLite WAL nhưng **không phải High Availability (HA)** — máy chủ tắt là gián đoạn phát mới cho đến khi khởi động lại. *Hướng mở rộng:* chuyển lớp lưu trữ sang PostgreSQL và triển khai active-passive failover.
2. **Chứng chỉ tự ký trên LAN:** Truststore ghim chứng chỉ phù hợp mạng nội bộ khép kín, chưa có hệ thống CA nội bộ tự xoay vòng chứng chỉ (ACME/mTLS).
3. **Credential thiết bị mẫu trong môi trường lab:** Bộ thiết bị seed sẵn dùng chung mật khẩu mẫu để tiện chạy simulator (nên `ACK_USER` gắn theo thiết bị); các thiết bị thêm mới qua **Device Enrollment** đã được cấp secret ngẫu nhiên Argon2id riêng từng máy trả về đúng 1 lần.
4. **Cổng giám sát nội bộ:** WebSocket (`:9444`), Web Bridge (`:9445`), RMI (`:9446`) và HTTP CAP/Metrics (`:9447`) mặc định chỉ nghe trên loopback (`127.0.0.1`), không mở công khai ra LAN trừ khi bật cờ tường minh.
5. **Bộ nhớ hộp thư ESP32-S3:** Giữ tối đa 16 cảnh báo đồng thời trong LittleFS (khi đầy ưu tiên giữ cảnh báo mức cao hơn).

---

## 5. Gợi ý nhịp trình bày 12 phút trước Hội đồng

| Thời lượng | Nội dung | Tài liệu / Màn hình đang chiếu |
|---|---|---|
| **00:00 – 02:00** | Bài toán thực tế & **Mô hình 4 mặt phẳng** EBSP/2.0 | Sơ đồ mục 1 của hồ sơ này |
| **02:00 – 04:00** | **Chức năng chính & nâng cao** (4 mức ưu tiên, vòng khép kín SOS → All-Clear) + **Ưu điểm** | Bảng mục 2 & 3 |
| **04:00 – 10:00** | **Demo trực tiếp 2 máy thật + ESP32-S3** (4 cảnh: `WARNING` → `SOS/Escalate/Roll-Call/Update/All-Clear` → `Retry/SYNC + Fleet` → `RBAC/Enroll/RMI/CAP 1.2`) | Thực hiện theo [`DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md) |
| **10:00 – 12:00** | **Tự đánh giá 70% LTM (Bài 1–9) / 30% Hoàn thiện**, số đo E1–E5, giới hạn trung thực & Q&A | Bảng mục 4 + [`DEFENSE-QA.md`](DEFENSE-QA.md) |
