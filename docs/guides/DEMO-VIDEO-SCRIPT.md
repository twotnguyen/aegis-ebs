# KỊCH BẢN QUAY VIDEO DEMO — AEGIS-EBS (12 phút)

> SIMULATION/TRAINING ONLY xuyên suốt. Khớp `docs/guides/DEMO-RUNBOOK.md`.
>
> **Video demo đã tạo:** `docs/evidence/video/aegis-ebs-demo.mp4` — **720,05 s (12:00)**, 1280×720/24 fps, H.264+AAC, 4,2 MB. Dựng bằng `scripts/make-demo-video.py` từ **evidence thật** (ảnh dashboard LIVE `docs/evidence/dashboard/twin-live-overview.png`, số liệu benchmark/chaos/verify) + voiceover tiếng Việt (`say -v Linh`). Đây là **video thuyết trình có số liệu đã kiểm chứng**, KHÔNG phải bản quay màn hình live 12 phút; metadata trung thực trong `demo-video-meta.json`. Nếu cần bản quay live OBS đúng thao tác, dùng storyboard bên dưới.
> Kiểm chứng: `ffprobe` → duration 720,046440 s; khung 08:20 trích tại `docs/evidence/video/frame-live-check.png` (đã soát bằng vision: không chồng chữ, có ảnh dashboard LIVE).

## Checklist chuẩn bị trước quay (dành cho bản quay live OBS; video đã dựng từ evidence như nêu ở trên)
- [ ] Khởi chạy thống nhất `./run` (Windows PowerShell bắt buộc **`.\run.cmd`**, không gõ trần `run.cmd`; CMD: `run.cmd`) — chạy Edge SQLite WAL (26 bảng) + Java `WebBridgeServer` (`:9445`, không dùng cầu nối Python runtime) + Vite 3D Dashboard (`:5173`, **7 tab**, Eco GPU Mode, Night Sky Dome, `0` console error / `0` Three.js warning) và đủ 9 dịch vụ mạng (`9443–9449`, `9998–9999`), hoặc sinh PKI Internal Root CA thủ công bằng `bash scripts/gen-server-cert.sh` (`certs/aegis-ca.p12`/`.crt` + `aegis-server.p12` + `aegis-truststore.p12`).
- [ ] Server chạy (TLS/mTLS `:9443`, WS/WSS `:9444`, Bridge `:9445`, TLS RMI `:9446`, CAP/Metrics `:9447`, HA TLS `:9448`, TLS Archive `:9449`, UDP `:9999`, Scoped Multicast `:9998`); dashboard `:5173`; 1 client JavaFX (`./run client DEV-A-F05-B-01 auto`) + `OperatorApp` (`./run operator-ui auto`) + simulator fleet sẵn sàng.
- [ ] Màn hình: dashboard 3D (chính) + terminal lệnh + client popup (phụ).
- [ ] OBS: scene chuyển dashboard/terminal/client; mic voiceover; banner SIMULATION luôn hiển thị.
- [ ] Fallback: video quay sẵn từng cảnh + simulator deterministic nếu mạng LAN chặn multicast.
- [ ] Không phát cảnh báo giả ra mạng thật; mọi alert nhãn SIMULATION.

## Storyboard
| Time | Cảnh | Lời dẫn (voiceover) | Thao tác màn hình | Hình mong đợi |
|---|---|---|---|---|
| 0:00–0:45 | Giới thiệu | "AEGIS-EBS Tier-2 — trung tâm chỉ huy truyền thông khẩn cấp cho tòa nhà thông minh. Đây là mô phỏng huấn luyện." | Dashboard 3D tòa nhà AEGIS TOWER 10 tầng (**7 tab**, Eco GPU Mode, Night Sky Dome) xoay nhẹ; badge SIMULATION | Tòa nhà thật: kết cấu, kính, nội thất, mái HVAC, cảnh quan, ánh sáng, `0` console error / `0` Three.js warning |
| 0:45–2:00 | Fleet kết nối | "Hàng trăm thiết bị mô phỏng kết nối TLS Internal Root CA, xác thực Argon2id 19 MiB, heartbeat." | Terminal chạy simulator `--agents 100` (hoặc trình bày số đo `500/500 ACK`); dashboard twin đổi xanh | Marker thiết bị online; HUD connected; SUMMARY connects |
| 2:00–4:00 | Fire drill CRITICAL | "Operator phát cháy tầng 5, mức CRITICAL, phạm vi tầng 4–6." | Operator publish (`OperatorApp` hoặc tab Vận hành); zone F05 đổi đỏ pulse; `ClientApp` popup đa chu kỳ (`PopupActionController`) + âm thanh `javax.sound.sampled` không treo UI + `ACK_RECEIVED→ACK_USER` + `sosId` UUID đầy đủ | Zone đỏ nhấp nháy, beacon sự cố, popup client, funnel SENT→RECEIVED→ACK |
| 4:00–6:00 | Chaos retry | "Bật fault injection: mất ACK. Server retry 3s/6s/12s cùng deliveryId." | Chaos tab (UI Mock) hoặc nút `Demo thử lại` thật ở tab Vận hành; trace retry attempt 1/2/3; duplicate suppression | Retry trace, messageId mới mỗi attempt, không popup trùng |
| 6:00–7:30 | Crash recovery & Active-Standby HA | "Server chết đột ngột giữa delivery: restart khôi phục từ SQLite WAL hoặc Standby HA tự thăng cấp trong ~2 giây (3,63 s trên ESP32-S3 thật), 0 mất tin." | Kill server giữa chừng (`kill -9`); restart hoặc HA failover (`./run ha-primary` / `./run ha-standby`); dashboard reconnect; alert active sync lại | Recovery scanner / `HA_PROMOTED` log; delivery dở được giao lại; không mất alert |
| 7:30–8:30 | RBAC deny & Admin Audit | "Floor manager cố phát ngoài phạm vi → bị chặn + audit nối chuỗi băm SHA-256." | Đăng nhập `floor7`; publish ngoài tầng 7 → `FORBIDDEN`; mở tab **Quản trị (Admin)** (tìm kiếm + lọc tầng 480 thiết bị, `#admin-logout`, nút **Verify Audit Chain** / `./run verify-audit`) hoặc Tab 3 `OperatorApp` (`Lọc thiết bị`, gợi ý `150 / N`) | Audit row `FORBIDDEN`/`DENIED`, actor/scope rõ, SHA-256 chain `VALID` |
| 8:30–10:00 | Multicast lab | "So sánh trung thực Scoped Ed25519 Multicast: riêng hint-only trên en0 giảm 87,5% gói / 97,8% byte; còn E2E gồm TLS pull (Scoped 10%) giảm 84,8% frame / 85,5% byte so với bão full100 nhưng tốn hơn TCP_SCOPED_FANOUT (+150,0% / +59,5%) — vai trò là kênh đánh thức phụ trợ." | Network-lab bench (`scoped10` vs `full100`); bảng so sánh; hint advisory ký Ed25519 → fetch TLS | Bảng metric multicast vs TCP; nhãn hint advisory |
| 10:00–11:30 | Benchmark + báo cáo | "Kiểm thử tự động 695/695 PASS (609 Java + 61 Dashboard + 25 Python); 500/500 ACK (0 retry, publish 32,79 ms, DB p95 828,97 ms); ESP32-S3 thật 12/12 H01–H12 + HA 3,63 s." | Mở `docs/evidence/benchmark/tier2-500client-bench.json`, `verify-2026-12-25.log` (baseline `663` + `+32` PR #23–#24) và `2026-12-25-tier2-zone-beacon.md` | runId, commit SHA, máy đo, p50/p95/p99 thật |
| 11:30–12:00 | Kết | "Hệ thống chứng minh truyền tin tin cậy, chịu lỗi HA, phân quyền, bảo mật PKI/SHA-256, đo lường trung thực." | Dashboard overview; recap 9 bài CMP180 & 9 cổng mạng | Tổng kết + giới hạn demo |

## Cách quay từng cảnh
- Dashboard: OBS window capture trình duyệt; dùng phím 1–7 chuyển **7 tab** (`Twin · Sự cố · Chaos · Báo cáo · Phễu · Vận hành · Quản trị` / `Twin · Incidents · Chaos · Reports · Funnel · Operator · Admin`); camera 3D fly-to-floor/cutaway/explode/Night Sky Dome/Eco GPU cho cảnh tầng.
- Terminal: OBS window capture terminal; gõ lệnh thật (không giả output).
- Client: OBS window capture JavaFX popup.
- Voiceover: thu riêng hoặc live; giữ nhãn SIMULATION trong lời dẫn.

## Fallback (nếu live lỗi)
- Mạng chặn multicast → dùng số đo loopback đã ghi + giải thích caveat, hoặc 2 máy LAN thật.
- Server crash khó kiểm soát → quay sẵn cảnh recovery bằng script deterministic (seed cố định).
- JavaFX headless → simulator + dashboard thay client GUI.
- Luôn có video quay sẵn toàn bộ 12 phút để nộp nếu demo live thất bại.

## Hậu kỳ
- Cắt theo storyboard, thêm caption tiếng Việt, highlight số liệu thật, giữ banner SIMULATION.
- Xuất MP4 ≤1080p, nộp kèm `docs/evidence/` (log/JSON thật) để giảng viên đối chiếu.
