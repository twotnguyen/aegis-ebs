# Bản đồ học phần CMP180 → AEGIS-EBS

Tài liệu này dùng khi chấm và khi bảo vệ. Mỗi bài trong giáo trình được chỉ ra **class nào hiện thực**, **test nào chứng minh** và **lệnh demo** tương ứng. Phần thứ hai liệt kê các kỹ thuật ngoài giáo trình mà hệ thống cảnh báo thật đang dùng, kèm lý do chọn.

Kiểm chứng mọi dòng bên dưới bằng `mvn -o test` (408 test Java chạy, 1 bỏ qua trên Windows; chạy lại 2026-12-22), `npm test` trong `aegis-dashboard` (23 test), và `python3 scripts/test-admin-bridge.py` / `scripts/test-task2.py`.

## 1. Kiến thức cơ bản của giáo trình (phần 70%)

| Bài | Kỹ thuật trong giáo trình | Hiện thực trong AEGIS-EBS | Test chứng minh | Demo |
|---|---|---|---|---|
| 1 | Mô hình client–server, TCP/UDP, cổng | Server trung tâm + client JavaFX / simulator / dashboard; cổng 9443 TLS, 9444 WS, 9446 RMI, 9447 HTTP, 9998 multicast, 9999 discovery | `TlsLoopbackIntegrationTest` | `./run` |
| 2 | Luồng I/O, `DataInputStream.readFully`, luồng lọc | `FrameCodecImpl`: tiền tố độ dài 4 byte + `readFully` (xử lý gói bị tách/dính); `BufferedReader` cho handshake WebSocket | `FrameCodecStreamTest` (tách 1 byte/lần, nhiều khung dính nhau) | — |
| 3 | Thread, `synchronized`, `wait/notify`, producer–consumer | Thread ghi riêng cho mỗi `ClientSession` + `BoundedWriterQueue`; `PriorityScheduler` / `AckLedger` dùng `synchronized`; `ScheduledExecutorService` cho retry/heartbeat | `PrioritySchedulerTest`, `AckLedgerTest`, `BoundedWriterQueueTest` | — |
| 4 | `InetAddress`, `NetworkInterface`, URL | `MulticastConfig` kiểm tra `isMulticastAddress()`; `AegisServer.detectLanAddress()` duyệt `NetworkInterface` tìm IPv4 LAN; `URI`/`HttpClient` trong test | `MulticastLoopbackTest`, `UdpChannelsIntegrationTest` | banner server in IP LAN |
| 5 | `Socket` / `ServerSocket` | `TlsGateway` (`SSLServerSocket` là lớp con của `ServerSocket`), client `SSLSocket`; `AlertArchive` dùng `ServerSocket` thuần | `TlsLoopbackIntegrationTest`, `ClientTlsSmokeTest` | `./run client DEV-A-F05-B-01 auto` |
| 6 | Server đa client; **tuần tự hóa đối tượng** (`ObjectOutputStream`) | Server tương tranh (virtual thread mỗi kết nối); `AlertArchive` gửi `ArrayList<AlertContent>` bằng `ObjectOutputStream`, bên nhận đọc bằng `ObjectInputStream` + `ObjectInputFilter` allow-list | `AlertArchiveTest` (vòng đi–về + class lạ bị chặn) | `LabMain archive-serve` / `archive-fetch` |
| 7 | `DatagramSocket`, broadcast | `DiscoveryServer` / `DiscoveryClient`: client broadcast `DISCOVER_EBS` lên 255.255.255.255:9999, server trả IP + cổng TLS kèm nonce | `DiscoveryNonceEchoTest`, `DiscoveryTrustTest`, `UdpChannelsIntegrationTest` | `--host auto` |
| 8 | `MulticastSocket`, nhóm lớp D, TTL | Mỗi lần publish/update, server phát đúng 1 `ALERT_HINT` tới 239.10.10.10:9998 (TTL 1); client join nhóm, nhận hint thì SYNC qua TLS | `MulticastLoopbackTest`, `UdpChannelsIntegrationTest`, `MulticastWakeupTest` | dòng **Fast channel** trên client |
| 9 | **RMI**: `Remote`, registry, stub | `EbsStatsService` (remote interface chỉ đọc) + `EbsStatsServer` (`LocateRegistry.createRegistry`, `UnicastRemoteObject.exportObject`) + CLI `RmiStatsMain` | `RmiStatsIntegrationTest` (lookup thật + chạy CLI ở JVM riêng) | `./run rmi` |

**Vì sao kênh chính không dùng `ObjectOutputStream` / RMI:** kênh phát cảnh báo phải đọc được từ Python (bridge), trình duyệt (dashboard) và Java. Ngoài ra, deserialize object Java nhận từ mạng là lớp lỗ hổng kinh điển (gadget chain). Vì vậy kênh chính dùng JSON có khung độ dài. Bài 6 và Bài 9 vẫn được hiện thực đầy đủ, nhưng ở các dịch vụ phụ Java–Java, có filter chặn class lạ.

## 2. Kỹ thuật thực tế ngoài giáo trình

| Kỹ thuật | Ở đâu | Vì sao thực tế dùng | Test |
|---|---|---|---|
| **TLS + ghim truststore** | `TlsGateway`, `TlsSupport` | Socket thuần trong giáo trình gửi rõ; hệ thống thật luôn mã hóa và xác thực server | `ClientTlsSmokeTest` (server lạ bị từ chối) |
| **Ký số Ed25519 (RFC 8032) cho multicast** | `HintSigner`, `MulticastWakeup` | Ai trong LAN cũng gửi được UDP; chỉ server ký được. Public key đi qua TLS trong `AUTH_RESULT`; cửa sổ 30 giây chống phát lại. Cùng ý tưởng với chữ ký số trong CAP | `HintSignerTest`, `MulticastWakeupTest`, `ClientEngineTest`, `UdpChannelsIntegrationTest` |
| **OASIS CAP 1.2 + Atom feed** | `CapXml`, `HttpApiServer` (`/cap/active`, `/cap/{id}.xml`) | Định dạng chuẩn mà FEMA IPAWS, Google Public Alerts, EU-Alert trao đổi; diễn tập gắn `status=Exercise`, cập nhật là `Update` có `references` | `CapXmlTest` (validate bằng **XSD chính thức của OASIS**), `HttpApiIntegrationTest` |
| **Prometheus `/metrics` + `/healthz`** | `HttpApiServer` | Chuẩn giám sát thực tế (Grafana/Kubernetes); counter `_total`, latency dạng summary p50/p95/p99 | `HttpApiIntegrationTest` |
| **Giới hạn tần suất đăng nhập bằng token bucket** | `AuthRateLimiter` | Chống dò mật khẩu (OWASP ASVS V2.2); kiểm tra trước Argon2id nên kẻ tấn công không đốt được CPU; đăng nhập đúng không tốn token | `AuthRateLimiterTest`, `AuthRateLimitIntegrationTest` |
| **Argon2id** | `Argon2idHasher` | Thuật toán băm mật khẩu khuyến nghị hiện nay (thay MD5/SHA trong ví dụ cũ) | `Argon2idHasherTest` |
| **RBAC theo phạm vi + lệnh admin phía server** | `RbacService`, `AdminService` | Quyền và nhật ký ghi trong một transaction `BEGIN IMMEDIATE`; thu hồi có hiệu lực ngay lệnh kế tiếp | `ScopedRBACTest`, `RbacServiceTest`, `AdminCommandsIntegrationTest` |
| **Giao nhận at-least-once + idempotent** | `FanoutEngine`, `DedupIndex`, ACK 2 tầng | Retry 3s/6s/12s có jitter, `deliveryId` chống trùng; tách "máy đã nhận" và "người đã đọc" | `RetryPolicyTest`, `DedupIndexTest`, `ClientEngineTest` |
| **Virtual threads (Java 21+)** | `AegisServer`, `HttpApiServer`, simulator | Cách hiện đại thay cho thread-per-connection tốn bộ nhớ trong giáo trình | `SimulatorSmokeTest` (100 agent) |
| **SQLite WAL + khôi phục sau sự cố** | `aegis-persistence`, `RecoveryScanner` | Lưu bền và đọc song song; server khởi động lại vẫn tiếp tục retry dở dang | `RecoveryScannerTest`, `TransactionalPublisherTest` |
| **WebSocket tự cài đặt (RFC 6455)** | `StatusFeedServer`, `WsConnection` | Đẩy trạng thái thời gian thực xuống dashboard 3D | `TlsLoopbackIntegrationTest` (client WS thật `TestWsClient`), `ZoneStatusTest` |
| **Thiết bị nhúng thật ESP32-S3 (Zone Beacon)** | `firmware/zone-beacon` (`EbspClient`, `Inbox` lưu NVS, `display`, `buzzer`, `hw_leds`) | Client EBSP/2.0 chạy trên vi điều khiển có WiFi: cùng giao thức, cùng quy tắc durable-first và ACK 2 tầng như client JavaFX; cảnh báo hiện ra bằng đèn, còi, màn hình cảm ứng, nút SOS vật lý | Bài 8: kiểm `ALERT_HINT` multicast có chữ ký (nhận trực tiếp đạt khi router để Multicast Mode = Disable, H12). Thử thủ công H01–H12 (`docs/report/TEST-PLAN.md`), bằng chứng `docs/evidence/hardware/` |
| **Chaos / fault injection** | `aegis-simulator` (`FaultInjector`) | Rớt gói, trễ, trùng ACK, rớt kết nối, có seed để tái lập | `FaultInjectorTest`, `SimulatorSmokeTest` |

## 3. Kịch bản demo gợi ý (khoảng 7 phút)

1. `./run` để chạy server + bridge + dashboard; banner in đủ các kênh: TLS, WS, multicast, discovery, RMI, HTTP.
2. Máy thứ hai: `run.cmd client DEV-A-F05-B-01 auto`, client tự tìm server (Bài 7).
3. Admin cấp quyền cho `floor7` trên dashboard (lệnh `ADMIN_GRANT_APPROVE`).
4. Publish cảnh báo: dòng Fast channel đếm **signed hints** (Bài 8 + Ed25519), popup hiện, bấm Acknowledge (ACK 2 tầng).
5. Mở `http://localhost:9447/cap/active` để xem tài liệu CAP 1.2 `Exercise`; mở `/metrics` để xem số liệu kiểu Prometheus.
6. `./run rmi` để xem thống kê qua RMI (Bài 9).
7. Gõ sai mật khẩu 11 lần để thấy `RATE_LIMITED`; tắt mạng client để thấy retry, bật lại để thấy SYNC.
