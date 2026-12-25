# DEMO RUNBOOK — 12 phút (blueprint §14)

> **Lưu ý bảo vệ chính thức:** Kịch bản thao tác chi tiết 2 máy thật + ESP32-S3 (khớp lịch trình **12,0 phút duy nhất**: 5,5p Slide + 6,0p Demo sống + 0,5p Kết luận và phân vai TV1–TV4) xem tại [`docs/guides/DEMO-DEFENSE-2MACHINES.md`](DEMO-DEFENSE-2MACHINES.md). Danh sách bên dưới giữ làm bảng tóm tắt các mốc kỹ thuật theo blueprint §14.

Chuẩn bị: LAN 2 máy Win+Mac (multicast thật) + ESP32-S3 (`DEV-A-F05-A-02`); hoặc 1 máy + simulator (unicast fallback). Khởi động bằng `./run` (Windows PowerShell bắt buộc **`.\run.cmd`**, không gõ trần `run.cmd`; CMD: `run.cmd`) — chạy Edge SQLite WAL + Java `WebBridgeServer` `:9445` + Vite 3D `:5173` (không dùng Python bridge runtime). Gắn nhãn SIMULATION.
0:00 System reveal: dashboard 3D 10 tầng (**7 tab**, Eco GPU Mode, Night Sky Dome, 0 console error / 0 Three.js warning), kết nối xanh, TLS/Internal Root CA/version.
1:00 Command authority: operator vs floor-manager trái phép → FORBIDDEN/DENIED + audit nối chuỗi băm SHA-256 (`./run verify-audit`).
2:00 Incident launch: FIRE_DRILL tầng 5 + zone lân cận, publish; client máy 2 (PowerShell `.\run.cmd client DEV-A-F05-B-01 auto`) tự tìm server qua UDP `:9999` + kiểm chặt `SERVER_HELLO` `nonce`/`serverId`, dòng Fast channel đếm hint multicast đã ký Ed25519.
3:30 Digital twin live: tầng đổi màu, client thật (`PopupActionController`, âm thanh `javax.sound.sampled`, đầy đủ `sosId` UUID) + ESP32-S3 (**12/12 `H01–H12`**) + simulator phản ánh target.
4:30 Fault injection: drop ACK 1 client → retry (`3s/6s/12s`) + popup không trùng + attempt trace.
6:00 Offline recovery: disconnect/reconnect → alert active sync, revision cũ ẩn.
7:15 Priority: INFO burst rồi CRITICAL → queue classes + phân phối (`176,5 ms` vs `10,9 s`).
8:15 Server restart & Active-Standby HA: khôi phục delivery từ DB (SQLite WAL hoặc PostgreSQL 18.3, 26 bảng), hoặc `kill -9` Primary → Standby HA (`:9448`, `haEpoch` + PG `pg_try_advisory_lock`) failover `1,99 s` (chuẩn) / `2,39 s` (mTLS) / `3,63 s` (ESP32-S3) / `9,998 s` (Mac→Win), `0` mất tin; không claim exactly-once.
9:15 LAN lab + chuẩn ngoài: so sánh trung thực Scoped Multicast 10% (`−84,8% / −85,5%` vs `full100` pull; `+150,0% / +59,5%` vs `TCP_SCOPED_FANOUT`); mở `http://localhost:9447/cap/active` & `/cap/{id}.xml` (CAP 1.2 XML-DSig `Exercise`) và `/metrics`; `./run rmi` (TLS RMI `:9446`, 3-sided JEP 290, Bài 9); `./run archive` (TLS `AlertArchive` `:9449`, Bài 6); `./run verify-audit`.
10:15 Results: **695/695 test PASS** (`609` Java + `61` Dashboard + `25` Python), 500-client `500/500 ACK` (`0` retry, publish `32,79 ms`, DB `p50=428,30 / p95=828,97 / p99=855,13 ms`), **12/12 `H01–H12`** ESP32-S3 (số thật).
11:15 Technical summary: chỉ rõ 9 dịch vụ mạng + Socket/Stream/Thread/UDP/Multicast/Serialization/RMI trong CMP180 (`docs/report/COURSE-MAP.md`) + disclaimer.
Fallback: video quay từ lần chạy thật + simulator deterministic nếu mạng hội trường chặn multicast.
