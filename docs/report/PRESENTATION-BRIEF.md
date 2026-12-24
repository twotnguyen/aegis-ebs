# Hồ sơ Thuyết trình & Bảo vệ Đồ án AEGIS-EBS

> **Học phần:** CMP180 — Lập trình mạng máy tính (HUTECH)  
> **Giảng viên hướng dẫn:** ThS. Nguyễn Văn Cẩn  
> **Nhóm thực hiện:** Nguyễn Ngọc Tình (TV1) · Bùi Thanh Long Ẩn (TV2) · Nguyễn Hoàng Tùng (TV3) · Võ Thành Đông (TV4)  
> **Cấu trúc chấm điểm:** Nền tảng Lập trình mạng **70%** · Mức độ hoàn thiện, chuyên nghiệp (giao diện, chức năng & tính ứng dụng thực tế) **30%**
>
> ⚠️ **SIMULATION / TRAINING ONLY.** Nguyên mẫu học thuật phục vụ môn học; không thay thế hệ thống PCCC hoặc thiết bị an toàn sinh mạng đã được chứng nhận.

Tài liệu này tổng hợp ngắn gọn, bám sát đúng **4 câu hỏi trọng tâm giảng viên yêu cầu trình bày** trong **12,0 phút bảo vệ** (**5,5p slide + 6,0p demo sống + 0,5p kết luận**), kèm dẫn chứng mã nguồn và số liệu đo thật đã kiểm chứng ngày 24/12/2026 (`docs/evidence/verify/verify-2026-12-24.log`).

---

## 1. Mô hình của dự án là gì? *(TV1 · Slide 3)*

**AEGIS-EBS** được xây dựng theo **mô hình Client–Server tập trung dạng Modular Monolith 4 mặt phẳng** trên mạng cục bộ tòa nhà (LAN), sử dụng **giao thức ứng dụng tự thiết kế EBSP/2.0** chạy trực tiếp trên **Java Socket (`SSLServerSocket` / `SSLSocket`)**, không dùng message broker hay cloud push làm kênh chính.

```mermaid
flowchart TB
  subgraph P1["1. Command Plane (Điều hành & Quản trị)"]
    OP_FX["Desktop JavaFX OperatorApp<br/>(Laptop 2 · Operator + SOS + Admin)"]
    WEB_UI["Web Command Center + 3D Twin<br/>(Trình duyệt :5173 · Click phòng 3D)"]
    BRIDGE["Java WebBridgeServer<br/>(Loopback 127.0.0.1:9445 · Heartbeat + Auth)"]
    WEB_UI -->|HTTP Loopback + Origin Check| BRIDGE
  end

  subgraph CORE["AegisServer — Modular Monolith (Java 24 · Virtual Threads)"]
    GW["TlsGateway :9443<br/>EBSP/2.0 (4B Length + UTF-8 JSON)"]
    RTR["MessageRouter + AuthRateLimiter + ScopedRBAC"]
    ENG["AlertService · PriorityScheduler · FanoutEngine · AdminService"]
    DB[("SQLite WAL · 26 bảng<br/>Transactional Outbox + Audit")]
    OBS["WS Status :9444 · RMI :9446 (JEP 290) · CAP 1.2 / Prometheus :9447"]
    GW --> RTR --> ENG --> DB
    ENG --> OBS
  end

  subgraph P2["2. Delivery Plane (Đầu cuối nhận cảnh báo)"]
    CL_FX["Desktop JavaFX ClientApp<br/>(Máy trạm nhân viên + SOS)"]
    ESP["ESP32-S3 Zone Beacon<br/>(Màn hình · 3 LED · Còi · LAN Offline)"]
    SIM["Java Fleet Simulator<br/>(20–150+ agent + Chaos Faults)"]
  end

  subgraph P4["4. Discovery & Advisory Plane (UDP — Không tin cậy)"]
    UDP["UDP Broadcast :9999 (Tìm Server)<br/>Multicast 239.10.10.10:9998 (Scoped ALERT_HINT ký Ed25519)"]
  end

  OP_FX <-->|TLS :9443 (Pinned)| GW
  BRIDGE <-->|TLS :9443 (Pinned)| GW
  GW <-->|TLS :9443 + ACK 2 tầng| CL_FX
  GW <-->|TLS :9443 + ACK 2 tầng| ESP
  GW <-->|TLS :9443| SIM
  ENG -.->|Ký Ed25519 + scope| UDP
  UDP -.->|Lọc phạm vi → SYNC qua TLS| CL_FX
  UDP -.->|Lọc phạm vi → SYNC qua TLS| ESP
  OBS -->|WS status/1| WEB_UI
```

### Ba nguyên tắc bất biến của mô hình

1. **TLS (`:9443`) là kênh tin cậy duy nhất:** Mọi lệnh phát, cập nhật, hủy, xác nhận, báo SOS và quản trị đều đi qua một cổng TLS ghim chứng chỉ. UDP Discovery (`:9999`) và Multicast (`239.10.10.10:9998`) chỉ đóng vai trò **Advisory Hint** được ký số Ed25519 kèm phạm vi `floorNumber`/`zoneCode` — thiết bị lọc bỏ hint ngoài phạm vi của mình và luôn tải bản tin chính thức qua TLS.
2. **Durable-first & At-least-once Idempotent:** Server ghi trạng thái xuống SQLite WAL trước khi phát ra mạng; thiết bị lưu bền vững vào hộp thư cục bộ (`SQLite WAL` trên PC, `LittleFS` trên ESP32) trước khi gửi `ACK_RECEIVED`. Tách bạch **máy đã nhận** (`ACK_RECEIVED`) khỏi **người đã xác nhận** (`ACK_USER`).
3. **100% Java từ Server tới 2 đầu Client:** Toàn bộ chuỗi vận hành chính (Server, `WebBridgeServer`, `JavaFleetManager`, Desktop `OperatorApp`, Desktop `ClientApp`, `RmiStatsMain`, `LabMain`) chạy thuần Java 24, không còn lệ thuộc cầu nối Python khi demo; giao diện Web giữ đúng vai trò chiếu **Digital Twin 3D** (đỏ nhấp nháy + beacon theo `activeAlerts`, tooltip 40 phòng thật, click phòng 3D chọn đích Operator) và điều khiển dự phòng.

*(Chi tiết định nghĩa thuật ngữ xem [`GLOSSARY.md`](../../GLOSSARY.md); quyết định kiến trúc xem [`docs/design/ADR.md`](../design/ADR.md) và [`docs/adr/`](../adr/).)*

---

## 2. Các chức năng chính và nâng cao — Tính thực tế & Ứng dụng cao *(TV2 · Slide 4–5)*

Thay vì đóng khung vào một công cụ "báo cháy chỉ dùng 1 năm 1 lần", AEGIS-EBS được định vị theo **mô hình 3 lớp thực tế thống nhất cho một tòa nhà văn phòng hiện đại**:

1. **Lớp 1 — Vận hành & An toàn tòa nhà hằng ngày (4 mức ưu tiên):** Dùng xuyên suốt từ thông báo bảo trì, sự cố hạ tầng (cúp điện, rớt mạng, rò rỉ nước) đến sơ tán khẩn cấp.
2. **Lớp 2 — Diễn tập số & Điểm danh an toàn (`Drill` & `Safety Roll-Call`):** Gắn nhãn `Exercise`, đo thời gian phản hồi thực của từng tầng/phòng và xuất báo cáo diễn tập.
3. **Lớp 3 — Kiến trúc doanh nghiệp & Chuẩn mở:** Tương thích chuẩn cảnh báo quốc tế **OASIS CAP 1.2** và chuẩn giám sát **Prometheus**.

### Bảng 4 mức ưu tiên gắn với tình huống tòa nhà thực tế (9 mẫu SOP song ngữ VI/EN khớp `ServerStore.java`)

| Mức ưu tiên | Tình huống tòa nhà thực tế (SOP Templates) | Hành vi tại Máy trạm (`ClientApp`) & Đèn còi (`ESP32-S3`) |
|---|---|---|
| **`CRITICAL`** | Cháy/khói sơ tán khẩn cấp (`FIRE_EVAC`) | Chiếm quyền ưu tiên hàng đợi ngay lập tức; thẻ đỏ nổi bật + popup; đèn đỏ nhấp nháy nhanh + còi liên hồi tới khi có `ACK_USER` |
| **`EMERGENCY`** | Rò rỉ khí/hóa chất (`HAZMAT_LEAK`), An ninh / hạn chế di chuyển (`SECURITY_LOCKDOWN`), Hỗ trợ y tế khẩn cấp (`MEDICAL_HELP`) | Ưu tiên cao; thẻ cam đỏ; đèn đỏ nháy + còi khẩn nhịp trung |
| **`WARNING`** | Cúp điện đột xuất (`POWER_OUTAGE`), Gián đoạn mạng LAN (`NET_OUTAGE`), Rò rỉ nước (`WATER_LEAK`) | Thẻ vàng; đèn vàng + bíp cảnh báo nhẹ, không gây hoảng loạn |
| **`INFO`** | Bảo trì định kỳ (`PLANNED_MAINT`), **Báo an toàn (`ALL_CLEAR`)** | Thẻ xanh dương / màn hình xanh lá (`ALL_CLEAR`); tự hết hạn sau 10 phút, tắt còi và đóng popup khẩn cấp ngay |

### A. Chức năng chính (đáp ứng 6/6 yêu cầu cốt lõi của đề tài)

- **Phát cảnh báo đa đích chính xác:** Theo tòa nhà, theo tầng hoặc tới từng khu vực thực tế trong **40 nhãn phòng** (`10 tầng × 4 zone`, ví dụ `F05-A: Phòng Kỹ thuật & Hành lang A`, `F05-B: Văn phòng Kinh doanh`), đóng băng danh sách đích (`target snapshot`) tại thời điểm phát.
- **Phân cấp ưu tiên chống nghẽn:** Hàng đợi `PriorityScheduler` ưu tiên `CRITICAL > EMERGENCY > WARNING > INFO` có cơ chế chống đói (anti-starvation, `MAX_BURST = 8`).
- **Xác nhận 2 tầng & Điểm danh an toàn (`Safety Roll-Call`):** Phân biệt `ACK_RECEIVED` (đã lưu đĩa) và `ACK_USER` (người bấm xác nhận); màn hình điều hành liệt kê đích danh từng thiết bị & tên phòng **chưa xác nhận** theo thời gian thực.
- **Gửi lại bền bỉ & Khôi phục sự cố (alerts + SOS):** Retry lũy thừa `3s / 6s / 12s + jitter` (tối đa 4 lần thử rồi `FAILED`), `deliveryId` ổn định chống trùng, `FanoutEngine.resumeDevice` lập chỉ mục O(k) đẩy retry ngay khi nối lại, tự đồng bộ `SYNC_REQUEST`, khôi phục phiên gửi dở dang sau khi server sập (`RecoveryScanner`) và **tái nạp báo cáo `DEVICE_SOS` bền vững từ `audit_events` trong cửa sổ 30 phút** (không mất SOS khi server restart).
- **Phân quyền RBAC theo không gian:** Đúng **5 vai trò** trong `aegis.protocol.Role` (`SYSTEM_ADMIN`, `SECURITY_OPERATOR`, `FLOOR_MANAGER`, `EMPLOYEE`, `DEVICE`), `RbacService` tách bạch hoàn toàn quyền toàn tòa nhà (`floorId == null`) với quyền theo tầng; duyệt/thu hồi quyền và khóa tài khoản/thiết bị đóng socket TLS ngay lập tức (`SessionRegistry.closeUser()` đo sống **3,5 ms**).
- **Nhật ký truy vết bất biến (`Audit Trail`):** Ghi append-only trong cùng transaction DB với mọi lệnh phát, xác nhận, báo SOS và thao tác quản trị.

### B. Chức năng nâng cao tạo giá trị ứng dụng thực tế

- **Vòng ứng phó khép kín 2 chiều (`SOS → Escalate → Roll-Call → Update → All-Clear`):** Nhân viên bấm nút vật lý trên ESP32-S3 (giữ 3 giây) hoặc nút `🆘 BÁO SỰ CỐ / SOS` trên `ClientApp` → trung tâm chỉ huy nhận tức thời tại tab `2. Báo cáo SOS` kèm đúng phòng xác thực từ phiên TLS → bấm **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`** → kiểm tra phạm vi (Toàn tầng 5) và bấm `Phát cảnh báo (PUBLISH)` → **`Cập nhật (UPDATE)`** chỉ dẫn mới (revision 2) → **`Báo an toàn (ALL-CLEAR)`** (lệnh kép `ALERT_CANCEL` + `INFO/ALL_CLEAR` 10 phút, tắt còi & đóng popup ngay, hiện màn hình xanh lá trên cả PC lẫn ESP32).
- **Cặp giao diện chỉ huy chuyên nghiệp:** Desktop **JavaFX `OperatorApp`** 3 tab tiếng Việt tối màu (`1. Phát lệnh & Điểm danh`, `2. Báo cáo SOS`, `3. Quản trị hệ thống (Admin)`) chạy từ laptop thứ hai qua TLS `--host auto`, kết hợp **Dashboard Web 3D Digital Twin** (Three.js 10 tầng × 4 zone đổi màu đỏ nhấp nháy + beacon theo `activeAlerts`/`userAcknowledged`, tooltip 40 phòng thật, click phòng 3D chọn đích Operator, Timeline/Replay, Chaos Lab, Delivery Funnel).
- **Cấp phát thiết bị mới an toàn (`Device Enrollment`) & Ngắt phiên tức thời:** Admin đăng ký thiết bị mới vào phòng bất kỳ, hệ thống sinh mật khẩu ngẫu nhiên Argon2id trả về **đúng 1 lần duy nhất**; vô hiệu hóa thiết bị (`ADMIN_DEVICE_TOGGLE`) hoặc tài khoản (`ADMIN_USER_TOGGLE`) cắt ngay socket TLS đang mở (`closeDevice()` / `closeUser()`, đo **3,5 ms**).
- **Thiết bị phần cứng thật ESP32-S3 (`Zone Beacon`):** Vi điều khiển chạy chung giao thức EBSP/2.0 TLS ghim chứng chỉ (handshake sống **325 ms**), **đồng bộ UTC từ `SERVER_HELLO.serverTime` nên chạy 100% LAN offline không cần Internet NTP**, fallback IP tĩnh tùy chọn (`AEGIS_FALLBACK_HOST`), hộp thư bền vững LittleFS, màn hình cảm ứng hiển thị `zoneLabel` + hướng dẫn sơ tán đầy đủ + màn xanh `ALL_CLEAR`, 3 LED, còi và nút ACK/SOS vật lý.
- **Chuẩn công nghiệp & Khả năng tích hợp:** Xuất cảnh báo chuẩn **OASIS CAP 1.2** (`/cap/active`, `/cap/{id}.xml` có `<responseType>AllClear</responseType>` / `Evacuate`, đã kiểm định bằng XSD chính thức), xuất chỉ số **Prometheus** (`/metrics`, `/healthz`) và dịch vụ thống kê **Java RMI** (`./run rmi`) có JEP 290 `ObjectInputFilter` cả phía server lẫn client.

---

## 3. Ưu điểm nổi bật của dự án *(TV4 · Slide 13)*

### So sánh trực diện với các hướng làm phổ biến

| Tiêu chí | App Socket Chat / UDP Broadcast cơ bản | App dùng Cloud Push (Firebase) / MQTT Broker | **AEGIS-EBS (Dự án này)** |
|---|---|---|---|
| **Nền tảng LTM (70%)** | Thường chỉ dừng ở TCP text hoặc UDP không tin cậy | Broker che khuất toàn bộ cơ chế socket, framing, retry | **Tự cài đặt trọn vẹn EBSP/2.0** trên `Socket`/`ServerSocket`/`DatagramSocket`/`MulticastSocket`/`ObjectOutputStream`/RMI (có JEP 290 filter) |
| **Hoạt động khi mất Internet / sự cố điện lưới** | Hoạt động trong LAN nhưng dễ mất gói, không có retry/tombstone | **Tê liệt** khi mất Internet (Cloud Push) hoặc phụ thuộc broker ngoài | **Chạy độc lập 100% trong LAN** cho cả PC JavaFX lẫn **ESP32-S3** (đồng bộ giờ UTC từ `SERVER_HELLO.serverTime`, vẫn pin chặt TLS), tự khôi phục từ SQLite WAL + `SYNC` |
| **Ngữ nghĩa xác nhận** | Không có hoặc chỉ dừng ở TCP ACK (mới tới OS, chưa tới người) | MQTT QoS 1/2 chỉ biết broker/client đã nhận, không biết người đã đọc | **ACK 2 tầng tách biệt** (`ACK_RECEIVED` ≠ `ACK_USER`) + **Điểm danh chưa xác nhận** theo 40 nhãn phòng thật |
| **Chống giả mạo & Bảo mật LAN** | Gửi bản rõ, ai trong LAN cũng có thể phát broadcast giả | Phụ thuộc cấu hình broker/cloud | **TLS leaf-cert pin**, **Scoped Ed25519 multicast** (lọc ngoài tầng/zone), **Argon2id**, **Rate-limit theo IP**, **Khóa user/device ngắt socket ngay (3,5 ms)** |
| **Tính thực tế & Khả năng mở rộng** | Thường chỉ có 1 màn hình console | Thường thiếu tương tác hiện trường vật lý | **100% Java + 4 giao diện (3D click-to-target) + phần cứng ESP32-S3 thật** + chuẩn **OASIS CAP 1.2** & **Prometheus** |

### Sáu ưu điểm cốt lõi dễ kiểm chứng trực tiếp khi bảo vệ

1. **Làm chủ hoàn toàn giao thức tầng ứng dụng:** Tự thiết kế khung `4-byte length + strict UTF-8 JSON` chống gói tách/dính và chống cấp phát quá bộ nhớ (chặn frame > 64 KiB trước khi cấp phát).
2. **Độ tin cậy được kiểm chứng bằng số liệu đo thật, không chỉ lý thuyết:** Chứng minh được bằng thí nghiệm `CRITICAL` vượt 10.000 lượt `INFO` trong **176,5 ms**, chịu tải 150 client p95 ~0,5 s không rơi gói và multicast thật trên `en0` giảm **87,5% gói / 97,8% byte**.
3. **An toàn theo chiều sâu trong mạng nội bộ:** Chặn giả mạo máy chủ (truststore/firmware pinning, không `setInsecure()`), chặn giả mạo & bão `SYNC` multicast (chữ ký Ed25519 kèm phạm vi `floorNumber`/`zoneCode` + cửa sổ 30 giây), chặn dò mật khẩu trước bước băm Argon2id, khóa tài khoản/thiết bị ngắt socket ngay (**3,5 ms**), RMI gắn JEP 290 `ObjectInputFilter` cả server lẫn client.
4. **Tính thực tế cao ở cả vận hành thường nhật lẫn khẩn cấp:** Không chờ hỏa hoạn mới dùng; nhân viên báo sự cố hai chiều (`SOS`), điều hành viên phản hồi chỉ bằng 1 chạm (`Escalate` → `Update` → `All-Clear`), click trực tiếp phòng trên 3D Twin để chọn đích phát.
5. **Tương tác đa nền tảng & Phần cứng thật chạy 100% LAN offline:** Một giao thức EBSP/2.0 phục vụ đồng thời JavaFX trên macOS/Windows (`run.cmd` auto-skip build), trình duyệt Web 3D và vi điều khiển C++ ESP32-S3 (TLS 325 ms, đồng bộ giờ từ `SERVER_HELLO.serverTime`).
6. **Kỷ luật kỹ thuật & Khả năng kiểm thử cao:** **579/579 bài kiểm thử tự động xanh 100%** (`511 Java trên 76 XML + 43 Dashboard + 25 Python`), tách biệt logic lõi không I/O (`aegis-core`), peer-review chéo nhiều vòng, đánh sạch lỗi biên P2 server/dashboard và bằng chứng đo đạc lưu vết kèm commit SHA (`docs/evidence/verify/verify-2026-12-24.log`).

---

## 4. Tự đánh giá mức độ hoàn thiện (Thang 70% Nền tảng · 30% Hoàn thiện) *(TV4 · Slide 14–16)*

### A. Đánh giá Kiến thức nền tảng Lập trình mạng (70%)

Phủ trọn vẹn **9/9 bài của giáo trình CMP180** (chi tiết từng lớp và test xem [`COURSE-MAP.md`](COURSE-MAP.md)):

| Bài CMP180 | Hiện thực trọng tâm trong AEGIS-EBS | Chứng minh trực tiếp |
|---|---|---|
| **Bài 1 — Mô hình Client–Server, TCP/UDP, Cổng** | 7 cổng phân tầng rõ ràng (`9443` TLS, `9444` WS, `9445` Bridge Java, `9446` RMI, `9447` HTTP, `9998` Multicast, `9999` Discovery) | Banner `./run` + `TlsLoopbackIntegrationTest` |
| **Bài 2 — Luồng I/O, `DataInputStream.readFully`** | `FrameCodecImpl` đọc tiền tố 4 byte BE, xử lý partial/coalesced stream & strict UTF-8 | `FrameCodecStreamTest` (tách từng 1 byte) |
| **Bài 3 — Đa luồng, đồng bộ hóa, Producer–Consumer** | Virtual threads mỗi phiên + `BoundedWriterQueue` (256, slow-client eviction), `PriorityScheduler`, `AckLedger` | `BoundedWriterQueueTest`, `PrioritySchedulerTest` |
| **Bài 4 — `InetAddress`, `NetworkInterface`** | Tự động duyệt card mạng IPv4 LAN (`detectLanAddress`), kiểm địa chỉ multicast lớp D *(không dùng `URL`/`URLConnection` trên kênh chính)* | `MulticastLoopbackTest` |
| **Bài 5 — `Socket` / `ServerSocket`** | `TlsGateway` (`SSLServerSocket`), `OperatorSession`/`AlertClientEngine`/`LoopbackEbspClient` (`SSLSocket`), `AlertArchive` (`ServerSocket`) | `ClientTlsSmokeTest`, `OperatorSessionTest` |
| **Bài 6 — Đa client & Tuần tự hóa đối tượng** | Đa client tương tranh; `AlertArchive` truyền `ArrayList<AlertContent>` qua `ObjectOutputStream` + `ObjectInputFilter` allow-list | `AlertArchiveTest` (chặn class lạ) |
| **Bài 7 — `DatagramSocket` & Broadcast** | `DiscoveryServer`/`DiscoveryClient` (`DISCOVER_EBS` cổng 9999 kèm nonce echo) → dùng ngay cho `--host auto` | `DiscoveryTrustTest`, `run.cmd operator-ui auto` |
| **Bài 8 — `MulticastSocket`, lớp D, TTL** | Phát 1 gói scoped `ALERT_HINT` (`floorNumber`/`zoneCode`) tới `239.10.10.10:9998` (TTL 1) ký Ed25519; benchmark `en0` thật | `MulticastWakeupTest`, `AlertHintScopeTest`, dòng **Fast channel** |
| **Bài 9 — Java RMI** | `EbsStatsService` / `EbsStatsServer` (`rmi://127.0.0.1:9446/EbsStats`) chỉ đọc + JEP 290 `ObjectInputFilter` cả **server lẫn client** | `RmiStatsIntegrationTest`, `./run rmi` |

### B. Đánh giá Mức độ hoàn thiện, Chuyên nghiệp & Tính ứng dụng (30%)

| Khía cạnh | Mức độ hoàn thiện hiện tại (đã kiểm chứng 24/12/2026) | Bằng chứng cụ thể |
|---|---|---|
| **Chức năng & Độ ổn định** | **579/579 test tự động PASS** (0 fail, 0 error, 0 skip): **511 Java** trên **76 XML** (`protocol` 57 · `core` 76 · `persistence` 59 · `network-lab` 52 · `server` 165 · `client` 82 · `simulator` 20) + **43 Dashboard** (`8 i18n + 35 logic`, Vite 8.3.8 build OK) + **25 Python** (`11 + 14`). SOS bền vững 30p qua server restart (`audit_events`) & hardening P2 (`Tier1PolishTest`). Firmware ESP32-S3 kiểm chứng biên dịch & nạp sống (RAM **17,9%** `58.556 B`, Flash **20,7%** `1.358.187 B`). | `docs/evidence/verify/verify-2026-12-24.log` + `docs/reviews/` |
| **Giao diện & Trải nghiệm (UX)** | **4 giao diện chuyên biệt theo vai trò:** (1) Dashboard 3D Digital Twin (nhấp nháy đỏ + beacon theo `activeAlerts`/`userAcknowledged`, tooltip 40 phòng thật, click phòng 3D chọn đích Operator, HUD `aria-pressed` độc lập, 1 Legend 5 trạng thái có `INFO #38bdf8`, 100% song ngữ VI/EN, Audit filter khớp chuỗi server) + Command Center Web; (2) Desktop JavaFX `OperatorApp` dark-mode 3 tab tiếng Việt (`"— Toàn tầng —"`); (3) Desktop JavaFX `ClientApp` Hero Card đổi màu ưu tiên, giữ ưu tiên popup khi `SYNC`, nhãn phòng thật (`Văn phòng Kinh doanh`), tự đóng popup khi All-Clear & nút SOS; (4) Màn hình cảm ứng + màn xanh `ALL_CLEAR` + 3 LED + còi trên ESP32-S3. | Chạy live 2 máy thật + ESP32-S3 ([`DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md)) |
| **Hiệu năng & Bằng chứng đo thật** | Đo thật trên Apple Silicon macOS 15.7.3:<br/>• **E1 (Ưu tiên, 23/12):** 100 client, 100 `INFO` + 1 `CRITICAL` → trung vị `CRITICAL` **176,5 ms** (max 316,5 ms) vs `INFO` **10.939,5 ms**.<br/>• **E2 (Quy mô, 23/12):** 100 client p95 **297–322 ms**; 150 client p95 **432–505 ms** (100% `ACK_RECEIVED`, 0 retry).<br/>• **E3 (Lỗi & Restart, 23/12):** 4 attempt → `FAILED`; reconnect → `SYNC` → `RECEIVED`; `kill -9` giữa retry → khởi động lại gửi tiếp.<br/>• **E5 (Lịch sử dài, 23/12):** 1.000 cảnh báo cũ + 100 đang hoạt động → `SYNC` trong **0,27 s**.<br/>• **Multicast thật trên `en0` (24/12):** 8 subscriber × 200 tin × 512 B → TCP 1.600 writes / 823.872 B vs Multicast 200 writes / 17.892 B (**−87,5% writes, −97,8% bytes**, 1.600/1.600 recv).<br/>• **ESP32-S3 thật (24/12) & Smoke sống:** TLS handshake **325 ms** + sync UTC từ `SERVER_HELLO`; `adminUserToggle(false)` ngắt socket trong **3,5 ms**; kiểm thử phần cứng `H01–H09, H11–H12 (trừ H10 chưa thử)`. | `docs/evidence/core/cdc4c40107b1.json`, `docs/evidence/benchmark/fanout-report.json`, `docs/evidence/benchmark/12299999843e/`, `docs/evidence/verify/verify-2026-12-24.log`, `docs/evidence/hardware/` |

### C. Giới hạn trung thực & Hướng phát triển (Trung thực học thuật)

Nhóm chủ động nêu rõ các giới hạn hiện tại khi bảo vệ để chứng minh hiểu sâu hệ thống:

1. **Một nút server duy nhất (Single-node):** Có crash recovery nhờ SQLite WAL nhưng **không phải High Availability (HA)** — máy chủ tắt là gián đoạn phát mới cho đến khi khởi động lại. *Hướng mở rộng:* chuyển lớp lưu trữ sang PostgreSQL và triển khai active-passive failover.
2. **Chứng chỉ tự ký leaf-cert pin trên LAN:** Truststore/firmware ghim đúng leaf certificate phù hợp mạng LAN khép kín (chưa bật hostname verification trên raw `SSLSocket` LAN, chưa có CA nội bộ tự xoay vòng ACME/mTLS).
3. **Credential thiết bị mẫu trong môi trường lab:** Bộ thiết bị seed sẵn dùng chung mật khẩu mẫu để tiện chạy simulator (nên `ACK_USER` gắn theo thiết bị); các thiết bị thêm mới qua **Device Enrollment** đã được cấp secret ngẫu nhiên Argon2id riêng từng máy trả về đúng 1 lần.
4. **Cổng giám sát nội bộ:** WebSocket (`:9444`), Web Bridge (`:9445`, đã có auth `/api/fleet/*` + Origin allowlist), RMI (`:9446`, có JEP 290 filter) và HTTP CAP/Metrics (`:9447`) mặc định chỉ nghe trên loopback (`127.0.0.1`), không mở công khai ra LAN trừ khi bật cờ tường minh.
5. **Nguyên mẫu phần cứng ESP32-S3:** Hộp thư LittleFS giữ tối đa 16 cảnh báo đồng thời (khi đầy ưu tiên giữ cảnh báo mức cao hơn); kịch bản `H10` (mất điện đột ngột giữa lúc ghi flash / nhiều board) chưa thử và chưa có cập nhật OTA từ xa.

---

## 5. Kịch bản thuyết trình 12,0 phút duy nhất & Phân vai TV1–TV4

*(Khớp 1:1 với [`SLIDES.md`](SLIDES.md), `SLIDES.pptx` và [`DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md) — tổng **5,5p Slide + 6,0p Demo + 0,5p Kết luận = 12,0 phút**.)*

| Mốc thời gian | Thời lượng | Nội dung | Người phụ trách | Màn hình / Tài liệu |
|---|---:|---|---|---|
| **00:00 – 01:00** | 1,0p | **Slide 1** (câu chuyện mở đầu 15s + disclaimer) & **Slide 3** (**Câu hỏi 1 — Mô hình 4 mặt phẳng**) | **TV1** | `SLIDES.pptx` (Slide 1, 3) |
| **01:00 – 02:25** | 1,4p | **Slide 4** (**Câu hỏi 2A — 6/6 chức năng chính**) & **Slide 5** (**Câu hỏi 2B — 4 mức SOP + vòng khép kín 2 chiều**) | **TV2** | `SLIDES.pptx` (Slide 4, 5) |
| **02:25 – 03:35** | 1,2p | **Slide 6** (EBSP/2.0 · 37 loại) & **Slide 7** (Luồng cảnh báo · ACK 2 tầng · 3 số neo `176,5 ms` / `2 tầng ACK` / `0,27 s`) | **TV1** | `SLIDES.pptx` (Slide 6, 7) |
| **03:35 – 05:30** | 1,9p | **Slide 13** (**Câu hỏi 3 — Ưu điểm**) · **Slide 14** (**70% Bài 1–9**) · **Slide 15** (**30% · 579 test · E1–E5**) · **Slide 16** (Hạn chế trung thực) | **TV4** | `SLIDES.pptx` (Slide 13–16) |
| **05:30 – 09:00** | **3,5p** | **Demo Cảnh 1+2 (gộp):** `WARNING` (`POWER_OUTAGE` tầng 5, Roll-Call sạch `2/2`) → `SOS` ESP32 → `Escalate` `CRITICAL` → 3D nhấp nháy & click phòng → `UPDATE` rev 2 → `ALL-CLEAR` xanh lá | **TV1, TV2, TV3** | MacBook 3D Twin + Laptop 2 + ESP32-S3 ([`DEMO-DEFENSE-2MACHINES.md`](../guides/DEMO-DEFENSE-2MACHINES.md)) |
| **09:00 – 10:30** | **1,5p** | **Demo Cảnh 3:** Đóng `ClientApp` / Java Fleet (20) + Retry `3s/6s/12s` → `FAILED` → Mở lại tự `SYNC` + dẫn chứng E1/E2/E5 & Multicast `en0` | **TV4, TV3** | Web Funnel + Laptop 2 `ClientApp` |
| **10:30 – 11:30** | **1,0p** | **Demo Cảnh 4:** `floor7` `FORBIDDEN` · Admin Enroll 1-lần + khóa user ngắt socket ngay (`3,5 ms`) · `./run rmi` · `/cap/active` & `/metrics` | **TV2, TV4** | Laptop 2 Admin tab + MacBook Terminal & Browser |
| **11:30 – 12:00** | **0,5p** | **Slide 17:** Kết luận 3 trụ cột & Mời Hội đồng đặt câu hỏi *(nhảy sang Slide 2, 8–12 `[Phụ lục / Q&A]` khi cần)* | **TV4** | `SLIDES.pptx` (Slide 17) + [`DEFENSE-QA.md`](DEFENSE-QA.md) |
