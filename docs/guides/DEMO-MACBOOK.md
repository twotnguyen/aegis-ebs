# Demo trên MacBook (SIMULATION/TRAINING)

Đã chạy thử ngày 22/12/2026 trên macOS 15.7 (Apple Silicon). Mọi lệnh chạy trong thư mục gốc của repo.

## Trước ngày demo (ở nhà, còn Internet)

1. `git pull`, rồi chạy `./run` một lần để Maven và npm tải đủ thư viện.
2. Thử đúng mạng sẽ dùng ở trường (xem mục Mạng).
3. Tập một lượt, sau đó hủy hết cảnh báo đang hoạt động rồi mới xóa database.

## Tại trường

```bash
caffeinate -di &          # giữ máy không ngủ
rm -rf aegis.db* client-inbox-*.db* docs/evidence/bridge-inboxes   # dữ liệu trống; hủy hết cảnh báo trước khi xóa
./run                     # không có Internet: MAVEN_ARGS=-o ./run
```

Mở `http://localhost:5173`. Ở cửa sổ Terminal khác:

```bash
./run client DEV-A-F05-A-01          # cùng máy: ACK_USER ghi theo người dùng
./run client DEV-A-F05-A-01 auto     # muốn demo client tự tìm server (Bài 7)
./run rmi                            # Bài 9
```

Bài 6 và Bài 8:

```bash
LAB="mvn -q -pl aegis-network-lab compile exec:java -Dexec.mainClass=aegis.networklab.LabMain"
$LAB -Dexec.args="probe"
$LAB -Dexec.args="bench --subscribers 8 --messages 200 --payload-bytes 512"
$LAB -Dexec.args="archive-serve --port 9997"                    # cửa sổ 1
$LAB -Dexec.args="archive-fetch --host 127.0.0.1 --port 9997"   # cửa sổ 2
```

Benchmark: multicast giảm 87,5% số lần gửi và 97,8% số byte ở nguồn, nhưng trên loopback của Mac **độ trễ cao
hơn TCP**. Nói về tải của server, không nói multicast nhanh hơn.

Dừng: `Ctrl-C` ở cửa sổ đang chạy `./run`.

## Mạng

- Board ESP32 chỉ dùng Wi-Fi 2,4 GHz và không qua được trang đăng nhập web. Mạng trường cũng có thể chặn các máy
  thấy nhau.
- Cách ít việc nhất: phát hotspot từ điện thoại, đặt **cùng tên và mật khẩu** với Wi-Fi đã nạp vào board, rồi cho
  Mac nối vào đó. Không cần nạp lại board. iPhone cần bật "Tối đa hóa khả năng tương thích".
  **Cách này chưa được thử**, hãy thử ở nhà.
- Nếu macOS hỏi có cho `java` nhận kết nối đến không, chọn Allow.
- Không chạy server cùng lúc trên hai máy trong một mạng: board và client `auto` có thể nối nhầm.

## Board ESP32

- Cắm nguồn vào cổng **COM** của board; chuẩn bị cáp hoặc đầu chuyển USB-C cho MacBook.
- Board tự tìm server bằng UDP, không cần sửa địa chỉ IP.
- Board chỉ tin chứng chỉ trong `certs/`. Sinh chứng chỉ mới thì phải nạp lại board (cần cài PlatformIO).

## Những file không nằm trong git

`certs/` và `firmware/zone-beacon/include/{secrets.h,server_cert.h}`. Khi clone lại phải chép từ máy cũ sang,
không commit (có khóa riêng và mật khẩu Wi-Fi).
