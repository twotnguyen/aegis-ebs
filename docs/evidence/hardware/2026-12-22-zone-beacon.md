# Bằng chứng thử Zone Beacon trên phần cứng thật

- **Ngày thử:** 2026-12-21 đến 2026-12-22 (giờ Việt Nam; dấu thời gian trong cơ sở dữ liệu là UTC).
- **Thiết bị:** ESP32-S3 N16R8, mã thiết bị `DEV-A-F05-A-02` (tầng 5, zone A), firmware `firmware/zone-beacon` (commit trên nhánh `feat/zone-beacon-hardware`).
- **Server:** `./run` trên máy phát triển Windows 11, cùng mạng WiFi 2,4 GHz với board; dữ liệu seed mặc định (480 thiết bị).
- **Cách thử:** người thử quan sát board và báo lại; phía server đọc log, `/metrics` và bảng `device_acks` trong `aegis.db`. Đây là thử thủ công, firmware chưa có test tự động.
- **Nguồn dữ liệu bên dưới:** truy vấn trực tiếp trong phiên thử. Cảnh báo phát bằng `POST /api/publish` với `simulation: true`.

## 1. Bài thử lắp ráp (`firmware/hw-test`)

| Bước | Firmware | Kết quả |
|---|---|---|
| 4 | `buoc4-led` | Đạt: đỏ, vàng, xanh sáng lần lượt rồi cùng sáng |
| 5 | `buoc5-nut` | Đạt: 6 lần nhấn XÁC NHẬN; SOS giữ lâu in `DA GIU 3 GIAY` |
| 6 | `buoc6-coi` | Đạt sau khi đổi nguồn còi từ 5V sang 3V3 (xem mục 4) |
| 7 | `buoc7-man-hinh` | Đạt: 5 màu, chữ, hiệu chỉnh cảm ứng 4 góc, chấm vàng đúng chỗ chạm. Serial ghi 60 tọa độ chạm trong khoảng 240×320 |
| Tổng hợp | `tong-hop` | Đạt: LED, nút, còi, màn hình, SOS cùng chạy |

## 2. Thử với server thật

| Mã | Hạng mục | Kết quả quan sát | Dữ liệu phía server |
|---|---|---|---|
| H01 | Tìm server, TLS ghim chứng chỉ, đăng nhập | Board vào trạng thái `ONLINE`, trao đổi `HEARTBEAT`/`HEARTBEAT_ACK` | `aegis_devices_online 1`, `aegis_sessions_open 1` |
| H02 | CRITICAL: chưa xác nhận | Dải đỏ "KHAN CAP - CRITICAL", tiêu đề hiện không dấu, LED đỏ nháy, còi 5 tiếng lặp | `deliveryCount 12` cho zone F05-A |
| H03 | Xác nhận bằng nút cứng | Còi im, LED xanh 1 giây, màn hình "DA XAC NHAN", LED đỏ sáng đứng | `aegis_ack_received_total 1`, `aegis_ack_user_total 1` |
| H04 | Xác nhận bằng chạm màn hình | Như H03, trên cảnh báo WARNING | Ghi nhận `ACK_USER` |
| H05 | SOS giữ 3 giây | "DANG GUI SOS..." rồi "DA GUI SOS" | Log server: `SOS from device 6bfbdf45-… floor 5 zone F05-A` |
| H06 | WARNING | Dải vàng, LED vàng sáng đứng sau khi xác nhận | — |
| H07 | INFO | Dải xanh dương, còi một tiếng không lặp, LED vàng nháy chậm; xác nhận thì LED vàng sáng đứng | — |
| H08 | Hủy cảnh báo (`POST /api/cancel`) | Hủy CRITICAL: board chuyển sang WARNING (LED vàng sáng đứng). Hủy WARNING: về màn hình "Khong co canh bao", còn đèn xanh | — |
| H09 | Mất kết nối: tắt server khi chưa xác nhận, xác nhận lúc offline, bật lại server | Cảnh báo vẫn hiện khi server tắt; sau khi bật lại board tự nối lại, không cần reset | Xem bảng dưới |

Kết quả H09 trong cơ sở dữ liệu (alert `602bcb0f-3ef4-4e86-a241-7feab173a803`, mức WARNING):

| Bản ghi `device_acks` | Thời điểm (UTC) |
|---|---|
| `RECEIVED` của `6bfbdf45-519e-4085-86af-d7e6e19cc67f` | 2026-12-21T18:04:34Z |
| `USER` của cùng thiết bị | 2026-12-21T18:07:56Z |

Trạng thái giao nhận của alert này: 1 `ACKNOWLEDGED` (board thật) và 11 `FAILED` (11 thiết bị mô phỏng còn lại của zone, không có máy chạy, đúng kỳ vọng). Bản ghi `USER` mang thời điểm sau khi server được bật lại, tức xác nhận bấm lúc offline đã được lưu trên board và gửi bù khi nối lại, đúng một bản ghi.

## Multicast `ALERT_HINT` (H11, H12, thử tối 22/12/2026)

Server `./run` gửi hint trên `239.10.10.10:9998` qua card mạng dây của PC. Board nối WiFi cùng mạng LAN.

| Cách gửi từ PC | Tới board |
|---|---|
| Unicast cổng 9998 | 3/3 |
| Broadcast trong LAN | 60/100 |
| Multicast `224.0.0.1` | 67/100 |
| Multicast `239.10.10.10` | 0/100, và 0/50 ngay sau khi board vào nhóm |

**H12 lúc đầu không đạt:** board vào nhóm thành công nhưng không nhận gói `239.10.10.10` khi router đặt Multicast Mode = Snooping.

**H12 đạt sau khi đổi router sang Multicast Mode = Disable** (chỉ đổi cài đặt này, firmware giữ nguyên): 50/50 gói thử tới board. Hint thật do server phát bằng multicast khiến board gửi `SYNC_REQUEST`; gói phát lại, sửa revision, chữ ký giả, không ký, trường lạ, không phải JSON, quá cỡ và quá 30 giây đều bị bỏ. Lần gửi đầu có 2 gói giả không thấy trong log (multicast trên WiFi không có gửi lại); gửi lại mỗi loại 3 lần thì cả 6 gói đều bị từ chối.

**H11 đạt** (hint thật được PC nghe rồi chuyển tiếp bằng unicast), trích log Serial:

```
[mcast] hint OK 2bd44681-...#1: unknown here -> SYNC_REQUEST
[mcast] duplicate/replayed hint bcc94189-...#1 ignored
[mcast] REJECTED hint from <PC>: signature does not verify     (sửa revision; chữ ký ngẫu nhiên)
[mcast] REJECTED hint from <PC>: unsigned
[mcast] REJECTED hint from <PC>: not an ALERT_HINT            (thêm trường lạ)
[mcast] REJECTED hint from <PC>: not a JSON object
[mcast] REJECTED hint from <PC>: oversize datagram
[mcast] REJECTED hint from <PC>: stale (outside the 30 s window)
```

## 3. Chưa thử

- Mức EMERGENCY trên board (hành vi định nghĩa trong code, chưa kiểm chứng riêng).
- Hết hạn cảnh báo tự động (`expiresAt`) trên board.
- Nhiều board cùng lúc; thử tải.
- Mất điện đột ngột lúc đang ghi flash.

## 4. Phát hiện trong lúc thử

- **Chân 5V của board không ra điện** khi cấp nguồn qua cổng COM. Phát hiện bằng bài dò "bút LED": 3V3 có điện, 5V thì không. Còi 2316 chạy từ 3 V nên được đổi sang 3V3 và kêu đúng nhịp.
- Đọc ID màn hình qua MISO trả `00 00 00 00` thay vì `93 41`. Hiển thị và cảm ứng vẫn hoạt động bình thường.
