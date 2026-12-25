# Agents.md — Quy trình đa agent xây dựng AEGIS-EBS

Dự án này được xây dựng bởi một **orchestrator** (agent `cmp180-tutor`) điều phối nhiều **subagent** làm việc song song, có **tầng peer-review chéo** trước khi nghiệm thu. Tài liệu này mô tả cách tổ chức để bất kỳ ai (hoặc agent khác) có thể tiếp tục mở rộng dự án nhất quán.

## 1. Vai trò

| Vai trò | Trách nhiệm | Quyền hạn |
|---|---|---|
| **Orchestrator** | Dựng nền tảng chung, chia việc theo wave, kiểm định chung cuộc, commit, push | Sở hữu contract/schema/scripts; commit duy nhất |
| **Worker** | Implement một module theo TDD | Chỉ sửa module được giao; **không** git commit |
| **Reviewer** | Kiểm thử chéo công việc worker khác: chạy lại test, audit bug/bảo mật, ra verdict | **Chỉ đọc** source + chạy test; viết `docs/reviews/<module>-review.md` + scratch |
| **Fixer** | Sửa issue do reviewer phát hiện theo TDD | Sửa module liên quan; giữ API; không commit |

## 2. Nguyên tắc bất biến

1. **Foundation-first:** orchestrator dựng Maven reactor + contract EBSP/2.0 (`aegis-protocol` interface/enum/Envelope **đóng băng**) + schema **đúng 26 bảng** (`db/001..004` SQLite WAL == `db/pg/001..004` PostgreSQL 18.3 + HikariCP; migration `004_audit_hash_chain.sql` giữ nguyên 26 bảng) + scripts, kiểm chứng thật (`mvn compile`, `sqlite3`/PostgreSQL 26 bảng) rồi commit trước khi fan-out.
2. **Sở hữu file nghiêm ngặt:** mỗi worker owns đúng 1 thư mục module (hoặc 1 file docs). Không hai agent cùng sửa một module → tránh xung đột.
3. **Agent không commit:** orchestrator commit sau kiểm định (tránh khóa git index đồng thời).
4. **TDD mọi task:** viết test FAIL → chạy xác nhận FAIL → implement tối thiểu → chạy PASS → báo cáo.
5. **Peer-review trước nghiệm thu:** một reviewer *khác tác giả* chạy lại test + audit (wire-level RBAC, ACK giả, retry, TLS, recovery, logging…) → verdict PASS/FAIL + issues theo severity. Orchestrator đọc review, giao fixer nếu cần, rồi mới nghiệm thu.
6. **Kiểm chứng thật, không tin báo cáo suông:** orchestrator chạy lại `mvn -q -pl <module> test`, đếm từ **surefire XML** (`-q` ẩn số), đọc code, xác nhận contract/schema không đổi, rồi commit + `mvn -pl <module> -DskipTests install` cho module phụ thuộc.
7. **Trung thực học thuật:** chỉ claim thứ demo được; số liệu đo thật kèm runId/SHA/máy; gắn nhãn SIMULATION; không bịa kết quả.

## 3. Các wave đã thực hiện

- **Wave 1 (song song):** `aegis-protocol` · `aegis-core` · `aegis-persistence` · `aegis-dashboard` shell. Độc lập nhờ contract cố định.
- **Wave 2 (song song, phụ thuộc jar wave 1 đã install):** `aegis-server` · `aegis-client`+`aegis-simulator` · `aegis-network-lab`.
- **Review + tăng tốc (song song):** reviewer protocol+core, reviewer persistence; dashboard nâng cao (timeline/chaos/reports/funnel); báo cáo Chương 1–2; CI/seed/ERD/SECURITY/SLIDES.
- **Fix & Wave tích hợp (PR #11–#21):** fixer persistence & server; full-reactor `mvn verify`, chaos `C01–C16`, đo p50/p95/p99; ESP32-S3 Zone Beacon thật (`H01–H12`), hợp nhất kênh TLS (`ADR-0001`), mẫu All-Clear (`ADR-0002`), 3D Twin 40 phòng song ngữ VI/EN, `OperatorApp`/`ClientApp` JavaFX, báo cáo Chương 3–4 & slide bảo vệ.
- **Wave Tier-2 (`2A + Hybrid`, PR #22):** Active-Standby HA TLS `:9448` (`VACUUM INTO` + `haEpoch` đơn điệu), Enterprise Hybrid PostgreSQL 18.3 + HikariCP (`pg_try_advisory_lock`), Internal Root CA + mTLS + `wss://`, OWASP Argon2id `19 MiB`, SHA-256 Audit Hash-Chain (`004`), CAP 1.2 XML-DSig, Sharded `FanoutEngine` 4 shard, Scoped Ed25519 Multicast, TLS RMI `:9446` + TLS `AlertArchive :9449` (JEP 290), Java `WebBridgeServer :9445` (RAM-only Bearer 8h TTL), Eco GPU 3D Twin, kiểm chứng phần cứng thật `12/12` + HA `3,63 s`, peer-review `PASS` & hội đồng `10,00/10,00`.
- **Wave Live QA Polish (PR #23–#24):** giới hạn khung `ADMIN_QUERY <= 50 KiB` + tìm kiếm/lọc tầng DB (`totalCount`/`query`/`floorNumber`), gỡ deadlock AWT trên `ClientApp`, tái sử dụng `PopupActionController` đa chu kỳ, nút đăng xuất & Verify Audit trên Admin tab, Night Sky Dome (`0` console error / `0` Three.js warning), sửa stdout JSON trên PostgreSQL, bổ sung `+32` test hồi quy → **`695 / 695` PASS**.

## 4. Bản đồ sở hữu module

| Module / Thành phần | Worker | Reviewer | Trạng thái (`main`) |
|---|---|---|---|
| `aegis-protocol` | wave1 + tier1/2 | review-a · tier2-review | **PASS (57 test)** |
| `aegis-core` | wave1 + tier1/2 | review-a · tier2-review | **PASS (76 test)** |
| `aegis-persistence` | wave1 + fixer + tier2 | review-b · tier2-review | **PASS (81 test, gồm 5/5 native PG 18.3 IT)** |
| `aegis-network-lab` | wave2 + tier2 | tier2-review | **PASS (67 test, multicast thật + scoped bench + TLS AlertArchive)** |
| `aegis-server` | wave2 + fixer + tier2 + PR #23–#24 | review-c · tier2-review | **PASS (199 test, gồm 2/2 native PG 18.3 IT & 5/5 HA failover)** |
| `aegis-client` | wave2 + tier1/2 + PR #23–#24 | review-d · tier2-review | **PASS (109 test)** |
| `aegis-simulator` | wave2 + tier2 | review-d · tier2-review | **PASS (20 test)** |
| `aegis-dashboard` | wave1 + nâng cấp + tier2 + PR #24 | browser QA · tier2-review | **PASS (61 test `node --test`, Vite build OK, 0 console error)** |
| `scripts/` (Python IT) | wave tích hợp + tier2 | CI + tier2-review | **PASS (25 test: `test-task2.py` 14 + `test-admin-bridge.py` 11)** |
| `firmware/zone-beacon` | phần cứng + tier2 | live HW verification | **PASS (`12/12` `H01–H12` + HA `kill -9` `3,63 s`)** |

## 5. Skills tái sử dụng (profile cmp180-tutor)

| Skill | Dùng khi |
|---|---|
| `cmp180-textbook-map` | Tra giáo trình CMP180: bản đồ bài, 29 câu hỏi, lỗi code sách |
| `aegis-orchestration` | Điều phối wave + peer-review + kiểm định |
| `aegis-ebs-persistence` | Mở rộng/tích hợp SQLite persistence (quy ước, pitfall) |
| `aegis-ebs-server` | Kiến trúc server + pitfall |
| `aegis-ebs-client-simulator` | Contract client/simulator, lệnh chạy, pitfall |
| `aegis-network-lab` | UDP/multicast/TLS lab, benchmark, pitfall macOS |
| `aegis-dashboard` | View, contract status/1, build, pitfall |
| `aegis-ebs-report` | Viết/sửa báo cáo docs/report/BAO-CAO.md |

## 6. Pitfall đã gặp (quan trọng)

- **HTTP 429 fair-share** thường xảy ra ở bước *phát báo cáo cuối* sau khi work đã xong. Một child `status=failed` vẫn có thể đã hoàn tất code → **luôn kiểm chứng artifact** (file + chạy lại test) trước khi giao lại.
- **`mvn -pl <module>` không `-am`** resolve dependency từ jar install gần nhất trong `~/.m2` → kết quả phụ thuộc bản install; acceptance nên `-am` hoặc install có chủ đích. (Đây là nguồn regression server khi persistence fix đổi `recordAck`.)
- **Concurrent mvn** trên các module khác nhau an toàn; install jar chung một lần để worker không rebuild module chung (`-am` race).
- Maven chạy trên Homebrew **JDK 27** với `release=24`; sqlite-jdbc phát warning native-access benign.
- **Multicast macOS `lo0`** gửi được nhưng không nhận (không route) → probe send/receive thật để phát hiện, fallback unicast; multicast thật chạy `en0`/LAN.
- **Surefire** chỉ nhận `*Test`/`Test*`/`*Tests`/`*TestCase`; class `*IT` bị bỏ qua thầm lặng.
- **Timestamp SQLite** phải fixed-width (nano 9 chữ số) để `ORDER BY TEXT` đúng thứ tự; mọi migration phải giữ tương đương tuyệt đối **26 bảng** giữa `db/001..004` (SQLite) và `db/pg/001..004` (PostgreSQL).
- **Trần khung EBSP/2.0 (`64 KiB`):** phản hồi `ADMIN_QUERY` nhiều bản ghi (ví dụ 480 thiết bị) phải ép ngân sách `<= 50 KiB` kèm lọc/đếm trực tiếp trên DB (`totalCount`/`query`/`floorNumber`) để không bao giờ bị đóng socket do vượt khung.
- **Tên tệp phân biệt chữ hoa/thường trên Linux/GitHub:** Git theo dõi tệp này với đúng tên `Agents.md` (chỉ viết hoa chữ `A` đầu); mọi liên kết Markdown phải giữ chính xác `Agents.md` để không gãy liên kết.

## 7. Cách mở rộng bằng agent

1. Đọc skill liên quan + `docs/design/PROTOCOL.md` + `docs/design/ARCHITECTURE.md`.
2. Xác định module sở hữu; **không** đụng module khác/contract.
3. TDD: thêm test FAIL → implement → PASS (`mvn -q -pl <module> test`, đếm surefire).
4. Nếu đổi API module nền (protocol/persistence/core), install lại jar và chạy lại module phụ thuộc.
5. Giao reviewer chéo trước khi orchestrator nghiệm thu + commit.
6. Cập nhật skill tương ứng với pitfall mới.

## 8. Bằng chứng kiểm định (tính đến `main` hiện tại)

- **Kiểm thử tự động: `695 / 695` PASS** = **609 Java** (`aegis-protocol` 57, `aegis-core` 76, `aegis-persistence` 81, `aegis-network-lab` 67, `aegis-server` 199, `aegis-client` 109, `aegis-simulator` 20) + **61 Dashboard** (`node --test`, Vite build OK) + **25 Python** (`test-task2.py` 14, `test-admin-bridge.py` 11). Lưu ý: [`docs/evidence/verify/verify-2026-12-25.log`](docs/evidence/verify/verify-2026-12-25.log) ghi nhận baseline Tier-2 `663/663` (`586 Java + 52 Dashboard + 25 Python`); PR #23 và PR #24 bổ sung `+32` test hồi quy đưa tổng lên `695/695`. Toàn bộ báo cáo peer-review (gồm [`docs/reviews/tier2-hybrid-review.md`](docs/reviews/tier2-hybrid-review.md) và [`docs/reviews/final-council-verdict.md`](docs/reviews/final-council-verdict.md)) lưu trong [`docs/reviews/`](docs/reviews/).
- **500-client Sharded Fanout (`4` shard):** `500/500` ACK (`100%`), `0` retry, publish `32,79 ms`, DB `p50=428,30 / p95=828,97 / p99=855,13 ms`, chuỗi audit `1.003/1.003 VALID` ([`docs/evidence/benchmark/tier2-500client-bench.json`](docs/evidence/benchmark/tier2-500client-bench.json)).
- **Active-Standby HA Failover (`kill -9`):** `1,99 s` (chuẩn) · `2,39 s` (mTLS) · `3,63 s` (ESP32-S3 thật, `14/14 VALID`) · `9,998 s` (xuyên máy Mac→Win, `402/402 VALID`), `0` cảnh báo bị mất.
- **Phần cứng thật ESP32-S3 (`H01–H12`):** `12/12` PASS (`EMERGENCY` `232,4 ms`, `Auto-Expiry` `200,5 ms`, `H10` hard-reset nạp 15 tin LittleFS trong `3,26 s` offline) ([`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`](docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md)).
- **Lõi ưu tiên & Phục hồi:** E1 `CRITICAL` `176,5 ms` vượt 10.000 `INFO` (`10,9 s`), E5 `SYNC` `0,27 s`, thu hồi quyền đóng TLS trong `3,5 ms` ([`docs/evidence/core/cdc4c40107b1.json`](docs/evidence/core/cdc4c40107b1.json)); integration TLS loopback đầy đủ auth → publish → fanout → ACK → retry → FAILED → RBAC deny → cancel tombstone → reconnect SYNC → WS/WSS snapshot/delta → slow-client eviction → restart recovery.
- **Multicast Scoped Benchmark (16 sub × 100 msg × 512 B trên `239.10.10.10`):** Scoped 10% (`500` frame / `163.901 B`) giảm `−84,8%` frame / `−85,5%` byte so với Full 100% pull (`3.300` / `1.134.238 B`), và `+150,0%` frame / `+59,5%` byte so với `TCP_SCOPED_FANOUT` (`200` / `102.762 B`) ([`fanout-tier2-scoped10.json`](docs/evidence/benchmark/fanout-tier2-scoped10.json), [`fanout-tier2-full100.json`](docs/evidence/benchmark/fanout-tier2-full100.json)).
