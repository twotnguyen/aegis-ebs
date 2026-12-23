# Bản đồ học phần CMP180 → AEGIS-EBS

Tài liệu này dùng khi chấm và khi bảo vệ. Mỗi bài trong giáo trình được chỉ ra **class nào hiện thực**, **test nào chứng minh** và **lệnh demo** tương ứng. Phần thứ hai liệt kê các kỹ thuật ngoài giáo trình mà hệ thống cảnh báo thật đang dùng, kèm lý do chọn.

Kiểm chứng mọi dòng bên dưới bằng `mvn -B -ntp verify` (**444 test Java**, 0 fail/error/skip; chạy lại 2026-12-24 trên macOS và CI ubuntu-latest), `npm test` trong `aegis-dashboard` (**23 test**), và `python3 scripts/test-admin-bridge.py && python3 scripts/test-task2.py` (**21 test**) — tổng **488 test tự động** + build PlatformIO firmware ESP32-S3 sạch.

## 1. Kiến thức cơ bản của giáo trình (phần 70%)

| Bài | Kỹ thuật trong giáo trình | Hiện thực trong AEGIS-EBS | Test chứng minh | Demo |
|---|---|---|---|---|
| 1 | Mô hình client–server, TCP/UDP, cổng | Server trung tâm + desktop JavaFX `OperatorApp` & `ClientApp` / simulator / dashboard 3D; cổng 9443 TLS, 9444 WS, 9445 cầu nối Java loopback, 9446 RMI, 9447 HTTP, 9998 multicast, 9999 discovery | `TlsLoopbackIntegrationTest`, `WebBridgeServerTest` | `./run` |
| 2 | Luồng I/O, `DataInputStream.readFully`, luồng lọc | `FrameCodecImpl`: tiền tố độ dài 4 byte + `readFully` (xử lý gói bị tách/dính); `BufferedReader` cho handshake WebSocket | `FrameCodecStreamTest` (tách 1 byte/lần, nhiều khung dính nhau) | — |
| 3 | Thread, `synchronized`, `wait/notify`, producer–consumer | Thread ghi riêng cho mỗi `ClientSession` + `BoundedWriterQueue`; `PriorityScheduler` / `AckLedger` dùng `synchronized`; `ScheduledExecutorService` cho retry/heartbeat | `PrioritySchedulerTest`, `AckLedgerTest`, `BoundedWriterQueueTest` | — |
| 4 | `InetAddress`, `NetworkInterface`, URL | `MulticastConfig` kiểm tra `isMulticastAddress()`; `AegisServer.detectLanAddress()` duyệt `NetworkInterface` tìm IPv4 LAN; `URI`/`HttpClient` trong test | `MulticastLoopbackTest`, `UdpChannelsIntegrationTest` | banner server in IP LAN |
| 5 | `Socket` / `ServerSocket` | `TlsGateway` (`SSLServerSocket` là lớp con của `ServerSocket`), `OperatorSession`/`AlertClientEngine`/`LoopbackEbspClient` (`SSLSocket`); `AlertArchive` dùng `ServerSocket` thuần | `TlsLoopbackIntegrationTest`, `ClientTlsSmokeTest`, `OperatorSessionTest` | `run.cmd operator-ui auto` · `run.cmd client DEV-A-F05-B-01 auto` |
| 6 | Server đa client; **tuần tự hóa đối tượng** (`ObjectOutputStream`) | Server tương tranh (virtual thread mỗi kết nối); `AlertArchive` gửi `ArrayList<AlertContent>` bằng `ObjectOutputStream`, bên nhận đọc bằng `ObjectInputStream` + `ObjectInputFilter` allow-list | `AlertArchiveTest` (vòng đi–về + class lạ bị chặn) | `LabMain archive-serve` / `archive-fetch` |
| 7 | `DatagramSocket`, broadcast | `DiscoveryServer` / `DiscoveryClient`: client broadcast `DISCOVER_EBS` lên 255.255.255.255:9999, server trả IP + cổng TLS kèm nonce | `DiscoveryNonceEchoTest`, `DiscoveryTrustTest`, `UdpChannelsIntegrationTest` | `--host auto` |
| 8 | `MulticastSocket`, nhóm lớp D, TTL | Mỗi lần publish/update, server phát đúng 1 `ALERT_HINT` tới 239.10.10.10:9998 (TTL 1); client join nhóm, nhận hint thì SYNC qua TLS | `MulticastLoopbackTest`, `UdpChannelsIntegrationTest`, `MulticastWakeupTest` | dòng **Fast channel** trên client |
| 9 | **RMI**: `Remote`, registry, stub | `EbsStatsService` (remote interface chỉ đọc) + `EbsStatsServer` (`LocateRegistry.createRegistry`, `UnicastRemoteObject.exportObject`) + CLI `RmiStatsMain` | `RmiStatsIntegrationTest` (lookup thật + chạy CLI ở JVM riêng) | `./run rmi` |

**Vì sao kênh chính không dùng `ObjectOutputStream` / RMI:** kênh phát cảnh báo phải đọc được từ nhiều nền tảng (Java server/client, trình duyệt dashboard 3D và vi điều khiển C++ ESP32-S3). Ngoài ra, deserialize object Java nhận từ mạng là lớp lỗ hổng kinh điển (gadget chain). Vì vậy kênh chính dùng JSON có khung độ dài. Bài 6 và Bài 9 vẫn được hiện thực đầy đủ, nhưng ở các dịch vụ phụ Java–Java, có `ObjectInputFilter` allow-list chặn class lạ.

## 2. Kỹ thuật thực tế ngoài giáo trình

| Kỹ thuật | Ở đâu | Vì sao thực tế dùng | Test |
|---|---|---|---|
| **TLS + ghim truststore** | `TlsGateway`, `TlsSupport` | Socket thuần trong giáo trình gửi rõ; hệ thống thật luôn mã hóa và xác thực server | `ClientTlsSmokeTest` (server lạ bị từ chối) |
| **Ký số Ed25519 (RFC 8032) cho multicast** | `HintSigner`, `MulticastWakeup` | Ai trong LAN cũng gửi được UDP; chỉ server ký được. Public key đi qua TLS trong `AUTH_RESULT`; cửa sổ 30 giây chống phát lại. Cùng ý tưởng với chữ ký số trong CAP | `HintSignerTest`, `MulticastWakeupTest`, `ClientEngineTest`, `UdpChannelsIntegrationTest` |
| **OASIS CAP 1.2 + Atom feed** | `CapXml`, `HttpApiServer` (`/cap/active`, `/cap/{id}.xml`) | Định dạng chuẩn mà FEMA IPAWS, Google Public Alerts, EU-Alert trao đổi; diễn tập gắn `status=Exercise`, cập nhật có `references`, hỗ trợ `<responseType>` (`AllClear`/`Evacuate`/`Shelter`/`Prepare`) | `CapXmlTest` (validate bằng **XSD chính thức của OASIS**), `HttpApiIntegrationTest` |
| **Prometheus `/metrics` + `/healthz`** | `HttpApiServer` | Chuẩn giám sát thực tế (Grafana/Kubernetes); counter `_total`, latency dạng summary p50/p95/p99 | `HttpApiIntegrationTest` |
| **Giới hạn tần suất đăng nhập bằng token bucket** | `AuthRateLimiter` | Chống dò mật khẩu (OWASP ASVS V2.2); kiểm tra trước Argon2id nên kẻ tấn công không đốt được CPU; đăng nhập đúng không tốn token | `AuthRateLimiterTest`, `AuthRateLimitIntegrationTest` |
| **Argon2id** | `Argon2idHasher` | Thuật toán băm mật khẩu khuyến nghị hiện nay (thay MD5/SHA trong ví dụ cũ) | `Argon2idHasherTest` |
| **RBAC theo phạm vi + lệnh quản trị trên TLS** | `RbacService`, `AdminService`, `WebBridgeServer` | Quyền, cấp phát thiết bị (`ADMIN_DEVICE_ENROLL` sinh secret Argon2id 1-lần), khóa thiết bị/tài khoản tức thời (`ADMIN_*_TOGGLE`) và nhật ký ghi trong một transaction `BEGIN IMMEDIATE`; thu hồi cắt phiên ngay lập tức | `ScopedRBACTest`, `RbacServiceTest`, `AdminCommandsIntegrationTest`, `CommandCenterProtocolTest` |
| **Giao nhận at-least-once + idempotent** | `FanoutEngine`, `DedupIndex`, ACK 2 tầng | Retry 3s/6s/12s có jitter, `deliveryId` chống trùng; tách "máy đã nhận" và "người đã đọc" | `RetryPolicyTest`, `DedupIndexTest`, `ClientEngineTest` |
| **Virtual threads (Java 21+)** | `AegisServer`, `HttpApiServer`, simulator | Cách hiện đại thay cho thread-per-connection tốn bộ nhớ trong giáo trình | `SimulatorSmokeTest` (100 agent) |
| **SQLite WAL + khôi phục sau sự cố** | `aegis-persistence`, `RecoveryScanner` | Lưu bền và đọc song song; server khởi động lại vẫn tiếp tục retry dở dang | `RecoveryScannerTest`, `TransactionalPublisherTest` |
| **WebSocket tự cài đặt (RFC 6455)** | `StatusFeedServer`, `WsConnection` | Đẩy trạng thái thời gian thực xuống dashboard 3D | `TlsLoopbackIntegrationTest` (client WS thật `TestWsClient`), `ZoneStatusTest` |
| **Thiết bị nhúng thật ESP32-S3 (Zone Beacon)** | `firmware/zone-beacon` (`EbspClient`, `Inbox` lưu LittleFS, `display`, `buzzer`, `hw_leds`) | Client EBSP/2.0 chạy trên vi điều khiển có WiFi: cùng giao thức, cùng quy tắc durable-first và ACK 2 tầng như client JavaFX; cảnh báo hiện ra bằng đèn, còi, màn hình cảm ứng, nút SOS vật lý; tự dò lại sau 30 s khi `AuthFailed` | Bài 8: kiểm `ALERT_HINT` multicast có chữ ký (nhận trực tiếp đạt khi router để Multicast Mode = Disable, H12). Thử thủ công H01–H12 (`docs/report/TEST-PLAN.md`), bằng chứng `docs/evidence/hardware/` |
| **Chaos / fault injection** | `aegis-simulator` (`FaultInjector`) | Rớt gói, trễ, trùng ACK, rớt kết nối, có seed để tái lập | `FaultInjectorTest`, `SimulatorSmokeTest` |

## 3. Kịch bản demo gợi ý (chi tiết 2 máy + ESP32-S3 xem `docs/guides/DEMO-DEFENSE-2MACHINES.md`)

1. MacBook: `./run demo reset && ./run` khởi động server Java (tích hợp cầu nối `:9445`, không dùng Python) + dashboard 3D; banner in đủ các kênh TLS, WS, multicast, discovery, RMI, HTTP.
2. Laptop Windows: `run.cmd operator-ui auto` (JavaFX Operator & Admin Console) và `run.cmd client DEV-A-F05-B-01 auto` (máy trạm nhân viên), tự tìm server qua UDP discovery (Bài 7).
3. Cảnh 1 (`WARNING`): Operator chọn mẫu SOP `POWER_OUTAGE`/`NET_OUTAGE` tầng 5 → dòng Fast channel đếm **signed hints** (Bài 8 + Ed25519), bấm Acknowledge (ACK 2 tầng) và xem bảng Live Roll-Call chưa xác nhận.
4. Cảnh 2 (`CRITICAL`): Bấm nút SOS trên ESP32-S3 hoặc `ClientApp` → tab SOS Inbox → 1-click Escalate → Update (rev 2) → 1-click All-Clear (tắt còi, đóng popup, hiện banner xanh lá).
5. Cảnh 3 (Reliability): Đóng client B hoặc chạy Java Fleet (20) + Retry demo để thấy retry `3s/6s/12s` → `FAILED`, mở lại client B để thấy `SYNC_REQUEST`.
6. Cảnh 4 (RBAC + Admin + Chuẩn công nghiệp): Thử `floor7` phát tầng 5 → `FORBIDDEN`; Enroll thiết bị mới nhận secret 1-lần; khóa tài khoản/thiết bị tức thì; chạy `./run rmi` (Bài 9); mở `http://localhost:9447/cap/active` (CAP 1.2 `<responseType>AllClear</responseType>`) và `/metrics` (Prometheus).
