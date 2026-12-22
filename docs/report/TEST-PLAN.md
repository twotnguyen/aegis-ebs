# TEST PLAN — ánh xạ acceptance & chaos vào module/lệnh
Chạy unit: `mvn -q test` (toàn reactor). Surefire XML trong target/surefire-reports cho số liệu chính xác.
## Acceptance (từ docs/plan/ACCEPTANCE_TEST_MATRIX.csv, 30 test)
| Test | Kịch bản | Module phụ trách | Lệnh/verify |
|---|---|---|---|
| T-01..04 | Framing fragment/coalesce/oversize/invalid | aegis-protocol | mvn -pl aegis-protocol test (FrameCodecStream/Validation) |
| T-05,06 | TLS cert giả / device disabled | aegis-server | integration loopback TLS |
| T-07 | RBAC out-of-scope | aegis-core/server | ScopedRBACTest + server deny |
| T-08 | target snapshot floors 4-6 | aegis-core/persistence | TargetResolverTest + TransactionalPublisherTest |
| T-09,10 | requestId idempotency/conflict | aegis-persistence | TransactionalPublisherTest |
| T-11,12 | durable inbox / RECEIVED≠ACK_USER | aegis-client | client inbox test |
| T-13,14 | retry drop ACK / dedup | aegis-core/server | RetryPolicyTest + integration |
| T-15,16,17 | reconnect/expire/cancel tombstone | aegis-server/client | SYNC integration |
| T-18,19 | crash recovery | aegis-persistence/server | RecoveryScannerTest + restart |
| T-20,21 | 100 client / latency | aegis-simulator/server | load run + metrics |
| T-22 | priority burst | aegis-core | PrioritySchedulerTest |
| T-23 | slow client queue | aegis-server | bounded queue test |
| T-24,25 | UDP spoof / multicast block | aegis-network-lab | lab test |
| T-26,27 | digital twin counts / replay | aegis-dashboard/server | WS contract + replay |
| T-28 | secrets in logs | aegis-server | log scan |
| T-29 | deterministic chaos | aegis-simulator | seeded run |
| T-30 | fresh install | scripts/README | boot <30min |
## Kiểm thử bổ sung ngoài ma trận acceptance (2026-12)
| Tính năng | Test | Kiểm chứng |
|---|---|---|
| Multicast + discovery trên luồng chính (Bài 7, 8) | `UdpChannelsIntegrationTest` | Server thật: broadcast discovery trả IP/cổng TLS; publish phát đúng 1 hint có chữ ký hợp lệ |
| Chữ ký Ed25519 cho hint | `HintSignerTest`, `MulticastWakeupTest`, `ClientEngineTest` | Hint không ký, sai khóa, bị sửa, lệch >30 s hoặc đến trước khi có khóa đều bị bỏ, không phát SYNC |
| Bài 6 — `ObjectOutputStream` | `AlertArchiveTest` | Vòng đi–về qua socket; class ngoài allow-list bị `InvalidClassException` |
| Bài 9 — RMI | `RmiStatsIntegrationTest` | Lookup registry thật; CLI chạy ở JVM riêng với `ObjectInputFilter` |
| Lệnh admin phía server | `AdminCommandsIntegrationTest` | Chỉ `SYSTEM_ADMIN`; grant có hiệu lực ngay lệnh kế, revoke có hiệu lực ngay; audit trong cùng transaction |
| Chống dò mật khẩu | `AuthRateLimiterTest`, `AuthRateLimitIntegrationTest` | Lần sai thứ 11 trả `RATE_LIMITED` kể cả đúng mật khẩu; đăng nhập đúng không tốn token |
| CAP 1.2 + HTTP | `CapXmlTest`, `HttpApiIntegrationTest` | XML `Alert`/`Update`/`Cancel` hợp lệ theo `CAP-v1.2.xsd` chính thức; `/cap/*`, `/metrics`, `/healthz`, 405 cho POST |
| Bridge chuyển lệnh admin | `scripts/test-admin-bridge.py` | Bridge gửi `ADMIN_GRANT_*` qua phiên TLS, xử lý lỗi server/mất kết nối |
## Kiểm thử phần cứng: ESP32-S3 Zone Beacon (thử thủ công, 2026-12)

Firmware `firmware/zone-beacon` chạy trên board thật, không có test tự động. Mỗi hạng mục dưới đây được người thử quan sát trên board và đối chiếu với log, `/metrics` và `device_acks` của server. Dữ liệu chi tiết: [`docs/evidence/hardware/2026-12-22-zone-beacon.md`](../evidence/hardware/2026-12-22-zone-beacon.md).

| Mã | Hạng mục | Kết quả |
|---|---|---|
| H01 | Discovery UDP, TLS ghim chứng chỉ, `AUTH_DEVICE`, heartbeat | Đạt |
| H02 | CRITICAL: LED, còi, màn hình theo mức ưu tiên | Đạt |
| H03 | `ACK_RECEIVED` + `ACK_USER` bằng nút cứng, server ghi nhận | Đạt |
| H04 | `ACK_USER` bằng chạm màn hình | Đạt |
| H05 | Giữ SOS 3 giây gửi `DEVICE_SOS`, server báo đúng tầng/zone | Đạt |
| H06 | WARNING | Đạt |
| H07 | INFO (còi một tiếng không lặp) | Đạt |
| H08 | Hủy cảnh báo, chuyển sang cảnh báo kế tiếp, về màn hình chờ | Đạt |
| H09 | Tắt server, xác nhận lúc offline, bật lại: tự nối lại và gửi bù `ACK_USER` đúng một lần | Đạt |
| H10 | EMERGENCY, hết hạn tự động, nhiều board, mất điện lúc ghi flash | Chưa thử |
| H11 | Kiểm `ALERT_HINT` (Ed25519, 30 giây, chống phát lại, gói hỏng), hint chuyển tiếp bằng unicast | Đạt |
| H12 | Nhận multicast `239.10.10.10` trực tiếp qua router mạng thử | Đạt sau khi đổi router sang Multicast Mode = Disable (với Snooping: không đạt) |

## Chaos C01–C16 (blueprint §12)
C01 drop ACK · C02 delay ACK · C03 duplicate · C04 disconnect 20% · C05 reconnect · C06 kill sau commit · C07 kill sau write · C08 unauthorized · C09 cert giả · C10 oversize fuzz · C11 priority burst · C12 cancel offline · C13 UDP forged · C14 multicast block · C15 SQLite contention · C16 slow client.

| ID | Kết quả | Bằng chứng |
|---|---|---|
| C01 | **ĐO THẬT** — lossy: 15 ACK drop → 15 retry, ACK 49/50 (98%), 1 FAILED ở attempt 4; p50/p95/p99 = 493/6026/13575 ms; seed 42, runId `e1943406` | `docs/evidence/chaos/lossy.json`, `docs/evidence/chaos/runs/lossy-e1943406/` |
| C02 | **ĐO THẬT** — delayed: 50 ACK delay, ACK 50/50, 0 retry; 1585/2703/2707 ms; runId `d04af662` | `docs/evidence/chaos/delayed.json` |
| C03 | **ĐO THẬT** — duplicate: 22 ACK trùng bị khử, ACK 100%; 189/301/306 ms; runId `04c97420` | `docs/evidence/chaos/duplicate.json` |
| C04 | **ĐO THẬT** — flaky: 21 disconnect → 21 reconnect, ACK 100%; 599/1016/1033 ms; runId `8e92ca3c` | `docs/evidence/chaos/flaky.json` |
| C05 | **ĐO THẬT** — mixed: 13 reconnect, ACK 100%, 12 retry; 1286/3506/5008 ms; runId `3fe99b11` | `docs/evidence/chaos/mixed.json` |
| C06 | PASS (unit/integration) — commit trước enqueue; recovery giao lại | `RecoveryScannerTest`, `TlsLoopbackIntegrationTest.crashRecoveryRedeliversAfterRestart` |
| C07 | PASS — pending ACK gửi lại sau reconnect, dedup phía server | `ClientEngineTest.crashBetweenCommitAndAckResendsPendingAckOnReconnect` |
| C08 | PASS — deny-by-default + audit | `ScopedRBACTest`, `RbacServiceTest`, `ServerSecurityFixesTest` |
| C09 | PASS — PKIX từ chối cert lạ | `ClientTlsSmokeTest`, `DiscoveryTrustTest`, probe review-c |
| C10 | PASS — chặn oversize trước cấp phát; UTF-8 dị dạng bị từ chối | `FrameCodecValidationTest`, `FrameCodecStreamTest`, probe review-a |
| C11 | PASS — flood 5000 CRITICAL vẫn relief đúng chu kỳ | `PrioritySchedulerTest`, `BoundedWriterQueueTest`, probe review-a |
| C12 | PASS — tombstone hủy không hồi sinh alert cũ | `TlsLoopbackIntegrationTest`, `ClientEngineTest` |
| C13 | PASS — nonce echo + `CN==serverId` + TLS pin | `DiscoveryTrustTest`, `DiscoveryNonceEchoTest` |
| C14 | PASS — unicast fallback; benchmark 3 chế độ (−87,5% gói) | `UnicastFallbackTest`, `MulticastLoopbackTest`, `docs/evidence/benchmark/276dedf5-fa83-4022-b7be-f3a47fccf591/summary.json` |
| C15 | PASS — 26 bảng FK sạch, first-open mutex | `DbTest`, `PeerReviewFixesTest$ConcurrentFirstOpen` |
| C16 | PASS — eviction ưu tiên + `SLOW_CLIENT_DISCONNECT` audit | `BoundedWriterQueueTest`, `TlsLoopbackIntegrationTest.slowClientIsDisconnectedWhenQueueOverflows` |

C01–C05: fleet 50, seed 42, ports 29443/29444, Apple M3 Pro/Java 24.0.1; mọi run có `failed=[]`. C06–C16 **không có file chaos-run riêng**; bằng chứng là surefire XML trong `docs/evidence/verify/<module>/` và probe trong `docs/reviews/`. Không tuyên bố "đã pass" cho kịch bản chưa có bằng chứng.
