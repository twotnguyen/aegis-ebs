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
UDP multicast không tin cậy, không xác thực, không đảm bảo tới mọi receiver. Dùng làm kênh cảnh báo chính là rủi ro an toàn. `MulticastHintPublisher` gửi `ALERT_HINT{alertId,revision,serverId,issuedAt,sig}` advisory, có chữ ký Ed25519 (Q23); `VerifiedAlertSubscriber` chỉ hiển thị nội dung fetch qua TLS đã xác thực. Multicast vẫn được đo lường thật (giảm ~87.5% gói/~97.8% byte so TCP fanout).

**Q5. Server chết thì sao?**
Single-node, không HA (ghi rõ giới hạn). Nhưng **crash recovery**: `TransactionalPublisher` commit alert+target+deliveries trước khi enqueue (transactional outbox); restart `RecoveryScanner` quét deliveries PENDING/SENT/RETRY_SCHEDULED/FAILED để giao lại. Work đã commit không mất.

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
Client `TlsSupport` nạp truststore cố định (cert server self-signed), `SSLContext` chỉ tin cert đó; không trust-all. Cert lạ → PKIX path building failed. Discovery UDP phải kèm TLS verify + CN==serverId + nonce echo mới tin.

**Q15. RBAC scope enforce ở đâu?**
Server-side mỗi lệnh: `RbacService.grantsFor` đọc role_grants từ DB, `ScopedRBAC.canPublish(role,grants,building,floor)`. FLOOR_MANAGER chỉ floor grant; không tin role/floor client gửi lên. Target snapshot bất biến lúc activate.

**Q16. Framing chống oversize/fragment?**
`FrameCodecImpl` đọc uint32 BE, chặn L>65536 TRƯỚC cấp phát; `readFully` xử lý partial; nhiều frame dính nhau đọc tuần tự đúng ranh giới; UTF-8 REPORT + JSON single object + version/type validate. Test fragment/coalesce/oversize/invalid.

**Q17. Dedup revision hoạt động sao?**
`DedupIndex.seen(alertId,revision,deviceId)`: revision ≤ max đã thấy → duplicate/stale (suppress display, vẫn re-ACK); revision mới hơn → deliver. Seed từ durable inbox kể cả tombstone. Cancel tombstone chặn alert cũ hồi sinh.

**Q18. Vì sao timestamp fixed-width?**
SQLite so sánh TEXT lexicographic; ISO instant variable-width (`.5Z` vs `.500Z`) sai thứ tự. `Sql.TS`/`Json.ts` dùng appendInstant(9) nano fixed-width → ordering/expiry đúng.

**Q19. Đa luồng mô hình gì?**
Accept loop + reader mỗi kết nối + bounded writer thread/session; `ExecutorService`/virtual threads cho simulator fleet. Không nhiều thread ghi xen kẽ byte một socket. PriorityScheduler toàn cục + queue mỗi session.

**Q20. Đo multicast vs TCP thế nào, kết quả?**
`FanoutBenchmark`: TCP fanout gửi full content N×M lần; multicast gửi M hint (1 bản link nguồn, kernel/switch nhân bản). Đo publisher packets/bytes vs received copies + latency. Kết quả thật (8 sub×200 msg): multicast −87.5% gói/−97.8% byte; latency loopback macOS cao hơn unicast (caveat trung thực: multicast thắng ở copies/bytes trên link thật, không phải loopback latency).

## C. Câu hỏi về phần bổ sung (Bài 6, Bài 9, kỹ thuật ngoài giáo trình)

Bảng đối chiếu đầy đủ Bài 1–9 → class → test → demo: `docs/report/COURSE-MAP.md`.

**Q21. Bài 6 (tuần tự hóa đối tượng) nằm ở đâu? Sao kênh chính lại dùng JSON?**
`AlertArchive` (aegis-network-lab): server `ObjectOutputStream.writeObject(ArrayList<AlertContent>)`, client `ObjectInputStream.readObject()` có `ObjectInputFilter` chỉ cho `ArrayList`, `AlertContent`, `java.lang.*`, giới hạn độ sâu/byte. `AlertArchiveTest` chứng minh vòng đi–về và chặn class lạ (`InvalidClassException`). Kênh chính dùng JSON vì phải đọc được từ Python/trình duyệt, và deserialize object Java nhận từ mạng là lỗ hổng gadget chain kinh điển. Demo: `LabMain archive-serve` rồi `archive-fetch`.

**Q22. Bài 9 (RMI) dùng thế nào, có an toàn không?**
`EbsStatsService extends Remote` có 3 hàm chỉ đọc: `overview()`, `activeAlerts()`, `recentAudit(n)`. `EbsStatsServer` gọi `LocateRegistry.createRegistry(9446, …)` và `UnicastRemoteObject.exportObject` trên cùng một cổng, chỉ nghe loopback; `RmiStatsMain` lookup `EbsStats`. Không có hàm ghi nên kẻ gọi từ xa chỉ quan sát được. Client bật `ObjectInputFilter`, phải cho phép cả class proxy `jdk.proxy*` vì stub RMI là dynamic proxy (`RmiStatsIntegrationTest` chạy CLI ở JVM riêng để bắt đúng lỗi này). Demo: `./run rmi`.

**Q23. Multicast là UDP, ai cũng gửi được. Làm sao chống giả mạo?**
Mỗi `ALERT_HINT` được server ký Ed25519 (RFC 8032) trên chuỗi `ALERT_HINT|alertId|revision|serverId|issuedAt`. Public key chỉ đến thiết bị qua `AUTH_RESULT` trong phiên TLS đã ghim, không bao giờ qua UDP. `MulticastWakeup` bỏ hint không ký, ký bằng khóa khác, bị sửa trường hoặc cũ hơn 30 giây (chống phát lại) trước khi tốn dù chỉ một SYNC. Ngay cả hint hợp lệ cũng không mang nội dung: client vẫn kéo nội dung thẩm quyền qua TLS. Test: `HintSignerTest`, `MulticastWakeupTest`, `UdpChannelsIntegrationTest` (ký thật trên server thật).

**Q24. CAP 1.2 là gì, xuất ra sao, làm sao biết đúng chuẩn?**
Chuẩn OASIS để trao đổi cảnh báo khẩn cấp, được FEMA IPAWS và Google Public Alerts dùng. `CapXml` dựng `<alert>` bằng DOM (mọi chuỗi được escape): diễn tập là `status=Exercise`, revision sau là `msgType=Update` kèm `references`, bản hủy là `Cancel`. `HttpApiServer` phục vụ `/cap/active` (Atom) và `/cap/{id}.xml`. `CapXmlTest` validate bằng **CAP-v1.2.xsd chính thức của OASIS** cho cả ba loại message, kèm một test chứng minh validator thật sự từ chối XML thiếu trường.

**Q25. Chống dò mật khẩu thế nào?**
`AuthRateLimiter`: token bucket theo IP nguồn, 10 lần sai rồi 1 lần mỗi 3 giây. Chỉ đăng nhập **sai** mới trừ token, nên 150 thiết bị sau một NAT vẫn đăng nhập bình thường. Kiểm tra diễn ra trước Argon2id, nên kẻ tấn công không đốt được CPU server. Lần thứ 11 bị trả `RATE_LIMITED` kèm `retryAfterSeconds`, kể cả khi đúng mật khẩu, và được ghi audit `*_THROTTLED`. Test: `AuthRateLimiterTest` (đồng hồ giả), `AuthRateLimitIntegrationTest`.

**Q26. Giám sát hệ thống thế nào?**
`GET /metrics` theo định dạng Prometheus text 0.0.4: counter `_total` (published, ACK, retry, failed, slow client, hint đã ký), gauge (thiết bị online, phiên mở), summary độ trễ p50/p95/p99. `GET /healthz` trả 200/503 theo khả năng truy cập CSDL, dùng cho orchestrator. Ngoài ra còn RMI (`./run rmi`) và WebSocket feed cho dashboard. Test: `HttpApiIntegrationTest`.

## D. Thiết bị phần cứng (ESP32-S3 Zone Beacon)

**Q27. Thiết bị ESP32 có thật sự là client của hệ thống hay chỉ là mô hình trang trí?**
Là client EBSP/2.0 đầy đủ, chạy firmware C++ trong `firmware/zone-beacon`: tìm server bằng `DISCOVER_EBS` (UDP 9999), bắt tay TLS, `AUTH_DEVICE`, heartbeat, nhận `ALERT_PUSH`/`CANCEL_PUSH`, `SYNC_REQUEST` khi nối lại. Server đối xử với nó như mọi thiết bị khác: bảng `device_acks` có bản ghi `RECEIVED` và `USER` của board, log có `SOS from device … floor 5 zone F05-A` (xem `docs/evidence/hardware/`).

**Q28. Vi điều khiển không có kho chứng chỉ gốc, làm sao bảo đảm nó nói chuyện với đúng server?**
Firmware chỉ tin đúng một chứng chỉ, nhúng lúc biên dịch bằng `tools/gen_server_cert_h.py` (cùng ý tưởng truststore ghim của client JavaFX). Board nối tới IP vừa tìm thấy nhưng kiểm tra tên ghi trong chứng chỉ; lỗi xác thực X.509 là `BadCert` và board từ chối, không bao giờ hạ xuống kết nối không mã hóa. Phản hồi UDP giả không chuyển hướng được thiết bị. Hạn chế: đổi chứng chỉ server phải nạp lại firmware.

**Q29. Mất mạng đúng lúc người dùng bấm xác nhận thì sao?**
`ACK_USER` được ghi vào flash (NVS) **trước** khi gửi; gửi lỗi thì để cờ "chưa gửi" và `resendPending()` gửi lại sau khi nối lại, server khử trùng theo `deliveryId`. Đã thử thật: tắt server, bấm xác nhận trên board, bật server; cơ sở dữ liệu có đúng một bản ghi `USER` với thời điểm sau khi server bật lại (`docs/evidence/hardware/2026-12-22-zone-beacon.md`, H09).
