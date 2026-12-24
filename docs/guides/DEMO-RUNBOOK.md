# DEMO RUNBOOK — 12 phút (blueprint §14)

> **Lưu ý bảo vệ chính thức:** Kịch bản thao tác chi tiết 2 máy thật + ESP32-S3 (khớp lịch trình **12,0 phút duy nhất**: 5,5p Slide + 6,0p Demo sống + 0,5p Kết luận và phân vai TV1–TV4) xem tại [`docs/guides/DEMO-DEFENSE-2MACHINES.md`](DEMO-DEFENSE-2MACHINES.md). Danh sách bên dưới giữ làm bảng tóm tắt các mốc kỹ thuật theo blueprint §14.

Chuẩn bị: LAN 2 máy Win+Mac (multicast thật); hoặc 1 máy + simulator (unicast fallback). Gắn nhãn SIMULATION.
0:00 System reveal: dashboard 3D 10 tầng, kết nối xanh, TLS/version.
1:00 Command authority: operator vs floor-manager trái phép → DENIED + audit.
2:00 Incident launch: FIRE_DRILL tầng 5 + zone lân cận, publish; client máy 2 (`run.cmd client … auto`) tự tìm server, dòng Fast channel đếm hint multicast đã ký Ed25519.
3:30 Digital twin live: tầng đổi màu, 3 client thật + 100 simulator phản ánh target.
4:30 Fault injection: drop ACK 1 client → retry + popup không trùng + attempt trace.
6:00 Offline recovery: disconnect/reconnect → alert active sync, revision cũ ẩn.
7:15 Priority: INFO burst rồi CRITICAL → queue classes + phân phối.
8:15 Server restart: khôi phục delivery từ DB, không claim exactly-once.
9:15 LAN lab + chuẩn ngoài: so sánh TCP reliable vs multicast hint; mở `http://localhost:9447/cap/active` (CAP 1.2 `Exercise`) và `/metrics`; `./run rmi` (Bài 9).
10:15 Results: p50/p95/p99, retry, throughput, CPU (số thật).
11:15 Technical summary: chỉ rõ Socket/Stream/Thread/UDP/Multicast/Serialization/RMI trong CMP180 (`docs/report/COURSE-MAP.md`) + disclaimer.
Fallback: video quay từ lần chạy thật + simulator deterministic nếu mạng hội trường chặn multicast.
