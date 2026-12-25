# THIẾT KẾ MỞ RỘNG CHAOS — AEGIS-EBS (C17+)

> Bổ sung cho C01–C16 (blueprint §12). Tài liệu THIẾT KẾ, không phải kết quả đã đo. Mỗi kịch bản: cách inject, bất biến kỳ vọng, metric + ngưỡng, tái lập seed.

## Nền tảng inject hiện có
- `aegis-simulator.FaultInjector` / `FaultProfile`: dropRate, delayBaseMs/delayJitterMs, duplicateRate/duplicateCount, disconnectRate; mỗi decision tiêu thụ đúng 4 RNG draw (cố định) → **fault decisions** lặp lại với cùng seed. Retry jitter của client/server và deadline wall-clock của simulator KHÔNG nằm trong seed đó; so sánh theo fault counts, không theo timestamp chính xác.
- Scenarios: clean/lossy/delayed/duplicate/flaky/mixed + per-rate overrides.
- Server (Tier-2 2A+Hybrid): `RetryPolicy` (3s/6s/12s, max 3), `BoundedWriterQueue` 256, **Sharded `FanoutEngine` (4 worker theo `deviceId`)**, `RecoveryScanner`, `AuthRateLimiter`, `FrameCodecImpl` (`MAX_FRAME_BYTES=65536`, `maxNestingDepth=32`), SQLite WAL `busy_timeout` hoặc PostgreSQL 18.3 + HikariCP, và **Active-Standby HA (`:9448`)** chống split-brain bằng `haEpoch` đơn điệu (`1→2→3`) + `pg_try_advisory_lock`.
- *Tham chiếu bằng chứng nền đã đo (ngoài tập C17+ thiết kế bên dưới):* **500-client clean** (`docs/evidence/benchmark/tier2-500client-bench.json`: `500/500 ACK (100%)`, `0` retry, publish `32,79 ms`, DB `p50=428,30 / p95=828,97 / p99=855,13 ms`, audit `1.003/1.003 VALID`); **HA `kill -9` failover** (`1,99 s` chuẩn · `2,39 s` mTLS · `3,63 s` ESP32-S3 thật `14/14 VALID` · `9,998 s` Mac→Win `402/402 VALID`, `0` mất tin); E1 `CRITICAL` `176,5 ms` vượt 10.000 `INFO` (`10,9 s`); E5 `SYNC` `0,27 s`; thu hồi quyền cắt TLS `3,5 ms`.

## Kịch bản mở rộng
| ID | Kịch bản | Cách inject | Bất biến kỳ vọng | Metric + ngưỡng | Tái lập |
|---|---|---|---|---|---|
| C17 | Burst 1000 alert | operator publish liên tiếp 1000 requestId khác nhau, fleet 100 | không mất alert committed; priority CRITICAL không starvation; queue không OOM | p95 dispatch < ngưỡng tải; queue depth high-water ≤256/session; 0 alert mất | seed cố định + script burst |
| C18 | Clock skew | chỉnh clock client lệch ±5s (simulator override sentAt) | server dùng monotonic riêng, không dựa clock client; expiry tính theo server | latency đo vẫn đúng (server monotonic); không mis-expiry | override timestamp sim |
| C19 | SQLite WAL contention cực đoan | nhiều writer đồng thời + busy_timeout thấp | transaction ngắn + retry BUSY; không corrupt; FK sạch | foreign_key_check=0; 0 SQLITE_BUSY tràn; commit thành công | concurrent publish script |
| C20 | Network partition giả lập | simulator disconnect toàn bộ fleet giữa chừng rồi reconnect | alert active sync lại đúng; tombstone không hồi sinh; ACK pending resend | reconnect ≤15s; sync đúng revision; 0 popup trùng | disconnectRate=1.0 timed |
| C21 | Retry storm | drop ACK 100% nhiều alert cùng lúc | retry bounded max 3 rồi FAILED; không infinite loop; CPU không spike | attemptCount ≤4; FAILED đúng; CPU đo được | dropRate=1.0 |
| C22 | Cancel trong khi retry | cancel alert đang RETRY_SCHEDULED | cancel tombstone chặn retry hồi sinh; ACK_CANCEL độc lập | 0 alert cancelled hiển thị lại; operation receipt đúng | script cancel timed |
| C23 | Duplicate requestId flood | gửi cùng requestId N lần payload giống/khác | giống → trả alert gốc (idempotent); khác → CONFLICT; không tạo trùng | alert count đúng 1; CONFLICT đúng | flood same requestId |
| C24 | Slow-reader backpressure | client đọc chậm (sleep trước read) | bounded queue eviction; client khác không bị kẹt; slow client disconnect + audit | session khác p95 ổn định; SLOW_CLIENT_DISCONNECT audit | sim slow-read override |
| C25 | Memory pressure | fleet 500 + payload lớn (~64 KiB) dưới fault stress *(baseline 500 clean đã đo 500/500 ACK)* | frame cap 64 KiB + `ADMIN_QUERY` budget 50 KiB chặn; bounded queue giới hạn; không OOM | RSS đo được; 0 unbounded alloc; GC ổn | fleet 500 + payload max |
| C26 | Forged multicast hint rev cao | gửi `ALERT_HINT` revision giả cao / không ký / sai phạm vi | luồng chính ký Ed25519 kèm `floorNumber`/`zoneCode` + cửa sổ 30 s bỏ ngay trước `SYNC_REQUEST` (`MulticastWakeup` & ESP32-S3); bus lab dùng verified-revision guard | 0 popup giả; 0 out-of-scope TLS fetch; refetch count bounded | multicast forge script |
| C27 | Pre-auth connection flood | mở nhiều kết nối không auth hoặc dò mật khẩu `:9443` / HA `:9448` | pre-auth TTL 10 s + `maxConnections=512` (TLS) / `8` (HA) + `AuthRateLimiter` (`RATE_LIMITED`) | PRE_AUTH_EXPIRED / throttled audit; connection count ≤ cap | raw socket flood |
| C28 | Oversize/malformed fuzz | gửi frame length khổng lồ + UTF-8 lỗi + JSON lồng sâu (>32 tầng) | reject trước cấp phát; `StreamReadConstraints(maxNestingDepth=32)`; server không crash | 0 crash; INVALID_FRAME/MESSAGE_TOO_LARGE; RSS ổn | fuzz script |

## Bất biến toàn cục phải giữ
1. ACK-only-advances (rank guard) — không trạng thái lùi.
2. Idempotency: requestId/deliveryId/revision — không xử lý trùng.
3. No starvation: CRITICAL ưu tiên nhưng tier thấp vẫn được phục vụ (burst 8).
4. Recovery đúng ngân sách retry, không vượt maxAttempts.
5. Cancel/expire tombstone không hồi sinh.
6. Bounded memory: frame cap + queue cap.
7. Multicast/UDP không bao giờ là lệnh tin cậy.

## Cách đo & báo cáo
Mỗi kịch bản chạy qua `scripts/chaos-run.sh` (hoặc simulator overrides), xuất `docs/evidence/chaos/<scenario>.json` gồm: config + seed, sim summary (parse_sim_summary), db_stats (latency percentiles, ACK rate, retry), audit_rows (denied/disconnect/recovery), runId/commit SHA/máy. So sánh baseline (clean) vs fault để chứng minh hệ thống chịu lỗi. **Không bịa số** — chỉ báo cáo kết quả chạy thật.
