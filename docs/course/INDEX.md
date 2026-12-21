# INDEX CMP180 – Lập trình mạng (tra cứu nhanh theo Bài)

## 0. Quy tắc nguồn (QUAN TRỌNG)

Thứ tự tin cậy khi trả lời trắc nghiệm:
1. **Slide PDF gốc** (`slides/01.pdf … 04.pdf`) – chỉ có Bài 1–4.
2. **Giáo trình PDF** (`CMP180.pdf`, 106 trang PDF) – đủ Bài 1–9.
3. `.md` và ảnh chỉ để đọc nhanh, **không dùng làm bằng chứng cuối**.

Bẫy cần nhớ:
- `slides/0X.md` là bản **đã sửa lỗi**, KHÔNG giống slide PDF gốc (xem mục 4). Đề trắc nghiệm có thể theo cách nói của slide gốc/giáo trình, không theo bản đã sửa.
- Lớp chữ của `CMP180.pdf` bị **mất dấu tiếng Việt** (chỉ còn ASCII/mã code), nên muốn đối chiếu câu chữ tiếng Việt phải xem ảnh trang PDF.
- Mốc trang trong `CMP180.md` (`<!-- trang N -->`) có chỗ lệch ±1 so với trang PDF thật. Dùng **trang PDF** trong file này.
- **Trang PDF = trang in + 9** (trang in "1" = PDF trang 10).
- Bài 5–9 **không có slide**, chỉ có giáo trình.
- **Bài 1–4 có file chi tiết riêng: `BAI1-4-CHI-TIET.md`** (đã đối chiếu từng trang PDF, slide, hình). Tra file đó trước cho Bài 1–4.
- "SL tr.p" trong file này = trang PDF của slide; mỗi trang chứa 2 slide (trang p chứa slide 2p−1 và 2p, nên slide n nằm ở trang ⌈n/2⌉).

## 1. Nhận diện nhanh: câu hỏi thuộc Bài nào?

| Từ khóa trong câu hỏi | Bài |
|---|---|
| OSI, TCP/IP, tầng, header TCP/UDP/IP, cổng (port) 0-1023, lớp IP A/B/C/D, IP riêng, DNS, nslookup, netstat | **1** |
| InputStream/OutputStream, Reader/Writer, Filter, Buffered, Data*Stream, Scanner, PrintWriter, ByteArray, Piped | **2** |
| Thread, Runnable, start/run, setPriority, interrupt, sleep/yield/wait/notify, synchronized, trạng thái tiến trình, PipedStream giữa thread | **3** |
| InetAddress, getByName, URL, URLConnection, openStream, openConnection | **4** |
| Socket, ServerSocket, accept, TCP_NODELAY, SO_LINGER, SO_TIMEOUT, client/server TCP, EchoClient/EchoServer | **5** |
| server đa tuyến (concurrent), EchoServe extends Thread, Serializable, transient, ObjectInput/OutputStream qua socket, ArrayObject | **6** |
| UDP, DatagramPacket, DatagramSocket, MTU, ưu/nhược UDP, UDPClient/UDPServer | **7** |
| Multicast, MulticastSocket, joinGroup, IGMP, 224.x–239.x, TTL multicast | **8** |
| RMI, Remote, RemoteException, Stub/Skeleton, rmic, rmiregistry, Naming, bind/rebind/lookup, 1099, UnicastRemoteObject | **9** |

Hai bài hay lẫn: **Bài 3** (thread) vs **Bài 6** (server đa tuyến ứng dụng mạng); **Bài 1.2.2 UDP** (khái niệm) vs **Bài 7** (lập trình UDP); **Bài 7** (UDP) vs **Bài 8** (multicast, cũng dùng UDP).

## 2. Bản đồ từng Bài

Ký hiệu: `GT` = trang PDF giáo trình; `SL` = slide PDF (file, trang PDF của slide, mỗi trang có thể chứa 2 slide); `md` = số dòng trong `CMP180.md`.

### Bài 1 – Tổng quan lập trình mạng (GT 10–21 | SL `01.pdf` tr.2–11 | md 194–464)
- 1.1 Vai trò ứng dụng mạng, client/server, socket: GT 10 (SL tr.2)
- Mạng LAN/MAN/WAN, backbone: GT 11 (SL tr.3)
- OSI 7 tầng (chức năng từng tầng): GT 11–13 (SL tr.4–5)
- TCP/IP 4 tầng: GT 13–14 (SL tr.5)
- 1.2.1 TCP + header (Hình 1.3, Bảng 1.1): GT 14–15 (SL tr.7–8)
- 1.2.2 UDP + header (Hình 1.4, Bảng 1.2), nhược/ưu điểm, phân loại cổng: GT 15–17 (SL tr.8–9)
- 1.2.3 IP + header (Bảng 1.3): GT 17–18 (SL tr.9)
- 1.2.4 Địa chỉ IP, lớp A/B/C/D, dải IP riêng (Bảng 1.4, 1.5), IPv6: GT 19 (SL tr.10)
- 1.2.5 DNS, ipconfig, nslookup: GT 19–21 (SL tr.10–11)
- Câu hỏi ôn tập: GT 21

### Bài 2 – Luồng nhập xuất (GT 22–35 | SL `02.pdf` tr.2–16 | md 466–817)
- 2.1 Giới thiệu, phân loại luồng (byte/ký tự, source/sink): GT 22 (SL tr.2–3)
- 2.2 Luồng byte, sơ đồ kế thừa: GT 23 (SL tr.4)
- 2.2.1 InputStream/OutputStream và phương thức (Bảng 2.2): GT 24–25 (SL tr.5–6)
- 2.2.2 File/ByteArray/Piped…Stream (Bảng 2.3): GT 25–26 (SL tr.6)
- 2.3 Luồng ký tự Reader/Writer (Bảng 2.4): GT 27–29 (SL tr.7–9)
- 2.3.2 FileReader/Writer, CharArray, Piped, String (Bảng 2.5): GT 29–31 (SL tr.10)
- 2.4 Luồng lọc (Filter*, DataInput/OutputStream, Bảng 2.6): GT 31–33 (SL tr.11–12)
- 2.5 Luồng đệm Buffered* (Bảng 2.7): GT 33–34 (SL tr.13)
- 2.6 Scanner (java.util) / PrintWriter (java.io): GT 34–35 (SL tr.14–16)
- Câu hỏi ôn tập: GT 35

### Bài 3 – Lập trình đa tuyến (GT 36–44 | SL `03.pdf` tr.2–12 | md 819–1120)
- 3.1 Đơn/đa tiến trình, 4 trạng thái (Running, Suspended, Blocked, Terminated): GT 36–37 (SL tr.2–3)
- 3.2 Lớp Thread, Bảng 3.1 (constructor): GT 37–38 (SL tr.4–6)
- 3.2.2 Độ ưu tiên (1–10, mặc định 5, MIN/MAX_PRIORITY): GT 38–39 (SL tr.7)
- 3.2.3 start() hai lần → IllegalThreadStateException: GT 39 (SL tr.7)
- 3.2.4 interrupt(), Bảng 3.2 (wait/notify/notifyAll/sleep/yield): GT 39–40 (SL tr.8)
- 3.3 Runnable: GT 40–41 (SL tr.9)
- 3.4.1 synchronized (method) + ví dụ Main08: GT 41–42 (SL tr.10–11)
- 3.4.2 Lệnh synchronized(expr){…}: GT 42–43 (SL tr.11)
- 3.5 PipedOutputStream/PipedInputStream, connect(): GT 43 (SL tr.12)
- Câu hỏi ôn tập: GT 44

### Bài 4 – InetAddress, URL, URLConnection (GT 45–50 | SL `04.pdf` tr.1–7 | md 1122–1247)
- 4.1.1 Tạo InetAddress (getByName/getAllByName/getLocalHost; Bảng 4.1): GT 45 (SL tr.3)
- 4.1.2 getHostName/getAddress, Bảng 4.2, 4.3 (isReachable, isMulticast…, isLoopback…, isSiteLocal…): GT 45–46 (SL tr.4)
- 4.2 URL, 4 constructor (Bảng 4.4), MalformedURLException: GT 46–47 (SL tr.5)
- 4.2.2 getProtocol/getHost/getPort/getDefaultPort/getFile (Bảng 4.5): GT 47–48
- 4.2.3 openStream / openConnection / getContent (Bảng 4.6): GT 48
- 4.3 URLConnection, các bước dùng (Bảng 4.7, 4.8): GT 48–50 (SL tr.6–7)
- Câu hỏi ôn tập: GT 50

### Bài 5 – Socket TCP (GT 51–61 | không có slide | md 1249–1521)
- 5.1 Mô hình client/server: GT 51
- 5.2 Mô hình Socket, 7 thao tác socket, stream vs datagram socket: GT 52–53
- 5.3 Socket client, full-duplex: GT 53
- 5.3.1 Constructor Socket (Bảng 5.1): GT 54
- 5.3.2 getInputStream/getOutputStream, getPort… (Bảng 5.2): GT 54–55
- 5.3.3 close/shutdownInput/shutdownOutput: GT 55–56
- 5.3.4 Tùy chọn TCP_NODELAY, SO_LINGER, SO_TIMEOUT: GT 56–57
- 5.4 ServerSocket, vòng đời server, constructor (Bảng 5.3), BindException: GT 57–58
- 5.4.2 accept()/close()/Bảng 5.4: GT 58–59
- 5.5 Ví dụ EchoClient1 (GT 59), EchoServer1 (GT 60)
- Câu hỏi ôn tập: GT 61

### Bài 6 – Đa tuyến + tuần tự hóa trong ứng dụng mạng (GT 62–70 | không có slide | md 1523–1868)
- 6.1 Server tương tranh (concurrent server): GT 62
- 6.1.1 TCPServer1 + EchoServe extends Thread: GT 62–63
- 6.1.2 TCPClient1: GT 64
- 6.2 Tuần tự hóa: Serializable, transient: GT 65
- 6.2.1 ObjectInputStream/ObjectOutputStream (Bảng 6.1): GT 65
- 6.2.2 Gửi đối tượng qua Socket: GT 66
- 6.2.3 Ví dụ ArrayObject/ArrayClient/ArrayServer/Connect: GT 67–69
- Câu hỏi ôn tập: GT 70

### Bài 7 – Socket UDP (GT 71–83 | không có slide | md 1870–2227)
- 7.1.1 Thuật ngữ: Packet, Datagram, MTU, Port, TTL, Multicasting; Bảng 7.1 (cổng UDP 15, 53, 69, 137, 138, 161): GT 71–72
- 7.1.2 Hoạt động UDP (header 8 byte): GT 73
- 7.1.3 Nhược điểm, 7.1.4 Ưu điểm (header 8 vs 20 byte): GT 73
- Bảng 7.2 So sánh TCP/UDP: GT 74
- 7.1.5 Khi nào dùng UDP: GT 74
- 7.2 DatagramPacket: constructor nhận (2) / gửi (4): GT 75–76
- 7.2.3 getAddress/getPort/getData/setAddress/setPort/setLength (Bảng 7.3): GT 77
- 7.3 DatagramSocket (Bảng 7.4): GT 78–79
- 7.4 Nhận/gửi gói tin (ByteArrayInputStream): GT 79–81
- 7.4.3 UDPClient/UDPServer: GT 81–82
- Câu hỏi ôn tập: GT 83

### Bài 8 – Multicast (GT 84–89 | không có slide | md 2229–2372)
- 8.1 Unicast/Broadcast/Multicast, multicast dùng UDP: GT 84
- 8.1.1 Mục đích, nhân bản gói: GT 85
- 8.1.2 Địa chỉ multicast 224.0.0.0–239.255.255.255, 4 bit 1110, MAC 01-00-5e, 28→23 bit, 32:1; dải link-local/admin/global: GT 85–86
- 8.1.3 Cây multicast, IGMP, PIM: GT 86–87
- 8.2 MulticastSocket (joinGroup, leaveGroup, setTimeToLive, getTimeToLive): GT 87
- 8.3 Các bước gửi (GT 88) và nhận (GT 88–89)
- Câu hỏi ôn tập: GT 89

### Bài 9 – RMI (GT 90–104 | không có slide | md 2374–2798)
- 9.1 Tổng quan, RMI vs RPC (XDR): GT 90–91
- 9.1.1 Mục đích RMI: GT 91
- 9.1.2 Thuật ngữ: Remote interface/object/method: GT 91–92
- 9.1.3 Stub/Skeleton, rmic, rmiregistry, URL `rmi://hostname:port/servicename`, marshalling: GT 92–94
- 9.1.4 Kiến trúc RMI, cách truyền tham số, mô hình phân tầng: GT 94–97
- 9.2.2 Remote interface: GT 97
- 9.2.3 Naming (list/lookup/bind/rebind, ngoại lệ): GT 97–98
- 9.2.4 Registry/LocateRegistry, cổng 1099, createRegistry: GT 98–100
- 9.2.5 RemoteObject/RemoteServer/UnicastRemoteObject: GT 100–101
- 9.3 Cài đặt FileInterface/FileImpl/FileServer/FileClient, biên dịch, rmic, tổ chức file: GT 101–103
- Câu hỏi ôn tập: GT 104

## 3. Sự kiện hay ra trắc nghiệm (theo giáo trình/slide)

**Bài 1**
- Cổng: hệ thống 0–1023; người dùng/đăng ký 1024–49151; động/riêng 49152–65535.
- OSI 7: vật lý, liên kết dữ liệu, mạng, giao vận, phiên, trình diễn, ứng dụng. TCP/IP 4: truy cập mạng, Internet, vận chuyển, ứng dụng.
- Lớp A: byte1 1–126; B: 128–191; C: 192–223; D (multicast, bit 1110): 224–239. IP riêng: 10.x / 172.16–172.31 / 192.168.x.
- TCP chỉ unicast; UDP: unicast, broadcast, multicast. UDP header: 4 trường (src port, dst port, length, checksum).
- Giáo trình gọi TCP gói tin là "datagram" và xếp HTTP/FTP/SMTP ở "tầng phiên" OSI (GT 12, 14).
- `arp -a` xem cache ARP; `ipconfig /all` xem DNS; `netstat -a` xem cổng.

**Bài 2**
- `InputStream.read()` trả −1 khi hết; `read` trả số byte đọc thật sự.
- `FileOutputStream(file, true)` = ghi nối (append).
- DataInput/OutputStream: đọc đúng thứ tự đã ghi. Filter* là lớp trừu tượng.
- `BufferedWriter.newLine()`. `Scanner` ∈ java.util; `PrintWriter` ∈ java.io.

**Bài 3**
- Priority 1–10, mặc định 5; ngoài khoảng → IllegalArgumentException.
- start() lần 2 → IllegalThreadStateException.
- interrupt() lúc sleep → InterruptedException.
- synchronized đặt trước kiểu trả về của phương thức; `synchronized(obj){}` khóa đối tượng.
- Không đồng bộ: x có thể xuống âm (−1, −2); có đồng bộ: dừng ở 0 (GT 42).

**Bài 4**
- InetAddress không có constructor public; dùng 3 hàm tĩnh.
- URL: 4 constructor, đều ném MalformedURLException; `openStream()` chỉ trả dữ liệu thô không header.
- URLConnection là lớp abstract, lấy bằng `url.openConnection()`.

**Bài 5**
- Socket có 7 thao tác: Socket làm 4 đầu (kết nối, gửi, nhận, ngắt), ServerSocket làm 3 sau (gán cổng, nghe, chấp nhận).
- ServerSocket(0) → cổng ngẫu nhiên; cổng 0–1023 cần quyền.
- `accept()` blocking, trả `Socket`. `SO_TIMEOUT` đơn vị mili giây (GT mô tả ghi "giây" – lỗi chữ).
- `SO_LINGER` = 0 → bỏ dữ liệu chưa gửi khi close.

**Bài 6**
- Concurrent server: mỗi client một thread.
- Chỉ thuộc tính được serialize; `transient` bị bỏ qua. `readObject()` ném ClassNotFoundException.

**Bài 7**
- UDP header 8 byte; TCP header 20 byte.
- DatagramPacket nhận: (byte[], length) và (byte[], offset, length); gửi: thêm InetAddress/SocketAddress + port.
- Data tối đa 65536 − 8 (GT 75); mã ví dụ dùng 65507.
- UDP: không bắt tay, không phiên, không đánh thứ tự, không điều khiển luồng.

**Bài 8**
- Multicast dùng UDP, phi kết nối, thường một chiều. Giao thức tham gia nhóm: IGMP (v1 RFC1112, v2 RFC2236).
- Địa chỉ 224.0.0.1 = all hosts; 224.0.0.2 = all routers; 224.0.0.5 = OSPF.
- `MulticastSocket` là lớp con của `DatagramSocket`.

**Bài 9**
- Remote interface extends `java.rmi.Remote`; mỗi phương thức `throws RemoteException`.
- Stub: client; Skeleton: server; sinh bằng `rmic` (`FileImpl_Stub`, `FileImpl_Skel`).
- Registry mặc định cổng **1099**; `bind` ném AlreadyBoundException, `rebind` ghi đè.
- Tham số: kiểu nguyên thủy theo trị; đối tượng Remote theo tham chiếu; đối tượng Serializable (không Remote) theo trị (bản sao).

## 4. Chỗ SLIDE GỐC / GIÁO TRÌNH khác Java-mạng thực tế

(Đề có thể theo cách nói của slide/giáo trình; ghi chú để cân nhắc. Phát biểu "đúng thực tế" là phần tôi bổ sung.)

| Chỗ | Slide/Giáo trình nói | Đúng thực tế |
|---|---|---|
| TCP đơn vị dữ liệu (SL01 tr.7; GT 14) | "datagram" | segment |
| TCP (SL01 tr.7) | "tin cậy và xác thực" | tin cậy, đúng thứ tự, có ACK; không "xác thực" |
| UDP (SL01 tr.8) | "không đảm bảo toàn vẹn" | có checksum; không đảm bảo giao hàng |
| `available()` (SL02 tr.5; GT 24) | số byte còn lại trong stream | ước lượng số byte đọc được không bị chặn |
| `write(byte[],off,len)` (SL02 tr.6; GT 25) | `int write(...)` | `void` |
| `Scanner.nextBoolean` (SL02 tr.15) | `bool` | `boolean` |
| `nextLine()` (SL02 tr.15) | đọc các khối dữ liệu | đọc phần còn lại của dòng |
| Tạo Thread (SL03 tr.6) | "tạo một giao diện Runnable" | tạo lớp `implements Runnable` |
| Ghi đè run (SL03 tr.6) | "nạp chồng" | ghi đè (override) |
| Dừng thread (SL03 tr.8; GT 39) | `interrupt()` "dừng" thread | chỉ đặt cờ ngắt |
| `sleep`/`yield` (SL03 tr.8) | không ghi `static` | là static; yield chỉ là gợi ý |
| Đồng bộ (SL03 tr.5) | "đơn giản và hiệu quả hơn" | vẫn phải đồng bộ cẩn thận |
| `InetAddress` (SL04 tr.3) | "không có constructor" | không có constructor public |
| `isLocalAddress()` (SL04 tr.4) | có | không tồn tại; có isSiteLocal/LinkLocal/AnyLocalAddress |
| Thành phần URL (SL04 tr.5) | giao thức, tên miền, cổng, đường dẫn, chuỗi truy vấn | GT 46 liệt kê: protocol, host, port, path, filename, document section |
| Thứ tự bước URLConnection (SL04 tr.7; GT 49) | đọc header → nhập → xuất | với HTTP phải ghi (output) trước khi đọc |
| IP header TTL (GT 18) | "số giây" | số hop (router) |
| `SO_TIMEOUT` (GT 57) | "giây" | mili giây |
| Server ném IO khi client ngắt (GT 58) | InterruptedException | IOException/SocketException |
| UDPClient (GT 81) | `new DatagramSocket(port)` | client không nên bind cùng cổng server |
| UDPServer (GT 82) | `s.toUpperCase();` | chuỗi bất biến; phải gán kết quả |

## 5. Quy trình trả lời mỗi ảnh

1. Xác định Bài bằng mục 1.
2. Tra trang trong mục 2; đối chiếu SL (nếu Bài 1–4) rồi GT.
3. Trả lời: **Đáp án + Bài/mục/trang + nguồn (slide hay giáo trình)**.
4. Nếu slide, giáo trình và thực tế khác nhau → nêu rõ cả ba và chọn theo cách đề diễn đạt.
5. Nếu không chắc → nói thẳng, không đoán.
