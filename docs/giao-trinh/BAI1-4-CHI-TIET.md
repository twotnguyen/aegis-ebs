# CMP180 – Bài 1–4: ghi chú chi tiết (đã đối chiếu với PDF và slide PDF)

Nguồn chuẩn: `slides/01–04.pdf` (slide gốc) và `CMP180.pdf` (GT). Ghi chú này được lập bằng cách xem từng trang PDF
(GT trang 10–50, slide 01–04 toàn bộ), không chỉ dựa vào `.md`.
Ký hiệu: **GT n** = trang PDF giáo trình (trang in = n − 9); **S n** = slide số n; **SL tr.p** = trang PDF của slide
(mỗi trang chứa 2 slide: trang p chứa slide 2p−1 và 2p; slide n nằm ở trang ⌈n/2⌉).

Độ khớp: `CMP180.md` khớp PDF ở Bài 1–4, chỉ có vài lỗi gõ nhỏ (ví dụ md "đặt biệc", PDF GT 10 "đặt biệt"; slide gốc
S4 mới ghi "đặc biệc"). Hình `hinh-anh/` khớp hình trong PDF.

---

## BÀI 1 – Tổng quan lập trình mạng (GT 10–21 | slide 01: 21 slide, SL tr.1–11)

### Map slide 01
S4 vai trò ứng dụng mạng · S6 mạng máy tính (LAN/MAN/WAN + hình) · S7 phân tầng · S8–9 OSI (S9 là hình) ·
S10 TCP/IP 4 tầng (+hình) · S12 khái niệm giao thức · S13 bộ giao thức TCP/IP (hình) · S14 TCP · S15 header TCP (hình) ·
S16–17 UDP · S18 IP + header IP (hình) · S19 địa chỉ IP (IPv4/IPv6) · S20 DNS · S21 hình phân giải DNS.

### Nội dung cốt lõi
- **Ứng dụng mạng cho phép (S4):** khai thác thông tin; trao đổi thông tin; phối hợp nhiều máy giải một bài toán; giám sát và điều khiển mạng.
- **Phân loại mạng (S6, GT 11):** LAN (công ty/tòa nhà), MAN (thành phố, cáp quang), WAN (nhiều LAN). Backbone: mạng tốc độ cao nối các mạng tốc độ thấp hơn (GT 11).
- **OSI 7 tầng** (S8; liệt kê từ dưới lên): vật lý, liên kết, mạng, vận chuyển, phiên, trình bày, ứng dụng.
  Chức năng từng tầng **chỉ có trong GT 12–13** (slide chỉ liệt kê tên):
  - Ứng dụng: giao diện với ứng dụng người dùng (truyền tệp, in ấn, e-mail, duyệt web).
  - Trình diễn: mã hóa/giải mã, nén/giải nén.
  - Phiên: tạo liên kết ảo giữa các ứng dụng (GT ghi ví dụ FTP, HTTP, SMTP, cách xếp này khác slide và khác thực tế).
  - Giao vận: tin cậy, truyền lại khi hỏng/mất/trùng.
  - Mạng: địa chỉ logic IP, router ở tầng 3.
  - Liên kết dữ liệu: địa chỉ MAC (tầng 2), **ARP đổi IP → MAC**, cache xem bằng `arp -a`.
  - Vật lý: cáp, hub, repeater, đặc tả giao diện.
- **TCP/IP 4 tầng** (S10): truy cập mạng → Internet → vận chuyển → ứng dụng (hình GT 1.2 ghi "Host to Network" cho tầng đầu).
  Gộp: (ứng dụng + trình bày + phiên) → ứng dụng; (liên kết + vật lý) → truy cập mạng (GT 14).
- **Bộ giao thức TCP/IP (S13, hình):** Ứng dụng = HTTP, SMTP, Telnet, FTP, DNS, RIP, SNMP; Vận chuyển = TCP, UDP;
  Internet = ARP, IP, IGMP, ICMP; Truy cập mạng = Ethernet, Token Ring, ATM, Frame Relay. Chữ trên S13: ứng dụng = HTTP, SMTP, FTP, DNS; vận chuyển = TCP, UDP.
- **Giao thức (S12):** biểu diễn khuôn dạng thông tin dữ liệu ở mỗi mức giao tiếp; phân loại theo tầng, rồi theo chức năng.

### TCP (S14–15; GT 14–15)
- Slide gốc: "tin cậy và xác thực", chia thành "datagram", gắn header vào datagram.
- Header (hình S15/GT 1.3, Bảng 1.1): Source port, Destination port, Sequence Number, Acknowledge Number, Data offset, Reserved, Flags, Window, Checksum, Urgent pointer, Options, Padding, Start of Data.
  - Sequence Number: để đích sắp xếp lại gói và gửi xác nhận (GT) · Acknowledge Number: dữ liệu nhận thành công · Flags: gói cuối/gói khẩn cấp · Window: kích thước vùng đệm nhận · Checksum: kiểm tra gói bị hỏng · Urgent Pointer: có dữ liệu khẩn · Padding: dữ liệu kết thúc trong 32 bit.

### UDP (S16–17; GT 15–17)
- Không kết nối, không tin cậy. Slide: "không đảm bảo tính toàn vẹn hoặc độ tin cậy"; 3 điểm: không đảm bảo tin cậy, không cần thiết lập kết nối, hiệu suất cao (video trực tiếp, game, streaming).
- Header UDP (GT hình 1.4, Bảng 1.2): Source Port (tùy chọn), Destination Port, Length (header + dữ liệu), Checksum.
- GT: nhược điểm = nhận không đúng thứ tự, mất, trùng. Ưu điểm = nhanh; hỗ trợ **unicast, broadcast, multicast** (TCP chỉ unicast); vì dùng TCP cho nhóm thì các nút gửi ACK làm server quá tải.

### IP và địa chỉ IP (S18–19; GT 17–19)
- IP định tuyến gói từ nguồn tới đích; mỗi nút có địa chỉ IP (S18: IPv4 hoặc IPv6; GT 17: 32 bit).
- **Header IP:** hình S18/GT 1.6 chỉ có: Version, IHL, TOS, Total length, Identification, Flags, Fragmentation Offset, Time to Live, Protocol, Header Checksum, (TCP Header), Start of Data. **Hình không có Source/Destination Address**, nhưng **GT Bảng 1.3 có**: Source Address (32 bit), Destination Address (32 bit), Options, Padding.
- GT Bảng 1.3: Total Length 2 byte, tối đa 65 535, thực tế host chấp nhận 576 byte · Fragment Offset 13 bit, đoạn đầu offset = 0 · TTL "số giây" (thực tế: số hop) · Protocol 1 byte · Header Checksum đổi theo từng hop.
- **IPv4 = 32 bit**, dạng x.x.x.x, mỗi phần 0–255, gồm phần mạng + phần host. **IPv6 = 128 bit** (S19, GT 19).
- Lớp địa chỉ (GT Bảng 1.4): A (bit 0) byte1 = 1–126 · B (10) = 128–191 · C (110) = 192–223 · D (1110) = multicast.
- Dải riêng (GT Bảng 1.5): A = 10 · B = 172.16–172.31 · C = 192.168.0–192.168.255. 127.0.0.1 = localhost, 127.0.0.0 = loopback (GT).
- Cổng (GT 17, mục 1.2.2): hệ thống 0–1023; người dùng/đăng ký 1024–49151; động/riêng 49152–65535. `netstat -a` xem cổng đang dùng.

### DNS (S20–21; GT 19–21)
- Máy chủ DNS lưu danh sách IP ↔ tên miền. Slide: "địa chỉ IPv4 viết dưới dạng 32 bit nhị phân hoặc 4 số thập phân" (sửa so với bản cũ).
- Hình S21 (các bước): 1 = máy người dùng gửi truy vấn tới DNS Resolver (có thể qua DNS Proxy tùy chọn); 2 = Resolver ↔ Root Name Server; 3 = Resolver ↔ TLD Authoritative Name Server; 4 = Resolver ↔ Enterprise-Level Name Server; 5 = Resolver trả kết quả; 6 = máy người dùng truy cập Web Server.
- GT 19–20 (cách tra trên client): trình duyệt → hệ điều hành đổi hostname → xem tệp hosts → nếu không có, hỏi DNS cục bộ → nếu thất bại, DNS hỏi DNS gốc. `ipconfig /all` xem cấu hình DNS; `nslookup` truy vấn DNS (hình GT 1.7).
- Tên miền đọc từ phải sang trái, bắt đầu từ miền mức cao; do IANA định nghĩa.

### Câu hỏi ôn tập Bài 1 (GT 21)
1) Vai trò phần mềm ứng dụng mạng; mô hình khách/chủ; ví dụ · 2) Nhiệm vụ mỗi khâu OSI · 3) Giao thức chuẩn ở các tầng · 4) Giao thức phổ biến, số cổng, ứng dụng thực tế, phần mềm nguồn mở.

---

## BÀI 2 – Luồng nhập xuất (GT 22–35 | slide 02: 31 slide, SL tr.1–16)

### Map slide 02
S4 luồng dữ liệu · S5 phân loại · S7 luồng byte + sơ đồ kế thừa · S8 byte đọc · S9 bảng InputStream · S10 byte ghi ·
S11 bảng OutputStream · S12 byte hiện thực · S14 ký tự + sơ đồ · S15 Reader · S16 bảng Reader · S17 Writer ·
S18 bảng Writer · S19 ký tự hiện thực · S21 lọc (giới thiệu + hình dây chuyền) · S22 lọc tổng quát · S23 lọc hiện thực ·
S25 đệm (giới thiệu) · S26 các lớp Buffered · S28–29 Scanner/PrintWriter giới thiệu · S30 bảng Scanner · S31 bảng PrintWriter.

### Khái niệm
- Luồng: dữ liệu di chuyển thành dòng; nguồn/đích = tập tin, thiết bị, socket, mảng (S4). Hai dạng: byte và ký tự. Nằm trong `java.io`.
- Phân loại (Bảng 2.1): theo dữ liệu = byte (InputStream/OutputStream) / ký tự (Reader/Writer); theo thao tác = nhập (source) / xuất (sink).

### Sơ đồ kế thừa (kiểm tra bằng hình)
- **InputStream** → ByteArrayInputStream, FileInputStream, *FilterInputStream*, ObjectInputStream, PipedInputStream, SequenceInputStream, StringBufferInputStream. FilterInputStream → BufferedInputStream, DataInputStream, LineNumberInputStream, PushbackInputStream.
- **OutputStream** → ByteArrayOutputStream, FileOutputStream, *FilterOutputStream*, ObjectOutputStream, PipedOutputStream. FilterOutputStream → BufferedOutputStream, DataOutputStream, PrintStream.
- **Reader** (GT hình 2.5) → BufferedReader (→ LineNumberReader), CharArrayReader, *FilterReader* (→ PushbackReader), InputStreamReader (→ FileReader), PipedReader, StringReader.
- **Writer** (GT hình 2.4) → BufferedWriter, CharArrayWriter, *FilterWriter*, OutputStreamWriter (→ FileWriter), PipedWriter, PrintWriter, StringWriter.
- ⚠ Slide gốc S14: sơ đồ luồng ký tự vẽ **Reader hai lần, thiếu Writer**. GT hình 2.4 là sơ đồ Writer nhưng chú thích "nhập" (nhầm).
- In nghiêng trong hình = lớp trừu tượng. Theo sơ đồ giáo trình, **PrintStream thuộc FilterOutputStream** còn **PrintWriter là con của Writer**.

### Bảng phương thức (GT Bảng 2.2, 2.4; slide rút gọn)
- **InputStream:** `int available()`; `close()`; `mark(int)`; `markSupported()`; `abstract int read()` (hết → −1); `read(byte[])`; `read(byte[],int off,int len)` (trả số byte thật sự, hết → −1); `reset()`; `long skip(long)`. Slide **không có** mark/markSupported/reset.
- **OutputStream:** `close()`; `flush()` (đẩy vùng đệm ra ngoài); `write(byte[])`; `int write(byte[],int,int)` (nguyên văn GT và slide, thực tế `void`); `abstract void write(int)`.
- **Reader:** `close`, `mark`, `markSupported`, `abstract int read()`, `read(char[])`, `read(char[],int,int)`, `void read(CharBuffer)` (GT), `boolean ready()`, `reset()`, `skip(long)`.
- **Writer:** `append(char)`, `append(CharSequence)`, `append(CharSequence,int,int)`, `close`, `flush`, `write(char[])`, `abstract void write(int)`, `write(String)`, `write(String,int,int)`.
- GT 2.2.1: "available() trả về số byte còn lại trong stream" (slide cũng vậy); thực tế = số byte ước tính đọc được không bị chặn.

### Các luồng hiện thực (S12, S19; GT Bảng 2.3, 2.5)
- Byte: FileInputStream/FileOutputStream, ByteArrayInputStream/ByteArrayOutputStream, PipedInputStream/PipedOutputStream.
- Ký tự: FileReader/FileWriter, CharArrayReader/CharArrayWriter, PipedReader/PipedWriter, StringReader/StringWriter.
- `FileOutputStream(file, true)` / `FileWriter(file, true)`: append = true thì ghi tiếp cuối tập tin.
- `ByteArrayOutputStream()` vùng đệm 32 byte, tự tăng; có `toByteArray()`, `toString()`, `writeTo(OutputStream)`. Piped: `connect(...)`.

### Lọc, đệm, định kiểu
- **Lọc** (S21–23): luồng lọc phải gắn với một luồng khác; tạo "dây chuyền" (hình 2.6: FileInputStream → BufferedInputStream → DataInputStream → chương trình; ngược lại cho ghi). Lớp lọc tổng quát: FilterInputStream/OutputStream/Reader/Writer (GT 23 gõ "Filer…"). Lớp lọc hiện thực định kiểu: **DataInputStream, DataOutputStream** (Bảng 2.6: `readBoolean()`, `size()`, `writeBoolean`, `writeBytes(String)`, `writeChars(String)`). Lưu ý GT: đọc đúng thứ tự đã ghi; ghi chuỗi/đối tượng khác cần luồng object.
- **Đệm** (S25–26; GT 33–34): tăng tốc bằng vùng nhớ đệm, vùng đệm lớn → nhanh hơn nhưng dễ mất dữ liệu khi dừng đột ngột. BufferedInputStream/OutputStream/Reader/Writer, phải gắn với luồng khác. Bảng 2.7: constructor (stream) và (stream, size); `BufferedWriter.newLine()`.
- **Scanner** ∈ `java.util`, **PrintWriter** ∈ `java.io` (S28, GT 34). Scanner: `Scanner(InputStream)`, `Scanner(ReadableByteChannel)` (chỉ GT), `close`, `nextBoolean`, `nextInt`, `nextLong`, `nextFloat`, `nextDouble`, `nextLine`, `hasNext()` (chỉ GT). PrintWriter: `(OutputStream)`, `(Writer)` (chỉ GT), `print(String)`, `print(bool)`, `println()`, `println(int)`, `println(String)`, `close`, `flush()` (chỉ GT).
- GT/slide viết `bool`; Java thật là `boolean`.

### Câu hỏi ôn tập Bài 2 (GT 35)
1) Định nghĩa luồng, nhu cầu · 2) Phân loại, cách áp dụng, ví dụ · 3) Nhập đường dẫn thư mục, liệt kê tập tin (dùng `fileList` và `FileFilter`) · 4) Tách tập tin thành đoạn, mỗi đoạn lưu mảng int ≤ 100 phần tử, ghi ra `Mang.txt`.

---

## BÀI 3 – Lập trình đa tuyến (GT 36–44 | slide 03: 24 slide, SL tr.1–12)

### Map slide 03
S4 đơn tiến trình · S5 đa tiến trình · S6 tiến trình (4 trạng thái) · S8 khái niệm thread · S9 lý do dùng thread ·
S10 quản lý thread · S11 hai cách tạo · S12 dẫn xuất Thread · S13 độ ưu tiên · S14 thực thi (start) · S15 dừng (interrupt) ·
S16 bảng wait/sleep/yield · S18 Runnable · S20 đồng bộ (giới thiệu) · S21 synchronized method + code · S22 lệnh synchronized · S24 pipe.

### Nội dung
- **Đơn tiến trình:** lệnh chạy tuần tự, không tranh chấp, dễ quản lý, nhưng không tận dụng nhiều CPU/nhân. **Đa tiến trình:** chạy đồng thời, tận dụng CPU nhiều nhân, nhưng phải quản lý tài nguyên và đồng bộ (S4–5).
- **4 trạng thái** (S6): Running (đang thực thi) · Suspended (tạm dừng, phục hồi được) · Blocked (chờ tài nguyên đang bị chiếm) · Terminated (dừng hẳn, không phục hồi).
- GT 36–37: 1 CPU vẫn chạy đa tiến trình nhờ "phương pháp xoay vòng" (CPU ảo, vùng nhớ ảo).
- **Thread = dòng điều khiển tuần tự trong chương trình** (S8). Lý do dùng (S9): tương tác nhanh hơn (chuyển đổi nhẹ hơn tiến trình), giao tiếp dễ hơn (bộ nhớ chung), đồng bộ "đơn giản và hiệu quả hơn".
- **Quản lý thread = tạo, chỉnh độ ưu tiên, chạy, dừng** (S10).
- **Hai cách tạo** (S11, GT 38): (1) kế thừa `Thread` + ghi đè `run()` · (2) implement `Runnable`, rồi truyền vào constructor `Thread`. Slide dùng chữ "nạp chồng" và "tạo một giao diện Runnable".
- **Bảng 3.1 constructor:** `Thread()`, `Thread(String)`, `Thread(Runnable)`, `Thread(Runnable, String)`.
- **Ưu tiên** (S13, GT 38–39): 1–10, mặc định 5; `setPriority(int)`; ngoài 1–10 → `IllegalArgumentException`; hằng `Thread.MIN_PRIORITY`/`MAX_PRIORITY` (GT).
- **start()** (S14): chạy `run()`. Gọi `start()` lần 2 → `IllegalThreadStateException`; muốn chạy lại phải tạo thread mới.
- **interrupt()** (S15, GT 39): "dừng thread"; nếu đang sleep → `InterruptedException`.
- **Bảng phương thức (S16/GT Bảng 3.2):** `wait(long timeout)` (timeout = 0 → chờ đến khi có cảnh báo) · `notify()` · `notifyAll()` (GT) · `static sleep(long ms)` (nghỉ tối thiểu ms) · `static yield()` (GT ghi "yeild", nhường quyền thực thi). Slide chỉ có wait/sleep/yield.
- **Đồng bộ** (S20–22): vấn đề xung đột/hư hỏng/không nhất quán dữ liệu; hai cơ chế: **synchronized method** (từ khóa đặt trước kiểu trả về; ví dụ S21: `public static synchronized void Trans(){ if(x>0){ sleep(100); x--; } }`) và **lệnh synchronized** `synchronized(expr){statement}`.
- **Ví dụ Main08 (GT 41–42):** 3 thread, x = 5. Không đồng bộ: in …0, −1, −2 (x xuống âm). Có đồng bộ: …1, 0, 0, 0 (không âm). Trong GT, `/*synchronized*/` bị comment ở đoạn mã, kết quả "có đồng bộ" là khi bỏ comment.
- **Ví dụ `abs(int[] v)`** dùng `synchronized(v)` (GT 42).
- **Trao đổi dữ liệu giữa thread (S24, GT 43):** `PipedOutputStream` (xuất) + `PipedInputStream` (nhận), nối bằng `connect()`, dùng `read()`/`write()`. Đọc mà chưa có dữ liệu thì bị khóa; dùng `available()` để kiểm tra; văn bản dùng `PipedReader`/`PipedWriter`.
- ⚠ **GT 3.3 (GT 40–41): `MyRunnable implements Runnable` gọi `getName()` – sẽ lỗi biên dịch** vì `getName()` thuộc `Thread`. Ví dụ trong sách sai.

### Câu hỏi ôn tập Bài 3 (GT 44)
1) Chương trình minh họa deadlock · 2) Vai trò đa tuyến trong ứng dụng mạng · 3) Đồng hồ đếm giờ trong cửa sổ.

---

## BÀI 4 – InetAddress, URL, URLConnection (GT 45–50 | slide 04: 13 slide, SL tr.1–7)

### Map slide 04
S2 mục tiêu · S3 nội dung · S5 InetAddress giới thiệu (+hình Inet4Address/Inet6Address) · S6 tạo InetAddress ·
S7 phương thức lấy dữ liệu · S9 URL giới thiệu · S10 URL đặc trưng · S12 URLConnection giới thiệu · S13 các bước dùng.

### InetAddress (S5–7; GT 45–46)
- Đại diện địa chỉ IP, xử lý cả IPv4 và IPv6. **Không có constructor (public)**: tạo bằng phương thức Factory (tĩnh). Hai lớp con: `Inet4Address`, `Inet6Address` (hình S5).
- GT 45: thuộc tính `hostName (String)`, `address (int[])`; chỉ lớp trong `java.net` truy cập trực tiếp trường.
- **Tạo (Bảng 4.1):** `getByName(String)` · `getAllByName(String)` (mảng) · `getLocalHost()` (máy đang chạy).
- **Lấy dữ liệu (Bảng 4.2):** `String getHostName()` (không có hostname → trả IP dạng chuỗi) · `byte[] getAddress()`.
- **Kiểm tra (Bảng 4.3, GT):** `isReachable(int timeout)` · `isReachable(NetworkInterface, int ttl, int timeout)` (ICMP ECHO REQUEST hoặc TCP cổng 7) · `isMulticastAddress()` · `isLoopbackAddress()` · `isSiteLocalAddress()`.
- ⚠ Slide gốc S7 liệt kê `boolean isLocalAddress()` ("địa chỉ cục bộ"). GT dùng `isSiteLocalAddress()`. Java thật không có `isLocalAddress()`.

### URL (S9–10; GT 46–48)
- URL = Uniform Resource Locator. Thành phần theo **slide**: giao thức, tên miền, cổng, đường dẫn, chuỗi truy vấn. Theo **GT 46**: protocol, hostname, port, path, filename, document section. GT 4.2.2 ghi 6 trường: tên miền, địa chỉ IP, giao thức, cổng, tập tin, mục tham chiếu.
- Slide: URL có phương thức tạo đối tượng, phân tích thành phần, lấy luồng nhập đọc dữ liệu.
- **4 constructor (Bảng 4.4)**, đều ném `MalformedURLException`: `URL(String)`; `URL(String protocol, String host, String file)` (port = −1 = cổng mặc định); `URL(String protocol, String host, int port, String file)`; `URL(URL, String)`.
- **Bảng 4.5:** `getProtocol()`, `getHost()`, `getPort()`, `getDefaultPort()`, `getFile()`.
- **Bảng 4.6:** `final InputStream openStream()` (dữ liệu thô, không header/giao thức) · `URLConnection openConnection()` · `final Object getContent()` (ảnh GIF/JPEG → `java.awt.ImageProducer`).

### URLConnection (S12–13; GT 48–50)
- Lớp **trừu tượng**, biểu diễn liên kết tới tài nguyên URL, nhiều khả năng điều khiển hơn `URL`; gửi dữ liệu lên server và đọc phản hồi. Tạo bằng `url.openConnection()`.
- **Các bước (S13/GT 49), đúng thứ tự trong tài liệu:** tạo đối tượng URL → `openConnection()` → cấu hình → đọc các trường header → luồng nhập đọc dữ liệu → luồng xuất ghi dữ liệu → đóng liên kết.
- **Bảng 4.7:** `getInputStream()`, `getOutputStream()`. **Bảng 4.8:** `getContentLength()` (GT mô tả "độ dài của trường header"), `getDate()`, `getContentEncoding()` (HTTP → null), `getLastModified()`, `Map getHeaderFields()`, `getHeaderField(String name)`.
- Tài liệu không nhắc `setDoOutput(true)`.

### Câu hỏi ôn tập Bài 4 (GT 50)
1) Vì sao cần phân giải tên miền; vai trò InetAddress; các hàm phân giải · 2) Cú pháp và ý nghĩa URL; các hàm cơ bản; ví dụ.

---

## Tổng hợp sai lệch trong Bài 1–4 (đã kiểm tra bằng PDF)

| # | Vị trí | Tài liệu nói | Thực tế / ghi chú |
|---|---|---|---|
| 1 | S14, GT 14 | TCP chia thành "datagram", "tin cậy và xác thực" | segment; tin cậy, đúng thứ tự, có ACK |
| 2 | S16 | UDP "không đảm bảo toàn vẹn hoặc tin cậy" | có checksum; không đảm bảo giao hàng |
| 3 | GT 18 | TTL "số giây" | số hop |
| 4 | S18/GT hình 1.6 | Header IP thiếu Source/Destination | GT Bảng 1.3 có đủ |
| 5 | GT 12, 14 | HTTP/FTP/SMTP ở "tầng phiên" OSI | thuộc tầng ứng dụng; slide xếp ở tầng ứng dụng TCP/IP |
| 6 | S14 ký tự | sơ đồ vẽ Reader 2 lần (thiếu Writer) | GT hình 2.4 là Writer |
| 7 | S9/GT 24 | `available()` = số byte còn lại | ước tính đọc được không bị chặn |
| 8 | S11/GT 25 | `int write(byte[],int,int)` | `void` |
| 9 | S30–31/GT 34–35 | `bool` | `boolean` |
| 10 | S11, S12 | "tạo giao diện Runnable"; "nạp chồng run()" | implements; override |
| 11 | S15/GT 39 | `interrupt()` dừng thread | chỉ đặt cờ ngắt; sleep/wait bị ngắt → `InterruptedException` |
| 12 | S16/GT 40 | `void sleep`, `void yield`, "yeild" | static; yield chỉ là gợi ý |
| 13 | GT 40–41 | MyRunnable gọi `getName()` | lỗi biên dịch |
| 14 | S7 | `isLocalAddress()` | không có trong Java; GT dùng `isSiteLocalAddress()` |
| 15 | S5 | InetAddress "không có constructor" | không có constructor public |
| 16 | S9 vs GT 46 | URL thành phần khác nhau | đề có thể theo cách nào trong hai |
| 17 | GT 49 | đọc header → nhập → xuất | HTTP phải ghi (output) trước khi đọc |
| 18 | GT 50 | `getContentLength()` "độ dài của trường header" | độ dài nội dung (Content-Length) |
