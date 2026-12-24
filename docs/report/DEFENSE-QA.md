# CÂU HỎI BẢO VỆ ĐỒ ÁN — AEGIS-EBS (kèm trả lời grounded mã nguồn)

> 18+ câu hỏi phản biện thường gặp khi bảo vệ đồ án Lập trình mạng, trả lời dựa trên mã nguồn thật.

## A. Câu hỏi nền tảng (blueprint §16)

**Q1. TCP đã tin cậy, sao còn cần ACK ứng dụng?**
TCP ACK chỉ xác nhận byte tới tầng giao vận của máy nhận, không chứng minh ứng dụng đã xử lý/lưu bền vững, và không định danh được thiết bị nào đã nhận. `ACK_RECEIVED` chỉ gửi SAU khi client commit durable inbox (`AlertClientEngine.handleAlert`: inbox.store → ACK), chứng minh bản tin đã lưu; `ACK_USER` tách biệt xác nhận con người. Server cần biết *thiết bị nào* nhận để retry đúng đích.

**Q2. Sao không dùng MQTT/Firebase?**
Mục tiêu môn CMP180 là tự xây dựng giao thức + quản lý kết nối bằng Java Socket. Dùng broker có sẵn sẽ triệt tiêu phần bị chấm (framing, đa luồng, ACK/retry, recovery). MQTT QoS1 chỉ là tham khảo nguyên lý at-least-once; ta tự cài đặt trên `Socket`/`ServerSocket`/`SSLSocket`.

**Q3. Retry có đảm bảo exactly-once?**
Không. Mạng không thể exactly-once; ta làm **at-least-once có giới hạn** (retry 3s/6s/12s, max 3) + **idempotent processing**: `deliveryId` ổn định, `alertId/revision`, client dedup (`DedupIndex`) → UI effectively-once (không popup trùng). `requestId` UNIQUE chống tạo alert trùng.

**Q4. Sao multicast chỉ là hint?**
UDP multicast không tin cậy, không xác thực, không đảm bảo tới mọi receiver. Dùng làm kênh cảnh báo chính là rủi ro an toàn. `MulticastHintPublisher` gửi `ALERT_HINT{alertId,revision,serverId,issuedAt,sig,floorNumber?,zoneCode?}` advisory có chữ ký Ed25519 bao phủ cả phạm vi `floorNumber`/`zoneCode` (Q23); client (`MulticastWakeup` & ESP32-S3) lọc bỏ hint ngoài phạm vi của mình trước khi gửi `SYNC_REQUEST`, chống bão đồng bộ toàn tòa nhà, và chỉ hiển thị nội dung lấy qua TLS đã xác thực. Multicast thật trên `en0` được đo và lưu tại `docs/evidence/benchmark/fanout-report.json` (8 sub × 200 msg × 512 B: giảm **87,5% lượt ghi / 97,8% byte nguồn** so với TCP fanout).

**Q5. Server chết thì sao?**
Single-node, không HA (ghi rõ giới hạn). Nhưng **crash recovery** bảo toàn cả cảnh báo lẫn báo cáo SOS: `TransactionalPublisher` commit alert+target+deliveries trước khi enqueue (transactional outbox), khi khởi động lại `RecoveryScanner` quét deliveries PENDING/SENT/RETRY_SCHEDULED/FAILED để giao lại. Đồng thời, báo cáo **`DEVICE_SOS` nay bền vững qua server restart**: payload JSON có cấu trúc được lưu vào `audit_events` (giữ nguyên schema 26 bảng SQLite) và `StatusFeedService.init()` tự động tái nạp các SOS trong cửa sổ **30 phút** (`SOS_TTL`) sau khi server bật lại, vẫn giữ bộ lọc theo tầng cho `FLOOR_MANAGER` — không còn mất báo cáo SOS khi restart (`Tier1PolishTest`).

**Q6. Sao chọn SQLite?**
Đơn giản, transaction tin cậy ở tải demo. WAL cho đọc đồng thời nhưng **một writer**; dùng BEGIN IMMEDIATE + busy_timeout + transaction ngắn. Chỉ chuyển PostgreSQL khi có bằng chứng nghẽn thật (đo, không đoán).

**Q7. Đo percentile latency thế nào?**
Server dùng clock đơn điệu: `ackReceipt - dispatchStart` mỗi delivery (`MetricsRegistry` nearest-rank p50/p95/p99). Tách timeout khỏi mẫu thành công để tránh bias. Mỗi run kèm runId/commit SHA/máy đo (xem `docs/evidence/benchmark/*/summary.json`).

**Q8. CAP export có tương thích chuẩn?**
Có, ở mức schema: `/cap/{id}.xml` xuất CAP 1.2 và `CapXmlTest` validate bằng `CAP-v1.2.xsd` chính thức của OASIS (namespace, trường bắt buộc, vocabulary). Chưa kiểm theo profile riêng như IPAWS-OPEN, nên không tuyên bố đạt profile đó. Chi tiết: Q24.

## B. Câu hỏi sâu kỹ thuật

**Q9. Race giữa ACK và dispatch xử lý sao?**
`FanoutEngine.sendPush` commit `recordAttempt` + `updateDispatchState(SENT)` TRƯỚC khi offer frame vào writer queue; `updateDispatchState` có rank guard (WHERE state IN PENDING/SENT/RETRY_SCHEDULED) nên ACK đến muộn không bị SENT đè lùi (ACK-only-advances). Test `ackReceivedStopsRetryCycle` ổn định.

**Q10. Idempotency của duplicate ACK?**
`DeliveryRepo.recordAck` dùng `ON CONFLICT(device_id,alert_id,revision,ack_kind) DO NOTHING`, trả cờ inserted; router đặt `duplicate=!inserted` + audit DUPLICATE. Duplicate không lỗi, không tạo row trùng.

**Q11. Recovery có vượt ngân sách retry?**
Không. `settled()` gồm FAILED; delivery FAILED recover sẽ untrack không thêm attempt (attemptCount giữ = maxAttempts). Test `recoveredFailedDeliveryGetsNoNewAttempts`.

**Q12. Transactional outbox là gì trong project?**
Persist deliveries chính là hàng đợi dispatch bền vững: insert alert/revision/targets/deliveries trong MỘT transaction, commit rồi mới enqueue mạng. Crash giữa chừng → không mất việc, recovery giao lại. Không cần bảng outbox riêng.

**Q13. Backpressure slow-client?**
`BoundedWriterQueue` 256/session, priority eviction (CRITICAL giữ chỗ), client chậm quá ngưỡng → disconnect + audit SLOW_CLIENT_DISCONNECT. Một client chậm không kẹt các client khác.

**Q14. TLS pinning hoạt động sao?**
Cần phân biệt trung thực giữa **client production trên LAN** và **mẫu kiểm định lab**:
- **Client production (`ClientApp`, `OperatorApp`, `OperatorCli`, `AlertClientEngine`):** gọi `DiscoveryClient.discoverUntrusted()` để dò IP LAN/cổng TLS, rồi mở `SSLSocket` qua `TlsSupport.clientContext()` **ghim đúng 1 chứng chỉ lá (leaf-cert) tự ký duy nhất** trong `aegis-truststore.p12` (không trust-all; server giả thiếu private key bị từ chối ngay `PKIX path building failed`). Hostname verification (`HTTPS`) chưa bật trên raw `SSLSocket` LAN để hỗ trợ IP hotspot/LAN động mà không cần sinh lại cert cho từng subnet.
- **Mẫu kiểm định phòng lab (`aegis-network-lab`):** `DiscoveryClient.discoverTrusted()` kiểm tra chặt hơn đầy đủ 4 bước: khớp nonce, TLS truststore pinned + hostname/SAN, `CN == serverId` và echo nonce trong `SERVER_HELLO` qua chính phiên TLS đó (`DiscoveryTrustTest`).

**Q15. RBAC scope enforce ở đâu?**
Server-side mỗi lệnh: `RbacService.grantsFor` đọc `role_grants` từ DB và **tách bạch hoàn toàn quyền toàn tòa nhà (`floorId == null`) với quyền xem/phát theo tầng**; `ScopedRBAC.canPublish(role,grants,building,floor)` kiểm quyền deny-by-default. `FLOOR_MANAGER` chỉ thao tác đúng tầng được cấp; không bao giờ tin role/floor client gửi lên. Target snapshot bất biến lúc activate (`RbacServiceTest` 8/8).

**Q16. Framing chống oversize/fragment?**
`FrameCodecImpl` đọc uint32 BE, chặn L>65536 TRƯỚC cấp phát; `readFully` xử lý partial; nhiều frame dính nhau đọc tuần tự đúng ranh giới; UTF-8 REPORT + JSON single object + version/type validate. Test fragment/coalesce/oversize/invalid.

**Q17. Dedup revision hoạt động sao?**
`DedupIndex.seen(alertId,revision,deviceId)`: revision ≤ max đã thấy → duplicate/stale (suppress display, vẫn re-ACK); revision mới hơn → deliver. Seed từ durable inbox kể cả tombstone. Cancel tombstone chặn alert cũ hồi sinh.

**Q18. Vì sao timestamp fixed-width?**
SQLite so sánh TEXT lexicographic; ISO instant variable-width (`.5Z` vs `.500Z`) sai thứ tự. `Sql.TS`/`Json.ts` dùng appendInstant(9) nano fixed-width → ordering/expiry đúng.

**Q19. Đa luồng mô hình gì?**
Accept loop + reader mỗi kết nối + bounded writer thread/session; `ExecutorService`/virtual threads cho simulator fleet. Không nhiều thread ghi xen kẽ byte một socket. PriorityScheduler toàn cục + queue mỗi session.

**Q20. Đo multicast vs TCP thế nào, kết quả?**
`FanoutBenchmark`: TCP fanout gửi full content N×M lần; multicast gửi M hint (1 bản link nguồn, kernel/switch nhân bản). Đo publisher packets/bytes vs received copies + latency. Kết quả thật trên `en0` (`docs/evidence/benchmark/fanout-report.json`, 24/12/2026, 8 sub × 200 msg × 512 B): TCP 1.600 writes / 823.872 B vs Multicast 200 writes / 17.892 B (**−87,5% writes / −97,8% bytes**, 1.600/1.600 recv, wall 25 ms vs 36 ms). Caveat trung thực: multicast thắng ở số bản sao/byte trên link nguồn (chưa gồm bước fetch TLS), không tuyên bố multicast thay được độ tin cậy của TCP.

## C. Câu hỏi về phần bổ sung (Bài 6, Bài 9, kỹ thuật ngoài giáo trình)

Bảng đối chiếu đầy đủ Bài 1–9 → class → test → demo: `docs/report/COURSE-MAP.md`.

**Q21. Bài 6 (tuần tự hóa đối tượng) nằm ở đâu? Sao kênh chính lại dùng JSON?**
`AlertArchive` (aegis-network-lab): server `ObjectOutputStream.writeObject(ArrayList<AlertContent>)`, client `ObjectInputStream.readObject()` có `ObjectInputFilter` chỉ cho `ArrayList`, `AlertContent`, `java.lang.*`, giới hạn độ sâu/byte. `AlertArchiveTest` chứng minh vòng đi–về và chặn class lạ (`InvalidClassException`). Kênh chính dùng JSON vì phải tương tác đa nền tảng giữa Java (`OperatorApp`/`ClientApp`), trình duyệt Web 3D và **vi điều khiển C++ ESP32-S3**, đồng thời deserialize object Java nhận từ mạng là lỗ hổng gadget chain kinh điển. Demo: `LabMain archive-serve` rồi `archive-fetch`.

**Q22. Bài 9 (RMI) dùng thế nào, có an toàn không?**
`EbsStatsService extends Remote` có 3 hàm chỉ đọc: `overview()`, `activeAlerts()`, `recentAudit(n)`. `EbsStatsServer` gọi `LocateRegistry.createRegistry(9446, …)` và `UnicastRemoteObject.exportObject(this, port, null, LOOPBACK, SERVER_FILTER)` trên cùng một cổng, chỉ nghe loopback (`127.0.0.1`). Điểm bảo mật then chốt: gắn **JEP 290 `ObjectInputFilter` ở cả phía server (`EbsStatsServer.SERVER_FILTER`, chặn mọi class lạ ngay khi unmarshal tham số vào) lẫn phía client (`RmiStatsMain`, cho phép `jdk.proxy*` cho stub RMI)**. Không có hàm ghi nên chỉ quan sát được (`RmiStatsIntegrationTest` chạy CLI ở JVM riêng). Demo: `./run rmi`.

**Q23. Multicast là UDP, ai cũng gửi được. Làm sao chống giả mạo và chống bão `SYNC_REQUEST`?**
Mỗi `ALERT_HINT` được server ký Ed25519 (RFC 8032) trên chuỗi chuẩn tắc `ALERT_HINT|alertId|revision|serverId|issuedAt` (khi phát toàn tòa) hoặc `ALERT_HINT|alertId|revision|serverId|issuedAt|floorNumber|zoneCode` (khi phát theo tầng/zone — khớp từng byte giữa Java `HintSigner` và C++ ESP32 `hint_listener.cpp`). Public key chỉ đến thiết bị qua `AUTH_RESULT` trong phiên TLS đã ghim, không bao giờ qua UDP. `MulticastWakeup` và ESP32-S3 bỏ hint không ký, ký bằng khóa khác, bị sửa trường, cũ hơn 30 giây (chống phát lại) **hoặc khác `floorNumber`/`zoneCode` của thiết bị** trước khi tốn dù chỉ một `SYNC_REQUEST`. Ngay cả hint hợp lệ cũng không mang nội dung: client vẫn kéo nội dung thẩm quyền qua TLS. Test: `HintSignerTest`, `AlertHintScopeTest`, `MulticastWakeupTest`, `UdpChannelsIntegrationTest`.

**Q24. CAP 1.2 là gì, xuất ra sao, làm sao biết đúng chuẩn?**
Chuẩn OASIS để trao đổi cảnh báo khẩn cấp, được FEMA IPAWS và Google Public Alerts dùng. `CapXml` dựng `<alert>` bằng DOM (mọi chuỗi được escape): diễn tập là `status=Exercise`, revision sau là `msgType=Update` kèm `references`, bản hủy là `Cancel`. `HttpApiServer` phục vụ `/cap/active` (Atom) và `/cap/{id}.xml`. `CapXmlTest` validate bằng **CAP-v1.2.xsd chính thức của OASIS** cho cả ba loại message, kèm một test chứng minh validator thật sự từ chối XML thiếu trường.

**Q25. Chống dò mật khẩu thế nào?**
`AuthRateLimiter`: token bucket theo IP nguồn, 10 lần sai rồi 1 lần mỗi 3 giây. Chỉ đăng nhập **sai** mới trừ token, nên 150 thiết bị sau một NAT vẫn đăng nhập bình thường. Kiểm tra diễn ra trước Argon2id, nên kẻ tấn công không đốt được CPU server. Lần thứ 11 bị trả `RATE_LIMITED` kèm `retryAfterSeconds`, kể cả khi đúng mật khẩu, và được ghi audit `*_THROTTLED`. Test: `AuthRateLimiterTest` (đồng hồ giả), `AuthRateLimitIntegrationTest`.

**Q26. Giám sát hệ thống thế nào?**
`GET /metrics` theo định dạng Prometheus text 0.0.4: counter `_total` (published, ACK, retry, failed, slow client, hint đã ký), gauge (thiết bị online, phiên mở), summary độ trễ p50/p95/p99. `GET /healthz` trả 200/503 theo khả năng truy cập CSDL, dùng cho orchestrator. Ngoài ra còn RMI (`./run rmi`) và WebSocket feed cho dashboard. Test: `HttpApiIntegrationTest`.

## D. Thiết bị phần cứng (ESP32-S3 Zone Beacon)

**Q27. Thiết bị ESP32 có thật sự là client của hệ thống hay chỉ là mô hình trang trí?**
Là client EBSP/2.0 đầy đủ, chạy firmware C++ trong `firmware/zone-beacon` (RAM **17,9%** `58.556 B`, Flash **20,7%** `1.358.187 B`): tìm server bằng `DISCOVER_EBS` (UDP 9999, có fallback IP tĩnh tùy chọn `AEGIS_FALLBACK_HOST` sau 3 lần miss), bắt tay TLS ghim chứng chỉ (đo sống **325 ms** ngày 24/12/2026), đồng bộ UTC từ `SERVER_HELLO.serverTime`, `AUTH_DEVICE`, heartbeat, nhận `ALERT_PUSH`/`CANCEL_PUSH`, `SYNC_REQUEST` khi nối lại, màn hình hiển thị `zoneLabel` + hướng dẫn sơ tán đầy đủ + màn hình xanh lá `ALL_CLEAR`. Server đối xử với nó như mọi thiết bị khác: bảng `device_acks` có bản ghi `RECEIVED` và `USER` của board, log có `SOS from device … floor 5 zone F05-A` (thử thật `H01–H09, H11–H12`, trừ `H10` chưa thử; xem `docs/evidence/hardware/` & `docs/evidence/verify/verify-2026-12-24.log`).

**Q28. Vi điều khiển không có kho chứng chỉ gốc và không có Internet NTP trong LAN offline, làm sao vẫn xác thực TLS được?**
Firmware chỉ tin đúng một chứng chỉ server được nhúng lúc biên dịch bằng `tools/gen_server_cert_h.py` (cùng nguyên tắc leaf-cert pinning như client JavaFX, **không bao giờ gọi `setInsecure()`**). Khi mạng LAN không có Internet NTP, `clock_utc.cpp` dùng mốc thời gian biên dịch (`__DATE__`/`__TIME__`) để mbedTLS hoàn tất bước kiểm tra hạn chứng chỉ ban đầu, rồi ngay khi nhận `SERVER_HELLO` trên phiên TLS đã ghim, firmware đồng bộ đồng hồ UTC chuẩn từ `SERVER_HELLO.serverTime` (`[clock] synced UTC from SERVER_HELLO`). Nhờ vậy ESP32-S3 chạy được **100% LAN offline không cần Internet** mà vẫn giữ chặt xác thực X.509 (`BadCert` lập tức từ chối máy chủ giả mạo). Hạn chế: đổi chứng chỉ server phải nạp lại firmware.

**Q29. Mất mạng đúng lúc người dùng bấm xác nhận trên ESP32-S3 thì sao?**
`ACK_USER` và toàn bộ hộp thư cảnh báo được ghi bền vững vào hệ thống tệp flash **LittleFS (`/inbox.json`)** trong `inbox.cpp` **trước** khi gửi (đã chuyển từ NVS sang LittleFS); gửi lỗi thì giữ cờ "chưa gửi" và `resendPending()` tự gửi bù sau khi nối lại, server khử trùng theo `deliveryId`. Đã thử thật (H09): tắt server, bấm xác nhận trên board, bật server; cơ sở dữ liệu có đúng một bản ghi `USER` với thời điểm sau khi server bật lại (`docs/evidence/hardware/2026-12-22-zone-beacon.md`).

**Q30. Nếu Admin khóa tài khoản một điều hành viên đang đăng nhập thì phiên đó có bị ngắt ngay không?**
**Có.** Khi `SYSTEM_ADMIN` gửi `ADMIN_USER_TOGGLE {username, enabled: false}`, `MessageRouter.adminUserToggle` cập nhật `enabled=0` + ghi audit trong một transaction, sau đó gọi ngay `SessionRegistry.closeUser(userId)` đóng mọi socket TLS đang mở của tài khoản đó (đo sống ngày 24/12/2026: socket của `floor7` đóng với `EOFError` sau **3,5 ms**, lưu tại `docs/evidence/verify/verify-2026-12-24.log`), đồng bộ với `SessionRegistry.closeDevice()` cho thiết bị. Phía `WebBridgeServer` giới hạn `adminSessions <= 32`, có `POST /api/admin/logout` giải phóng phiên tường minh, giữ sống phiên Admin qua heartbeat nền, khóa auth `/api/fleet/*` và tái dùng phiên đọc Roll-Call qua kiểm mật khẩu HMAC hằng thời gian.
