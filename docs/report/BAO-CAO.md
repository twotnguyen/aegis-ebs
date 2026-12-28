# BÁO CÁO ĐỒ ÁN HỌC PHẦN — CMP180 Lập trình mạng máy tính
## HỆ THỐNG THÔNG BÁO KHẨN CẤP CHO TÒA NHÀ VĂN PHÒNG (AEGIS — EMERGENCY BROADCAST SYSTEM)
Giảng viên hướng dẫn: ThS. Nguyễn Văn Cẩn · Nhóm: AEGIS-EBS · Thành viên/MSSV: Nguyễn Ngọc Tình – 2380614851; Bùi Thanh Long Ẩn – 2380600103; Nguyễn Hoàng Tùng – 2380602485; Võ Thành Đông – 2380600518 · Lớp/Khóa: SE 2023–2027 · Năm học 2025–2026
> 🌐 [English summary](../en/BAO-CAO-SUMMARY.md) — condensed, not a full translation; bản tiếng Việt này là tài liệu chính thức.
> SIMULATION/TRAINING — không thay thế hệ thống báo cháy/sơ tán chứng nhận.

## LỜI CAM ĐOAN

Nhóm chúng tôi xin cam đoan đồ án “Hệ thống thông báo khẩn cấp cho tòa nhà văn phòng (AEGIS — Emergency Broadcast System)” là công trình do chính nhóm thực hiện dưới sự hướng dẫn của ThS. Nguyễn Văn Cẩn. Phần cơ sở lý thuyết được tổng hợp từ giáo trình học phần CMP180 [1] và các tài liệu tham khảo được trích dẫn đầy đủ; mã nguồn hệ thống do nhóm tự xây dựng và kiểm thử. Số liệu thực nghiệm trình bày ở Chương 3 được đo đạc trực tiếp trên hệ thống thật, ghi nhận trung thực kèm điều kiện đo (runId, phiên bản mã nguồn, cấu hình máy); tuyệt đối không sao chép hoặc bịa đặt số liệu. Mọi kịch bản vận hành đều được gắn nhãn SIMULATION/TRAINING và không nhằm thay thế các hệ thống báo cháy, sơ tán đã được chứng nhận. Nhóm xin chịu hoàn toàn trách nhiệm về nội dung của đồ án.

Nguyễn Ngọc Tình — 2380614851

Bùi Thanh Long Ẩn — 2380600103

Nguyễn Hoàng Tùng — 2380602485

Võ Thành Đông — 2380600518

## MỤC LỤC

[Khi chuyển sang Word: References → Table of Contents để tạo mục lục tự động và cập nhật số trang.]

Khung mục lục tĩnh của báo cáo:

- LỜI CAM ĐOAN
- DANH MỤC KÝ HIỆU VÀ CHỮ VIẾT TẮT · DANH MỤC BẢNG · DANH MỤC HÌNH
- CHƯƠNG 1. TỔNG QUAN
  - 1.1 Giới thiệu đề tài
  - 1.2 Nhiệm vụ của đồ án (1.2.1 Tính cấp thiết; 1.2.2 Ý nghĩa khoa học và thực tiễn; 1.2.3 Mục tiêu; 1.2.4 Đối tượng và phạm vi)
  - 1.3 Cấu trúc của đồ án
- CHƯƠNG 2. CƠ SỞ LÝ THUYẾT
  - 2.1 Mô hình Client–Server
  - 2.2 Giao thức TCP và lập trình Socket Java (Socket/ServerSocket)
  - 2.3 Đa tuyến: Thread, Runnable, đồng bộ hóa và ExecutorService
  - 2.4 InetAddress và quản lý địa chỉ kết nối mạng
  - 2.5 Truyền JSON và đối tượng qua luồng mạng; framing length-prefix
  - 2.6 UDP và lập trình DatagramSocket
  - 2.7 Multicast và lập trình MulticastSocket
  - 2.8 TLS với SSLSocket/SSLServerSocket
  - 2.9 RBAC và bảo mật ứng dụng
  - 2.10 Chuẩn CAP 1.2 (tham khảo)
- CHƯƠNG 3. KẾT QUẢ THỰC NGHIỆM
  - 3.1 Yêu cầu hệ thống (3.1.1 Yêu cầu chức năng; 3.1.2 Yêu cầu phi chức năng)
  - 3.2 Phân tích và thiết kế (3.2.1 Kiến trúc bốn mặt phẳng; 3.2.2 Thiết kế lớp và mô hình đồng thời; 3.2.3 ERD 26 bảng; 3.2.4 Giao thức EBSP/2.0; 3.2.5 Máy trạng thái incident/alert/delivery; 3.2.6 Quan sát và dashboard)
  - 3.3 Cài đặt (3.3.1 Môi trường; 3.3.2 Cấu trúc thư mục; 3.3.3 Mã nguồn tiêu biểu; 3.3.4 Dashboard digital twin; 3.3.5 Thiết bị Zone Beacon trên ESP32-S3)
  - 3.4 Hướng dẫn biên dịch và chạy
  - 3.5 Kiểm thử và kết quả thực nghiệm (3.5.1 Kiểm kê test; 3.5.2 Acceptance T-01…T-30; 3.5.3 Peer-review; 3.5.4 Chaos C01…C16; 3.5.5 Tải 100 client; 3.5.6 Benchmark fanout; 3.5.7 Dashboard; 3.5.8 Tổng hợp bằng chứng)
  - 3.6 Ưu điểm và hạn chế
- CHƯƠNG 4. KẾT LUẬN VÀ KIẾN NGHỊ
  - 4.1 Kết quả đạt được so với mục tiêu
  - 4.2 Hạn chế chính
  - 4.3 Kiến nghị và hướng phát triển
  - 4.4 Kết luận chung
- TÀI LIỆU THAM KHẢO
- PHỤ LỤC: MÃ NGUỒN CHƯƠNG TRÌNH (đã trích 6 đoạn mã tiêu biểu, xem cuối báo cáo)

## DANH MỤC KÝ HIỆU VÀ CHỮ VIẾT TẮT

| Viết tắt | Tiếng Anh | Diễn giải |
|---|---|---|
| ACK | Acknowledgement | Thông điệp xác nhận đã nhận/đã đọc cảnh báo |
| AEGIS | — | Tên hệ thống thông báo khẩn cấp của đồ án |
| API | Application Programming Interface | Giao diện lập trình ứng dụng |
| CAP | Common Alerting Protocol | Chuẩn trao đổi cảnh báo khẩn cấp của OASIS [2] |
| CSDL | — | Cơ sở dữ liệu |
| CPU | Central Processing Unit | Bộ xử lý trung tâm |
| DNS | Domain Name System | Hệ thống tên miền [1, Bài 1] |
| EBSP | Emergency Broadcast System Protocol | Giao thức ứng dụng của đồ án (phiên bản 2.0) |
| EBS | Emergency Broadcast System | Hệ thống thông báo khẩn cấp |
| FIFO | First In, First Out | Vào trước ra trước |
| FR/NFR | Functional/Non-Functional Requirement | Yêu cầu chức năng/phi chức năng |
| GUI | Graphical User Interface | Giao diện đồ họa người dùng |
| HA | High Availability | Tính sẵn sàng cao (kiến trúc nhiều nút dự phòng) |
| HTTP | HyperText Transfer Protocol | Giao thức truyền siêu văn bản |
| IANA | Internet Assigned Numbers Authority | Tổ chức cấp phát số hiệu cổng/địa chỉ Internet |
| ICMP | Internet Control Message Protocol | Giao thức thông điệp điều khiển Internet |
| IGMP | Internet Group Management Protocol | Giao thức quản lý nhóm multicast [1, Bài 8] |
| IP | Internet Protocol | Giao thức liên mạng |
| JSON | JavaScript Object Notation | Định dạng dữ liệu văn bản nhẹ, nền tảng của EBSP/2.0 |
| JSSE | Java Secure Socket Extension | Thư viện TLS/SSL của Java [3] |
| JVM | Java Virtual Machine | Máy ảo Java |
| LAN | Local Area Network | Mạng cục bộ [1, Bài 1] |
| MAC | Media Access Control | Địa chỉ vật lý tầng liên kết dữ liệu |
| MSSV | — | Mã số sinh viên |
| MTU | Maximum Transmission Unit | Đơn vị truyền tối đa của tầng liên kết (Ethernet: 1500 byte) [1, Bài 7] |
| OSI | Open Systems Interconnection | Mô hình tham chiếu phân tầng 7 lớp [1, Bài 1] |
| OWASP | Open Worldwide Application Security Project | Tổ chức bảo mật ứng dụng nguồn mở [5] |
| PIM | Protocol Independent Multicast | Giao thức định tuyến multicast [1, Bài 8] |
| PKCS | Public-Key Cryptography Standards | Bộ chuẩn mật mã khóa công khai (PKCS12: định dạng keystore) |
| RBAC | Role-Based Access Control | Kiểm soát truy cập dựa trên vai trò [5] |
| RFC | Request for Comments | Tài liệu chuẩn của IETF |
| RMI | Remote Method Invocation | Triệu gọi phương thức từ xa trong Java [1, Bài 9] |
| RPC | Remote Procedure Call | Gọi thủ tục từ xa |
| SAN | Subject Alternative Name | Trường mở rộng tên thay thế trong chứng chỉ X.509 |
| SQL | Structured Query Language | Ngôn ngữ truy vấn CSDL quan hệ |
| SSL | Secure Sockets Layer | Giao thức bảo mật tầng giao vận (tiền thân của TLS) |
| TCP | Transmission Control Protocol | Giao thức điều khiển truyền vận, hướng liên kết, tin cậy [1, Bài 1] |
| TLS | Transport Layer Security | Giao thức bảo mật kênh truyền [3] |
| TTL | Time To Live | Giới hạn số router mà gói tin được đi qua [1, Bài 7] |
| UDP | User Datagram Protocol | Giao thức datagram phi liên kết [1, Bài 1, Bài 7] |
| UTF-8 | Unicode Transformation Format 8-bit | Bảng mã Unicode độ dài biến thiên, bắt buộc trong EBSP/2.0 |
| UUID | Universally Unique Identifier | Định danh duy nhất toàn cục (khóa bản ghi của hệ thống) |
| VLAN | Virtual LAN | Mạng cục bộ ảo |
| WAL | Write-Ahead Logging | Cơ chế ghi nhật ký trước của SQLite [4] |
| WAN | Wide Area Network | Mạng diện rộng |
| WS | WebSocket | Giao thức kênh truyền hai chiều qua HTTP (cầu nối dashboard) |
| XML | eXtensible Markup Language | Ngôn ngữ đánh dấu mở rộng (định dạng gốc của CAP) |

## DANH MỤC BẢNG

> Khi chuyển sang Word: dùng References → Table of Contents/Insert Caption để tự động tạo mục lục, danh mục bảng/hình và cập nhật số trang. Toàn bộ bảng Chương 3 đã được điền số liệu thật (xem Bảng 3.14–3.20 và `docs/evidence/`).

- Bảng 2.1. So sánh hai giao thức vận chuyển TCP và UDP
- Bảng 2.2. Phân dải số hiệu cổng của TCP/UDP
- Bảng 2.3. Ma trận vai trò – quyền phát cảnh báo của AEGIS-EBS
- Bảng 2.4. Ánh xạ các trường chính của CAP 1.2 sang mô hình cảnh báo AEGIS-EBS
- Bảng 2.5. Ánh xạ nội dung giáo trình CMP180 vào các mục lý thuyết và module của hệ thống
- Bảng 3.1. Yêu cầu chức năng của hệ thống AEGIS-EBS
- Bảng 3.2. Yêu cầu phi chức năng của hệ thống AEGIS-EBS
- Bảng 3.3. Bản đồ module và trách nhiệm chính
- Bảng 3.4. Cổng và kênh truyền của hệ thống
- Bảng 3.5. Phân nhóm 26 bảng của schema AEGIS-EBS
- Bảng 3.6. Khóa duy nhất và bất biến cốt lõi của schema
- Bảng 3.7. Danh mục 40 loại thông điệp EBSP/2.0
- Bảng 3.8. Tham số giao thức và cấu hình mặc định
- Bảng 3.9. Chuyển trạng thái incident hợp lệ
- Bảng 3.10. Thứ hạng trạng thái delivery (rank guard)
- Bảng 3.11. Môi trường phát triển, kiểm thử và thư viện
- Bảng 3.12. Linh kiện và chân nối của thiết bị Zone Beacon (ESP32-S3)
- Bảng 3.13. Ngân sách thời gian fresh install (ước tính tham khảo)
- Bảng 3.14. Kiểm kê test theo module và kết quả các lần chạy gần nhất
- Bảng 3.15. Ma trận kiểm thử chấp nhận T-01…T-30
- Bảng 3.16. Kết quả peer-review độc lập
- Bảng 3.17. Ma trận chaos C01…C16 và ánh xạ kiểm thử
- Bảng 3.18. Preset kịch bản lỗi của aegis-simulator
- Bảng 3.19. Chỉ số tải 100 client (số đo thật runId `276dedf5`)
- Bảng 3.20. Kết quả benchmark fanout thật (TCP/multicast/unicast)
- Bảng 3.21. Danh mục bằng chứng thực nghiệm

## DANH MỤC HÌNH

> Khi chuyển sang Word: cập nhật số trang tự động cho danh mục hình. Hình 3.8 là ảnh dashboard LIVE thật (`docs/evidence/dashboard/twin-live-overview.png`), đã chèn tại mục 3.5.7.

- Hình 2.1. Mô hình hỏi–đáp giữa client và server (vẽ lại theo [1, Hình 5.1])
- Hình 2.2. Cấu trúc khung truyền EBSP/2.0 với tiền tố độ dài 4 byte
- Hình 2.3. Cây phân phối multicast: nhân bản gói tin trong mạng (theo [1, Hình 8.1])
- Hình 3.1. Kiến trúc bốn mặt phẳng của AEGIS-EBS
- Hình 3.2. Mô hình triển khai trong LAN
- Hình 3.3. Mô hình đồng thời của server
- Hình 3.4. ERD rút gọn: chuỗi topology, alert–delivery và operation–audit
- Hình 3.5. Máy trạng thái incident
- Hình 3.6. Máy trạng thái delivery
- Hình 3.7. Tuần tự publish → fanout → ACK → retry → recovery
- Hình 3.8. Ảnh dashboard 3D nghiệm thu (LIVE thật, `docs/evidence/dashboard/twin-live-overview.png`)
- Hình 3.9. Mô phỏng giao diện thiết bị Zone Beacon bằng HTML (hình minh họa, không phải ảnh thiết bị thật)
- Hình 3.10. Dashboard 3D Digital Twin v2 LIVE hiển thị `🔥 Cảm biến lửa KY-026` SOS và `Facility Report` (`docs/evidence/app-v2/web-3d-twin-v2.png`)
- Hình 3.11. Biên bản Hậu kiểm Sự cố & Roll-Call HTML/PDF kèm Con dấu SHA-256 `VALID` (`docs/evidence/app-v2/post-incident-report.png`)

## CHƯƠNG 1. TỔNG QUAN

### 1.1 Giới thiệu đề tài

Ứng dụng mạng là thành phần không thể thiếu của mạng máy tính: chúng cho phép người dùng khai thác thông tin lưu trữ trên các máy khác, trao đổi dữ liệu và huy động nhiều máy cùng giải quyết một bài toán [1, Bài 1]. Phần lớn các ứng dụng mạng hiện nay được tổ chức theo mô hình khách/chủ (client–server), trong đó máy chủ quản lý dữ liệu, cung cấp dịch vụ và máy khách chủ động thiết lập giao tiếp để khai thác dịch vụ đó [1, Bài 1, Bài 5]. Trên nền tảng Java, các ứng dụng này được xây dựng thông qua giao diện Socket của thư viện `java.net` (`Socket`, `ServerSocket`, `DatagramSocket`, `MulticastSocket`) cùng hệ thống luồng nhập/xuất `java.io` [1, Bài 1, Bài 2, Bài 5].

Trong các tòa nhà văn phòng, nhu cầu truyền thông tin khẩn cấp — chẳng hạn hướng dẫn sơ tán khi có cháy, cảnh báo sự cố an ninh, hoặc thông báo diễn tập — tới đúng người, đúng khu vực và trong thời gian ngắn nhất là một bài toán thực tế quan trọng. Bên cạnh các hệ thống báo cháy và phát thanh chuyên dụng đã được chứng nhận, hạ tầng mạng LAN sẵn có của tòa nhà mở ra khả năng xây dựng một kênh thông báo khẩn cấp bằng phần mềm: một máy chủ trung tâm tiếp nhận lệnh phát cảnh báo từ người có thẩm quyền, phân phối tới hàng loạt máy trạm (client) đặt tại các tầng/khu vực, đồng thời theo dõi trạng thái nhận tin của từng máy trạm và hiển thị bức tranh toàn cảnh cho người vận hành.

Đồ án học phần CMP180 “Lập trình mạng máy tính” xây dựng hệ thống **AEGIS-EBS (Emergency Broadcast System)** theo hướng tiếp cận trên. Hệ thống là một ứng dụng client–server hoàn chỉnh bằng Java, vận dụng tổng hợp kiến thức của chín bài trong giáo trình [1]: mô hình phân tầng OSI/TCP-IP và các giao thức vận chuyển (Bài 1); luồng nhập/xuất (Bài 2); lập trình đa tuyến (Bài 3); quản lý địa chỉ kết nối với `InetAddress` (Bài 4; `URL`/`URLConnection` chỉ trình bày ở mức lý thuyết); lập trình socket TCP với `Socket`/`ServerSocket` (Bài 5); kỹ thuật server đa client và tuần tự hóa đối tượng (Bài 6); lập trình UDP với `DatagramSocket` (Bài 7); lập trình multicast với `MulticastSocket` (Bài 8); và mô hình phân tán đối tượng RMI (Bài 9, dùng cho giao diện quản trị chỉ đọc `EbsStatsService`). Trên nền các kỹ thuật đó, đồ án bổ sung những nội dung thực hành hiện đại không có trong giáo trình như bảo mật kênh truyền TLS [3], kiểm soát truy cập theo vai trò RBAC và bảo mật ứng dụng [5], hướng dẫn sử dụng UDP an toàn theo RFC 8085 [6], lưu trữ bền vững với SQLite WAL [4], xuất bản tin theo chuẩn cảnh báo CAP 1.2 của OASIS [2] (kèm feed Atom), ký số Ed25519 (RFC 8032) cho gói multicast, giới hạn tần suất đăng nhập bằng token bucket, và điểm giám sát theo định dạng Prometheus.

Về mặt tổ chức, hệ thống hình thành **hệ sinh thái 5 đầu cuối đồng bộ** trên nền một lõi mạng Java 24 duy nhất: máy chủ trung tâm (`aegis-server`, cổng TLS `:9443`, giữ nguyên đúng 26 bảng trên SQLite WAL hoặc PostgreSQL 18.3) quản lý cảnh báo, thiết bị, người dùng và phân phối tin; ứng dụng **Flutter Native đa nền tảng (`aegis-app`, ADR-0004)** đóng gói thành phần mềm cài đặt chạy nền cho Desktop (`AEGIS-EBS.app` 51,5 MB trên macOS tích hợp sẵn **Host Server** + **Pre-Flight 6 đèn xanh**, `AEGIS-EBS-Windows-x64.zip` trên Windows) và Mobile (`AEGIS-EBS-Android.apk` / iOS) nối thẳng **EBSP/2.0 TLS `:9443` + UDP `:9999/:9998`** bằng `dart:io`; ứng dụng Desktop JavaFX (`aegis-client`, bảo toàn 109 test hồi quy); bộ mô phỏng client headless (`aegis-simulator`); phòng thí nghiệm mạng (`aegis-network-lab`); dashboard web “digital twin” 3D Three.js (`aegis-dashboard`, WebSocket `:9444`) [7]; và thiết bị phần cứng thật **ESP32-S3 Zone Beacon** tích hợp cảm biến lửa **KY-026** & khí/khói **MQ-2** (ADR-0006). Các thành phần giao tiếp bằng giao thức ứng dụng riêng **EBSP/2.0** (**40** loại thông điệp tương thích ngược `version == 2`, bổ sung luồng **`Facility Report` 2 chiều** theo ADR-0005) — khung truyền JSON mã hóa UTF-8 chặt với tiền tố độ dài 4 byte — đặc tả trong `docs/design/PROTOCOL.md`.

**Lưu ý phạm vi sử dụng:** AEGIS-EBS là hệ thống **SIMULATION/TRAINING** phục vụ học tập và diễn tập; không thay thế hệ thống báo cháy, cảnh báo sơ tán hay bất kỳ thiết bị an toàn nào đã được chứng nhận theo quy định.

### 1.2 Nhiệm vụ của đồ án

#### 1.2.1 Tính cấp thiết

Thông báo khẩn cấp trong tòa nhà có đặc thù khác với truyền tin thông thường: giá trị của thông điệp gắn chặt với thời điểm và độ tin cậy của việc phân phối. Một cảnh báo đến chậm, đến thiếu đối tượng, bị hiển thị trùng lặp, hoặc bị kẻ xấu giả mạo đều có thể gây hậu quả nghiêm trọng — từ hoang mang, mất niềm tin vào hệ thống, cho đến cản trở sơ tán. Trong khi đó, các cách tiếp cận ngây thơ thường gặp trong đồ án lập trình mạng bộc lộ nhiều hạn chế:

- **Phát quảng bá bằng UDP thuần túy** không đảm bảo gói tin đến đích, không đảm bảo thứ tự và có thể nhân bản thông điệp [1, Bài 7]; phía gửi không có cách nào biết máy trạm đã nhận tin hay chưa.
- **Kênh không xác thực** cho phép bất kỳ máy nào trong LAN giả mạo nguồn phát cảnh báo (UDP spoofing) hoặc nghe lén, sửa đổi nội dung; đây là lỗ hổng đã được OWASP cảnh báo đối với các hệ thống thiếu kiểm soát truy cập và bảo vệ kênh truyền [5].
- **Server đơn tuyến, không trạng thái bền vững** chỉ phục vụ được một client tại một thời điểm [1, Bài 6], và sẽ mất toàn bộ trạng thái phân phối khi tiến trình gặp sự cố (crash) hoặc máy khởi động lại.
- **Thiếu cơ chế chống trùng và chống hiển thị lại tin cũ** khiến client nhận lặp cảnh báo sau mỗi lần thử lại hoặc sau khi kết nối lại, gây nhiễu loạn thông tin trong tình huống khẩn cấp.

Vì vậy, cần một hệ thống được thiết kế bài bản ngay từ tầng giao thức: kênh truyền chính tin cậy có bảo mật (TCP/TLS), cơ chế xác nhận hai tầng phân biệt “máy đã nhận” với “người đã đọc”, thử lại lũy thừa có jitter và idempotent để không tạo bản trùng, đồng bộ trạng thái khi client kết nối lại, khôi phục sau sự cố từ CSDL bền vững, phân quyền phát tin theo vai trò và phạm vi tầng/khu vực, cùng nhật ký kiểm toán. Đồng thời, về mặt đào tạo, học phần CMP180 yêu cầu sinh viên không chỉ viết được các ví dụ socket rời rạc mà phải phân tích, thiết kế giao thức và tích hợp các kỹ thuật của Bài 1–8 thành một ứng dụng mạng hoàn chỉnh có kiểm chứng [1]. Một đồ án đáp ứng đồng thời hai yêu cầu trên là cần thiết.

#### 1.2.2 Ý nghĩa khoa học và thực tiễn

**Ý nghĩa khoa học.** Đồ án hệ thống hóa toàn bộ kiến thức lập trình mạng Java của giáo trình [1] thành một kiến trúc ứng dụng thống nhất, trong đó mỗi kỹ thuật (luồng I/O, đa tuyến, socket TCP/UDP, multicast, địa chỉ mạng) giữ một vai trò xác định. Trên nền đó, đồ án giải quyết các bài toán kinh điển của hệ phân tán ở quy mô LAN: đóng khung thông điệp trên dòng byte (framing length-prefix), định danh và chống trùng (messageId/requestId/deliveryId), máy trạng thái phân phối chỉ tiến (ACK only advances state), lập lịch ưu tiên có chống bỏ đói (starvation), và công bố nguyên tử gắn với khôi phục sau sự cố (transactional publish + recovery trên SQLite WAL [4]). Đồ án cũng xây dựng khung thực nghiệm định lượng có thể lặp lại: ma trận 30 bài kiểm thử chấp nhận (T-01…T-30) và 16 kịch bản gây lỗi có chủ đích (chaos C01…C16, seed xác định) được ánh xạ tới từng module trong `docs/report/TEST-PLAN.md`, làm cơ sở đo độ trễ phân phối (p50/p95/p99), tỷ lệ ACK và hành vi hệ thống dưới lỗi.

**Ý nghĩa thực tiễn.** Sản phẩm là một hệ thống mô phỏng/đào tạo trực quan: dashboard 3D phản ánh trạng thái từng tầng/khu vực theo thời gian thực [7], cho phép người học quan sát trọn vẹn vòng đời một cảnh báo — từ lúc người có thẩm quyền phát lệnh, phân phối tới client, xác nhận, thử lại khi mất ACK, cho tới đồng bộ lại sau mất kết nối và khôi phục sau khi server khởi động lại. Kiến trúc “hint qua multicast/UDP, nội dung xác thực qua TLS” của phòng thí nghiệm mạng là một mẫu hình tham khảo có giá trị cho các ứng dụng LAN một-nhiều, nơi phải đồng thời bảo đảm tốc độ lan truyền và tính xác thực. Toàn bộ giới hạn của hệ thống (cửa sổ RPO ngắn ở chế độ Edge SQLite HA, Internal Root CA tự quản lý chưa có OCSP/CRL, multicast phạm vi LAN, nguyên mẫu 1 board ESP32-S3) được nêu trung thực, kèm định hướng phát triển, giúp kết quả đồ án có thể tái sử dụng làm nền tảng học tập và nghiên cứu tiếp.

#### 1.2.3 Mục tiêu của đồ án

**Mục tiêu tổng quát:** thiết kế và cài đặt hệ thống AEGIS-EBS theo mô hình client–server, trong đó một server trong LAN phát cảnh báo khẩn cấp tới nhiều client một cách tin cậy, có ưu tiên, có xác thực và phân quyền, có khả năng chịu lỗi và khôi phục; đồng thời đo lường định lượng độ tin cậy của quá trình phân phối.

**Mục tiêu cụ thể:**

1. Xây dựng giao thức ứng dụng EBSP/2.0 trên TCP/TLS: khung length-prefix (uint32 big-endian, độ dài 1…65536 byte), thân JSON UTF-8 chặt, phong bì `{version, type, messageId, correlationId, sentAt, payload}` và danh mục **40 loại thông điệp** (28 lõi và 12 mở rộng tương thích ngược cho quản trị, mẫu SOP, báo khẩn SOS, điểm danh và luồng `Facility Report` 2 chiều); kiểm tra chặt đầu vào, từ chối khung quá cỡ trước khi cấp phát bộ nhớ.
2. Phân phối một-nhiều tới các client theo mục tiêu (tòa nhà/tầng/zone) với bốn mức ưu tiên INFO < WARNING < EMERGENCY < CRITICAL; lập lịch ưu tiên nghiêm ngặt kèm luật công bằng chống bỏ đói luồng mức thấp.
3. Hiện thực ACK hai tầng: `ACK_RECEIVED` (máy trạm đã nhận và lưu bền vững) tách biệt với `ACK_USER` (người dùng đã xác nhận đọc); trạng thái phân phối chỉ tiến, không lùi.
4. Thử lại idempotent: mỗi lần thử mang messageId mới nhưng deliveryId/alertId/revision ổn định; lịch thử lại 3s/6s/12s cộng jitter, tối đa 3 lần thử lại rồi chuyển FAILED; client khử trùng để không hiển thị lặp.
5. Kết nối lại và đồng bộ: heartbeat chu kỳ 10s, đánh dấu suspect sau 3 lần lỡ; client reconnect thực hiện SYNC để nhận cảnh báo đang hoạt động; bản tin hủy/hết hạn dùng tombstone chống hiển thị lại tin cũ.
6. Khôi phục sau sự cố: công bố cảnh báo nguyên tử trong một giao dịch SQLite (WAL), quét khôi phục các delivery đang PENDING/SENT/RETRY_SCHEDULED/FAILED sau khi server khởi động lại; không tuyên bố “exactly-once”.
7. Bảo mật và phân quyền: xác thực người dùng/thiết bị qua TLS; RBAC năm vai trò với phạm vi phát tin theo tòa nhà/tầng; mật khẩu băm Argon2id; nhật ký kiểm toán mọi thao tác quản trị và các lần từ chối.
8. Phòng thí nghiệm UDP/multicast: discovery tìm server bằng datagram UDP có nonce; phát `ALERT_HINT` qua nhóm multicast lớp D; chứng minh mẫu hình “hint chỉ là gợi ý — nội dung hiển thị phải được xác thực qua TLS”; đo so sánh fanout TCP với multicast và unicast UDP.
9. Đo lường tin cậy: chạy tải với 100 client mô phỏng và client thật; ghi nhận độ trễ phân phối p50/p95/p99, tỷ lệ ACK, số lần thử lại, thông lượng và tài nguyên; thực hiện 16 kịch bản chaos có seed và lưu bằng chứng.
10. Dashboard digital twin: dựng tòa nhà 10 tầng × 4 zone bằng Three.js [7], tô màu theo trạng thái thiết bị/phân phối, nhận `STATUS_SNAPSHOT`/`STATUS_DELTA` qua WebSocket và hiển thị chỉ số đo.

#### 1.2.4 Đối tượng và phạm vi nghiên cứu

**Đối tượng nghiên cứu:** (i) các kỹ thuật lập trình mạng Java trong giáo trình CMP180 [1] — mô hình client–server, luồng nhập/xuất, đa tuyến và đồng bộ, `InetAddress`, socket TCP (`Socket`/`ServerSocket`), server đa client và tuần tự hóa đối tượng, UDP (`DatagramPacket`/`DatagramSocket`), multicast (`MulticastSocket`), RMI (đối sánh); (ii) bài toán phân phối cảnh báo khẩn cấp tin cậy, có bảo mật và có thể kiểm chứng trong mạng LAN tòa nhà.

**Phạm vi triển khai:**

- **Kiến trúc (Tier-2 2A + Hybrid):** mặc định Edge chạy 1 nút **SQLite WAL** không cần Docker, có thể bật **Active-Standby HA 2 nút** qua giao thức Java TLS Socket trên cổng `:9448` (`HaReplicationServer`/`HaStandbyAgent`, failover đo thật **1,99 s** thường / **2,39 s** mTLS, chặn split-brain); hỗ trợ tùy chọn **Enterprise Hybrid PostgreSQL 17/18 + HikariCP** (`--db-type postgres`, cùng đúng 26 bảng, `docker-compose.yml` tùy chọn). Client kết nối qua TCP/TLS `:9443` (tùy chọn `--require-mtls`); dashboard nhận WebSocket `:9444` (`ws://` hoặc `--ws-tls` `wss://`).
- **Thành phần:** ứng dụng Flutter Native đa nền tảng (`aegis-app`: `AEGIS-EBS.app` 51,5 MB cho macOS + CI `.github/workflows/release-apps.yml` xuất `AEGIS-EBS-Windows-x64.zip` & `AEGIS-EBS-Android.apk` + `scripts/build-windows-app.ps1`), client JavaFX (`OperatorApp` & `ClientApp`), thiết bị phần cứng thật **ESP32-S3 Zone Beacon** (tích hợp cảm biến lửa `KY-026` & khí/khói `MQ-2`), simulator headless chịu tải thực đo **500 client** (500/500 ACK, 0 retry) + chaos có seed, dashboard web 3D Three.js (**Eco GPU Mode** + Biên bản Hậu kiểm HTML/CSV), phòng thí nghiệm mạng UDP/multicast + TLS `AlertArchive` `:9449`.
- **Dữ liệu:** Schema đồng nhất đúng **26 bảng** trên cả SQLite WAL (`001..004`) lẫn PostgreSQL (`db/pg/001..004`), giữ nguyên 2 trigger append-only `003` và bổ sung **chuỗi băm kiểm toán SHA-256** (`004_audit_hash_chain.sql`, `UNIQUE seq_no`, mã hóa độ dài tường minh, `./run verify-audit`).
- **Bảo mật:** **Internal Root CA** (`certs/aegis-ca.p12`/`.crt`) + `HTTPS` SAN + `CN==AEGIS-BLD-A` + `SERVER_HELLO` `nonce`/`serverId` + tùy chọn `--require-mtls` và `--ws-tls`; **OWASP Argon2id 19 MiB** mặc định (`19456 KiB, t=2, p=1`); Operator Bearer RAM-only + TTL tuyệt đối 8 giờ; **W3C Enveloped CAP 1.2 XML-DSig**; **TLS RMI (`:9446`)** và **TLS `AlertArchive` (`:9449`)** gắn JEP 290 `ObjectInputFilter`.
- **Multicast:** nhóm lớp D dành cho quản trị 239.10.10.10, cổng 9998, TTL = 1 (chỉ trong liên kết LAN); discovery UDP cổng 9999; datagram ≤ 1024 byte; đo định lượng đầy đủ `MULTICAST_HINT_PLUS_TLS_SYNC` (scoped 10% giảm **−84,8% frame / −85,5% byte** so với `full100` kéo TLS không lọc và **+150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` cùng phạm vi; `full100` tăng **+106,3% frame / +38,0% byte** so với `TCP_FANOUT`).
- **Môi trường phát triển:** JDK 24 (Maven `release=24`), Maven đa module, JUnit 5, Jackson 2.17, sqlite-jdbc, PostgreSQL JDBC + HikariCP, argon2-jvm; dashboard trên Node 26 (Vite 8).

**Ngoài phạm vi:** thay thế hệ thống báo cháy/sơ tán chứng nhận; triển khai WAN/Internet công cộng qua NAT/firewall phức tạp; cụm Active-Active Raft/Kafka đa trung tâm dữ liệu; CA công cộng OCSP/CRL; ứng dụng di động/cloud push thương mại; profile CAP quốc gia riêng (IPAWS-OPEN/polygon địa lý); đánh giá an toàn mật mã hình thức.

### 1.3 Cấu trúc của đồ án

Báo cáo được tổ chức thành bốn chương theo mẫu báo cáo môn học của HUTECH (MauBCMH):

- **Chương 1 — Tổng quan:** giới thiệu đề tài, tính cấp thiết, ý nghĩa khoa học/thực tiễn, mục tiêu, đối tượng và phạm vi nghiên cứu, cấu trúc báo cáo.
- **Chương 2 — Cơ sở lý thuyết:** trình bày nền tảng lý thuyết của hệ thống dựa trên giáo trình CMP180 [1] (Bài 1–9) và các nguồn bổ sung [2]–[7]: mô hình client–server; TCP và socket Java; đa tuyến và ExecutorService; InetAddress; truyền JSON/đối tượng qua mạng và framing length-prefix; UDP; multicast; TLS; RBAC và bảo mật; chuẩn CAP 1.2. Mỗi mục đều liên hệ trực tiếp với cách kỹ thuật đó được áp dụng trong AEGIS-EBS.
- **Chương 3 — Kết quả thực nghiệm:** yêu cầu hệ thống (FR/NFR), phân tích và thiết kế (kiến trúc 4 mặt phẳng + **Tier-2 2A+Hybrid** + **Hệ sinh thái 5 đầu cuối ADR-0004..0006**: Active-Standby HA `:9448` kèm `haEpoch` đơn điệu & khóa `pg_try_advisory_lock`, PostgreSQL 18.3/HikariCP, Internal Root CA/mTLS & `--reissue-server` SAN, Sharded `FanoutEngine` 4 shard, ERD đúng 26 bảng + `004_audit_hash_chain.sql`, EBSP/2.0 **40** loại thông điệp + `Facility Report` 2 chiều + ngân sách khung `ADMIN_QUERY`/`REPORT_LIST <= 50 KiB`, Biên bản Hậu kiểm HTML/CSV & Audit Tamper Sandbox `./run demo tamper-check`, CAP 1.2 XML-DSig, TLS RMI `:9446` & TLS `AlertArchive` `:9449`, Flutter Native `AEGIS-EBS.app` 51,5 MB, Eco GPU 3D Twin 7 tab + Night Sky Dome), cài đặt & thiết bị ESP32-S3 gắn cảm biến `KY-026`/`MQ-2`, hướng dẫn biên dịch/chạy, kiểm thử và số liệu đo thật (**730 / 730 test tự động PASS** kiểm chứng độc lập ngày 28/12/2026 tại `docs/evidence/verify/verify-2026-12-28.log`: **618 Java + 68 dashboard + 25 Python + 19 Flutter** [gồm 1 LIVE Dart↔Java 24 TLS 1.3 interop] + **`8/8` env firmware `pio run` PASS** + `./run demo tamper-check` PASS; lưu giữ mốc `695/695` PR #23–#24 và `663/663` tại `verify-2026-12-25.log`, cùng **12/12 kiểm chứng phần cứng thật ESP32-S3 `H01–H12` & HA failover vật lý `3,63 s` PASS** tại `2026-12-25-tier2-zone-beacon.md`, peer-review Tier-2 `PASS` 0 lỗi mở; tải **500 client** đạt **500/500 ACK** / 0 retry / p95 `828,97 ms`; **HA `kill -9` failover 1,99 s** thường / **2,39 s** mTLS / **3,63 s** ESP32-S3 thật / **9,998 s** xuyên máy Mac→Windows; **Scoped 10% Multicast+TLS SYNC −84,8% frame / −85,5% byte** so với `Full 100%` kéo TLS không lọc và **+150,0% / +59,5%** so với `TCP_SCOPED_FANOUT` cùng đích; loạt E1–E5 & chaos C01–C05), ưu điểm/hạn chế. Các số liệu có runId/commit SHA/máy đo trong `docs/evidence/`.
- **Chương 4 — Kết luận và kiến nghị:** đối chiếu kết quả với mục tiêu, tổng kết hạn chế và đề xuất hướng phát triển (đã hoàn thiện theo kết quả nghiệm thu).

Phần Tài liệu tham khảo liệt kê bảy nguồn [1]–[7] được trích dẫn trong toàn báo cáo; Phụ lục trích mã nguồn các module chính.

## CHƯƠNG 2. CƠ SỞ LÝ THUYẾT

Chương này trình bày cơ sở lý thuyết của hệ thống AEGIS-EBS. Nguồn chủ đạo là giáo trình CMP180 [1] gồm chín bài; các nội dung ngoài giáo trình (TLS, ExecutorService, RBAC, hướng dẫn UDP, CAP, SQLite WAL, Three.js) được tham khảo từ [2]–[7] và ghi chú rõ. Mỗi mục kết thúc bằng phần liên hệ với cách kỹ thuật được vận dụng trong hệ thống. Quy ước trích dẫn: [1, Bài n] chỉ bài n của giáo trình; các bảng/hình của giáo trình được dẫn theo số hiệu gốc.

### 2.1 Mô hình Client–Server

Theo [1, Bài 1], hầu hết chương trình mạng hiện nay hoạt động theo mô hình khách/chủ: chương trình server quản lý một lượng dữ liệu lớn và cung cấp dịch vụ; chương trình client khai thác dữ liệu/dịch vụ đó. Client chủ động thiết lập cuộc giao tiếp, còn server lắng nghe yêu cầu thiết lập từ client rồi phục vụ. Quá trình trao đổi gồm ba bước: truyền yêu cầu từ client tới server, server xử lý, truyền đáp ứng về client [1, Bài 5]. Mô hình hỏi–đáp này đồng bộ hóa hai thông điệp: sau khi gửi yêu cầu, client chuyển sang trạng thái chờ cho tới khi nhận đáp ứng (Hình 2.1, vẽ lại theo [1, Hình 5.1]).

```
Client                                    Server (đang lắng nghe)
  |-------------- Request (yêu cầu) --------->|
  |   [chờ]                        [xử lý yêu cầu]
  |<------------- Reply (đáp ứng) ------------|
```

**Hình 2.1.** Mô hình hỏi–đáp giữa client và server (vẽ lại theo [1, Hình 5.1]).

Server đơn tuyến chỉ phục vụ một liên kết tại một thời điểm; khi khối lượng xử lý lớn hoặc không biết trước thời điểm hoàn thành, mô hình này không chấp nhận được. Khắc phục bằng **server tương tranh (concurrent server)**: mỗi phiên client được giao một thread riêng xử lý, còn server tiếp tục lắng nghe các liên kết mới [1, Bài 6]. Đây là nền tảng để một server phục vụ đồng thời hàng trăm client.

Một mô hình phân tán khác được giáo trình trình bày là **RMI (Remote Method Invocation)** — cho phép đối tượng trên JVM này gọi phương thức của đối tượng trên JVM khác thông qua lớp trung gian stub/skeleton và trình đăng ký `rmiregistry` [1, Bài 9]. RMI che giấu chi tiết mạng, truyền tham số là đối tượng `Serializable` bằng tuần tự hóa (marshalling/unmarshalling) trên socket TCP. Tuy nhiên RMI chỉ hỗ trợ Java–Java, gắn chặt với cơ chế tuần tự hóa đối tượng của Java và khó kiểm soát tường minh khuôn dạng dữ liệu trên đường truyền. (Ghi chú thực hành hiện đại: công cụ `rmic` và skeleton tĩnh đã lỗi thời trong Java mới; mô hình stub/skeleton trong [1, Bài 9] là mô hình giáo khoa.) Vì kênh phát cảnh báo cần một hợp đồng truyền thông tường minh, kiểm soát chặt từng byte (framing, xác thực, phiên bản), tương tác đa nền tảng với trình duyệt web và **vi điều khiển C++ ESP32-S3**, và kiểm thử độc lập được, đồ án **không dùng RMI cho kênh chính** mà chọn giao thức thông điệp EBSP/2.0 trên socket TCP, vẫn thuần túy client–server theo [1, Bài 5]. RMI được dùng đúng chỗ nó mạnh: một **giao diện quản trị Java–Java chỉ đọc trên kênh TLS (`rmi+tls://127.0.0.1:9446/EbsStats`)**. Server tạo registry qua cặp socket factory TLS, export đối tượng `EbsStatsServer` bằng `UnicastRemoteObject.exportObject(..., SERVER_FILTER)` và đăng ký tên `EbsStats`. Công cụ `RmiStatsMain` (`./run rmi`) lookup stub qua `TlsRmiClientSocketFactory` (bật kiểm `HTTPS` SAN) rồi gọi `overview()`, `activeAlerts()`, `recentAudit(n)`. Interface không có phương thức ghi; registry chỉ nghe loopback (`127.0.0.1`), hỗ trợ thêm `--rmi-token` (so sánh hằng thời gian) và `--require-mtls`; **cả 3 phía — server (`EbsStatsServer.SERVER_FILTER`), registry (`sun.rmi.registry.registryFilter`) và client (`RmiStatsMain`) — đều gắn JEP 290 `ObjectInputFilter` allow-list** chặn mọi class lạ ngay tại tầng unmarshal (`RmiStatsIntegrationTest`).

**Liên hệ với AEGIS-EBS.** Hệ thống gồm một server trung tâm và nhiều client (máy trạm JavaFX, client mô phỏng, dashboard). Client chủ động mở kết nối TLS tới server và xác thực (`HELLO`/`AUTH_DEVICE`/`AUTH_OPERATOR`); sau đó kết nối được giữ sống lâu dài để server **đẩy** cảnh báo (`ALERT_PUSH`) xuống client — phần mở rộng của mô hình hỏi–đáp cổ điển, nhưng vẫn đúng bản chất client–server vì client là bên khởi tạo liên kết và server là bên nắm thẩm quyền dữ liệu. Server áp dụng mô hình tương tranh [1, Bài 6]: mỗi kết nối được phục vụ bởi các thread riêng (đọc và ghi), cho phép phục vụ đồng thời 100 client mô phỏng cùng nhiều client thật. Dashboard đóng vai trò client quan sát, nhận cầu nối trạng thái `status/1` qua WebSocket.

### 2.2 Giao thức TCP và lập trình Socket Java

**Giao thức TCP.** TCP (Transmission Control Protocol) hoạt động ở tầng vận chuyển của mô hình OSI (tầng vận chuyển của TCP/IP), cung cấp dịch vụ truyền dữ liệu tin cậy, hướng liên kết giữa hai nút mạng [1, Bài 1]. TCP chia dữ liệu thành các đoạn, gắn header chứa cổng nguồn/đích, số thứ tự (Sequence Number), số xác nhận (Acknowledge Number), cửa sổ (Window), checksum và các cờ điều khiển [1, Bảng 1.1]. Nhờ số thứ tự và xác nhận, phía nhận sắp xếp lại dữ liệu đúng trình tự và phát hiện mất mát để yêu cầu truyền lại; trường Window cho phép điều khiển luồng — bên nhận thông báo lượng dữ liệu tối đa có thể nhận. Đổi lại, TCP có chi phí thiết lập/giải phóng liên kết và độ trễ truyền lại khi lỗi [1, Bài 5]. Header TCP tối thiểu 20 byte, so với 8 byte của UDP [1, Bài 7]. Bảng 2.1 tóm tắt khác biệt hai giao thức theo [1, Bảng 7.2].

**Bảng 2.1.** So sánh hai giao thức vận chuyển TCP và UDP (theo [1, Bảng 7.2], bổ sung kích thước header từ [1, Bài 7]).

| Đặc trưng | UDP | TCP |
|---|---|---|
| Hướng liên kết | Không | Có |
| Sử dụng phiên | Không | Có |
| Độ tin cậy (đảm bảo đến đích) | Không | Có |
| Xác nhận (ACK) | Không | Có |
| Đánh thứ tự | Không | Có |
| Điều khiển luồng | Không | Có |
| Kích thước header tối thiểu | 8 byte | 20 byte |
| Kiểu truyền hỗ trợ | unicast, broadcast, multicast | unicast |

**Số hiệu cổng.** TCP và UDP dùng cổng 16 bit (0…65535) để ánh xạ dữ liệu tới đúng tiến trình. Cổng chia ba dải: cổng hệ thống 0–1023 (dành cho tiến trình đặc quyền, các dịch vụ nổi tiếng), cổng người dùng/đã đăng ký 1024–49151 (ứng dụng server có thể chọn hoặc đăng ký với IANA), cổng động/riêng 49152–65535 (client thường được cấp phát tự động) [1, Bài 1] (Bảng 2.2).

**Bảng 2.2.** Phân dải số hiệu cổng của TCP/UDP [1, Bài 1].

| Dải cổng | Tên gọi | Mục đích điển hình |
|---|---|---|
| 0–1023 | Cổng hệ thống (well-known) | Dịch vụ chuẩn, cần đặc quyền để gán |
| 1024–49151 | Cổng người dùng (registered) | Ứng dụng server tự chọn/đăng ký |
| 49152–65535 | Cổng động/riêng (dynamic) | Cổng tạm phía client, chọn tự do |

**Khái niệm Socket.** Socket là trừu tượng hóa cơ chế kết nối giữa hai ứng dụng qua mạng, kết hợp địa chỉ IP và số hiệu cổng; khái niệm do Đại học UC Berkeley đưa ra, cho phép xem liên kết mạng như một luồng đọc/ghi được, che giấu chi tiết mức thấp (kích thước gói, truyền lại, định tuyến) [1, Bài 1, Bài 5]. Một socket hỗ trợ bảy thao tác cơ bản: kết nối tới máy ở xa; gửi dữ liệu; nhận dữ liệu; ngắt liên kết; gán cổng; nghe dữ liệu đến; chấp nhận liên kết từ xa trên cổng đã gán [1, Bài 5]. Với chồng TCP/IP có hai kiểu socket chính: **stream socket** (TCP, tin cậy) và **datagram socket** (UDP, đơn giản). Java hiện thực stream socket bằng `Socket`/`ServerSocket`, datagram socket bằng `DatagramPacket`/`DatagramSocket` [1, Bài 5].

**Lớp Socket (phía client và đầu mối giao tiếp).** Các hàm khởi tạo thông dụng: `Socket(String host, int port)` và `Socket(InetAddress host, int port)` — tạo socket TCP và kết nối ngay tới đích; dạng bốn tham số còn cho phép chọn giao tiếp mạng cục bộ và cổng cục bộ (localPort = 0 để hệ thống tự chọn) [1, Bảng 5.1]. Sau khi kết nối, `getInputStream()` và `getOutputStream()` trả về luồng nhập/xuất của liên kết song công (full-duplex): hai phía có thể gửi và nhận đồng thời; ý nghĩa dữ liệu do giao thức ứng dụng quy định [1, Bài 5]. Các phương thức thông tin: `getInetAddress()`, `getPort()` (đích), `getLocalAddress()`, `getLocalPort()` (cục bộ). Đóng liên kết bằng `close()`, hoặc đóng từng chiều bằng `shutdownInput()`/`shutdownOutput()`; không nên trông chờ hệ thống tự đóng socket, đặc biệt với chương trình chạy vô hạn [1, Bài 5]. Ba tùy chọn quan trọng [1, Bài 5.3.4]:

- `setTcpNoDelay(true)`: vô hiệu hóa thuật toán Nagle — gửi gói nhỏ ngay thay vì gom chờ xác nhận, giảm độ trễ cho thông điệp điều khiển khẩn cấp.
- `setSoLinger(on, seconds)`: quy định hành vi với dữ liệu chưa gửi khi `close()`; linger = 0 hủy phần chưa gửi, linger > 0 chờ gửi nốt trong thời hạn.
- `setSoTimeout(milliseconds)`: giới hạn thời gian phong tỏa của thao tác đọc; hết hạn sẽ ném ngoại lệ thay vì chờ vô hạn — cần cho các vòng đọc có kiểm soát.

**Lớp ServerSocket (phía server).** Vòng đời server gồm: tạo `ServerSocket` trên cổng xác định; gọi `accept()` (phong tỏa tới khi có client kết nối, trả về `Socket` của liên kết); lấy luồng nhập/xuất từ socket đó; tương tác theo giao thức tới khi ngắt liên kết; đóng socket phiên; quay lại `accept()` chờ liên kết kế tiếp [1, Bài 5.4]. Hàm khởi tạo `ServerSocket(int port)` (port = 0 để hệ thống chọn cổng ngẫu nhiên — không hữu ích cho server vì client cần biết trước cổng) và `ServerSocket(int port, int queueLength, InetAddress bindAddress)` — đặt chiều dài hàng đợi liên kết chờ và ràng buộc địa chỉ cục bộ trên máy nhiều IP [1, Bảng 5.3]. `IOException` phát sinh khi cổng đã bị chiếm hoặc không đủ quyền gán cổng 0–1023. Thông tin cổng đang nghe lấy bằng `getLocalPort()`.

**Liên hệ với AEGIS-EBS.** Kênh phân phối chính của hệ thống là stream socket TCP sống lâu dài trên cổng 9443 (bọc TLS, xem 2.8). Server lắng nghe bằng `SSLServerSocket` (lớp con của `ServerSocket`), mỗi liên kết được chấp nhận tạo thành một `ClientSession` với luồng đọc riêng và một thread ghi riêng; client JavaFX dùng `SSLSocket` (lớp con của `Socket`) kết nối tới host/cổng cấu hình. Vì TCP đảm bảo tin cậy và thứ tự ở tầng vận chuyển [1, Bài 1], tầng giao thức EBSP/2.0 không phải lo truyền lại đoạn hay sắp xếp gói, mà tập trung vào ranh giới thông điệp (2.5), ngữ nghĩa phân phối và chống trùng ở tầng ứng dụng. Các cổng dịch vụ của hệ thống (9443 TLS, 9444 WS, 9999 discovery UDP, 9998 multicast) đều thuộc dải cổng người dùng 1024–49151 theo Bảng 2.2.

### 2.3 Đa tuyến: Thread, Runnable, đồng bộ hóa và ExecutorService

**Đơn tiến trình và đa tiến trình.** Chương trình đơn tiến trình thực thi tuần tự: lệnh trước chưa xong thì lệnh sau chưa chạy. Chương trình đa tiến trình cho phép nhiều luồng điều khiển thực hiện “cùng lúc”: trên máy đa nhân là song song thật, trên đơn nhân là xoay vòng — hệ điều hành cấp mỗi tiến trình một CPU ảo và luân phiên phân phối thời gian xử lý [1, Bài 3]. Ứng dụng mạng bắt buộc phải đa tuyến: server phải đáp ứng nhiều client đồng thời, client vừa nhận dữ liệu mạng vừa cập nhật giao diện [1, Bài 3].

**Lớp Thread và giao diện Runnable.** Hai cách tạo thread [1, Bài 3]: (i) kế thừa `Thread` và override `run()`; (ii) hiện thực giao diện `Runnable` (chỉ có `void run()`) rồi liên kết với `Thread` qua constructor `Thread(Runnable target)` — dùng khi lớp đã kế thừa lớp khác. Kích hoạt bằng `start()` (JVM tạo thread mới và gọi `run()` trong đó); gọi trực tiếp `run()` chỉ chạy tuần tự trên thread hiện tại. Gọi `start()` lần hai trên cùng thread ném `IllegalThreadStateException`. Thread có 10 mức ưu tiên (1…10, mặc định 5, hằng `MIN_PRIORITY`/`MAX_PRIORITY`), chỉnh bằng `setPriority(int)` (giá trị ngoài khoảng ném `IllegalArgumentException`); cần lưu ý ưu tiên chỉ là gợi ý cho bộ lập lịch và phụ thuộc nền tảng. Dừng thread bằng `interrupt()` — nếu thread đang `sleep()` sẽ ném `InterruptedException`; các phương thức hỗ trợ gồm `sleep(ms)`, `yield()`, và bộ `wait()/notify()/notifyAll()` (kế thừa từ `Object`) để phối hợp chờ–đánh thức giữa các thread [1, Bài 3].

**Đồng bộ hóa.** Khi nhiều thread cùng truy cập vùng nhớ chia sẻ, lỗi tương tranh (race condition) xảy ra — ví dụ kinh điển trong [1, Bài 3.4]: nhiều thread cùng giảm biến đếm `x` không đồng bộ khiến `x` xuống âm. Từ khóa `synchronized` bảo đảm tại một thời điểm chỉ một thread thực thi phương thức hoặc khối lệnh trên cùng đối tượng khóa: `synchronized` trên phương thức, hoặc khối `synchronized(expr){...}` lấy khóa của đối tượng `expr`. Kết hợp `wait()/notifyAll()` xây dựng được các cấu trúc phối hợp như hàng đợi producer–consumer. Trao đổi dữ liệu giữa hai thread còn có thể dùng cặp luồng ống `PipedOutputStream`/`PipedInputStream` (nối bằng `connect()`); đọc khi ống rỗng sẽ phong tỏa tới khi có dữ liệu hoặc ống đóng [1, Bài 3.5].

**Server tương tranh và giới hạn của thread-per-connection.** [1, Bài 6] cài đặt server đa client bằng cách tạo một thread mới cho mỗi `Socket` chấp nhận được. Cách này đơn giản nhưng không giới hạn số thread: mỗi thread tốn bộ nhớ ngăn xếp và chi phí lập lịch; hàng nghìn kết nối đồng thời có thể làm kiệt tài nguyên. (Ghi chú thực hành hiện đại, ngoài giáo trình:) thực tế production dùng **thread pool** qua `ExecutorService` (`java.util.concurrent`) [3]: tập thread được tái sử dụng, tác vụ nộp qua `execute(Runnable)`/`submit(Callable)`, có `shutdown()`/`awaitTermination()` để dừng trật tự; `ScheduledExecutorService` hỗ trợ tác vụ định kỳ (heartbeat, retry). Kết hợp hàng đợi bị chặn (bounded queue) giữa các thread cho phép quan sát và xử lý quá tải thay vì phình bộ nhớ vô hạn.

**Liên hệ với AEGIS-EBS.** Mỗi `ClientSession` phía server có một thread ghi chạy qua `Executor` (`writerExecutor.execute(this::writerLoop)`), lấy khung từ `BoundedWriterQueue` (sức chứa mặc định 256) và ghi ra luồng xuất — bảo đảm các khung không đan xen nhau trên cùng socket. Hàng đợi này hiện thực chính sách client chậm tất định: đầy hàng đợi thì khung ưu tiên cao hơn được thay chỗ khung thấp nhất (EVICTED_LOWER); không thay được thì từ chối (REJECTED_SLOW) và ngắt kết nối client chậm — nhờ vậy lũ thông điệp INFO không bao giờ chặn khung điều khiển CRITICAL. Toàn cục, `PriorityScheduler` lập lịch bốn mức ưu tiên theo nguyên tắc ưu tiên nghiêm ngặt + công bằng: tối đa 8 lần phát liên tiếp (MAX_BURST) từ tầng cao nhất rồi nhường một lượt cho tầng thấp hơn còn hàng, xoay vòng để không tầng nào bị bỏ đói. Trạng thái chia sẻ được bảo vệ đúng kỹ thuật của [1, Bài 3]: `AckLedger` dùng phương thức `synchronized` (sổ ACK chỉ tiến), `ClientSession` dùng `volatile`/`AtomicBoolean` cho trạng thái phiên và đóng một lần; các vòng nhận UDP/multicast trong `aegis-network-lab` chạy trên thread daemon riêng, lỗi listener không được phép giết vòng nhận.

### 2.4 InetAddress và quản lý địa chỉ kết nối mạng

**Địa chỉ IP và DNS.** Mỗi nút mạng TCP/IP được định danh bằng địa chỉ IP (IPv4: 32 bit, dạng x.x.x.x; IPv6: 128 bit) gồm phần mạng và phần host; các lớp A/B/C dành cho unicast, lớp D (bắt đầu `1110`) dành cho multicast, dải riêng 10/8, 172.16/12, 192.168/16 dùng trong mạng nội bộ, 127.0.0.1 là loopback [1, Bài 1]. Vì địa chỉ số khó nhớ, hệ thống tên miền DNS ánh xạ tên (hostname) sang địa chỉ IP: máy khách hỏi DNS cục bộ, nếu không phân giải được sẽ hỏi ngược lên DNS gốc [1, Bài 1.2.5].

**Lớp InetAddress.** `java.net.InetAddress` biểu diễn địa chỉ Internet với hai thuộc tính cơ bản hostname và address. Lớp **không có constructor công khai**; thay vào đó có ba phương thức tĩnh tạo đối tượng [1, Bảng 4.1]:

- `getByName(String hostname)`: phân giải tên (hoặc chuỗi IP) thành một `InetAddress`;
- `getAllByName(String hostname)`: trả về tất cả địa chỉ của tên miền;
- `getLocalHost()`: địa chỉ của máy đang chạy chương trình.

Các phương thức truy xuất: `getHostName()` (trả tên, hoặc chuỗi IP nếu không có tên), `getAddress()` (mảng byte địa chỉ IP) [1, Bảng 4.2]. Nhóm kiểm tra tính chất địa chỉ [1, Bảng 4.3]: `isReachable(timeout)` (thăm dò bằng ICMP ECHO hoặc kết nối TCP tới cổng 7/Echo; lưu ý firewall có thể chặn), `isMulticastAddress()` (có thuộc lớp D không), `isLoopbackAddress()`, `isSiteLocalAddress()` (địa chỉ cục bộ — tiện cho định tuyến nội bộ).

**Lớp URL và URLConnection.** `URL` định vị tài nguyên qua giao thức/host/cổng/đường dẫn, với bốn constructor (ném `MalformedURLException` khi sai khuôn dạng); `openStream()` trả luồng nhập dữ liệu thô, `openConnection()` trả đối tượng `URLConnection` — liên kết mở cho phép cả đọc lẫn ghi tới tài nguyên [1, Bài 4.2–4.3]. Đây là nền tảng cho các giao tiếp mức ứng dụng chuẩn (HTTP/WS) của thành phần web.

**Liên hệ với AEGIS-EBS.** `MulticastConfig` của phòng thí nghiệm mạng phân giải nhóm bằng `InetAddress.getByName(group)` và **bắt buộc** `isMulticastAddress()` trả true — loại ngay địa chỉ không thuộc lớp D trước khi mở socket; cổng và TTL cũng được kiểm tra miền giá trị (1…65535, 0…255). Client cấu hình server bằng host/cổng; giao thức discovery UDP trả về `serverHost`/`tlsPort` để client chuyển sang kênh TLS đã ghim chứng chỉ (2.6). Dashboard kết nối bằng URL dạng `ws://host:9444` (hoặc `wss://host:9444` khi bật `--ws-tls`) — đúng vai trò định vị tài nguyên của URL trong [1, Bài 4]; ngoài ra `AegisServer.detectLanAddress()` duyệt `NetworkInterface` để lọc NIC ảo và xác định đúng địa chỉ LAN thật. Mã Java của đồ án không dùng lớp `URL`/`URLConnection` trên kênh chính.

### 2.5 Truyền JSON và đối tượng qua luồng mạng; framing length-prefix

**Hệ thống luồng java.io.** Truyền/nhận dữ liệu mạng trong Java thực chất là đọc/ghi luồng [1, Bài 2]. Theo loại dữ liệu, luồng chia thành luồng byte (`InputStream`/`OutputStream`) và luồng ký tự (`Reader`/`Writer`); theo thao tác, chia thành nhập và xuất. `InputStream.read()` trả về -1 khi hết luồng; `read(byte[])` trả về số byte **thực sự** đọc được — có thể nhỏ hơn sức chứa bộ đệm, nên một lời gọi đọc không đảm bảo lấy đủ số byte yêu cầu [1, Bảng 2.2]. Luồng lọc (`FilterInputStream`/`FilterOutputStream` và các lớp con) bọc lên luồng cơ bản tạo thành dây chuyền xử lý, ví dụ `DataInputStream(BufferedInputStream(FileInputStream))` [1, Bài 2.4]; luồng đệm giảm số thao tác đọc/ghi vật lý nhưng tăng rủi ro mất dữ liệu chưa flush khi chương trình dừng đột ngột [1, Bài 2.5]. `DataInputStream`/`DataOutputStream` đọc/ghi giá trị định kiểu (int, boolean, UTF…); phải đọc đúng thứ tự đã ghi [1, Bảng 2.6]. Đặc biệt, `DataInputStream.readFully(byte[])` phong tỏa tới khi đọc **đủ** số byte yêu cầu (hoặc ném ngoại lệ nếu hết luồng giữa chừng) — công cụ then chốt để đọc khung trên dòng byte.

**Tuần tự hóa đối tượng.** [1, Bài 6] trình bày object serialization: biến đối tượng thành dãy byte để lưu trữ hoặc truyền đi; chỉ cần hiện thực `Serializable`, thuộc tính đánh dấu `transient` bị bỏ qua. `ObjectOutputStream.writeObject(obj)` ghi đối tượng, `ObjectInputStream.readObject()` phục hồi (ném `ClassNotFoundException` nếu thiếu lớp); hai luồng này phải bọc trên luồng byte của socket. Truyền đối tượng qua mạng nhờ đó rất gọn: `oos.writeObject(obj); oos.flush();` phía gửi và `(Kieu) ois.readObject();` phía nhận [1, Bài 6.2].

**Vì sao không dùng tuần tự hóa Java cho EBSP.** Tuần tự hóa Java gắn chặt hai phía với Java và với phiên bản lớp (`serialVersionUID`), khó kiểm soát khuôn dạng trên đường truyền, và giải tuần tự hóa dữ liệu không tin cậy là bề mặt tấn công đã được cảnh báo rộng rãi trong thực hành bảo mật [5]. AEGIS-EBS chọn **JSON UTF-8 chặt** (thư viện Jackson) làm thân thông điệp: văn bản đọc được, độc lập ngôn ngữ, dễ kiểm thử bằng fixture, dễ validate từng trường. Đổi lại, phải tự giải quyết bài toán ranh giới thông điệp.

**Nơi đồ án dùng tuần tự hóa Java.** Kỹ thuật của [1, Bài 6] được hiện thực trực tiếp ở dịch vụ phụ **TLS `AlertArchive` (`:9449`)** (module `aegis-network-lab`, tích hợp vào `AegisServer` qua `./run archive`): server ghi `ArrayList<AlertContent>` bằng `ObjectOutputStream.writeObject` trên socket TLS với virtual thread giới hạn bằng `Semaphore(16)` và `10 s` `soTimeout`; client đọc bằng `ObjectInputStream.readObject` sau khi gắn **JEP 290 `ObjectInputFilter`** chỉ cho phép `ArrayList`, `AlertContent` và kiểu `java.lang`, có giới hạn độ sâu và kích thước; khi bật `--require-mtls`, cổng `:9449` ép chỉ loopback kèm mTLS. `AlertContent` là `record` nên được phục hồi qua constructor chuẩn, không thể bị tiêm trạng thái ẩn. Test `AlertArchiveTest` (**10/10**) kiểm tra cả vòng đi–về, giới hạn slow-client/SAN lẫn trường hợp server độc gửi class ngoài danh sách (`HashMap`/`PriorityQueue`/`EvilGadget`, bị từ chối bằng `InvalidClassException`). Demo: `./run archive` và `LabMain archive-serve` / `archive-fetch`.

**Bài toán framing trên dòng byte TCP.** TCP cung cấp dòng byte tin cậy, có thứ tự nhưng **không có ranh giới thông điệp**: một thông điệp có thể bị tách thành nhiều lần đọc (fragmentation), hoặc nhiều thông điệp đến dính trong một lần đọc (coalescing) [1, Bài 5] (bản chất dòng byte của stream socket). Giao thức ứng dụng vì thế phải tự đóng khung. Kỹ thuật **length-prefix** đặt trước mỗi thân thông điệp một trường độ dài cố định: phía đọc đọc đủ 4 byte tiền tố, diễn giải độ dài L, rồi đọc đúng L byte thân — không đọc thừa (để dành khung kế tiếp trong luồng), không đọc thiếu.

**Đặc tả khung EBSP/2.0.** Mỗi khung gồm: `uint32 big-endian L` (L ∈ 1…65536) + `L byte JSON UTF-8 chặt` (Hình 2.2). Phong bì: `{version: 2, type, messageId, correlationId?, sentAt (UTC ISO-8601), payload}`; `type` thuộc danh mục **40 loại thông điệp** (`HELLO`, `AUTH_*`, `ALERT_CREATE/PUBLISH/UPDATE/CANCEL/STATUS`, `TEMPLATE_LIST`, `ALERT_PUSH`, `ACK_RECEIVED`, `ACK_USER`, `DEVICE_SOS`, `REPORT_LIST`, `REPORT_STATUS_UPDATE`, `REPORT_UPDATE`, `SYNC_*`, `HEARTBEAT`, `ADMIN_*`, `STATUS_*`…).

```
 byte 0   byte 1   byte 2   byte 3   byte 4 ................ byte 4+L-1
+--------+--------+--------+--------+-----------------------------+
|     Độ dài L (uint32, big-endian) |   L byte JSON (UTF-8 chặt)    |
+--------+--------+--------+--------+-----------------------------+
 L ∈ [1, 65536]; JSON = {version:2, type, messageId, correlationId?, sentAt, payload}
```

**Hình 2.2.** Cấu trúc khung truyền EBSP/2.0 với tiền tố độ dài 4 byte.

Thứ tự kiểm tra khi nhận (cài đặt trong `FrameCodecImpl.readFrame`): (1) `readFully` 4 byte tiền tố — chịu được trường hợp header về làm nhiều mẩu nhỏ; (2) kiểm tra L ∈ 1…65536 và **từ chối khung quá cỡ trước khi cấp phát** bộ đệm thân (chống tấn công cạn kiệt bộ nhớ bằng độ dài giả); (3) `readFully` đúng L byte thân — xử lý đọc thiếu và không đụng khung đã dính kế tiếp; (4) giải mã UTF-8 ở chế độ REPORT (ném lỗi với byte dị dạng, không thay thế âm thầm); (5) phân tích JSON: phải là một object duy nhất, không token thừa sau object; (6) kiểm tra `version == 2`, `type` thuộc enum, các trường bắt buộc không rỗng, `payload` hiện diện. Mọi vi phạm ném `FrameException` và kết nối bị xử lý theo chính sách — không bao giờ “cố hiểu” dữ liệu lỗi.

**Định danh, idempotency và ACK hai tầng.** Trên nền khung tin cậy, ngữ nghĩa phân phối được thiết kế chống trùng: lệnh `ALERT_CREATE` mang `requestId` duy nhất (công bố trùng requestId bị rollback tất định); mỗi delivery có `deliveryId` + `alertId` + `revision` ổn định qua mọi lần thử; mỗi lần thử vận chuyển dùng `messageId` mới để phân biệt attempt. Client khử trùng theo bộ định danh này và lưu hộp thư bền vững, nên `ACK_RECEIVED` (máy đã nhận, đã lưu) tách biệt với `ACK_USER` (thao tác xác nhận của con người). ACK chỉ làm trạng thái **tiến lên** (PENDING → SENT/RETRY_SCHEDULED → RECEIVED → ACK/FAILED → EXPIRED/CANCELLED), không bao giờ lùi; hủy/hết hạn để lại tombstone ngăn hiển thị lại tin cũ sau SYNC.

**Bền vững và khôi phục.** Trạng thái phân phối được lưu trong SQLite 26 bảng với WAL [4]: mỗi lần mở kết nối bật `foreign_keys`, đặt `busy_timeout`; lệnh phát cảnh báo chạy trong một giao dịch BEGIN IMMEDIATE — ghi alert + revision + target snapshot + deliveries + operations (requestId UNIQUE, hash payload) rồi COMMIT; chỉ **sau commit** mới xếp hàng gửi. Nhờ đó server gặp sự cố giữa chừng không để lại trạng thái nửa vời, và `RecoveryScanner` xây dựng lại hàng đợi gửi từ các delivery chưa hoàn tất sau khi khởi động lại — hiện thực nguyên tắc “không tuyên bố exactly-once, chỉ at-least-once + khử trùng phía nhận”.

**Liên hệ với AEGIS-EBS.** Toàn bộ mục này là đặc tả trực tiếp của module `aegis-protocol` (`FrameCodec`, `FrameCodecImpl`, `Envelope`, `Protocol`, `MessageType`) và `aegis-persistence` (`TransactionalPublisher`, `RecoveryScanner`, `DeliveryRepo`), được kiểm thử bằng các bộ test framing fragment/coalesce/oversize/invalid (T-01…T-04) và idempotency/recovery (T-09, T-10, T-18, T-19) trong `docs/report/TEST-PLAN.md`.

### 2.6 UDP và lập trình DatagramSocket

**Đặc trưng giao thức UDP.** UDP (User Datagram Protocol) là giao thức tầng giao vận, phía trên IP, **phi liên kết** và best-effort [1, Bài 7]. Mỗi datagram là gói độc lập, tự chứa đủ thông tin định tuyến; UDP chỉ thêm header 8 byte (cổng nguồn, cổng đích, độ dài, checksum) rồi để IP chuyển đi [1, Bài 1, Bài 7]. UDP không bắt tay, không phiên, không đảm bảo đến đích, không đảm bảo thứ tự, không chống nhân bản, không điều khiển luồng [1, Bài 7.1.3]. Ưu điểm: không trễ thiết lập liên kết, tốc độ nhanh, header nhỏ, và hỗ trợ truyền một-nhiều (broadcast/multicast) — điều TCP không làm được vì TCP chỉ unicast và lượng ACK từ nhiều nút sẽ làm quá tải nguồn [1, Bài 1, Bài 7.1.4].

**MTU, TTL và kích thước datagram.** MTU là số byte dữ liệu tối đa một khung tầng liên kết truyền được (Ethernet: 1500 byte); datagram UDP lớn hơn MTU sẽ bị IP phân mảnh, và chỉ cần mất một mảnh là mất cả datagram [1, Bài 7.1.1]. Về lý thuyết, tải UDP tối đa của IPv4 là 65535 − 20 (header IP) − 8 (header UDP) = 65507 byte, nhưng thực hành tốt là giữ datagram nhỏ dưới MTU để tránh phân mảnh. TTL giới hạn số router gói được đi qua, ngăn vòng lặp định tuyến; mỗi router giảm TTL một đơn vị, về 0 thì gói bị loại [1, Bài 7.1.1]. Theo RFC 8085 [6], ứng dụng UDP phải tự đảm nhận các trách nhiệm mà TCP vốn lo: kiểm soát tắc nghẽn (không phát tràn tốc độ đường truyền), giới hạn kích thước thông điệp, bật checksum, và cân nhắc middlebox; trong môi trường kiểm soát (LAN lab) các yêu cầu có thể nhẹ hơn nhưng vẫn phải ý thức đầy đủ.

**Lớp DatagramPacket.** Biểu diễn một datagram [1, Bài 7.2]. Constructor phía nhận: `DatagramPacket(byte[] buf, int length)` và `DatagramPacket(byte[] buf, int offset, int length)` — dữ liệu nhận được chép vào bộ đệm, chiều dài vượt bộ đệm ném `IllegalArgumentException`. Constructor phía gửi: `DatagramPacket(byte[] buf, int length, InetAddress dest, int port)` (và biến thể offset/`SocketAddress`) — gói mang sẵn địa chỉ đích. Các phương thức chính: `getData()`, `getLength()`, `getAddress()`, `getPort()` (đọc thông tin gói nhận), `setAddress()`, `setPort()`, `setLength()` (tái sử dụng gói để gửi tiếp). Dữ liệu luôn là mảng byte; muốn xử lý như luồng, bọc `ByteArrayInputStream` trên `getData()` rồi nối `InputStreamReader`/`BufferedReader` [1, Bài 7.4.1].

**Lớp DatagramSocket.** Gắn với một cổng UDP cục bộ, dùng cho cả gửi lẫn nhận tới/nhiều host độc lập — không có khái niệm liên kết riêng như TCP [1, Bài 7.3]. `send(DatagramPacket)` gửi gói; `receive(DatagramPacket)` phong tỏa chờ gói đến và chép vào bộ đệm của gói; `setSoTimeout(ms)` đặt hạn phong tỏa cho `receive()` (hết hạn ném `SocketTimeoutException` — lưu ý giá trị 0 nghĩa là chờ vô hạn, không phải “không phong tỏa”); `close()` giải phóng cổng và đánh thức `receive()` đang chờ. Vòng nhận điển hình: tạo socket gán cổng → tạo gói rỗng với bộ đệm → lặp `receive()` → xử lý nội dung [1, Bài 7.4].

**Liên hệ với AEGIS-EBS.** Module `aegis-network-lab` dùng UDP cho **discovery**: client phát `DISCOVER_EBS {nonce, version}` tới cổng 9999; `DiscoveryServer` nhận, kiểm tra chặt bằng `LabDatagramCodec` (JSON object duy nhất, UTF-8 chặt, ≤ 1024 byte — dưới MTU Ethernet nên không phân mảnh), rồi trả `{serverHost, tlsPort, nonce, serverId}` lặp lại đúng nonce. Điểm mấu chốt về an toàn: **phúc đáp UDP là không tin cậy** — bất kỳ ai cũng có thể giả mạo (spoofing). Ở phiên bản Tier-2, **100% client Java sản xuất** (`ClientApp`, `OperatorApp`, `OperatorCli`, `AlertClientEngine`) và phòng thí nghiệm mạng đều dùng quy trình xác thực hai bước **`DiscoveryClient.discoverTrusted()`** kết hợp **PKI nội bộ 2 tầng (Internal Root CA `certs/aegis-truststore.p12`)**: bắt tay TLS với `TlsSupport.createVerifiedSocket` bật kiểm **`HTTPS` hostname/SAN**, xác minh `CN == AEGIS-BLD-A`, và ép chặt `SERVER_HELLO` lặp lại đúng **`nonce` và `serverId`** (từ chối nếu thiếu/`null`). Thiết bị phần cứng ESP32-S3 cũng ghim `certs/aegis-ca.crt` và áp quy tắc kiểm chặt `SERVER_HELLO` `nonce`/`serverId` tương đương (`LinkResult::BadCert` nếu sai/thiếu). Datagram giả mạo cùng lắm gây một lần kết nối thử, không thể tiêm nội dung hay chuyển hướng client. Kịch bản tấn công này được kiểm thử bằng T-24/C13 (`DiscoveryTrustTest`, `ClientMtlsAndDiscoveryTest`). Ngoài ra, khi multicast không khả dụng, `FallbackHintBus` chuyển sang phát hint UDP unicast từng thuê bao — vẫn giữ nguyên tắc “hint không phải nội dung” (2.7).

### 2.7 Multicast và lập trình MulticastSocket

**Ba kiểu truyền và mục đích multicast.** Unicast gửi từ một nguồn tới một đích; broadcast gửi tới mọi nút trong phân đoạn mạng (255.255.255.255 hoặc địa chỉ broadcast subnet — router không chuyển tiếp); multicast gửi tới **một nhóm** các máy tự nguyện tham gia [1, Bài 8.1]. Nếu phát cùng nội dung cho N máy bằng unicast, nguồn phải nhân bản N lần, gây dư thừa và nghẽn trên đường truyền; multicast giải quyết bằng **cây định tuyến multicast**: tại mỗi thời điểm, trên mỗi nhánh chỉ có một gói, việc nhân bản xảy ra ở router nơi cây rẽ nhánh (Hình 2.3, theo [1, Hình 8.1]). Multicast là truyền một chiều, phi liên kết, dùng UDP chứ không dùng TCP [1, Bài 8.1].

```
          Nguồn (server)                 Trên mỗi nhánh: đúng 1 gói;
              |  1 gói                   router rẽ nhánh mới nhân bản
             R1                          (không gửi ngược về nguồn)
            /    \
          R2      R3
         /  \       \
       H1    H2      H3   ← các thành viên nhóm multicast
```

**Hình 2.3.** Cây phân phối multicast: nhân bản gói tin trong mạng (theo [1, Hình 8.1]).

**Địa chỉ multicast và quản lý nhóm.** Multicast dùng địa chỉ **lớp D**: 224.0.0.0…239.255.255.255 (4 bit đầu `1110`) [1, Bài 8.1.2]. Các không gian đáng chú ý: link-local 224.0.0.0/24 dành cho giao thức định tuyến (all-hosts 224.0.0.1, all-routers 224.0.0.2…), router không chuyển tiếp; dải quản trị 239.0.0.0/8 dùng trong vùng riêng (tương tự địa chỉ riêng RFC1918), không định tuyến liên domain; dải toàn cục 224.0.1.0…238.255.255.255 phải duy nhất nếu định tuyến Internet. Ánh xạ sang MAC Ethernet dùng tiền tố 01-00-5e và 23 bit thấp của địa chỉ IP — 5 bit bị mất khiến 32 địa chỉ multicast trùng một MAC, nên host phải lọc thêm theo IP trong frame [1, Bài 8.1.2]. Host gia nhập/rời nhóm bằng **IGMP** (v1: RFC 1112, v2: RFC 2236); các router trao đổi bằng **PIM** để dựng cây multicast không vòng lặp [1, Bài 8.1.3]. Switch L2 mặc định phát tán multicast ra mọi cổng; router/L3 chỉ chuyển khi được cấu hình định tuyến multicast — hệ quả thực tế: multicast hoạt động tốt trong LAN được cấu hình đúng, và có thể bị chặn ở mạng hội trường/VLAN lạ.

**Lớp MulticastSocket.** Là lớp con của `DatagramSocket` trong `java.net`, bổ sung các phương thức nhóm [1, Bài 8.2]: `joinGroup(InetAddress mcastGroup)` gia nhập nhóm, `leaveGroup(InetAddress)` rời nhóm, `setTimeToLive(int ttl)`/`getTimeToLive()` đặt/đọc giới hạn router gói được đi qua. Các bước gửi [1, Bài 8.3.1]: tạo `MulticastSocket` → tham gia nhóm → tạo `DatagramPacket` (đặt địa chỉ nhóm + cổng) → `send()` → rời nhóm. Các bước nhận [1, Bài 8.3.2]: tạo socket **gán đúng cổng nhóm** → `joinGroup` → tạo gói rỗng với bộ đệm → `receive()` chờ gói phân tán tới → xử lý dữ liệu (`new String(packet.getData(), 0, packet.getLength())`) → rời nhóm. (Ghi chú thực hành hiện đại, ngoài giáo trình:) API `joinGroup(InetAddress)`/`setTimeToLive` là dạng cũ; Java mới khuyến nghị `joinGroup(SocketAddress, NetworkInterface)` và đặt tùy chọn qua `StandardSocketOptions.IP_MULTICAST_TTL`, `IP_MULTICAST_IF`, `IP_MULTICAST_LOOP`; `SO_REUSEADDR` cho phép nhiều tiến trình thuê bao cùng chia sẻ cổng nhóm trên một máy (BSD/macOS).

**Liên hệ với AEGIS-EBS.** `MulticastHintPublisher`/`MulticastHintSubscriber` hiện thực đúng các bước của [1, Bài 8.3] bằng API hiện đại: nhóm **239.10.10.10** (dải quản trị 239/8), cổng **9998**, **TTL = 1** (chỉ trong liên kết), giao tiếp ra cấu hình được; publisher gửi **đúng một datagram cho mỗi hint bất kể số thuê bao** — đếm packets/bytes để chứng minh nhân bản xảy ra trong mạng chứ không ở nguồn. Nội dung hint là `ALERT_HINT {alertId, revision, serverId, issuedAt, sig, floorNumber?, zoneCode?}` (chữ ký Ed25519 RFC 8032 bao phủ cả phạm vi `floorNumber`/`zoneCode`, tham số ở Bảng 3.8) — **chỉ mang tính gợi ý (advisory), không bao giờ là lệnh tin cậy**: client (`MulticastWakeup` và ESP32-S3) kiểm chữ ký và **lọc bỏ hint ngoài tầng/zone của mình** trước khi gửi `SYNC_REQUEST` (chống bão `SYNC` toàn tòa nhà), sau đó tải nội dung thẩm quyền qua phiên TLS đã xác thực. Trên macOS loopback (lo0), gửi multicast thành công nhưng không bao giờ giao được — `MulticastSupport.probe` phát hiện bằng phép thử gửi/nhận thật và `FallbackHintBus` tự chuyển sang unicast UDP. `FanoutBenchmark` so sánh TCP fanout với multicast trên `en0` và unicast fallback về số gói/byte phát tại nguồn, số bản nhận được và độ trễ đầu-cuối — bằng chứng định lượng cho lý thuyết Hình 2.3 (số liệu thật lưu tại `docs/evidence/benchmark/fanout-report.json`, trình bày ở Chương 3). Kịch bản chặn multicast được kiểm thử bằng T-25/C14.

### 2.8 TLS với SSLSocket/SSLServerSocket

*(Nội dung ngoài giáo trình CMP180; tham khảo tài liệu Oracle JSSE [3].)*

**Vì sao cần TLS.** TCP đảm bảo tin cậy và thứ tự nhưng không đảm bảo bí mật, toàn vẹn hay xác thực nguồn gốc: dữ liệu đi dạng rõ (plaintext) trong LAN có thể bị nghe lén hoặc sửa đổi. TLS (Transport Layer Security) bọc kênh TCP bằng mã hóa, kiểm tra toàn vẹn và xác thực server bằng chứng chỉ X.509; JSSE (Java Secure Socket Extension) là khung cài đặt TLS/DTLS chuẩn của Java [3]. Với hệ thống phát cảnh báo khẩn cấp, xác thực server là yêu cầu sống còn: client phải biết chắc nội dung đến từ server thẩm quyền, không phải kẻ giả mạo trong LAN.

**Các thành phần JSSE.** `SSLContext` (khởi tạo bằng `SSLContext.getInstance("TLS")`) là nhà máy sản xuất socket bảo mật, được cấu hình bởi: `KeyManagerFactory` — nạp **keystore** chứa khóa riêng + chứng chỉ của phía server (danh tính trình ra khi bắt tay); `TrustManagerFactory` — nạp **truststore** chứa các chứng chỉ được tin (phía client dùng để xác minh chứng chỉ server); và `SecureRandom`. Từ `SSLContext` lấy `SSLSocketFactory`/`SSLServerSocketFactory` để tạo `SSLSocket`/`SSLServerSocket`. Điểm then chốt về kiến trúc: **`SSLSocket` kế thừa `Socket`, `SSLServerSocket` kế thừa `ServerSocket`** — sau bắt tay, hai phía vẫn giao tiếp bằng `getInputStream()`/`getOutputStream()` như socket thường [3]. Nhờ vậy toàn bộ tầng framing EBSP/2.0 (2.5) chạy nguyên vẹn trên TLS, không phải sửa codec. Bắt tay TLS thỏa thuận phiên bản giao thức và bộ mật mã (cipher suite, TLS 1.2/1.3), xác minh chuỗi chứng chỉ và tên máy (hostname/SAN), rồi sinh khóa phiên cho mã hóa đối xứng.

**PKI nội bộ 2 tầng (Internal Root CA) và mTLS trong lab.** Môi trường lab không có CA thương mại; ở Tier-2, hệ thống nâng cấp từ chứng chỉ tự ký đơn lẻ lên **PKI nội bộ 2 tầng** sinh bằng `keytool`: một **Internal Root CA** (`certs/aegis-ca.p12` / `certs/aegis-ca.crt`) ký chứng chỉ lá RSA 2048 riêng cho nút Primary (`certs/aegis-server.p12`, `CN=AEGIS-BLD-A`, `SAN=dns:localhost,ip:127.0.0.1,...`, `EKU=serverAuth,clientAuth`), nút Standby HA (`certs/aegis-standby.p12`, `EKU=serverAuth,clientAuth`), và chứng chỉ client mTLS (`EKU=clientAuth`, bị từ chối nếu giả làm server). Truststore phía client (`certs/aegis-truststore.p12`) và firmware ESP32-S3 (`certs/aegis-ca.crt`) **ghim Internal Root CA** này, nhờ đó xác minh liền mạch cả Primary lẫn Standby khi chuyển đổi HA failover mà không cần đổi truststore, đồng thời từ chối mọi chứng chỉ giả hoặc sai `HTTPS` SAN/`CN`. Hệ thống cũng hỗ trợ xác thực hai chiều **mTLS (`--require-mtls`)** trên `:9443`, `:9446`, `:9448` và `:9449`. Giới hạn được nêu trung thực: đây là CA nội bộ tự quản lý, chưa có hạ tầng OCSP/CRL của CA công cộng (mục 4.2). Cần nhấn mạnh: **TLS xác thực kênh truyền, không thay thế ủy quyền** — sau bắt tay vẫn phải xác thực người dùng/thiết bị và kiểm tra RBAC (2.9).

**Liên hệ với AEGIS-EBS.** Script `scripts/gen-server-cert.sh` sinh bộ PKI 2 tầng demo (`certs/aegis-ca.p12`/`.crt`, keystore Primary/Standby/client và `certs/aegis-truststore.p12`). `TlsSupport.clientContext` + `TlsSupport.createVerifiedSocket` (bật `HTTPS` SAN) và `LabTlsContexts.server/client` hiện thực đúng quy trình `KeyStore → KeyManagerFactory/TrustManagerFactory → SSLContext.init(...)` của [3]. Server lắng nghe `SSLServerSocket` cổng 9443 (cùng HA `:9448`, TLS RMI `:9446`, TLS AlertArchive `:9449` và tùy chọn `--ws-tls` `:9444`); mọi khung EBSP đi trong kênh TLS. Kiểm thử chấp nhận T-05 và chaos C09 (cert giả) xác minh client/server từ chối chứng chỉ không hợp lệ; T-28 quét log bảo đảm không lộ secret (mật khẩu, khóa). Giới hạn CA nội bộ tự quản lý được ghi nhận trung thực trong phạm vi đồ án.

### 2.9 RBAC và bảo mật ứng dụng

*(Nội dung ngoài giáo trình CMP180; tham khảo OWASP [5].)*

**Xác thực và ủy quyền.** Xác thực (authentication) trả lời “bạn là ai”; ủy quyền (authorization) trả lời “bạn được làm gì”. OWASP nhấn mạnh mọi điểm vào phải kiểm tra ủy quyền phía server, mặc định từ chối (deny by default), và áp dụng đặc quyền tối thiểu (least privilege) [5]. **RBAC** (Role-Based Access Control) gán quyền cho vai trò, gán vai trò cho người dùng — thay vì gán quyền lẻ tẻ từng người; với hệ thống nhiều tầng/khu vực, RBAC cần mở rộng theo **phạm vi (scope)**: cùng vai trò nhưng chỉ được thao tác trong tòa nhà/tầng được cấp.

**Quản lý phiên và lưu trữ mật khẩu.** Sau xác thực, trạng thái phiên (danh tính, vai trò, phạm vi) phải được giữ phía server và gắn với kết nối; mọi thông điệp tiếp theo được xử lý theo danh tính đã ràng buộc, không tin danh tính client tự khai [5]. Mật khẩu không bao giờ lưu dạng rõ hay băm nhanh (MD5/SHA thuần); OWASP khuyến nghị **Argon2id** — hàm băm memory-hard chống brute-force bằng GPU/ASIC — với cấu hình tối thiểu khoảng 19 MiB bộ nhớ, 2 vòng lặp, 1 độ song song; salt tự động nằm trong chuỗi mã hóa `$argon2id$...` [5].

**Kiểm toán.** Mọi thao tác quản trị (phát/hủy cảnh báo, cấp quyền) và mọi lần **từ chối** ủy quyền phải ghi nhật ký kiểm toán: ai, làm gì, khi nào, kết quả — để truy vết sự cố và phát hiện lạm quyền [5]. Secret (mật khẩu, khóa riêng, nội dung nhạy cảm) không được xuất hiện trong log.

**Liên hệ với AEGIS-EBS.** Hệ thống định nghĩa năm vai trò (`aegis.protocol.Role`) với ma trận quyền phát cảnh báo như Bảng 2.3; logic ủy quyền là `ScopedRBAC.canPublish(role, grants, buildingId, floorId)` — thuần logic, kiểm thử độc lập được: `SYSTEM_ADMIN` phát mọi nơi; `SECURITY_OPERATOR` chỉ trong tòa nhà được cấp (mọi tầng của tòa đó); `FLOOR_MANAGER` chỉ đúng tầng được cấp của tòa được cấp; `EMPLOYEE` và `DEVICE` không bao giờ được phát. Phạm vi cấp quyền biểu diễn bằng record bất biến `Grants` (sao chép phòng thủ, accessor chỉ đọc) — sửa collection nguồn sau khi tạo không ảnh hưởng. Xác thực dùng `AUTH_OPERATOR`/`AUTH_DEVICE` trong kênh TLS; mật khẩu băm bằng `Argon2idHasher` (argon2-jvm, tham số cấu hình được; **mặc định Tier-2 đạt chuẩn OWASP RFC 9106 [5]: `iterations=2`, `memory=19 MiB (19.456 KiB)`, `parallelism=1`** trong `ServerConfig`); mảng ký tự mật khẩu được xóa (`wipeArray`) sau khi băm/verify. Phiên gắn danh tính vào `ClientSession` (`bindOperator`/`bindDevice`, Operator có **absolute session TTL 8 giờ**), trạng thái `volatile`, đóng một lần bằng `AtomicBoolean`; `AuditService` ghi sự kiện kiểm toán nối chuỗi băm SHA-256 (`004_audit_hash_chain.sql`), thao tác ngoài phạm vi bị DENIED kèm audit (T-07/C08). Thiết bị bị vô hiệu hóa không được xác thực (T-06).

**Bảng 2.3.** Ma trận vai trò – quyền phát cảnh báo của AEGIS-EBS (cài đặt trong `ScopedRBAC`).

| Vai trò | Quyền phát cảnh báo | Phạm vi |
|---|---|---|
| SYSTEM_ADMIN | Có | Mọi tòa nhà, mọi tầng |
| SECURITY_OPERATOR | Có | Trong tòa nhà được cấp (mọi tầng của tòa đó) |
| FLOOR_MANAGER | Có | Đúng tầng được cấp của tòa nhà được cấp |
| EMPLOYEE | Không | Chỉ nhận cảnh báo; gửi ACK_USER |
| DEVICE | Không | Máy trạm: nhận ALERT_PUSH; gửi ACK_RECEIVED/ACK_USER |

### 2.10 Chuẩn CAP 1.2

*(Nội dung ngoài giáo trình CMP180; tham khảo chuẩn OASIS [2].)*

**CAP là gì.** Common Alerting Protocol (CAP) phiên bản 1.2 là chuẩn OASIS (thông qua ngày 01/07/2010) định dạng chung để trao đổi cảnh báo khẩn cấp đa hiểm họa (all-hazard) trên mọi loại mạng [2]. Một bản tin CAP là tài liệu XML `<alert>` gồm: phần định danh/trạng thái (`identifier`, `sender`, `sent`, `status`, `msgType`, `scope`, `references`, `incidents`); một hoặc nhiều khối `<info>` mô tả sự kiện (`category`, `event`, `urgency`, `severity`, `certainty`, `headline`, `description`, `instruction`, `effective`, `onset`, `expires`…); và khối `<area>` khoanh vùng ảnh hưởng (`areaDesc`, `polygon`, `circle`, `geocode`). Ba trục phân loại mức độ của CAP — urgency (khẩn cấp về thời gian), severity (mức nghiêm trọng), certainty (độ chắc chắn) — cùng `msgType` (Alert/Update/Cancel/Ack/Error) và `status` (Actual/Exercise/Test/System/Draft) tạo nên ngữ nghĩa vòng đời cảnh báo chuẩn mực.

**Ánh xạ tham khảo vào AEGIS-EBS.** EBSP/2.0 không phải bản tin CAP XML; đồ án **tham khảo mô hình ngữ nghĩa** của CAP khi thiết kế payload cảnh báo JSON: bốn mức ưu tiên INFO/WARNING/EMERGENCY/CRITICAL lấy cảm hứng từ trục severity; vòng đời revision + `ALERT_UPDATE`/`ALERT_CANCEL`/hết hạn tương ứng `msgType` Update/Cancel và trường `expires`; mục tiêu theo tòa nhà/tầng/zone tương ứng khối `<area>`; metadata sự kiện (loại sự cố, mô tả, hướng dẫn) tương ứng `<info>`. Đặc biệt, CAP có sẵn `status = Exercise/Test` — phù hợp định vị SIMULATION/TRAINING của hệ thống: mọi bản tin demo đều mang bản chất diễn tập. Bảng 2.4 tóm tắt ánh xạ. **Hệ thống đã xuất bản tin CAP XML thật có chữ ký số:** `CapXml` dựng tài liệu `<alert>` bằng DOM (mọi giá trị được escape), diễn tập mang `status=Exercise`, revision sau là `msgType=Update` kèm `references`, bản đã hủy là `Cancel`, báo an toàn mang `<responseType>AllClear</responseType>`; `HttpApiServer` phục vụ `/cap/active` (feed Atom 1.0) và `/cap/{alertId}.xml` gắn chữ ký số **W3C Enveloped XML-DSig (`RSA-SHA256`, ép duy nhất `[Transform.ENVELOPED]`, tắt XXE/DTD và bật `secureValidation=true`)**. Test `CapXmlTest` validate đầu ra bằng **XSD chính thức CAP-v1.2.xsd của OASIS** và chứng minh việc sửa dù chỉ 1 ký tự hoặc dùng sai khóa công khai đều bị từ chối.

**Bảng 2.4.** Ánh xạ các trường chính của CAP 1.2 [2] sang mô hình cảnh báo AEGIS-EBS và bộ xuất CAP 1.2 XML (đã validate bằng `CAP-v1.2.xsd` chính thức của OASIS).

| CAP 1.2 | AEGIS-EBS (EBSP/2.0) | Ghi chú |
|---|---|---|
| `alert.identifier`, `sender`, `sent` | `alertId` (UUID), người phát (userId/role), `sentAt` UTC | Định danh + nguồn + thời điểm |
| `msgType` Alert/Update/Cancel | `ALERT_CREATE`/`ALERT_PUBLISH`, `ALERT_UPDATE` (revision tăng), `ALERT_CANCEL` | Vòng đời bản tin |
| `status` Exercise/Test | Nhãn SIMULATION/TRAINING toàn hệ thống | Định vị diễn tập |
| `info.severity`/`urgency` | `Priority` INFO/WARNING/EMERGENCY/CRITICAL | Bốn mức, lấy cảm hứng severity |
| `info.event`, `description`, `instruction` | Payload metadata sự cố + nội dung/hướng dẫn hiển thị | Nội dung cho người dùng |
| `info.expires`, `references` | Tombstone hết hạn/hủy; `correlationId`, chuỗi revision | Chống hiển thị tin cũ |
| `area.areaDesc`, `geocode` | Target snapshot: tòa nhà/tầng/zone (`AlertTarget`) | Khoanh vùng nhận tin |

**Tóm tắt Chương 2.** Chương này đã trình bày mười nhóm lý thuyết nền tảng: mô hình client–server và lựa chọn kiến trúc (2.1); TCP và socket Java (2.2); đa tuyến, đồng bộ và thread pool (2.3); địa chỉ mạng với InetAddress (2.4); luồng I/O, JSON/đối tượng và framing length-prefix cùng ngữ nghĩa idempotent/ACK/recovery (2.5); UDP và discovery an toàn (2.6); multicast và mẫu hình hint–verify (2.7); TLS/JSSE (2.8); RBAC và bảo mật ứng dụng (2.9); CAP 1.2 tham khảo (2.10). Bảng 2.5 ánh xạ từng bài của giáo trình [1] vào mục lý thuyết và module cài đặt tương ứng — làm cơ sở trực tiếp cho Chương 3.

**Bảng 2.5.** Ánh xạ nội dung giáo trình CMP180 [1] vào các mục lý thuyết và module của hệ thống.

| Bài (giáo trình [1]) | Nội dung chính | Mục lý thuyết | Module AEGIS-EBS |
|---|---|---|---|
| Bài 1 | OSI/TCP-IP, TCP/UDP/IP, cổng, DNS | 2.1, 2.2, 2.6 | aegis-protocol, aegis-server (cổng dịch vụ) |
| Bài 2 | Luồng byte/ký tự, luồng lọc, luồng đệm | 2.5 | aegis-protocol (FrameCodecImpl: DataInputStream/OutputStream) |
| Bài 3 | Thread, Runnable, synchronized, piped streams | 2.3 | aegis-server (writer thread), aegis-core (AckLedger), aegis-network-lab (vòng nhận) |
| Bài 4 | InetAddress (đã áp dụng); URL/URLConnection (chỉ lý thuyết) | 2.4 | aegis-network-lab (MulticastConfig, discovery), aegis-client |
| Bài 5 | Socket/ServerSocket TCP, tùy chọn socket | 2.2 | aegis-server (TLS gateway), aegis-client (AlertClientEngine) |
| Bài 6 | Concurrent server, tuần tự hóa đối tượng | 2.3, 2.5 | aegis-server (ClientSession/Executor), aegis-network-lab (AlertArchive: ObjectOutputStream + ObjectInputFilter); kênh chính dùng JSON |
| Bài 7 | UDP, DatagramPacket/DatagramSocket, MTU/TTL | 2.6 | aegis-network-lab (DiscoveryServer/Client, UnicastHint*) |
| Bài 8 | Multicast, nhóm lớp D, IGMP/PIM, MulticastSocket | 2.7 | aegis-network-lab (MulticastHintPublisher/Subscriber, FallbackHintBus) |
| Bài 9 | RMI, stub/skeleton, registry | 2.1 | aegis-server (EbsStatsService/EbsStatsServer, RmiStatsMain) — giao diện quản trị chỉ đọc; kênh chính dùng EBSP |

Các nguồn ngoài giáo trình: [3] (ExecutorService, JSSE/TLS) → 2.3, 2.8; [4] (SQLite WAL) → 2.5; [5] (OWASP RBAC/phiên/mật khẩu) → 2.9; [6] (RFC 8085) → 2.6; [2] (CAP 1.2) → 2.10; [7] (Three.js) → dashboard (1.1, 1.2.3).

## CHƯƠNG 3. KẾT QUẢ THỰC NGHIỆM

Chương này trình bày kết quả thực nghiệm của đồ án theo trình tự: yêu cầu hệ thống (3.1), phân tích và thiết kế (3.2), cài đặt (3.3), hướng dẫn biên dịch/chạy (3.4), kiểm thử và số liệu đo (3.5), cuối cùng là ưu điểm và hạn chế (3.6). Toàn bộ mô tả thiết kế và cài đặt được đối chiếu trực tiếp với mã nguồn của repository `aegis-ebs` từ mốc nền kiến trúc `9f0dad2` (21/11/2026) tới bản hợp nhất Tier-2 `main@07f4eb6` (25/12/2026, PR #22–#24) và các tài liệu đặc tả `docs/design/ARCHITECTURE.md`, `docs/design/ERD.md`, `docs/design/PROTOCOL.md`, `docs/report/TEST-PLAN.md`, `docs/design/SECURITY.md`.

**Nguyên tắc trung thực số liệu (NFR-018).** Mọi số liệu đo đạc trình bày trong chương này đều là kết quả chạy thật, kèm điều kiện đo (`runId`, commit SHA, cấu hình máy, timestamp) lưu trong `docs/evidence/`. Các lần chạy trọng tâm đã ghi nhận: **kiểm chứng độc lập toàn hệ sinh thái ngày 28/12/2026 (`docs/evidence/verify/verify-2026-12-28.log`) đạt 730 / 730 test tự động PASS (0 fail, 0 error, 0 skip)** — gồm **618 test Java** (`aegis-protocol` 58, `aegis-core` 76, `aegis-persistence` 81 [26 bảng, 5/5 native PG 18.3], `aegis-network-lab` 67 [đã khử trùng lặp multicast 2 tuyến macOS], `aegis-server` 207 [`PostIncidentReportTest` 4/4, `FacilityReportProtocolTest` 4/4, PG 2/2, HA 5/5], `aegis-client` 109, `aegis-simulator` 20), **68 test dashboard** (`node --test`, Vite 8.3.8 OK, 0 console error), **25 test Python** (`14 + 11`) và **19 test Flutter** (`18` unit/widget + `1` LIVE Dart↔Java 24 TLS 1.3 interop, `flutter analyze` 0 issues, gói macOS `AEGIS-EBS.app` `51,5 MB` ghim đúng `aegis-ca.crt`), kèm **`8/8` env firmware ESP32-S3 `pio run` PASS** (tích hợp cảm biến `KY-026`/`MQ-2`), **`./run demo tamper-check` PASS** (bắt sửa 1 byte ở `seq=6`, `aegis.db` live bất biến `VALID`) và 2 ảnh bằng chứng sống mới (`docs/evidence/app-v2/{web-3d-twin-v2,post-incident-report}.png`) *(tiến trình trước đó: nền Tier-2 `663/663` tại `verify-2026-12-25.log` → PR #23–#24 `695/695` → bản nâng cấp 28/12 `730/730`; peer-review `docs/reviews/tier2-hybrid-review.md` `PASS` 0 lỗi mở)*. Bên cạnh đó là **thử nghiệm phần cứng ESP32-S3 thật Tier-2** (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`: **12/12 bài thử `H01–H12` PASS** gồm `EMERGENCY` `232,4 ms`, `Auto-Expiry` 15 s TTL → `ACK_CANCEL` `200,5 ms`, `H10` hard-reset LittleFS đọc 15 tin `3,26 s` trước Wi-Fi khi tắt server, và **HA `kill -9` failover trên board thật `3,63 s`** với `14/14` chuỗi audit nguyên vẹn; lưu ý trung thực phần thử bàn vật lý cảm biến `KY-026`/`MQ-2` đã biên dịch sạch và sẵn sàng kiểm tra trước buổi bảo vệ), **benchmark 500 client Sharded `FanoutEngine`** (`tier2-500client-bench.json`, `runId=9e81b02c9c68`: **500/500 ACK 100%**, 0 retry, `POST /api/publish` **32,79 ms**, DB `p50=428,30 / p95=828,97 / p99=855,13 ms`, **1.003/1.003** dòng chuỗi băm audit hợp lệ), **failover Active-Standby HA `kill -9`** (`smoke-2026-12-25.log` & `smoke-mtls-2026-12-25.log`: **1,99 s** thường / **2,39 s** dưới `--require-mtls` / **3,63 s** trên ESP32-S3 thật / **9,998 s** xuyên máy Mac→Windows với `402/402 VALID` audit, 0 cảnh báo mất), **benchmark E2E `MULTICAST_HINT_PLUS_TLS_SYNC` so sánh ngang phạm vi (16 sub × 100 msg)** (`fanout-tier2-scoped10.json`: **−84,8% frame / −85,5% byte** so với `full100` kéo TLS không lọc và **+150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` cùng đích; `fanout-tier2-full100.json`: **+106,3% frame / +38,0% byte** so với `TCP_FANOUT`), **loạt thực nghiệm lõi E1–E5 & tải 100–150 client** (E1 `CRITICAL` 176,5 ms vs `INFO` 10,9 s; E5 `SYNC` 0,27 s), **chaos C01–C05**, **fresh install cold** (451 s) và **dashboard LIVE**. Các hạng mục chưa đo (CPU/RSS/WAL chi tiết, benchmark định lượng multicast LAN đa máy thật, OTA ký số) được ghi nhận thẳng thắn là giới hạn, không suy diễn. Hệ thống là **SIMULATION/TRAINING**, không thay thế hệ thống báo cháy/sơ tán đã chứng nhận.

### 3.1 Yêu cầu hệ thống

#### 3.1.1 Yêu cầu chức năng (FR)

Yêu cầu chức năng được tổng hợp từ mục tiêu cụ thể của đồ án (mục 1.2.3), đặc tả giao thức `docs/design/PROTOCOL.md` và ma trận kiểm soát bảo mật `docs/design/SECURITY.md`. Bảng 3.1 đánh số FR-01…FR-14 theo quy ước của báo cáo; cột cuối cùng ghi mã yêu cầu gốc được tham chiếu trong tài liệu thiết kế (FR-001…FR-033) và bài kiểm thử tương ứng trong `docs/report/TEST-PLAN.md`, bảo đảm truy vết hai chiều.

**Bảng 3.1.** Yêu cầu chức năng của hệ thống AEGIS-EBS.

| Mã | Yêu cầu | Tiêu chí chấp nhận | Tham chiếu thiết kế / kiểm thử |
|---|---|---|---|
| FR-01 | Xác thực và cổng auth | Mọi thông điệp ứng dụng trước xác thực bị từ chối (`NOT_AUTHENTICATED`); operator/thiết bị xác thực trong kênh TLS; tài khoản/thiết bị `enabled=0` không bao giờ xác thực | FR-001, FR-003; T-05, T-06 |
| FR-02 | Phân quyền RBAC theo phạm vi | Năm vai trò; phạm vi phát tin suy từ CSDL (không từ payload client); mặc định từ chối; lệnh ngoài phạm vi bị `FORBIDDEN` kèm audit | FR-006, NFR-008; T-07, C08 |
| FR-03 | Vòng đời incident | Tạo/chuyển trạng thái theo bảng chuyển hợp lệ; chuyển trái phép trả `CONFLICT`; dòng sự kiện `incident_events` append-only; replay chỉ đọc | T-27 |
| FR-04 | Vòng đời alert | Create/publish/update/cancel; revision tăng nghiêm ngặt; nội dung bất biến theo revision; update/cancel nguyên tử | FR-016; T-09, T-10 |
| FR-05 | Khoanh vùng mục tiêu | Target snapshot bất biến tại thời điểm activation theo tòa nhà/tầng/zone; tập đích rỗng trả lỗi rõ ràng (`NO_TARGETS`), không phát thầm lặng | FR-009; T-08 |
| FR-06 | Phân phối ưu tiên một-nhiều | Bốn mức INFO < WARNING < EMERGENCY < CRITICAL; ưu tiên nghiêm ngặt kèm công bằng chống bỏ đói (MAX_BURST = 8); hàng đợi writer bị chặn 256 với chính sách slow-client tất định | NFR-011; T-22, T-23, C11, C16 |
| FR-07 | ACK hai tầng | `ACK_RECEIVED` (máy đã nhận và lưu bền vững) tách biệt `ACK_USER` (thao tác xác nhận của người); ACK chỉ làm trạng thái tiến, không lùi | T-11, T-12 |
| FR-08 | Thử lại idempotent | Lịch 3s/6s/12s + jitter, tối đa 3 lần thử lại sau lần gửi đầu rồi FAILED; mỗi lần thử `messageId` mới, `deliveryId`/`alertId`/`revision` ổn định; client khử trùng, không hiển thị lặp | T-13, T-14; C01–C03 |
| FR-09 | Kết nối lại và đồng bộ | Heartbeat chu kỳ 10s, suspect sau 3 lần lỡ; reconnect gửi `SYNC_REQUEST` kèm revision đã biết; tombstone hủy/hết hạn chặn hiển thị lại tin cũ | FR-004, FR-015, FR-017, NFR-007; T-15–T-17, C05, C12 |
| FR-10 | Khôi phục sau sự cố | Công bố nguyên tử (transactional outbox trên bảng `deliveries`); quét khôi phục các delivery PENDING/SENT/RETRY_SCHEDULED/FAILED sau khởi động lại; không tuyên bố exactly-once | T-18, T-19; C06, C07 |
| FR-11 | Nhật ký kiểm toán | Audit append-only mọi thao tác quản trị và mọi lần từ chối (actor/action/scope/outcome/correlationId); không ghi secret vào log | FR-020, NFR-016; T-28, C08 |
| FR-12 | Discovery và hint không tin cậy | UDP discovery có nonce, chỉ chấp nhận server sau xác minh TLS ghim chứng chỉ; multicast `ALERT_HINT` chỉ là gợi ý, nội dung hiển thị phải xác thực qua TLS; có fallback unicast | FR-031, FR-032; T-24, T-25, C13, C14 |
| FR-13 | Dashboard digital twin | Tòa nhà 10 tầng × 4 zone dựng 3D bằng Three.js [7]; nhận `STATUS_SNAPSHOT`/`STATUS_DELTA` qua WebSocket `status/1`; funnel đếm đúng bản ghi delivery, không đếm trùng sau retry | FR-025; T-26 |
| FR-14 | Đo lường và tái lập thực nghiệm | Metrics p50/p95/p99 độ trễ phân phối, bộ đếm monotonic; chaos tiêm lỗi có seed tái lập được; bằng chứng kèm runId/SHA/máy đo | NFR-014, NFR-018; T-20, T-21, T-29 |

#### 3.1.2 Yêu cầu phi chức năng (NFR)

Các yêu cầu phi chức năng ràng buộc chất lượng vận hành và tính kiểm chứng của hệ thống. Bảng 3.2 nêu tiêu chí đo được và cách kiểm chứng; các mã NFR-007…NFR-018 là mã gốc được tham chiếu trong `docs/design/ARCHITECTURE.md` và `docs/design/SECURITY.md`.

**Bảng 3.2.** Yêu cầu phi chức năng của hệ thống AEGIS-EBS.

| Mã | Yêu cầu | Tiêu chí / ràng buộc | Kiểm chứng |
|---|---|---|---|
| NFR-01 | Độ trễ phân phối | Đo p50/p95/p99 từ publish đến `ACK_RECEIVED` (đồng hồ monotonic); cửa sổ mẫu bị chặn 4096 mẫu gần nhất | T-20, T-21; số thật mục 3.5.5 (773/1307/1334 ms) |
| NFR-02 | Phục hồi kết nối | Client reconnect trong ≤ 15s sau khi mạng phục hồi (backoff mũ + jitter, không retry khi bị từ chối xác thực vĩnh viễn) | NFR-007; T-15 |
| NFR-03 | Tài nguyên bị chặn | Khung ≤ 65536 byte, từ chối quá cỡ trước cấp phát; hàng đợi writer 256/phiên; giới hạn 512 kết nối TLS, TTL pre-auth 10s; ≤ 64 subscriber WebSocket | NFR-010, NFR-011; T-01–T-04, T-23; C10, C16 |
| NFR-04 | Bền vững | SQLite WAL [4]; inbox client `synchronous=FULL`; commit CSDL trước ACK và trước enqueue mạng; `foreign_keys=ON` trên mọi kết nối; `busy_timeout=5000` | T-11, T-18, T-19; C06, C07 |
| NFR-05 | Bảo mật kênh và danh tính | Internal Root CA (`aegis-ca.crt`/`.p12`) + `HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId` chặt (Java & ESP32-S3) + tùy chọn `--require-mtls`/`--ws-tls`; mật khẩu băm **OWASP Argon2id mặc định `t=2, m=19 MiB (19.456 KiB), p=1`** [5]; Operator absolute TTL 8 giờ & Bearer RAM-only; xóa mảng ký tự mật khẩu sau dùng | NFR-009; T-05, T-06, T-28; C09 |
| NFR-06 | Lỗi typed và sanitize | Mã lỗi tường minh + correlationId; không lộ chi tiết nội bộ (SQL/đường dẫn) hay secret ra wire/log | NFR-016, NFR-017; T-28; C10 |
| NFR-07 | Tái lập thực nghiệm | Chaos seed xác định: mỗi quyết định tiêm lỗi tiêu thụ đúng 4 số ngẫu nhiên theo thứ tự cố định; cùng (profile, seed) cho cùng chuỗi quyết định | T-29; C01–C16 |
| NFR-08 | Cài đặt mới nhanh | Fresh install < 30 phút trên máy sạch (CI đặt timeout 30 phút) | NFR-015; T-30; Bảng 3.13 |
| NFR-09 | Trung thực bằng chứng | Mọi số đo kèm runId, commit SHA, cấu hình máy, timestamp; không bịa số; placeholder cho hạng mục chưa đo | NFR-018; mục 3.5.8 |
| NFR-10 | Retention có giới hạn | Audit/metrics/hộp thư có giới hạn lưu trữ; eviction theo vòng đời alert (một phần còn hạn chế — mục 3.6) | NFR-012 |

### 3.2 Phân tích và thiết kế

#### 3.2.1 Kiến trúc tổng thể: bốn mặt phẳng

AEGIS-EBS được tổ chức theo kiểu **modular monolith** bằng Java: một tiến trình server duy nhất trong LAN, chia thành các module Maven có ranh giới trách nhiệm rõ ràng, dùng chung hợp đồng giao thức và schema bất biến. Trục đánh giá của học phần CMP180 là tự xây dựng giao thức tầng ứng dụng trên TCP/UDP [1, Bài 5, Bài 7, Bài 8]; hệ thống không dùng cloud push hay message broker làm kênh truyền tải chính. Kiến trúc tách thành **bốn mặt phẳng (four planes)**, mỗi mặt phẳng có trách nhiệm, ranh giới tin cậy và cơ chế bảo vệ riêng (Hình 3.1):

1. **Command plane (mặt phẳng lệnh)** — điều khiển có thẩm quyền: đăng nhập operator (`AuthService`), kiểm tra vai trò và phạm vi (`RbacService` gọi `ScopedRBAC` của core), quản lý vòng đời incident (`IncidentService`), tạo/phát/cập nhật/hủy alert (`AlertService` điều phối `TransactionalPublisher`). Mọi lệnh đi qua EBSP/2.0 trên TLS và được trả lời bằng `COMMAND_RESULT` với mã lỗi typed. RBAC được thực thi **trước** khi dịch vụ alert chạy; phạm vi target suy từ CSDL qua `TargetResolver`, không bao giờ từ metadata role/floor do client gửi lên. Lệnh ngoài phạm vi bị từ chối và ghi audit.
2. **Delivery plane (mặt phẳng phân phối)** — phân phối tin cậy tới các phiên thiết bị đã xác thực: quản lý phiên (`SessionRegistry`), fanout theo ưu tiên (`FanoutEngine` + `PriorityScheduler`), hàng đợi writer bị chặn mỗi phiên (`BoundedWriterQueue`), thử lại có backoff (`RetryPolicy`), tiếp nhận ACK và đồng bộ lại sau reconnect (`SyncService`). Mỗi thiết bị đích có đúng một bản ghi `deliveries` cho mỗi bộ `(alertId, revision, deviceId)`; mỗi lần thử truyền dùng `messageId` mới nhưng giữ nguyên `deliveryId` logic.
3. **Persistence & Observability plane (mặt phẳng lưu trữ và quan sát)** — nguồn sự thật bền vững và đo lường: SQLite WAL 26 bảng [4], công bố nguyên tử (`TransactionalPublisher`), khôi phục sau crash (`RecoveryScanner`), audit append-only (`AuditService`), nhật ký sự kiện incident cho replay chỉ đọc, metrics (`MetricsRegistry`) và cầu nối feed trạng thái dashboard (`StatusNotifier` → `StatusFeedService`, WebSocket `status/1`). Điểm nghẽn một writer của SQLite được thừa nhận tường minh và giảm thiểu bằng giao dịch ngắn, `busy_timeout` và pool worker bị chặn.
4. **Discovery & Experiment plane (mặt phẳng khám phá và thực nghiệm)** — khám phá server và thực nghiệm mạng có kiểm soát trên LAN demo cô lập: UDP `DISCOVER_EBS` cổng 9999 (nonce, protocolVersion, clientType; phản hồi chứa serverId, host, tlsPort, nonce echo) và multicast `ALERT_HINT` tới nhóm `239.10.10.10:9998` (dải quản trị 239/8, TTL = 1). Cả hai đều **không được tin cậy**: hint chỉ kích hoạt `SYNC_REQUEST` qua TLS; client luôn xác minh danh tính server bằng truststore trước khi xác thực. Chaos lab (drop/delay ACK, duplicate, force disconnect, reorder ở tầng mô phỏng thông điệp, restart server) chạy qua simulator và các adapter của gateway, có seed để tái lập tất định.

```
        COMMAND PLANE                 DELIVERY PLANE
  Operator ──AUTH/ALERT_*──► AuthService/RbacService     SessionRegistry (heartbeat)
        │                        │                            │
        │                  IncidentService              FanoutEngine + PriorityScheduler
        │                        │                            │
        │                  AlertService                 BoundedWriterQueue (256/phiên)
        │                        │                            │
        ▼                        ▼                            ▼ ALERT_PUSH (TLS :9443)
  PERSISTENCE & OBSERVABILITY PLANE                      Device clients / Simulator
  TransactionalPublisher ──BEGIN IMMEDIATE…COMMIT──► SQLite WAL (26 bảng)
  RecoveryScanner ──recoverEnqueue khi khởi động──► FanoutEngine
  AuditService + incident_events · MetricsRegistry + StatusFeedService
        │
        └──WebSocket status/1 :9444──► Dashboard web + Three.js

  DISCOVERY & EXPERIMENT PLANE (không tin cậy — advisory)
  UDP DISCOVER_EBS :9999 ┄┄► client (phải xác minh lại qua TLS)
  Multicast ALERT_HINT 239.10.10.10:9998 ┄┄► client (kích hoạt SYNC_REQUEST)
  Chaos lab + simulator ┄┄► tiêm lỗi có seed vào delivery plane
```

**Hình 3.1.** Kiến trúc bốn mặt phẳng của AEGIS-EBS (vẽ lại theo `docs/design/ARCHITECTURE.md` §2; nét đứt là kênh không tin cậy).

Bản đồ module hiện hành gồm bảy module Java trong Maven reactor và một dashboard Node độc lập (Bảng 3.3). Quan hệ phụ thuộc: `protocol ← core ← {persistence, server, client, simulator}`; `server ← {protocol, core, persistence}`; `network-lab ← protocol`; dashboard chỉ giao tiếp qua WebSocket `status/1`, không phải backend thứ hai.

**Bảng 3.3.** Bản đồ module và trách nhiệm chính.

| Module | Công nghệ | Trách nhiệm chính |
|---|---|---|
| `aegis-protocol` | Java, Jackson | Hợp đồng wire EBSP/2.0 (**40** loại thông điệp, thêm `REPORT_LIST`, `REPORT_STATUS_UPDATE`, `REPORT_UPDATE`): `FrameCodec`, `Envelope`, `MessageType`, `Priority`, `Role`; framing length-prefix, validation chặt |
| `aegis-core` | Java thuần (không I/O) | Logic dùng chung hai phía: `ScopedRBAC`, `Grants`, `TargetResolver`, `PriorityScheduler`, `RetryPolicy`, `DedupIndex`, `AckLedger` |
| `aegis-persistence` | Java, sqlite-jdbc, PostgreSQL JDBC, HikariCP | `Db` (Hybrid: SQLite WAL mặc định + PostgreSQL HikariCP tùy chọn), `MigrationRunner` (`001..004` + `db/pg/001..004`, **đúng 26 bảng**), `AuditRepo` (chuỗi băm SHA-256 length-prefixed + `verifyChain()`), `DeliveryRepo.recordAttemptAndMarkSent` nguyên tử, `TransactionalPublisher`, `RecoveryScanner`, `DeliveryEnqueuer` |
| `aegis-server` | Java, SLF4J/Logback, argon2-jvm (19 MiB) | Gateway TLS (Internal Root CA, `--require-mtls`), `MessageRouter` (`ADMIN_QUERY`/`REPORT_LIST <= 50 KiB`, xử lý `Facility Report` 2 chiều tái chiếu từ `audit_events` theo ADR-0005), `ClientSession` (Operator absolute TTL 8h), `SessionRegistry` (`closeDevice`/`closeUser`), **Sharded `FanoutEngine`** (4 worker theo `deviceId`), `HaReplicationServer` (`:9448`) & `HaStandbyAgent` (`haEpoch` đơn điệu + PG `pg_try_advisory_lock`), `PostIncidentReportBuilder` (HTML/PDF & UTF-8 BOM CSV + Con dấu SHA-256), `AuthService`/`RbacService`, `AdminService`, `AlertService`, `IncidentService`, `SyncService`, `AuditService` + `AuditVerifyMain`, `MetricsRegistry`, `StatusFeedServer` (`ws://`/`--ws-tls` `wss://`, Origin chặt), `WebBridgeServer` (`:9445`, RAM-only Bearer, `/api/reports/post-incident`, `POST /api/admin/logout`, `/api/admin/audit/verify`), `JavaFleetManager`, `HttpApiServer` (`CapXml` W3C XML-DSig + Prometheus), `EbsStatsServer` (TLS RMI `:9446` + JEP 290), `AlertArchiveMain` (TLS `:9449`) |
| `aegis-client` | Java, JavaFX 24, sqlite-jdbc | `AlertClientEngine` (engine headless + SOS + HA failover reconnect), `InboxStore`, `ClientApp` (`PopupActionController` đa chu kỳ `ACK_USER`, âm thanh AWT-free `javax.sound.sampled`), `OperatorSession` & `OperatorApp` (3 tab + tìm kiếm 480 thiết bị), `OperatorCli`, `TlsSupport` (`HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId` + mTLS) |
| `aegis-simulator` | Java | Đội thiết bị headless số lượng lớn (thực đo **500 client** = 500/500 ACK, 0 retry; nhận 1–1000) + tiêm lỗi có seed |
| `aegis-network-lab` | Java | UDP discovery (`discoverTrusted()`), scoped multicast/unicast hint + benchmark `MULTICAST_HINT_PLUS_TLS_SYNC` vs `TCP_SCOPED_FANOUT` & `TCP_FANOUT` (đã khử trùng lặp `(subscriber, seq)` trên macOS 2 tuyến), TLS `AlertArchive` (Bài 6, `:9449`, JEP 290), TLS lab (`LabMain` CLI) |
| `aegis-dashboard` | Node, Vite 8.3.8, Three.js | Digital twin web 3D (**7 tab**, **Eco GPU Mode**, **Night Sky Dome**, click phòng 3D) + Command Center v2 (Operator Bearer RAM-only, huy hiệu cảm biến `KY-026`/`MQ-2`, bảng `Facility Reports`, nút xuất **Biên bản Hậu kiểm HTML/CSV**, Admin search/logout, Verify Audit Chain, **0 console error**, 100% VI/EN, **68 test**) |
| `aegis-app` | Flutter 3.41.6 (`dart:io` TLS/UDP + SQLite cục bộ) | Ứng dụng cài đặt Native đa nền tảng (macOS **`AEGIS-EBS.app` 51,5 MB**, CI `.github/workflows/release-apps.yml` xuất **Windows `.zip`** & **Android `.apk`**, ADR-0004): chạy nền System Tray / Launch at Login, 4 tầng hiển thị (`Mute 30s`), Đổi IP đa mạng + Test 4 bước, `Facility Report` hàng đợi offline, `Command Console` 3 tab (xuất Biên bản HTML/CSV LAN), Tab **Máy chủ Mac** (**Pre-Flight 6 đèn xanh** + Auto-SAN `--reissue-server` + Audit Tamper Sandbox) — **19/19 test** (gồm LIVE Dart↔Java TLS 1.3) |

Mô hình triển khai vật lý là một LAN demo cô lập (Hình 3.2): mặc định Edge chạy 1–2 nút Java (Primary + Standby HA `:9448`) dùng `aegis.db` (SQLite WAL 26 bảng) hoặc tùy chọn Enterprise Hybrid PostgreSQL 18.3 + HikariCP; operator JavaFX, máy trạm `ClientApp`, thiết bị phần cứng ESP32-S3, simulator và dashboard Web 3D đều là client của server. Bảng 3.4 liệt kê **9 dịch vụ mạng + Vite `:5173`** và mức tin cậy của từng kênh — chỉ kênh TLS 9443 là kênh xác thực nghiệp vụ duy nhất.

```
                    LAN demo cô lập — SIMULATION / TRAINING (Tier-2 2A + Hybrid)
  OperatorApp JavaFX ──┐                                  ┌── HA TLS :9448 ──► Standby HA Node
  ClientApp JavaFX ────┤── EBSP/2.0 · TLS/mTLS :9443 ──► AEGIS Primary ──JDBC──► Hybrid DB (26 bảng)
  ESP32-S3 (thật) ─────┤                                  │   │  │  │           Edge: SQLite WAL
  Simulator 100–500 ───┘                                  │   │  │  │           Ent.: PostgreSQL 18.3
                                                          │   │  │  └─ TLS RMI :9446 · HTTP CAP :9447 · TLS Archive :9449
  Dashboard 3D 7 tab (:5173) ◄── WS/WSS status/1 :9444 ───┘   │  └──── Java WebBridgeServer (127.0.0.1:9445)
  Clients & ESP32 ◄┄┄ UDP DISCOVER_EBS :9999 ┄┄┄┄┄┄┄┄┄┄┄┄┄┄┄┄┄┤
  Clients & ESP32 ◄┄┄ Scoped Multicast 239.10.10.10:9998 ┄┄┄┄┄┘
```

**Hình 3.2.** Mô hình triển khai Tier-2 (2A + Hybrid) trong LAN với 9 dịch vụ mạng và Vite `:5173` (theo `docs/design/ARCHITECTURE.md` §3).

**Bảng 3.4.** 9 dịch vụ mạng + Vite `:5173` và kênh truyền của hệ thống.

| Cổng | Vận chuyển | Mục đích | Mức tin cậy |
|---|---|---|---|
| 9443 | TCP + TLS | EBSP/2.0 (**40** loại, `<= 64 KiB`, `ADMIN_QUERY`/`REPORT_LIST <= 50 KiB`): handshake (`HELLO`/`SERVER_HELLO` `nonce`+`serverId`), lệnh operator/admin, `ALERT_PUSH`/`CANCEL_PUSH`, ACK, SYNC, HEARTBEAT, `DEVICE_SOS` & `Facility Report` (`REPORT_LIST`/`REPORT_STATUS_UPDATE`/`REPORT_UPDATE`) | **Internal Root CA** (`aegis-ca`, `HTTPS` SAN, `--reissue-server` giữ nguyên Root CA) + Argon2id 19 MiB + tùy chọn `--require-mtls`; kênh chính duy nhất cho Java, Flutter & ESP32 |
| 9444 | TCP + WebSocket (`ws://`/`wss://`) | Feed `status/1` cho dashboard: `STATUS_SNAPSHOT`/`STATUS_DELTA` (kèm tái nạp `DEVICE_SOS` 30p & `facilityReports[]`); bật TLS bằng `--ws-tls` | Chỉ đọc; giới hạn 64 subscriber, kiểm `Origin` chặt (lowercase, chặn `Origin:` rỗng `403`, không chèn dev origin khi đặt `--bridge-origins`) |
| 9445 | TCP + HTTP (loopback) | Cầu nối Java `WebBridgeServer` (**không còn cầu nối Python khi chạy thực tế**): **Operator Bearer lưu RAM** (`POST /api/operator/login`, 8h TTL), **`GET /api/reports/post-incident?alertId=...&format=html\|csv`** (Biên bản Hậu kiểm + Con dấu SHA-256), Admin Bearer + `POST /api/admin/logout`, Admin search, `/api/admin/audit/verify`, `/api/health`, chuyển qua `LoopbackEbspClient` TLS `:9443` | Chỉ `127.0.0.1`; kiểm `Origin` chặt; xác thực/RBAC tại TLS `:9443` |
| 9446 | TCP + **TLS**, Java RMI (loopback) | `EbsStatsService` / `EbsStatsServer` chỉ đọc (`rmi+tls://127.0.0.1:9446/EbsStats`) — Bài 9 | Chỉ `127.0.0.1`; **TLS bắt buộc**, JEP 290 `ObjectInputFilter` cả **server + registry + client**, tùy chọn `--rmi-token` & `--require-mtls` |
| 9447 | TCP + HTTP (loopback) | `/cap/active`, `/cap/{id}.xml` (CAP 1.2 ký **W3C Enveloped XML-DSig RSA-SHA256**), `/metrics` (Prometheus), `/healthz` (HA role + `haEpoch` + DB) | Chỉ đọc; mặc định loopback (`--lan-status` mở LAN) |
| **9448** | **TCP + TLS** | **Active-Standby HA replication** (`HaReplicationServer` ↔ `HaStandbyAgent`): `HA_AUTH` + `VACUUM INTO` snapshot + SHA-256 + `haEpoch` đơn điệu + heartbeat | Internal Root CA + `AuthRateLimiter` + tối đa 8 kết nối + tùy chọn `--require-mtls`; chống split-brain (`haEpoch`, `everAuthenticated`, cấm thăng cấp khi `SSLException`, PG `pg_try_advisory_lock`) |
| **9449** | **TCP + TLS** | **`AlertArchive` TLS** (Bài 6, `./run archive`) | Mặc định loopback (`--lan-status` mở LAN; ép loopback + mTLS khi `--require-mtls`); TLS ghim CA + bounded virtual threads (`Semaphore(16)`) + JEP 290 `ObjectInputFilter` |
| 9999 | UDP | `DISCOVER_EBS` / phản hồi discovery (`serverId`, `host`, `tlsPort`, `nonce` echo) | Không tin cậy; xác minh lại qua TLS `HTTPS` SAN + `CN==AEGIS-BLD-A` + `SERVER_HELLO` `nonce`/`serverId` |
| 9998 | UDP multicast, nhóm 239.10.10.10 | `ALERT_HINT {alertId, revision, serverId, issuedAt, sig, floorNumber?, zoneCode?}`, TTL = 1 | Không tin cậy; chữ ký Ed25519 kèm phạm vi; lọc ngoài phạm vi trước khi SYNC |
| 5173 | TCP + HTTP | Vite dev server của dashboard 3D Twin (**7 tab**, Eco GPU, Night Sky Dome; `?ws=wss://localhost:9444` khi `--ws-tls`) | Không phải kênh nghiệp vụ |

#### 3.2.2 Thiết kế lớp chính và mô hình đồng thời

**Thiết kế lớp theo module.** Mỗi module tách phần logic thuần khỏi phần I/O để kiểm thử độc lập được:

- *aegis-protocol*: `FrameCodec` (interface) / `FrameCodecImpl` (codec length-prefix), `Envelope` (record phong bì bất biến), `Protocol` (hằng số VERSION = 2, MAX_FRAME_BYTES = 65536, PREFIX_BYTES = 4), `MessageType` (enum **40 loại**), `Priority` (INFO/WARNING/EMERGENCY/CRITICAL), `Role` (năm vai trò), `FrameException`.
- *aegis-core*: `ScopedRBAC.canPublish(role, grants, buildingId, floorId)` thuần logic; `Grants` record bất biến sao chép phòng thủ; `TargetResolver` resolve thiết bị theo building/floor/zone từ registry nạp từ CSDL; `PriorityScheduler<T>` hàng đợi bốn tầng có fairness; `RetryPolicy` backoff mũ + jitter bão hòa không tràn số, RNG tiêm được; `DedupIndex` khử trùng theo revision max, thread-safe bằng `ConcurrentHashMap.compute`; `AckLedger` sổ ACK chỉ tiến, phương thức `synchronized`.
- *aegis-persistence*: `Db` (factory kết nối áp pragmas), `MigrationRunner` (idempotent nhờ bảng sentinel), các repo (`AlertRepo`, `DeliveryRepo`, `DeviceRepo`, `UserRepo`, `RoleGrantRepo`, `AuditRepo`) đều dùng `PreparedStatement` bind tham số và có `insertOn(Connection, row)` để ghi composite chia sẻ một giao dịch; `TransactionalPublisher` (công bố nguyên tử), `DeliveryEnqueuer` (interface giao hàng cho scheduler), `RecoveryScanner` (quét chỉ đọc).
- *aegis-server*: `TlsGateway` (accept loop + reader), `ClientSession` (một writer duy nhất/phiên, trạng thái `volatile`/`AtomicBoolean`, đóng một lần), `SessionRegistry` (online/suspect/offline), `MessageRouter` (dispatch theo MessageType, kiểm role trước khi gọi service), `BoundedWriterQueue`, `FanoutEngine` (dispatch + retry + recovery + dedup gate), các service nghiệp vụ, `ServerStore` (truy vấn/ghi composite nguyên tử), `StatusFeedService`/`StatusFeedServer`/`WsConnection` (cầu nối WebSocket), `MetricsRegistry`, `AuditService`, `Argon2idHasher`.
- *aegis-client*: `AlertClientEngine` (vòng kết nối headless: handshake → đọc frame → xử lý durable-first → ACK → reconnect/SYNC), `InboxStore` (SQLite cục bộ WAL/FULL), `AlertRecord` (validate payload chặt), `TlsSupport` (SSLContext từ truststore ghim), `ClientApp` (JavaFX, nhãn SIMULATION vĩnh viễn, cập nhật UI qua `Platform.runLater`).
- *aegis-simulator*: `SimAgent` (một thiết bị mô phỏng trên virtual thread), `FaultInjector`/`FaultProfile`/`FaultDecision` (tiêm lỗi tất định theo seed), `SimStats` (bộ đếm tổng kết), `SimulatorConfig`/`SimulatorMain` (CLI orchestrator).
- *aegis-network-lab*: `DiscoveryServer`/`DiscoveryClient` (nonce + trust gate TLS), `LabDatagramCodec` (JSON object duy nhất, UTF-8 chặt, ≤ 1024 byte), `MulticastConfig` (validate lớp D, cổng, TTL), `MulticastHintPublisher`/`MulticastHintSubscriber`, `UnicastHintPublisher`/`UnicastHintSubscriber`, `MulticastSupport` (probe gửi/nhận thật), `FallbackHintBus`, `VerifiedAlertSubscriber` (hint → fetch TLS → chỉ hiển thị nội dung đã xác minh), `LabTlsServer`/`LabTlsClient`/`LabTlsContexts`, `FanoutBenchmark`, `LabMain`.

**Mô hình đồng thời phía server** (Hình 3.3) hiện thực đúng nguyên tắc server tương tranh [1, Bài 6] kết hợp thread pool hiện đại [3]: một accept loop trên `SSLServerSocket`; mỗi kết nối được chấp nhận tạo thành một `ClientSession` và được gán một reader task riêng trong `ExecutorService` — cài đặt dùng virtual thread (`Executors.newVirtualThreadPerTaskExecutor()`), cho phép hàng nghìn kết nối đồng thời mà không kiệt tài nguyên ngăn xếp như mô hình thread-per-connection cổ điển. Mỗi phiên có **đúng một writer thread** chạy `writerLoop()`: lấy khung từ `BoundedWriterQueue` rồi ghi ra luồng xuất — bảo đảm các khung không bao giờ đan xen byte trên cùng socket (quy tắc "một SessionWriter sở hữu toàn bộ ghi lên một stream"). Bộ hẹn giờ `ScheduledExecutorService` (2 thread) lên lịch retry theo `next_retry_at`, quét heartbeat suspect và gom batch feed trạng thái (mặc định 500 ms). Logic thời gian thuần được tiêm `Clock` để kiểm thử tất định.

```
  Accept loop (SSLServerSocket :9443)
        │ mỗi socket mới → ClientSession (UNAUTHENTICATED → OPERATOR/DEVICE)
        ▼
  Reader task / kết nối (virtual thread)          ScheduledExecutorService (2 thread)
        │ FrameCodec.readFrame → validate          retry · heartbeat sweep · status batch 500ms
        │ → MessageRouter → service theo role              │
        ▼                                                  ▼
  send(priority, envelope) ──► BoundedWriterQueue (256, ưu tiên + FIFO trong tầng)
                                     │ take() (chặn)
                                     ▼
                          Writer thread duy nhất / phiên ──writeFrame──► TLS socket → client
```

**Hình 3.3.** Mô hình đồng thời của server: accept loop, reader mỗi kết nối, writer mỗi phiên, bộ hẹn giờ.

**Hàng đợi writer bị chặn và chính sách slow-client.** `BoundedWriterQueue` (mặc định 256 phần tử/phiên) hiện thực chính sách tất định với ba kết quả `offer`: `ACCEPTED` (chưa đầy, FIFO trong cùng tầng ưu tiên); `EVICTED_LOWER` (đầy và khung mới outrank khung ưu tiên thấp nhất đang xếp — đuổi khung thấp nhất, nhờ đó lũ INFO không bao giờ chặn khung CRITICAL); `REJECTED_SLOW` (đầy và không thể evict — gọi `onSlowClient` ngắt kết nối client chậm, kèm audit `SLOW_CLIENT_DISCONNECT` và metric). Một client chậm không được làm đình trệ các client khác. Thứ tự ưu tiên là application-level (`Priority` enum), không phải Java thread priority.

**Điều phối ưu tiên toàn cục có fairness.** `PriorityScheduler` dispatch theo thứ tự CRITICAL > EMERGENCY > WARNING > INFO, FIFO trong tầng. Quy tắc công bằng: tối đa `MAX_BURST = 8` lần dispatch liên tiếp từ tầng cao nhất không rỗng, rồi một lần từ tầng thấp hơn, xoay vòng qua các tầng thấp theo thứ tự giảm dần — với k tầng thấp còn hàng, mỗi tầng được phục vụ ít nhất một lần trong mỗi (8+1)×k dispatch, không tầng nào bị bỏ đói. `FanoutEngine` áp dụng scheduler toàn cục này trước khi đưa khung vào hàng đợi writer mỗi phiên.

**Kỷ luật đồng thời SQLite WAL.** WAL cho phép đọc song song với ghi nhưng chỉ một writer commit tại một thời điểm [4]. `Db.open()` áp dụng trên mọi kết nối: `PRAGMA foreign_keys=ON` (đặt trong giao dịch sẽ vô hiệu), `PRAGMA busy_timeout=5000` **trước** khi chuyển `journal_mode=WAL` (khắc phục race first-open phát hiện qua peer-review), xác minh WAL được chấp nhận (ném lỗi nếu bị từ chối), kèm retry SQLITE_BUSY trong ngân sách busy_timeout và khóa khởi tạo theo từng file DB trong JVM. Kết nối ngắn sống (try-with-resources); giao dịch ghi dùng `BEGIN IMMEDIATE`/`COMMIT`/`ROLLBACK` thủ công để giành write-lock ngay; không thực hiện I/O mạng bên trong giao dịch; enqueue mạng chỉ xảy ra sau COMMIT.

**Đồng thời phía client.** `AlertClientEngine` dùng cùng mô hình reader/writer tách biệt; inbox cục bộ SQLite WAL (`synchronous=FULL`) commit **trước** khi gửi `ACK_RECEIVED` (durable-first). Reconnect dùng backoff mũ + jitter (`RetryPolicy`), sau đó `SYNC_REQUEST` để nhận trạng thái authoritative và gửi lại các ACK còn pending. UI JavaFX cập nhật qua `Platform.runLater`, tách khỏi luồng I/O. Heartbeat phía client theo chu kỳ server quảng cáo; watchdog đếm khoảng im lặng, vượt 3 lần chu kỳ thì coi như suspect và reconnect.

#### 3.2.3 Thiết kế cơ sở dữ liệu — ERD 26 bảng

Nguồn sự thật của schema là chuỗi 4 migration cộng thêm (additive) đồng nhất trên cả SQLite (`aegis-persistence/src/main/resources/db/001..004`) lẫn PostgreSQL 18.3 (`db/pg/001..004`): `001_base_schema.sql` (12 bảng nền v1), `002_showcase_expansion.sql` (14 bảng mở rộng v2), `003` (trigger chặn `UPDATE`/`DELETE` trên `audit_events` và `incident_events`) và `004_audit_hash_chain.sql` (thêm cột `seq_no` kèm `UNIQUE INDEX idx_audit_events_seq_no`, `prev_hash`, `entry_hash` trên bảng `audit_events` cho chuỗi băm SHA-256), áp dụng tuần tự bởi `MigrationRunner.migrate()` — giữ nguyên **đúng 26 bảng**, idempotent nhờ bảng sentinel (`buildings`, `demo_scenarios`), không có bảng bookkeeping. Đặc tả đầy đủ (tên bảng, cột, khóa, ràng buộc) nằm trong `docs/design/ERD.md`; báo cáo này tóm tắt các quyết định thiết kế chính.

**Quy ước chung.** Khóa chính/khóa ngoại kiểu `TEXT` chứa UUID; timestamp `TEXT` chuẩn UTC ISO-8601 (độ rộng cố định sau khắc phục lỗi sắp xếp lexicographic phát hiện qua peer-review); cờ boolean `INTEGER` với `CHECK (x IN (0,1))`; enum diễn đạt bằng `CHECK` ngay trong schema; `PRAGMA foreign_keys=ON` trên mỗi kết nối. Bất biến chéo building/zone và trình tự thời gian do tầng ứng dụng thực thi (SQLite không diễn đạt được bằng FK đơn thuần).

**Bảng 3.5.** Phân nhóm 26 bảng của schema AEGIS-EBS.

| Nhóm | Bảng | Số lượng |
|---|---|---|
| Building / Zone (topology vật lý) | `buildings`, `floors`, `zones`, `zone_devices` | 4 |
| Identity / RBAC (danh tính, phân quyền) | `users`, `role_grants`, `devices` | 3 |
| Incident (sự cố và dòng sự kiện) | `incidents`, `incident_events`, `incident_alerts` | 3 |
| Alert / Delivery (cảnh báo và phân phối) | `alerts`, `alert_revisions`, `alert_targets`, `deliveries`, `delivery_attempts`, `device_acks`, `alert_templates`, `alert_template_locales` | 8 |
| Operation / Audit (thao tác và vết) | `alert_operations`, `operation_receipts`, `alert_approvals`, `audit_events` | 4 |
| Chaos / Metrics (thực nghiệm và đo lường) | `network_fault_runs`, `network_fault_events`, `metrics_samples`, `demo_scenarios` | 4 |
| **Tổng** | | **26** |

Chuỗi topology `Building → Floor → Zone → ZoneDevice → Device`; `devices` thuộc nhóm Identity vì mang `credential_hash`/`enrolled_at`, đồng thời tham chiếu `floors` và được gán vào zone qua bảng nối `zone_devices`. Hình 3.4 vẽ ERD rút gọn của chuỗi cảnh báo – phân phối (quan hệ đầy đủ của cả 26 bảng xem `docs/design/ERD.md`).

```
  buildings ──< floors ──< zones ──< zone_devices >── devices ──< role_grants >── users
      │            │                                     │  │                        │
      │            └──────────< devices.floor_id         │  │                        │
      ▼                                                  │  │                        ▼
  incidents ──< incident_events                          │  │                   alert_operations
      │                                                  │  │                        │
  incident_alerts (alert_id UNIQUE)                      │  │                        ▼
      │                                                  │  │                 operation_receipts
      ▼                                                  ▼  ▼
  alerts ──< alert_revisions (PK alert_id+revision)   deliveries ──< delivery_attempts
      │         alert_targets (UK alert+rev+device)     │  ▲
      │                                                 │  └── device_acks (UK device+alert+rev+kind)
      └──< alert_operations (request_id UNIQUE)         └── (alert_id, revision, device_id) UNIQUE
  audit_events (append-only) · network_fault_runs ──< network_fault_events · metrics_samples
```

**Hình 3.4.** ERD rút gọn: chuỗi topology, alert–delivery và operation–audit (ký hiệu `──<` là quan hệ một–nhiều).

Schema có **36 ràng buộc khóa ngoại** và **10 chỉ mục** (9 chỉ mục nền từ `001..002` cộng chỉ mục thứ 10 `UNIQUE idx_audit_events_seq_no` trên `audit_events(seq_no)` từ migration `004_audit_hash_chain.sql`) phục vụ các truy vấn nóng: quét retry/recovery theo `deliveries(state, next_retry_at)`, sync theo thiết bị `deliveries(device_id, state)`, audit theo thời gian và chuỗi băm `seq_no`, timeline incident, receipt chưa ACK, dòng sự kiện fault run, chuỗi thời gian metrics (danh sách đầy đủ trong `docs/design/ERD.md` §3, §6). Các khóa duy nhất mang bất biến cốt lõi được tóm tắt trong Bảng 3.6.

**Bảng 3.6.** Khóa duy nhất và bất biến cốt lõi của schema.

| Bảng | UNIQUE | Bất biến / ý nghĩa |
|---|---|---|
| `deliveries` | `(alert_id, revision, device_id)` | Tối đa một delivery cho mỗi thiết bị trên mỗi revision — bất biến cốt lõi của fanout |
| `alert_targets` | `(alert_id, revision, device_id)` | Snapshot đích không trùng thiết bị, bất biến sau activation |
| `device_acks` | `(device_id, alert_id, revision, ack_kind)` | ACK idempotent theo loại (RECEIVED/USER/CANCEL) |
| `alert_operations` | `request_id` | Idempotency key toàn cục của thao tác; trùng requestId không tạo alert mới |
| `incident_alerts` | `alert_id` | Mỗi alert thuộc tối đa một incident |
| `floors` | `(building_id, floor_number)` | Số tầng duy nhất trong tòa |
| `zones` | `(floor_id, zone_code)` | Mã zone duy nhất trong tầng |
| `users` / `devices` / `buildings` | `username` / `device_code` / `code` | Định danh duy nhất |

**Các quyết định thiết kế đáng chú ý.** (i) *Transactional outbox không bảng riêng*: bảng `deliveries` chính là hàng đợi dispatch bền vững — `TransactionalPublisher` ghi alert + revision + snapshot + deliveries + operation trong một `BEGIN IMMEDIATE`, chỉ enqueue mạng sau COMMIT; `RecoveryScanner` dựng lại lịch từ bốn trạng thái chưa hoàn tất sau restart. (ii) *Snapshot bất biến*: `alert_targets` cố định tại thời điểm activation; mapping `zone_devices` thay đổi về sau không hồi tố target của alert đã phát; màn hình aggregate dùng snapshot, không dùng số client online làm mẫu số ACK. (iii) *Nội dung bất biến theo revision*: `alert_revisions` lưu title/body/metadata cho từng revision, `alerts.current_revision` chỉ là con trỏ; update tạo revision mới, không sửa dòng cũ. (iv) *Audit và event log append-only*: `audit_events`, `incident_events` không bị sửa/xóa trong luồng nghiệp vụ; replay chỉ đọc. (v) *Tách biệt ngữ nghĩa ưu tiên*: `alerts.priority` (điều phối mạng) khác CAP `severity`/`urgency`/`certainty` [2] (metadata trong `metadata_json`/payload). (vi) Một số tham chiếu là *logic, không có FK* (ví dụ `audit_events.actor_id`, `device_acks.user_id`) để nhật ký không bị chặn bởi vòng đời user; tính nhất quán do tầng ứng dụng bảo đảm.

#### 3.2.4 Giao thức ứng dụng EBSP/2.0

**Đóng khung.** Mỗi khung gồm tiền tố độ dài `uint32 big-endian L` (L ∈ 1…65536) nối tiếp `L byte JSON UTF-8 chặt` (cấu trúc khung xem Hình 2.2, Chương 2). Hằng số giao thức tập trung trong lớp `Protocol`: `VERSION = 2`, `MAX_FRAME_BYTES = 65536`, `PREFIX_BYTES = 4`. Thứ tự kiểm tra khi nhận (cài đặt trong `FrameCodecImpl.readFrame`/`decodeBody`): (1) `readFully` 4 byte tiền tố — chịu được header về làm nhiều mẩu nhỏ; (2) kiểm tra L ∈ 1…65536 và **từ chối khung quá cỡ trước khi cấp phát** bộ đệm thân; (3) `readFully` đúng L byte thân — không đụng khung đã dính kế tiếp; (4) giải mã UTF-8 chế độ REPORT (ném lỗi với byte dị dạng, không thay thế âm thầm); (5) phân tích JSON: phải là một object duy nhất, không token thừa sau object; (6) kiểm tra `version == 2` (integer chặt), `type` thuộc enum, `messageId`/`sentAt` không rỗng, `payload` hiện diện. Mọi vi phạm ném `FrameException`; gateway gửi `ERROR {code: BAD_FRAME}` rồi đóng kết nối — không bao giờ "cố hiểu" dữ liệu lỗi.

**Phong bì.** `{version: 2, type, messageId, correlationId?, sentAt (UTC ISO-8601), payload}`. `messageId` định danh từng lần vận chuyển; `correlationId` liên kết đáp ứng với yêu cầu (ví dụ ACK trỏ về messageId của ALERT_PUSH). Danh mục **40 loại thông điệp** (enum `aegis.protocol.MessageType`, gồm 28 loại ban đầu và 12 mở rộng tương thích ngược vẫn ở `version == 2`, trong đó 3 lệnh mới theo ADR-0005 phục vụ `Facility Report` 2 chiều) được nhóm trong Bảng 3.7.

**Bảng 3.7.** Danh mục 40 loại thông điệp EBSP/2.0.

| Nhóm | MessageType | Số lượng |
|---|---|---|
| Phiên và xác thực | `HELLO`, `SERVER_HELLO`, `AUTH_OPERATOR`, `AUTH_DEVICE`, `AUTH_RESULT`, `LOGOUT`, `ERROR` | 7 |
| Lệnh điều hành (command plane) | `INCIDENT_CREATE`, `INCIDENT_TRANSITION`, `ALERT_CREATE`, `ALERT_PUBLISH`, `ALERT_UPDATE`, `ALERT_CANCEL`, `ALERT_STATUS`, `TEMPLATE_LIST`, `COMMAND_RESULT` | 9 |
| Phân phối, xác nhận, SOS & `Facility Report` | `ALERT_PUSH`, `ACK_RECEIVED`, `ACK_USER`, `CANCEL_PUSH`, `ACK_CANCEL`, `SYNC_REQUEST`, `SYNC_RESULT`, `HEARTBEAT`, `HEARTBEAT_ACK`, `DEVICE_SOS`, **`REPORT_LIST`**, **`REPORT_STATUS_UPDATE`**, **`REPORT_UPDATE`** | 13 |
| Quan sát và sự kiện | `STATUS_SUBSCRIBE`, `STATUS_SNAPSHOT`, `STATUS_DELTA`, `INCIDENT_EVENT`, `METRIC_SAMPLE` | 5 |
| Quản trị (chỉ `SYSTEM_ADMIN`) | `ADMIN_GRANT_APPROVE`, `ADMIN_GRANT_REVOKE`, `ADMIN_QUERY`, `ADMIN_DEVICE_ENROLL`, `ADMIN_DEVICE_TOGGLE`, `ADMIN_USER_TOGGLE` | 6 |
| **Tổng** | | **40** |

**Định danh và idempotency.** Lệnh CREATE mang `requestId` duy nhất (cột `request_id UNIQUE` của `alert_operations`; công bố trùng requestId bị rollback tất định, payload khác fingerprint trả kết quả duplicate/conflict tùy ngữ nghĩa operation). Mỗi delivery có `deliveryId` + `alertId` + `revision` ổn định qua mọi lần thử; mỗi lần thử vận chuyển dùng `messageId` mới để phân biệt attempt (ghi vào `delivery_attempts`). Client khử trùng theo bộ định danh này và lưu hộp thư bền vững, nên `ACK_RECEIVED` (máy đã nhận, đã lưu) tách biệt với `ACK_USER` (thao tác xác nhận của con người, kèm `userId` để quy trách nhiệm). ACK chỉ làm trạng thái tiến lên; hủy/hết hạn để lại tombstone ngăn hiển thị lại tin cũ sau SYNC.

**Mã lỗi typed.** Đáp ứng lỗi dùng mã tường minh kèm correlationId để truy vết mà không lộ nội bộ (NFR-017): router hiện dùng `NOT_AUTHENTICATED`, `FORBIDDEN`, `NOT_FOUND`, `BAD_PAYLOAD`, `UNKNOWN_TYPE`, `UNSUPPORTED`, `INTERNAL` (đã sanitize sau peer-review), `RATE_LIMITED` (kèm `retryAfterSeconds`, khi đăng nhập sai quá ngưỡng) và `BAD_REQUEST` (lệnh admin vi phạm quy tắc grant); đặc tả thiết kế đầy đủ trong `docs/design/SECURITY.md` gồm `AUTH_REQUIRED`, `ACCESS_DENIED`, `INVALID_SCOPE`, `INVALID_FRAME`, `INVALID_VERSION`, `MESSAGE_TOO_LARGE`, `RATE_LIMITED`, `CONFLICT`, `EXPIRED`, `SERVER_BUSY`, `INTERNAL_ERROR`.

**Bảng 3.8.** Tham số giao thức và cấu hình mặc định (nguồn: `docs/design/PROTOCOL.md`, `ServerConfig`, `LabDefaults`, `MetricsRegistry`, `StatusFeedServer`).

| Tham số | Giá trị | Ghi chú |
|---|---|---|
| Phiên bản giao thức | 2 | `version == 2` kiểm tra chặt integer |
| Độ dài khung L | 1…65536 byte (`ADMIN_QUERY <= 50 KiB`) | uint32 big-endian; từ chối quá cỡ trước cấp phát; `ADMIN_QUERY(DEVICES)` tìm kiếm/đếm DB (`totalCount`/`query`/`floorNumber`) |
| 9 dịch vụ mạng + Vite `:5173` | `9443` / `9444` / `9445` / `9446` / `9447` / `9448` / `9449` / `9999` / `9998` (+ `5173`) | TLS EBSP · WS/WSS · Java WebBridge · TLS RMI · HTTP CAP/Metrics · HA TLS · TLS Archive · UDP Discovery · Multicast (Bảng 3.4); cổng 0 (ephemeral) dùng trong kiểm thử |
| Nhóm multicast / TTL | 239.10.10.10 / 1 | Dải quản trị 239/8, chỉ trong liên kết LAN |
| Datagram lab | ≤ 1024 byte | Dưới MTU Ethernet, không phân mảnh IP [1, Bài 7]; RFC 8085 [6] |
| Heartbeat | Chu kỳ 10s; suspect sau 3 lần lỡ | `SessionRegistry`, logic thuần trên `Clock` tiêm được |
| Retry | 3s/6s/12s + jitter đều [0, base); tối đa 3 retry sau lần gửi đầu rồi FAILED | Initial + 3 retry = 4 attempt; mỗi attempt một messageId mới |
| Hàng đợi writer | 256 phần tử/phiên | ACCEPTED / EVICTED_LOWER / REJECTED_SLOW |
| MAX_BURST | 8 | Ưu tiên nghiêm ngặt + fairness chống bỏ đói |
| Gom batch status | 500 ms | `StatusFeedService` |
| Giới hạn kết nối / pre-auth | 512 kết nối; TTL pre-auth 10s | Khắc phục S-07 (DoS pre-auth) |
| Chống dò mật khẩu | Token bucket theo IP: 10 lần sai, hồi 1 token/3 s | `AuthRateLimiter`; chỉ tính lần sai; kiểm tra trước Argon2id |
| Chữ ký hint multicast | Ed25519 (RFC 8032); cửa sổ lệch giờ ±30 s | `HintSigner`; khóa sinh mỗi lần khởi động, public key gửi trong `AUTH_RESULT` |
| Subscriber WebSocket | ≤ 64 | Khắc phục S-05 (read-plane bị chặn) |
| Reservoir latency | 4096 mẫu gần nhất | Percentile nearest-rank p50/p95/p99 |
| Argon2id (mặc định Tier-2) | t=2, m=19 MiB (19456 KiB), p=1 | Đạt khuyến nghị tối thiểu OWASP RFC 9106 [5]; cấu hình được qua `ServerConfig` |
| Chứng chỉ PKI nội bộ (lab) | Internal Root CA (`aegis-ca.p12`/`.crt`) + leaf RSA 2048 `CN=AEGIS-BLD-A`, SAN DNS/IP, PKCS12 | EKU `serverAuth,clientAuth` (node) & `clientAuth` (client mTLS); ghim qua `aegis-truststore.p12` / `aegis-ca.crt` |

#### 3.2.5 Máy trạng thái incident / alert / delivery

**Máy trạng thái incident.** `IncidentService` định nghĩa bảng chuyển trạng thái hợp lệ ngay trong mã nguồn (Bảng 3.9); chuyển trái phép trả `CONFLICT`, không ghi gì. Mỗi chuyển trạng thái hợp lệ commit **đồng thời** dòng sự kiện timeline (`incident_events`) trong một giao dịch (khắc phục S-09), kèm audit và broadcast `INCIDENT_EVENT`. `CLOSED` và `ABORTED` là trạng thái kết thúc; `ABORTED` dành cho kịch bản SIMULATION. Đóng incident không tương đương force-ACK thiết bị; replay timeline chỉ đọc, không gọi Publish.

**Bảng 3.9.** Chuyển trạng thái incident hợp lệ (nguồn: `IncidentService.TRANSITIONS`).

| Trạng thái hiện tại | Được chuyển sang |
|---|---|
| DRAFT | OPEN, ABORTED |
| OPEN | INVESTIGATING, CONTAINED, RESOLVED, ABORTED |
| INVESTIGATING | CONTAINED, RESOLVED, ABORTED |
| CONTAINED | RESOLVED, INVESTIGATING, ABORTED |
| RESOLVED | CLOSED, INVESTIGATING |
| CLOSED | (không — kết thúc) |
| ABORTED | (không — kết thúc) |

```
  DRAFT ──► OPEN ──► INVESTIGATING ──► CONTAINED ──► RESOLVED ──► CLOSED
    │         │            │               │             │
    │         │            │               └─► INVESTIGATING (mở lại điều tra)
    │         └────────────┴──► CONTAINED / RESOLVED (nhảy tắt hợp lệ)
    └────────────────────────┴──► ABORTED (kết thúc, SIMULATION)
```

**Hình 3.5.** Máy trạng thái incident (mũi tên nhảy tắt hợp lệ theo Bảng 3.9).

**Máy trạng thái alert.** `alerts.state` ∈ {DRAFT, ACTIVE, CANCELLED, EXPIRED, SUPERSEDED}: alert được công bố ở ACTIVE với revision 1; `ALERT_UPDATE` tạo revision mới (tăng nghiêm ngặt, nội dung bất biến theo revision) và có thể supersede revision cũ; `ALERT_CANCEL` là operation ngữ nghĩa riêng (operationId/revision mới, tombstone + `CANCEL_PUSH` + `ACK_CANCEL`, theo dõi receipt độc lập trong `operation_receipts`); hết hạn theo `expires_at`. Alert expired/cancelled/superseded không bao giờ được enqueue như alert active mới và không tái hiển thị sau SYNC. Update/cancel được gói nguyên tử trong một `BEGIN IMMEDIATE` (các phương thức ghi vòng đời alert của `ServerStore`, khắc phục S-09) — crash giữa chừng không để lại revision lệch delivery.

**Máy trạng thái delivery.** `deliveries.state` gồm tám trạng thái với thứ hạng (rank) tăng nghiêm ngặt (Bảng 3.10). Ngữ nghĩa "ACK only advances state" được bảo vệ ở **cả hai chiều ghi**: (i) chiều ACK — `DeliveryRepo.recordAck` kiểm tra delivery thuộc đúng `(deviceId, alertId, revision)` trước khi ghi (chặn ACK chéo thiết bị), INSERT ack dùng `ON CONFLICT DO NOTHING` (ACK lặp là no-op lành tính của vận chuyển at-least-once, trả cờ `inserted` để router báo `duplicate` và audit `DUPLICATE`), rồi UPDATE trạng thái kèm rank guard SQL — chỉ ghi khi rank đích cao hơn rank hiện tại; (ii) chiều dispatcher — chuyển SENT/RETRY_SCHEDULED bị guard vào các trạng thái pre-ack, nên một commit dispatch đến muộn không bao giờ kéo RECEIVED thụt lùi về SENT (khắc phục race S-02 phát hiện qua peer-review).

**Bảng 3.10.** Thứ hạng trạng thái delivery (rank guard trong `DeliveryRepo`).

| Rank | Trạng thái | Ngữ nghĩa |
|---|---|---|
| 0 | PENDING | Đã commit bền vững, chưa gửi lần nào |
| 1 | SENT, RETRY_SCHEDULED | Đã gửi / đang chờ lần thử lại kế tiếp |
| 2 | RECEIVED | Thiết bị đã nhận và lưu bền vững (ACK_RECEIVED) |
| 3 | ACKNOWLEDGED, FAILED | Người dùng đã xác nhận (ACK_USER) / hết ngân sách retry |
| 4 | EXPIRED, CANCELLED | Kết thúc theo vòng đời alert (tombstone) |

```
                 (dispatcher)              (ACK_RECEIVED)        (ACK_USER)
  PENDING ──► SENT ──────────────► RECEIVED ──────────────► ACKNOWLEDGED
     │          │  ▲                    │                        │
     │          ▼  │ (retry đến hạn)    │                        │
     │     RETRY_SCHEDULED ──┘          │                        │
     │          │                       │                        │
     │          └── hết 3 retry ──► FAILED                       │
     │                                │                          │
     └────────────► EXPIRED / CANCELLED (tombstone, rank 4) ◄────┘
  Guard: ACK chỉ tiến (rank đích > rank hiện tại); dispatcher chỉ ghi pre-ack;
  ACK_RECEIVED ≠ ACK_USER; hủy/hết hạn không hồi sinh bởi retry của push cũ.
```

**Hình 3.6.** Máy trạng thái delivery với các nhánh retry và tombstone.

**Bất biến trọng yếu** (theo `docs/design/ARCHITECTURE.md` §6.8, đã được kiểm thử và peer-review xác nhận): mỗi thiết bị trong snapshot có nhiều nhất một dòng deliveries cho `(alertId, revision, deviceId)`; mỗi lần gửi có messageId riêng, dùng lại deliveryId ổn định; ACK chỉ được chấp nhận đúng thiết bị đã xác thực + alert + revision + deliveryId và chỉ tiến trạng thái; `ACK_USER` không suy ra từ `ACK_RECEIVED`; requestId duy nhất toàn cục theo operation, fingerprint payload chặn reuse xung đột; client không bao giờ tin multicast/UDP như lệnh operator; alert expired/cancelled/superseded không tái hiển thị như alert active mới sau sync; mỗi hàng đợi writer bị chặn có chính sách slow-client, một client chậm không làm đình trệ các client khác; priority của alert và CAP severity/urgency/certainty là các ngữ nghĩa tách biệt [2].

**Luồng tổng hợp publish → fanout → ACK → retry → recovery** được vẽ trong Hình 3.7 (dạng tuần tự rút gọn; sơ đồ mermaid đầy đủ trong `docs/design/ARCHITECTURE.md` §6.7).

```
  Operator        Server(RBAC)      TransactionalPublisher     SQLite        FanoutEngine      Device
     │ ALERT_PUBLISH   │                    │                     │                │              │
     │────────────────►│ scope suy từ DB    │                     │                │              │
     │                 │───────────────────►│ BEGIN IMMEDIATE     │                │              │
     │                 │                    │────────────────────►│ alerts+rev+    │              │
     │                 │                    │                     │ targets+       │              │
     │                 │                    │                     │ deliveries+    │              │
     │                 │                    │                     │ operations     │              │
     │                 │                    │ COMMIT              │                │              │
     │                 │                    │────────────────────►│                │              │
     │                 │                    │ enqueue CHỈ sau COMMIT               │              │
     │                 │                    │─────────────────────────────────────►│              │
     │                 │                    │                     │   PriorityScheduler (burst≤8) │
     │                 │                    │                     │                │─ALERT_PUSH──►│
     │                 │                    │                     │                │   dedup+commit
     │                 │                    │                     │                │   inbox trước│
     │                 │                    │                     │                │◄─ACK_RECEIVED│
     │                 │                    │                     │◄─recordAck─────│  (rank guard)│
     │                 │                    │                     │  PENDING→SENT→RECEIVED        │
     │                 │                    │                     │  ACK_USER → ACKNOWLEDGED      │
     │                 │                    │   [ACK thất lạc]    │                │              │
     │                 │                    │                     │  RetryPolicy 3/6/12s+jitter   │
     │                 │                    │                     │  (≤3 retry, messageId mới)    │
     │                 │                    │                     │  hết retry → FAILED           │
     │                 │                    │   [server crash sau COMMIT → restart]│              │
     │                 │                    │                     │◄─RecoveryScanner.scan()───────│
     │                 │                    │                     │  PENDING/SENT/RETRY_SCHEDULED/FAILED
     │                 │                    │                     │  recoverEnqueue — không tạo alert mới
```

**Hình 3.7.** Tuần tự publish nguyên tử → fanout ưu tiên → ACK hai tầng → retry idempotent → khôi phục sau crash.

#### 3.2.6 Quan sát, feed trạng thái và dashboard

`MetricsRegistry` đo lường phía server bằng bộ đếm monotonic (published, ackReceived, ackUser, retries, failed, slowClientDrops, slowClientDisconnects) và reservoir độ trễ bị chặn 4096 mẫu gần nhất, tính percentile nearest-rank p50/p95/p99 cho độ trễ đầu-cuối publish → ACK_RECEIVED (đơn vị ms, đồng hồ monotonic). `StatusNotifier` là giao diện hook mà `FanoutEngine` gọi để giữ feed hiện hành (`pushWritten`, `ackReceived`, `deliveryFailed`, `alertsChanged`, `connectivityChanged`); `StatusFeedService` gom batch 500 ms và phát qua WebSocket :9444.

Hợp đồng `status/1` (đặc tả trong `aegis-dashboard/docs/status-contract.md`): envelope `{version: 1, type, buildingId, ts}`; `STATUS_SNAPSHOT` gửi ngay khi client kết nối (và sau resync), `STATUS_DELTA` chỉ chứa phần thay đổi; `activeAlerts` thay toàn bộ danh sách khi hiện diện; delta đến trước snapshot bị loại bỏ. Severity của zone suy theo quy tắc chuẩn tắc từ các bộ đếm delivery thật — cài đặt trong `ZoneStatus.deriveSeverity` và phản chiếu trong `data.js` của dashboard: `offline` khi online = 0; `critical` khi failed > 0 và (failed/max(received,1) ≥ 0,2 hoặc acknowledged/max(received,1) < 0,6); `warning` khi online < devicesTotal hoặc failed > 0 hoặc acknowledged < received; còn lại `online`. **Không dùng số client online làm mẫu số ACK.** Dashboard đếm funnel targeted/written/received/user-ack từ bản ghi delivery thật, không đếm trùng sau retry (FR-025). Sau khắc phục S-05, `STATUS_SUBSCRIBE` qua TLS bị kiểm role/scope (EMPLOYEE/DEVICE bị từ chối, FLOOR_MANAGER nhận snapshot lọc theo grants) và feed WebSocket bị giới hạn 64 subscriber. Audit append-only và replay incident (`incident_events` chỉ đọc) hoàn thiện mặt phẳng quan sát.

### 3.3 Cài đặt

#### 3.3.1 Môi trường phát triển và kiểm thử

Toàn bộ hệ thống Java biên dịch với `maven.compiler.release=24` (JDK 24); dashboard phát triển trên Node.js ≥ 20.19 và kiểm thử trên Node 26. Bảng 3.11 ghi nhận môi trường thật của máy phát triển tại thời điểm viết báo cáo (kiểm chứng bằng `java -version`, `mvn -version`, `node -v` ngày 21/11/2026) và môi trường CI. Các phiên bản thư viện lấy từ `pom.xml` gốc và `aegis-dashboard/package.json`.

**Bảng 3.11.** Môi trường phát triển, kiểm thử và thư viện.

| Thành phần | Máy phát triển (đã kiểm chứng) | CI (`.github/workflows/ci.yml`) |
|---|---|---|
| Hệ điều hành | macOS 15.7.3 (aarch64, host Macbook-Tinh) | ubuntu-latest |
| JDK | 24.0.1 (build 24.0.1+9-30); `release=24` | Temurin 24 |
| Maven | 3.10.1 | 3.9+ (setup-java cache maven) |
| Node.js | v26.7.0 | 26 |
| Jackson | 2.17.2 | như pom |
| JUnit | 5.10.3 (Jupiter + params) | như pom |
| sqlite-jdbc | 3.46.1.0 | như pom |
| SLF4J / Logback | 2.0.13 / 1.5.6 | như pom |
| argon2-jvm | 2.11 | như pom |
| JavaFX | 24.0.1 (controls, graphics) | như pom; test headless không khởi động toolkit |
| Vite / Three.js | 8.3.8 / 0.187.0 | npm ci theo lockfile |
| Flutter / PlatformIO | Flutter 3.41.6 (stable) / PlatformIO Core 6.2.0 | `.github/workflows/release-apps.yml` (`windows-latest` + `ubuntu-latest`) |

Lưu ý: Maven có thể chạy trên JDK mới hơn (ví dụ 27) vẫn biên dịch đúng `release=24`; các lần peer-review và benchmark trong báo cáo này chạy trên Homebrew OpenJDK 27.0.1.1 với cùng `release=24` (ghi rõ trong từng báo cáo review và trong trường `environment` của báo cáo benchmark). Toàn bộ test Java hiện tại chạy headless, không cần X server; GUI JavaFX chỉ khởi động khi chạy `javafx:run` với màn hình thật.

#### 3.3.2 Cấu trúc thư mục

Repository là Maven reactor bảy module Java cùng dashboard Node độc lập; mỗi module Java theo cấu trúc chuẩn `src/main/java` và `src/test/java`:

```
aegis-ebs/
├── pom.xml                    # reactor 7 module, release=24, dependencyManagement
├── aegis-protocol/            # EBSP/2.0: FrameCodec, Envelope, MessageType, Protocol…
├── aegis-core/                # logic thuần: ScopedRBAC, PriorityScheduler, RetryPolicy,
│                              # DedupIndex, AckLedger, TargetResolver, Grants
├── aegis-persistence/         # Db, MigrationRunner, repos, TransactionalPublisher,
│   └── src/main/resources/db/ #   001..004 (SQLite) & db/pg/001..004 (PG 18.3, đúng 26 bảng), seed_demo.sql
├── aegis-server/              # TlsGateway, ClientSession, Sharded FanoutEngine, HaReplicationServer,
│                              # HaStandbyAgent, MessageRouter, StatusFeedServer, WebBridgeServer, ServerMain
├── aegis-client/              # AlertClientEngine, InboxStore, TlsSupport, ClientApp & OperatorApp (JavaFX)
├── aegis-simulator/           # SimAgent, FaultInjector, FaultProfile, SimStats, SimulatorMain
├── aegis-network-lab/         # Discovery*, Multicast*, Unicast*, FallbackHintBus,
│                              # VerifiedAlertSubscriber, FanoutBenchmark, AlertArchive, LabMain
├── aegis-dashboard/           # digital twin Node/Vite/Three.js (7 tab, Eco GPU, Night Sky Dome)
│   ├── src/                   #   data.js, ws.js, chaos.js, replay.js, funnel.js,
│   │                          #   reports.js, events.js, panels.js, main.js, three/
│   ├── test/                  #   logic.test.js + i18n.test.js (68 test, node --test)
│   └── docs/status-contract.md#   hợp đồng feed status/1
├── aegis-app/                 # Ứng dụng Flutter Native đa nền tảng (macOS AEGIS-EBS.app 51,5 MB, Windows, Android, iOS)
├── firmware/                  # zone-beacon (ESP32-S3 + KY-026/MQ-2) + hw-test (7 env)
├── docker-compose.yml         # PostgreSQL 18 tùy chọn cho chế độ Enterprise Hybrid
├── scripts/                   # dev.sh, test.sh, initdb.sh, gen-server-cert.sh (--reissue-server),
│                              # demo_audit_tamper.py, build-windows-app.ps1, demo-*.sh
├── certs/                     # Internal Root CA + keystore + truststore lab (đã gitignore)
├── docs/                      # ARCHITECTURE, ERD, PROTOCOL, TEST-PLAN, SECURITY, BUILD, adr/0001..0006,
│   │                          # DEMO-DEFENSE-ECOSYSTEM, FLUTTER-APP-GUIDE, PRESENTATION-BRIEF, SLIDES, BAO-CAO
│   └── reviews/               # 9 báo cáo peer-review & audit độc lập (gồm tier2-hybrid-review.md)
├── target/                    # artifact build: surefire-reports/, lab-report/ (benchmark)
└── .github/workflows/         # ci.yml (Java/PG/Web/Py) + release-apps.yml (Windows .zip & Android .apk)
```

#### 3.3.3 Mã nguồn tiêu biểu

Các đoạn mã dưới đây trích nguyên văn từ mã nguồn tại commit `9f0dad2` (đường dẫn ghi trước mỗi đoạn), minh họa những kỹ thuật then chốt của Chương 2. Phần phân tích sau mỗi đoạn chỉ rõ liên hệ với giáo trình [1] và tài liệu tham khảo.

**Đoạn mã 3.1 — Đóng khung length-prefix và chặn oversize trước cấp phát** (`aegis-protocol/src/main/java/aegis/protocol/FrameCodecImpl.java`):

```java
  @Override
  public Envelope readFrame(InputStream in) throws FrameException, IOException {
    DataInputStream din = (in instanceof DataInputStream d) ? d : new DataInputStream(in);
    byte[] header = new byte[Protocol.PREFIX_BYTES];
    din.readFully(header); // handles partial header reads (e.g. 4 x 1-byte chunks)
    int len = readLength(header, 0);
    checkLength(len); // CHẶN oversize TRƯỚC khi cấp phát body
    byte[] body = new byte[len];
    din.readFully(body); // handles partial body reads; leaves coalesced frames untouched
    return decodeBody(body);
  }

  private static void checkLength(int len) throws FrameException {
    if (len < 1 || len > Protocol.MAX_FRAME_BYTES) {
      throw new FrameException("frame length out of range 1.." + Protocol.MAX_FRAME_BYTES + ": " + len);
    }
  }
```

`DataInputStream.readFully` phong tỏa tới khi đọc đủ số byte yêu cầu [1, Bài 2] — công cụ then chốt để đọc khung trên dòng byte TCP vốn không có ranh giới thông điệp [1, Bài 5]. Tiền tố 4 byte được diễn giải big-endian bằng phép dịch bit thủ công (`readLength`), không phụ thuộc thứ tự byte nền tảng. Điểm bảo mật quan trọng: `checkLength` được gọi **trước** `new byte[len]`, nên một tiền tố độ dài giả mạo khổng lồ (ví dụ 0xFFFFFFFF) bị từ chối ngay mà không cấp phát bộ nhớ — chống cạn kiệt tài nguyên (NFR-010). Phần giải mã thân dùng UTF-8 chế độ REPORT:

```java
    String json;
    try {
      json = StandardCharsets.UTF_8.newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(body))
          .toString();
    } catch (CharacterCodingException ex) {
      throw new FrameException("invalid UTF-8 in frame body", ex);
    }
```

Byte UTF-8 dị dạng (overlong, surrogate cụt, ngoài dải Unicode) ném lỗi thay vì được thay thế âm thầm — bảo đảm hợp đồng "strict UTF-8" của EBSP/2.0 và loại bỏ lớp tấn công smuggling qua bảng mã.

**Đoạn mã 3.2 — Công bố nguyên tử kiểu transactional outbox** (`aegis-persistence/src/main/java/aegis/persistence/TransactionalPublisher.java`, phần thân `publish`):

```java
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.execute("BEGIN IMMEDIATE");
      try {
        AlertRepo.insertOn(c, alert);
        AlertRepo.insertRevisionOn(c, revision);
        for (AlertTarget target : targets) {
          AlertRepo.insertTargetOn(c, target);
        }
        for (Delivery delivery : deliveries) {
          DeliveryRepo.insertOn(c, delivery);
        }
        if (req.requestId() != null) {
          insertOperation(c, alert, req, deviceIds, now);
        }
        s.execute("COMMIT");
      } catch (SQLException | RuntimeException e) {
        try {
          s.execute("ROLLBACK");
        } catch (SQLException rollback) {
          e.addSuppressed(rollback);
        }
        throw e;
      }
    }

    // Only after COMMIT: hand the durable PENDING deliveries to the scheduler.
    enqueuer.enqueue(List.copyOf(deliveries));
    return new Result(alert, revision, List.copyOf(deliveries));
```

Năm nhóm bản ghi (alert, revision, target snapshot, deliveries, operation idempotency) được ghi trong **một** giao dịch `BEGIN IMMEDIATE` trên cùng một kết nối — giành write-lock ngay từ đầu, tránh leo thang khóa giữa chừng [4]. Mọi thất bại dẫn đến `ROLLBACK` sạch (kể cả lỗi FK giữa chừng), không gì được enqueue. `DeliveryEnqueuer.enqueue` chỉ được gọi **sau COMMIT**: nếu tiến trình chết giữa commit và enqueue, các dòng vẫn bền vững và `RecoveryScanner` dựng lại lịch khi khởi động — không mất alert, không phát trùng ngoài khử trùng. Bản ghi `alert_operations` mang `request_id UNIQUE` và `payload_hash` SHA-256 trên dạng JSON canonical (thứ tự khóa cố định, escape chuẩn, phủ toàn bộ trường) để chặn reuse requestId với payload xung đột. Đây là hiện thực trực tiếp của nguyên tắc durable-first và "không tuyên bố exactly-once" (mục 2.5).

**Đoạn mã 3.3 — Sổ ACK chỉ tiến, đồng bộ hóa bằng synchronized** (`aegis-core/src/main/java/aegis/core/AckLedger.java`):

```java
    /** Records an ack; {@code true} only if state newly advanced. Idempotent. */
    public synchronized boolean ack(String alertId, String clientId) {
        Objects.requireNonNull(alertId, "alertId");
        Objects.requireNonNull(clientId, "clientId");
        Entry entry = entries.get(alertId);
        if (entry == null || !entry.expected.contains(clientId)) {
            return false;
        }
        return entry.acked.add(clientId);
    }
```

Phương thức `synchronized` bảo đảm tại một thời điểm chỉ một thread thực thi trên cùng đối tượng khóa [1, Bài 3.4]; `Set.add` trả `true` chỉ khi phần tử chưa tồn tại, nên ACK lặp hoặc ACK từ client ngoài tập expected bị bỏ qua idempotent — đúng ngữ nghĩa "ACK only advances state". Tập expected được sao chép phòng thủ và bọc `unmodifiableSet` khi `open`, chặn sửa đổi từ bên ngoài.

**Đoạn mã 3.4 — Backoff mũ có jitter, bão hòa không tràn số** (`aegis-core/src/main/java/aegis/core/RetryPolicy.java`):

```java
    /** Delay before the next attempt: exponential backoff plus bounded jitter, saturating. */
    public long delayMs(int attemptsSoFar) {
        requireNonNegative(attemptsSoFar);
        long exponential = Math.min(baseDelayMs, DELAY_CAP);
        int shifts = Math.min(attemptsSoFar, 63);
        for (int i = 0; i < shifts && exponential < DELAY_CAP; i++) {
            exponential = exponential > DELAY_CAP / 2 ? DELAY_CAP : exponential * 2;
        }
        long jitter = 0;
        if (baseDelayMs > 0) {
            RandomGenerator rng = jitterSource != null ? jitterSource : ThreadLocalRandom.current();
            jitter = rng.nextLong(baseDelayMs);
        }
        long total = exponential + jitter;
        return total < 0 ? Long.MAX_VALUE : total; // overflow guard for huge baseDelayMs
    }
```

Với `baseDelayMs = 3000`, chuỗi delay cho các lần thử lại kế tiếp là 3s/6s/12s cộng jitter đều trong `[0, base)` — đúng lịch demo của `docs/design/PROTOCOL.md`. `DELAY_CAP = Long.MAX_VALUE/2` cùng guard `total < 0` bảo đảm không tràn số với số attempt lớn (đã được peer-review kiểm chứng bằng probe tràn số). `RandomGenerator` tiêm được giúp test tất định. Lưu ý quy ước index: `delayMs` nhận số lần thử đã thực hiện (0-based); `FanoutEngine.windowMs(attempt)` gọi với `attempt − 1` nên hành vi thực tế đúng initial + 3 retry rồi FAILED (peer-review server đã đo kiểm cửa sổ retry và xác nhận khớp PROTOCOL; ngữ nghĩa javadoc của core và cách gọi của server là điểm cần chuẩn hóa khi bảo trì — mục 3.6).

**Đoạn mã 3.5 — Hàng đợi writer bị chặn với chính sách slow-client tất định** (`aegis-server/src/main/java/aegis/server/BoundedWriterQueue.java`):

```java
  public synchronized OfferResult offer(Priority priority, Envelope envelope) {
    if (closed) return OfferResult.REJECTED_SLOW;
    if (items.size() < capacity) {
      items.add(new Item(priority, seq++, envelope));
      notifyAll();
      return OfferResult.ACCEPTED;
    }
    Item lowest = items.last();
    if (priority.ordinal() > lowest.priority().ordinal()) {
      items.remove(lowest);
      evicted++;
      items.add(new Item(priority, seq++, envelope));
      notifyAll();
      return OfferResult.EVICTED_LOWER;
    }
    return OfferResult.REJECTED_SLOW;
  }
```

Cấu trúc `TreeSet` sắp theo ưu tiên giảm dần rồi số thứ tự tăng dần (FIFO trong tầng); `wait()/notifyAll()` phối hợp producer–consumer đúng kỹ thuật [1, Bài 3.5]. Khi hàng đợi đầy, khung ưu tiên cao hơn thay chỗ khung thấp nhất (`EVICTED_LOWER`) — lũ INFO không bao giờ chặn CRITICAL; không thay được thì `REJECTED_SLOW` và gateway ngắt kết nối client chậm kèm audit/metric. Sức chứa mặc định 256/phiên chặn tăng trưởng bộ nhớ vô hạn từ client không drain socket.

**Đoạn mã 3.6 — Gateway TLS: SSLContext từ keystore và accept loop có giới hạn** (`aegis-server/src/main/java/aegis/server/TlsGateway.java`):

```java
  /** Builds an SSLContext from the configured PKCS12/JKS keystore. */
  public static SSLContext sslContext(ServerConfig config) throws Exception {
    KeyStore ks = KeyStore.getInstance(config.keystore().toString().endsWith(".p12") ? "PKCS12" : "JKS");
    try (InputStream in = new FileInputStream(config.keystore().toFile())) {
      ks.load(in, config.keystorePassword().toCharArray());
    }
    KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    kmf.init(ks, config.keystorePassword().toCharArray());
    SSLContext ctx = SSLContext.getInstance("TLS");
    ctx.init(kmf.getKeyManagers(), null, null);
    return ctx;
  }
```

Quy trình `KeyStore → KeyManagerFactory → SSLContext.init` đúng chuẩn JSSE [3]; `SSLServerSocket` tạo từ factory của context này, mặc định `setNeedClientAuth(false)` (xác thực ứng dụng `AUTH_OPERATOR`/`AUTH_DEVICE` sau bắt tay TLS) và hỗ trợ bật mTLS bắt buộc (`setNeedClientAuth(true)`) qua cờ `--require-mtls` với PKI Internal Root CA (`certs/aegis-ca.p12`/`.crt`). Phía client, `TlsSupport.clientContext` + `TlsSupport.createVerifiedSocket` nạp `certs/aegis-truststore.p12` chứa Internal Root CA qua `TrustManagerFactory` kèm kiểm `HTTPS` SAN — không bao giờ dùng trust-all. Đoạn accept loop thể hiện hai lớp bảo vệ chống DoS pre-auth (khắc phục S-07):

```java
        SSLSocket socket = (SSLSocket) serverSocket.accept();
        // S-07: hard connection cap (pre-auth sessions included) — excess
        // sockets are dropped immediately instead of lingering unauthenticated.
        if (sessions.size() >= config.maxConnections()) {
          LOG.warn("connection cap {} reached; rejecting {}", config.maxConnections(),
              socket.getRemoteSocketAddress());
          socket.close();
          continue;
        }
        socket.setUseClientMode(false);
        socket.setTcpNoDelay(true);
        // S-07: pre-auth read timeout; cleared once the session authenticates
        // (authenticated liveness is owned by the heartbeat sweep).
        socket.setSoTimeout((int) Math.min(config.preAuthTimeoutMs(), Integer.MAX_VALUE));
        ClientSession session = new ClientSession(Json.uuid(), socket, codec,
            config.writerQueueCapacity(), clock, executor,
            this::onSessionClosed, this::onSlowClient);
        sessions.register(session);
        executor.execute(() -> readLoop(session));
```

Giới hạn cứng 512 kết nối (kể cả chưa xác thực), `setSoTimeout` cho phiên pre-auth và TTL tuyệt đối 10s trong `readLoop` (khung keepalive không kéo dài đời kết nối chưa xác thực); sau xác thực, soTimeout trả về 0 và liveness thuộc về heartbeat sweep. `setTcpNoDelay(true)` vô hiệu hóa Nagle, giảm độ trễ thông điệp điều khiển khẩn cấp [1, Bài 5.3.4]. Mỗi kết nối được giao một reader task riêng trên virtual thread executor — mô hình server tương tranh [1, Bài 6] với thread pool hiện đại [3].

**Đoạn mã 3.7 — Kỷ luật pragmas trên mọi kết nối SQLite** (`aegis-persistence/src/main/java/aegis/persistence/Db.java`, phần thân `open`):

```java
      Connection c = DriverManager.getConnection(url);
      try (Statement s = c.createStatement()) {
        s.execute("PRAGMA foreign_keys=ON");
        // Arm the busy handler BEFORE the WAL switch so ordinary lock waits
        // (BEGIN IMMEDIATE, writes) ride out contention instead of failing.
        s.execute("PRAGMA busy_timeout=" + BUSY_TIMEOUT_MILLIS);
        switchToWal(s);
      } catch (SQLException | RuntimeException e) {
        try {
          c.close();
        } catch (SQLException close) {
          e.addSuppressed(close);
        }
        throw e;
      }
      return c;
```

`foreign_keys=ON` phải đặt ngoài giao dịch mới có hiệu lực; `busy_timeout=5000` được đặt **trước** khi chuyển WAL để cửa sổ chuyển chế độ không bị SQLITE_BUSY tức thì (thứ tự này là kết quả khắc phục issue L1 của peer-review persistence). `switchToWal` xác minh kết quả trả về đúng "wal" (ném lỗi nếu bị từ chối) và retry SQLITE_BUSY với backoff trong ngân sách 5s; toàn bộ khối được bao bởi khóa khởi tạo theo từng file DB (`OPEN_LOCKS`) để nhiều thread mở lần đầu file mới không đua nhau tạo header/WAL sidecar [4].

**Đoạn mã 3.8 — Rank guard SQL: ACK chỉ tiến trạng thái** (`aegis-persistence/src/main/java/aegis/persistence/DeliveryRepo.java`, trong `recordAck`):

```java
          try (PreparedStatement ps = c.prepareStatement(
              "UPDATE deliveries SET state=? WHERE id=? AND device_id=? AND alert_id=? AND revision=? AND "
                  + "CASE state WHEN 'PENDING' THEN 0 WHEN 'SENT' THEN 1 WHEN 'RETRY_SCHEDULED' THEN 1 "
                  + "WHEN 'RECEIVED' THEN 2 WHEN 'ACKNOWLEDGED' THEN 3 WHEN 'FAILED' THEN 3 "
                  + "WHEN 'EXPIRED' THEN 4 WHEN 'CANCELLED' THEN 4 END < ?")) {
            ps.setString(1, target.name());
            ps.setString(2, deliveryId);
            ps.setString(3, deviceId);
            ps.setString(4, alertId);
            ps.setInt(5, revision);
            ps.setInt(6, targetRank);
            // 0 rows = state already at/above target rank: monotonic no-op, not an error.
            ps.executeUpdate();
          }
```

UPDATE ràng buộc đủ bộ khóa sở hữu `(id, device_id, alert_id, revision)` và chỉ ghi khi rank hiện tại nhỏ hơn rank đích (Bảng 3.10) — 0 dòng bị ảnh hưởng là no-op đơn điệu, không phải lỗi. Trước đó trong cùng giao dịch, `recordAck` SELECT kiểm tra delivery thuộc đúng thiết bị/alert/revision (chặn ACK chéo thiết bị — khắc phục M1) và INSERT ack với `ON CONFLICT(device_id,alert_id,revision,ack_kind) DO NOTHING`, trả cờ `inserted` để router phân biệt ACK mới với ACK lặp (hợp đồng S-01: wire `duplicate`, audit `DUPLICATE`). Toàn bộ ack row + chuyển trạng thái commit trong một `BEGIN IMMEDIATE`.

**Đoạn mã 3.9 — Multicast publisher bằng API hiện đại** (`aegis-network-lab/src/main/java/aegis/networklab/MulticastHintPublisher.java`, phần khởi tạo và `publish`):

```java
    this.socket = new MulticastSocket(null);
    boolean ok = false;
    try {
      socket.setOption(StandardSocketOptions.SO_REUSEADDR, true);
      socket.bind(new InetSocketAddress(0));
      socket.setOption(StandardSocketOptions.IP_MULTICAST_LOOP, cfg.loop());
      socket.setOption(StandardSocketOptions.IP_MULTICAST_TTL, cfg.ttl());
      if (ni != null) socket.setOption(StandardSocketOptions.IP_MULTICAST_IF, ni);
      socket.joinGroup(target, ni);
      ok = true;
    } finally {
      if (!ok) socket.close();
    }
```

```java
  @Override
  public void publish(AlertHint hint) throws IOException, LabCodecException {
    byte[] data = codec.encode(hint);
    socket.send(new DatagramPacket(data, data.length, group, cfg.port()));
    packets.incrementAndGet();
    bytes.addAndGet(data.length);
  }
```

Đây là trình tự gửi multicast của [1, Bài 8.3.1] viết bằng API hiện đại thay cho dạng cũ `joinGroup(InetAddress)`/`setTimeToLive`: `joinGroup(SocketAddress, NetworkInterface)` và các tùy chọn `StandardSocketOptions.IP_MULTICAST_TTL/IF/LOOP`, `SO_REUSEADDR` cho phép nhiều tiến trình thuê bao chia sẻ cổng nhóm trên cùng máy. Nhóm 239.10.10.10 (dải quản trị 239/8), cổng 9998, TTL = 1 — chỉ trong liên kết LAN [1, Bài 8.1.2]. Điểm mấu chốt định lượng: `publish` gửi **đúng một datagram cho mỗi hint bất kể số thuê bao**, đồng thời đếm packets/bytes tại nguồn để chứng minh nhân bản xảy ra trong mạng chứ không ở nguồn (Hình 2.3); kết quả đo thật trình bày ở mục 3.5.6.

**Khám phá multicast và fallback.** Trên macOS loopback (lo0), join + send thành công nhưng không bao giờ giao được gói. `MulticastSupport.probe` phát hiện bằng phép thử gửi/nhận thật: gia nhập nhóm trên cổng ephemeral (không làm nhiễu thuê bao thật), gửi `LAB_PROBE` tới chính mình và chờ với `setSoTimeout(800)`, thử tối đa 3 lần vì UDP không đảm bảo giao hàng [1, Bài 7.1.3]; cả 3 lần thất bại thì kết luận không có multicast route và `FallbackHintBus` chuyển sang phát hint UDP unicast từng thuê bao (`UnicastHintPublisher`/`UnicastHintSubscriber`) — vẫn giữ nguyên tắc "hint không phải nội dung".

**Mẫu hình hint–verify an toàn.** `VerifiedAlertSubscriber.onHint` hiện thực nguyên tắc của mục 2.7: nhận hint advisory → bỏ qua hint stale (revision ≤ revision đã xác minh) hoặc trùng (revision đã fetch) → fetch nội dung thẩm quyền qua phiên TLS đã xác thực (`LabTlsClient.fetchAlert`) → chỉ đưa nội dung đã xác minh vào sink hiển thị, cập nhật `lastVerifiedRevision`. Các bộ đếm `hintsReceived/fetchesIssued/verifiedDelivered/staleIgnored/fetchMisses/fetchFailures` cho phép quan sát toàn bộ hành vi. Hint giả mạo cùng lắm gây một lần fetch; không thể tiêm nội dung hiển thị. Phía discovery, ở phiên bản Tier-2, toàn bộ client Java sản xuất trên LAN (`ClientApp`, `OperatorApp`, `OperatorCli`, `AlertClientEngine`) và phòng thí nghiệm mạng đều dùng quy trình **`DiscoveryClient.discoverTrusted()`** kết hợp truststore chứa Internal Root CA (`certs/aegis-truststore.p12`): xác minh `HTTPS` hostname/SAN, kiểm `CN == AEGIS-BLD-A`, và ép chặt `HELLO`/`SERVER_HELLO` lặp lại đúng `nonce` và `serverId` **trong phiên TLS đó** (từ chối nếu thiếu/`null`) — tương đồng trên ESP32-S3 (`certs/aegis-ca.crt`); phúc đáp UDP giả mạo không thể chuyển hướng client (kiểm thử T-24/C13, `ClientMtlsAndDiscoveryTest`).

**Durable-first phía client.** `AlertClientEngine.handleAlert` xử lý push theo thứ tự đã được peer-review xác nhận từng dòng: kiểm tra `DedupIndex.seen` (seed từ inbox bền vững khi khởi động, kể cả tombstone) → nếu trùng: re-ACK idempotent để server ngừng retry nhưng **không hiển thị lại**; nếu mới: `inbox.store(a)` commit bền vững **trước**, rồi `fireAlert(a, true)` thông báo UI, rồi `sendAckReceived`, rồi `markAckReceivedSent`. Gửi ACK thất bại để lại dòng `ack_received_sent_at IS NULL`, được `resendPendingAcks()` gửi lại khi reconnect — crash giữa commit và ACK không mất xác nhận. `InboxStore` áp dụng trên mọi kết nối cục bộ: `journal_mode=WAL`, `synchronous=FULL`, `busy_timeout=5000`, ghi bằng `BEGIN IMMEDIATE` [4]. `ACK_USER` là thao tác riêng từ nút bấm UI: mark bền vững trước, gửi sau, offline thì pending; không bao giờ suy ra từ ACK_RECEIVED. Hủy được xử lý bằng tombstone (`applyCancel` chỉ nhận revision ≥ revision đã lưu và > cancel_revision trước đó; alert chưa biết vẫn tạo tombstone chặn push stale về sau). Reconnect gửi `SYNC_REQUEST` kèm `knownRevisions` rồi nhận `SYNC_RESULT` (alerts + tombstones); xác thực bị từ chối (`ok=false`) là lỗi vĩnh viễn, fail-fast không retry.

#### 3.3.4 Dashboard digital twin, Trung tâm Chỉ huy v2 và ứng dụng Desktop JavaFX

Dashboard là ứng dụng web độc lập (Vite 8 + Three.js 0.187 [7]), không mở backend riêng, tổ chức thành **7 tab** (`Twin` · `Sự cố` · `Chaos` · `Báo cáo` · `Phễu` · `Vận hành` · `Quản trị`): `src/data.js` giữ hợp đồng `status/1` và quy tắc severity chuẩn tắc (phản chiếu `ZoneStatus.deriveSeverity` của server), `src/ws.js` quản lý kết nối WebSocket với backoff reconnect 1s → 15s + jitter và chế độ MOCK sau 3 lần kết nối thất bại (badge `MOCK FEED`, tự chuyển về LIVE khi nối lại server); `src/three/` dựng tòa nhà 10 tầng × 4 zone bằng Three.js kèm **Eco GPU Mode** và **Night Sky Dome**, **đổi màu đỏ nhấp nháy + beacon cảnh báo theo `activeAlerts`/`userAcknowledged`**, hiển thị **tooltip 40 phòng thật** và cho phép **click trực tiếp phòng 3D để chọn đích phát trên tab Operator**, đồng bộ độc lập `aria-pressed` cho các nút HUD 3D (Cutaway/Explode/Night + Overview reset), khắc phục xung đột cache vật liệu `camera.js` ↔ `statusViz.js`, gộp duy nhất **1 Legend 5 trạng thái có `INFO #38bdf8`**, đạt **0 console error / 0 Three.js warning** và **100% song ngữ VI/EN** (SOP, Escalate, tooltip 3D); `src/funnel.js` nhận bộ đếm `received`/`acknowledged` thật từ server (không double-count sau retry); `src/replay.js` phát lại timeline incident chỉ đọc; `src/chaos.js` cung cấp ba lệnh chaos trên mock feed (DROP_ACK, DELAY_ACK, DISCONNECT) phục vụ trình diễn khi chưa có server thật; `src/reports.js` xuất báo cáo/CSV; `src/events.js` quản lý event store và bộ lọc Audit khớp chuỗi sự kiện thật của server (bao gồm `FORBIDDEN`, `HA_PROMOTED`, `RECOVERY`, `SESSION_TTL_EXPIRED`); tab Quản trị bổ sung tìm kiếm/lọc tầng trên toàn bộ 480 thiết bị, nút đăng xuất Admin (`POST /api/admin/logout`) và kiểm định chuỗi băm SHA-256. Kiểm chứng logic, Eco GPU, Night Sky Dome, Operator Bearer, Admin search/logout, Audit Verify UI, huy hiệu cảm biến `KY-026`/`MQ-2`, bảng `Facility Reports`, nút xuất Biên bản Hậu kiểm HTML/CSV và song ngữ VI/EN bằng `npm test` (**68 test**, `node --test`: `i18n.test.js` 11 + `logic.test.js` 57); build production bằng `npm run build` ra `dist/` (Vite 8.3.8 OK, 0 console error).

**Nâng cấp Trung tâm Chỉ huy v2 & Hoàn thiện Mức 1 (100% Java end-to-end, ADR 0001 & ADR 0002).** Để đáp ứng trọn vẹn nhu cầu vận hành thực tế của tòa nhà văn phòng (từ sự cố hằng ngày như cúp điện, rớt mạng, rò rỉ nước ở mức `WARNING` đến sơ tán `CRITICAL`) và loại bỏ hoàn toàn lệ thuộc cầu nối Python trong `./run`, toàn bộ lệnh đọc/ghi điều hành và quản trị được hợp nhất lên duy nhất cổng TLS `:9443` (`TEMPLATE_LIST`, `ADMIN_QUERY` giới hạn ngân sách khung `<= 50 KiB` với tìm kiếm/đếm trực tiếp DB `totalCount`/`query`/`floorNumber`, `ADMIN_DEVICE_ENROLL`, `ADMIN_DEVICE_TOGGLE`, `ADMIN_USER_TOGGLE`):

- **Cầu nối Java tích hợp sẵn (`WebBridgeServer`, `127.0.0.1:9445`) & `JavaFleetManager`:** thay thế hoàn toàn cầu nối Python khi chạy thực tế, chuyển tiếp lệnh trình duyệt qua `LoopbackEbspClient` ghim chứng chỉ tới `:9443` với kiểm tra Origin allowlist, **heartbeat nền giữ sống phiên Admin**, giới hạn **`adminSessions <= 32`** + endpoint **`POST /api/admin/logout`**, tìm kiếm thiết bị DB & **`GET /api/admin/audit/verify`**, **xác thực bắt buộc cho `/api/fleet/*`**, tái dùng phiên đọc Roll-Call qua kiểm mật khẩu HMAC hằng thời gian và khối `try/catch/finally` trả JSON lỗi chuẩn (không còn `RemoteDisconnected`). `JavaFleetManager` mô phỏng đội thiết bị bằng virtual threads và tự động bảo lưu 3 thiết bị thật tầng 5 (`DEV-A-F05-A-01`, `DEV-A-F05-A-02`, `DEV-A-F05-B-01`).
- **SOS bền vững qua server restart & đánh sạch lỗi biên P2 server (`Tier1PolishTest`):** báo cáo `DEVICE_SOS` được lưu dạng JSON có cấu trúc vào `audit_events` và `StatusFeedService.init()` tự động tái nạp trong cửa sổ **30 phút** (`SOS_TTL`) sau khi server khởi động lại (giữ nguyên schema 26 bảng SQLite và bộ lọc tầng cho `FLOOR_MANAGER`). Đồng thời, tầng server hoàn thiện guard `AND state='ACTIVE'` cho `applyUpdate`/`applyCancel`, tách bạch hoàn toàn quyền toàn tòa nhà (`floorId == null`) với quyền theo tầng trong `RbacService`, đóng sạch `SSLSocket` khi handshake lỗi, giới hạn header HTTP upgrade của WebSocket (`64 dòng / 16 KiB`) & control frame RFC 6455 (`<= 125 B`), chỉ mục O(k) `FanoutEngine.resumeDevice` đẩy retry ngay khi nối lại, gửi `AUTH_RESULT` trước `operatorOnline`/`deviceOnline` kèm guard `isClosed()`, hoán đổi `volatile Topology` nguyên tử trong `StatusFeedService.refreshTopology` và ghi nhận metric `aegis_slow_client_drops_total` từ `ClientSession`.
- **Ứng dụng Desktop JavaFX `OperatorApp` (`.\run.cmd operator-ui auto`, auto-skip build trên Windows):** bảng điều khiển 3 tab tiếng Việt tối màu chạy độc lập trên máy thứ hai qua LAN mà không cần truy cập tệp SQLite — gồm *`1. Phát lệnh & Điểm danh`* (9 mẫu SOP song ngữ VI/EN, 40 nhãn phòng thật, dropdown hiển thị rõ `"— Toàn tầng —"`, bảng điểm danh đích danh thiết bị chưa xác nhận `ACK_USER`, `Cập nhật (UPDATE)`, nút **`Báo an toàn (ALL-CLEAR)`** thực hiện lệnh kép `ALERT_CANCEL` + `INFO/ALL_CLEAR` 10 phút khớp CAP 1.2 `<responseType>AllClear</responseType>`), *`2. Báo cáo SOS`* (nhận `DEVICE_SOS` bền vững qua restart kèm tên phòng xác thực từ phiên TLS và nút **`⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)`**), và *`3. Quản trị hệ thống (Admin)`* (tìm kiếm trên 480 thiết bị kèm thông báo cắt gọn `150/N` theo ngân sách `ADMIN_QUERY <= 50 KiB`, phê duyệt/thu hồi grant, **Device Enrollment** sinh secret ngẫu nhiên Argon2id trả đúng 1 lần, khóa user/device gọi `SessionRegistry.closeUser()` / `closeDevice()` **đóng socket TLS ngay lập tức — đo sống 3,5 ms** — và xem `audit_events` đã lọc sạch mọi hash).
- **Cải tiến Máy trạm Nhân viên JavaFX `ClientApp`:** giao diện tối có Hero Card đổi màu theo ưu tiên (`CRITICAL`/`EMERGENCY`/`WARNING`/`INFO`/`ALL_CLEAR` xanh lá), **`PopupActionController` tái sử dụng sạch qua nhiều chu kỳ popup `ACK_USER`**, **giữ ưu tiên popup cao hơn khi `SYNC` và chọn đúng dòng Hero Card tương ứng**, hiển thị tên phòng/tầng thật từ `AUTH_RESULT` (ví dụ `F05-B — Văn phòng Kinh doanh`), âm thanh cảnh báo không deadlock AWT (`javax.sound.sampled`), tự động đóng popup khẩn cấp khi nhận `CANCEL_PUSH`, xác nhận không chặn UI (`✓ XÁC NHẬN AN TOÀN / ĐÃ ĐỌC`), **dòng trạng thái SOS chuyên biệt** cho nút **`🆘 BÁO SỰ CỐ / SOS`** hai chiều và tự chuyển đổi HA failover. Web Command Center được nâng cấp đồng bộ đầy đủ các chức năng tương đương với 100% song ngữ VI/EN.

**Ứng dụng cài đặt Flutter Native đa nền tảng (`aegis-app/` · ADR-0004), `Facility Report` 26 bảng (ADR-0005) và Biên bản Hậu kiểm Sự cố:**
- **Một codebase Flutter Native nối thẳng EBSP/2.0 TLS/UDP (`dart:io`, ADR-0004):** Thay vì dựng Flutter Web (bị sandbox trình duyệt chặn raw TCP/TLS Socket và UDP Discovery/Multicast) hay viết lại server Java 24, module mới `aegis-app/` sử dụng trực tiếp `SecureSocket` (ghim `certs/aegis-ca.crt`, SHA-256 `50d228bc...9634a`) và `RawDatagramSocket` (`:9999/:9998`), đóng gói thành **`AEGIS-EBS.app` (51,5 MB)** trên macOS (kèm tab **Máy chủ Mac** tích hợp **Pre-Flight 6 đèn xanh**, **QR IP Server**, nút **Demo sửa 1 byte Audit (Sandbox)** và tự chạy `gen-server-cert.sh --reissue-server` cập nhật IP SAN khi đổi mạng Nhà ↔ Hotspot mà giữ nguyên Internal Root CA), cùng workflow CI [`.github/workflows/release-apps.yml`](../../.github/workflows/release-apps.yml) tự build **`AEGIS-EBS-Windows-x64.zip`** và **`AEGIS-EBS-Android.apk`** (kèm `scripts/build-windows-app.ps1`). Ứng dụng Desktop hỗ trợ ẩn chạy nền System Tray / Menu Bar, *Launch at Login*, 4 tầng hiển thị cảnh báo (mức `CRITICAL` bung toàn màn hình đỏ đè mọi ứng dụng + nút **Tắt tiếng còi tạm thời 30s** giữ khóa `ACK_USER`), và **Test kết nối 4 bước** (TCP → TLS/Root CA/SAN → `SERVER_HELLO` nonce/RTT → `AUTH_DEVICE`). Kiểm chứng đạt **19/19 test PASS** (`flutter analyze` 0 issues, 18 unit/widget + 1 LIVE Dart↔Java 24 TLS 1.3 interop `live_interop_test.dart`).
- **Luồng `Facility Report` 2 chiều giữ nguyên 26 bảng (ADR-0005):** Bổ sung 3 lệnh additive (`REPORT_LIST`, `REPORT_STATUS_UPDATE`, `REPORT_UPDATE`, nâng EBSP/2.0 lên **40** loại thông điệp), tách báo sự cố vận hành (mất mạng, mất điện, rò nước, hỏng máy) khỏi `SOS Report`, phân tách phòng máy gửi (lấy cứng từ phiên TLS) với phòng/tài sản bị ảnh hưởng (báo hộ phòng mất mạng), hỗ trợ hàng đợi SQLite cục bộ khi ngoại tuyến và tái chiếu trạng thái trực tiếp từ `audit_events` — giữ nguyên **đúng 26 bảng** trên cả SQLite WAL lẫn PostgreSQL 18.3, tự động thừa hưởng SHA-256 Audit Hash-Chain, nhân bản HA, Scoped RBAC theo tầng (`<= 50 KiB`) và đồng bộ lên Web 3D (`FacilityReportProtocolTest` 4/4 PASS).
- **Biên bản Hậu kiểm Sự cố (`PostIncidentReportBuilder` & `PostIncidentExporter`) và Audit Tamper Sandbox:** `GET /api/reports/post-incident?alertId=<id>&format=html|csv` (bảo vệ Bearer + loopback TLS RBAC `401/403/404`, escape XSS, `PostIncidentReportTest` 4/4 PASS) và bộ xuất thuần Dart ngay trong `CommandConsoleScreen` (hoạt động từ mọi máy Windows/Mac trong LAN) xuất biên bản HTML chuẩn in/PDF và CSV UTF-8 BOM tổng hợp siêu dữ liệu cảnh báo, độ trễ `p50/p95/p99`, bảng **Safety Roll-Call**, SOS cảm biến/Facility Reports và **Con dấu toàn vẹn SHA-256 Audit Hash-Chain**. Song song đó, `./run demo tamper-check` (`scripts/demo_audit_tamper.py`) tạo bản sao read-only WAL-safe của `aegis.db`, chứng minh trigger chặn `UPDATE`, gỡ trigger chỉ trên bản sao tạm và sửa đúng 1 byte ở `seq=6` (`'SUSPECT' → 'SUSPECt'`) để `AuditVerifyMain` bắt `exit 1 BROKEN`, sau đó xóa bản sao tạm và xác nhận `aegis.db` live nguyên vẹn từng byte (`VALID 10/10`).

#### 3.3.5 Thiết bị Zone Beacon trên ESP32-S3

Ngoài client JavaFX, đồ án có một client **phần cứng thật** để cảnh báo đến được người trong zone bằng đèn, còi và màn hình. Thiết bị dùng vi điều khiển ESP32-S3 (WiFi, 16 MB flash; bản biên dịch 28/12/2026 đã tích hợp cảm biến lửa `KY-026` & khí/khói `MQ-2` đạt **`8/8` env `pio run` PASS**, chiếm **RAM 18,0% = 58.988 B**, **Flash 21,0% = 1.374.663 B**) chạy firmware C++ (Arduino/PlatformIO, `firmware/zone-beacon`), tự cài đặt phía client của EBSP/2.0 trên `NetworkClientSecure`: tìm server bằng UDP broadcast `DISCOVER_EBS` (cổng 9999, kèm tùy chọn fallback IP tĩnh `AEGIS_FALLBACK_HOST` sau 3 lần miss), bắt tay TLS ghim **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`)** làm trust anchor duy nhất (đo sống **`282–319 ms`** ngày 25/12/2026, không bao giờ gọi `setInsecure()`, tương thích liền mạch cả khi server chạy `--reissue-server` đổi mạng LAN lẫn khi HA failover sang Standby), **kiểm chặt `SERVER_HELLO` `nonce`/`serverId` (từ chối khi thiếu/null hoặc lệch với `LinkResult::BadCert`)**, **đồng bộ đồng hồ UTC trực tiếp từ `SERVER_HELLO.serverTime`** (dùng thời điểm biên dịch cho bước kiểm hạn cert đầu tiên nên chạy được **100% LAN offline không cần Internet NTP**), đăng nhập `AUTH_DEVICE`, hiển thị `zoneLabel` cùng hướng dẫn sơ tán đầy đủ (kèm **màn hình xanh lá `ALL_CLEAR`**), gửi heartbeat và xử lý `ALERT_PUSH`/`CANCEL_PUSH` và `SYNC_RESULT`.

**Tích hợp cảm biến thật KY-026 (lửa) & MQ-2 (khí/khói) theo mô hình Local Pre-Alarm + HITL Escalation (ADR-0006):** Module `SensorManager` (`include/sensors.h`, `src/sensors.cpp`) giám sát đồng thời **KY-026** (`GPIO 14` chế độ `INPUT_PULLUP` an toàn khi rút dây, xác nhận khi `LOW` liên tục `>= 800 ms`; `GPIO 2` đọc analog) và **MQ-2** (`GPIO 1` tự hiệu chuẩn nền không khí sạch 15 giây đầu, chỉ kích hoạt khi `baselineMv >= 80 mV` để tránh báo giả khi rút dây và vượt `>= baselineMv + 350 mV` liên tục `>= 1500 ms`), kèm cooldown độc lập 60 giây cho từng cảm biến. Khi cảm biến vượt ngưỡng, Zone Beacon **lập tức bật Local Pre-Alarm tại phòng** (còi + LED đỏ + khung đỏ TFT `"CANH BAO CAM BIEN"`, cho phép người tại chỗ chạm/nhấn ACK tắt còi cục bộ; tự tắt sau 60 s) **đồng thời** gửi `DEVICE_SOS` (`reportType="SOS"`, `kind="SENSOR_FIRE"` hoặc `"SENSOR_GAS"` kèm số đo thực tế) về trung tâm chỉ huy chờ **Operator** xác minh và bấm **1-chạm `Escalate`** — bảo toàn 100% bất biến phân quyền (thiết bị không bao giờ tự broadcast sang thiết bị khác). Toàn bộ `firmware/zone-beacon` (1/1) và `firmware/hw-test` (7/7: `buoc4-led`, `buoc5-nut`, `buoc6-coi`, `buoc7-man-hinh`, `buoc8-ky026`, `buoc9-mq2`, `tong-hop`) biên dịch **8/8 PASS** (`verify-2026-12-28.log`). Thiết bị tuân theo cùng nguyên tắc durable-first như `AlertClientEngine`: cảnh báo được ghi bền vững vào hệ thống tệp **LittleFS (`/inbox.json`)** trên flash **trước** khi gửi `ACK_RECEIVED` (đã chứng minh **H10 hard-reset offline** đọc lại 15 cảnh báo từ flash `3,26 s` trước khi vào Wi-Fi khi tắt server); `ACK_USER` do người bấm nút được lưu bền vững trước rồi mới gửi, và được gửi lại sau khi nối lại cho tới khi server trả `COMMAND_RESULT` thành công. Kết nối lỗi được thử lại theo backoff lũy tiến có jitter ±25%; **sau 2 lỗi TLS liên tiếp (`TLS_FAILS_BEFORE_REDISCOVER = 2`), thiết bị tự tái khám phá nút Standby HA** (đã kiểm chứng trên board thật: Primary bị `kill -9` → Standby thăng cấp `2,91 s` → ESP32 khám phá `:19443` trong `3,05 s`, xác minh chứng chỉ riêng của Standby qua cùng `aegis-ca.crt` trong `282 ms`, lên `ONLINE` trong **`3,63 s`** và hoàn tất `SYNC_RESULT` trong `3,83 s`, 0 mất tin, chuỗi audit `14/14 VALID` — lưu đầy đủ tại `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`), và nếu gặp `AuthFailed` thiết bị tự thử dò lại mỗi **30 giây**.

Thiết bị cũng vào nhóm multicast `239.10.10.10:9998` (Bài 8) và kiểm **scoped `ALERT_HINT`** theo đúng quy tắc của client JavaFX (chữ ký Ed25519 bao phủ `floorNumber`/`zoneCode`, cửa sổ 30 giây, lọc bỏ hint ngoài phạm vi phòng/tầng của thiết bị) trước khi gửi `SYNC_REQUEST`.

**Hình 3.9.** Mô phỏng giao diện thiết bị Zone Beacon bằng HTML (`docs/hardware/zone-beacon-simulator.html`; hình minh họa dựng theo logic firmware, **không phải ảnh chụp thiết bị thật**).

![Mô phỏng Zone Beacon](../hardware/zone-beacon-simulator.png)

**Bảng 3.12.** Linh kiện và chân nối của Zone Beacon (ESP32-S3).

| Thiết bị | Chân ESP32-S3 | Vai trò |
|---|---|---|
| LED đỏ / vàng / xanh (mỗi LED qua 220 Ω) | GPIO 4 / 5 / 6 | Mức ưu tiên và trạng thái mạng |
| Nút XÁC NHẬN | GPIO 7 | `ACK_USER` |
| Nút SOS | GPIO 18 | Giữ 3 giây gửi `DEVICE_SOS` |
| Còi chủ động 2316, đóng ngắt bằng S8050 qua 1 kΩ | GPIO 15 | Âm báo theo mức ưu tiên |
| Màn hình TFT ILI9341 240×320 (SPI) | CS 10, DC 9, RST 8, SCK 12, MOSI 11, MISO 13 | Hiển thị nội dung cảnh báo |
| Cảm ứng điện trở XPT2046 (chung bus SPI) | CS 16, IRQ 17 | Nút xác nhận trên màn hình |
| Cảm biến lửa hồng ngoại KY-026 | DO: GPIO 14 (`INPUT_PULLUP`) · AO: GPIO 2 | Phát hiện ngọn lửa (`LOW >= 800 ms`) → **Local Pre-Alarm** + `SENSOR_FIRE` SOS |
| Cảm biến khí/khói MQ-2 | AO: GPIO 1 | Hiệu chuẩn nền 15 s (`>= 80 mV`), vượt `+350 mV >= 1500 ms` → **Local Pre-Alarm** + `SENSOR_GAS` SOS |

**Thể hiện cảnh báo.** Thiết bị luôn hiển thị một cảnh báo: cảnh báo chưa xác nhận trước, trong nhóm đó mức ưu tiên cao hơn trước. CRITICAL làm LED đỏ nháy nhanh và còi kêu 5 tiếng ngắn lặp mỗi 3 giây; EMERGENCY: đỏ nháy, 3 tiếng; WARNING: vàng nháy, 2 tiếng chậm lặp mỗi 8 giây; INFO: vàng nháy chậm, một tiếng không lặp. Còi im ngay khi có xác nhận; sau đó đèn mức tương ứng sáng đứng cho tới khi cảnh báo bị hủy hoặc hết hạn. Font của màn hình không có dấu tiếng Việt nên tiêu đề và hướng dẫn được bỏ dấu khi vẽ; dữ liệu gốc trong inbox giữ nguyên.

**Kết quả thử trên thiết bị thật (nền tảng 22/12/2026 & hoàn thiện Tier-2 25/12/2026).** Với server `./run` chạy trên máy phát triển và board ở zone F05-A (`DEV-A-F05-A-02`): cảnh báo CRITICAL mô phỏng tới đúng board (server báo `deliveryCount` 12 cho cả zone), còi, LED và màn hình hoạt động đúng; xác nhận bằng nút cứng và bằng chạm màn hình đều được server ghi nhận (`aegis_ack_received_total` và `aegis_ack_user_total` tăng, bảng `device_acks` có bản ghi `RECEIVED` và `USER`); giữ nút SOS 3 giây khiến server ghi `SOS from device … floor 5 zone F05-A` và board hiển thị "DA GUI SOS"; hủy cảnh báo làm board chuyển về cảnh báo còn hiệu lực kế tiếp rồi về màn hình chờ. **Kịch bản mất kết nối (`H09`):** tắt tiến trình server khi cảnh báo WARNING chưa được xác nhận, người dùng bấm xác nhận lúc server tắt (board vẫn hiện cảnh báo và ghi nhận), bật lại server: board tự tìm lại server, nối TLS và gửi `ACK_USER`; cơ sở dữ liệu có đúng một bản ghi `USER` cho thiết bị, trạng thái giao nhận `ACKNOWLEDGED`. Các thiết bị còn lại của zone là thiết bị mô phỏng nên ở trạng thái `FAILED`, đúng kỳ vọng. **Ở vòng kiểm chứng Tier-2 ngày 25/12/2026 (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`), nhóm đã đóng trọn 12/12 hạng mục `H01–H12` + bài thử Active-Standby HA `kill -9` vật lý:** `EMERGENCY` (`GAS_LEAK`, `232,4 ms`), `Auto-Expiry` 15 s TTL (`ACK_CANCEL` `200,5 ms`), `H10` hard-reset/mất điện hoàn toàn offline (nạp 15 cảnh báo từ LittleFS flash trong `3,26 s` trước khi vào Wi-Fi, 0 mất tin, `20/20 VALID` audit) và chuyển đổi HA Primary→Standby trong **`3,63 s`** (`282 ms` xác minh leaf cert riêng của Standby bằng cùng `certs/aegis-ca.crt`, `SYNC` `3,83 s`, 0 mất tin, `14/14 VALID` audit).

**Multicast.** Board nhận hint multicast thật của server và từ chối các gói giả, phát lại, quá hạn. Điều này phụ thuộc router: khi router đặt Multicast Mode = Snooping, 0/100 gói `239.10.10.10` tới board; đổi sang Disable thì 50/50 gói tới. Khi multicast bị chặn, cảnh báo không mất vì vẫn đi qua TLS.

**Hạn chế.** Chân 5V của board không ra điện khi cấp nguồn qua cổng COM (đã dò bằng LED thử) nên còi được cấp từ chân 3V3 (chạy được, tiếng nhỏ hơn); thiết bị cần hiệu chỉnh cảm ứng một lần; cảm biến `MQ-2` đo độ lệch điện áp mV tương đối sau 15 giây hiệu chuẩn nền (không thay thế đầu báo khí/cháy công nghiệp hiệu chuẩn ppm); mốc phần cứng thật **`12/12` `H01–H12` + HA `3,63 s`** là kết quả đo của bản Zone Beacon lõi ngày `25/12/2026` (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`), còn bản firmware mở rộng cảm biến `KY-026`/`MQ-2` đã biên dịch sạch **`8/8` env `pio run` PASS** và sẵn sàng thực hiện phép thử bàn vật lý trước buổi bảo vệ; mã thiết bị và Internal Root CA (`certs/aegis-ca.crt`) được nhúng lúc biên dịch nên chưa có cấp phát hàng loạt hay OTA ký số. Chi tiết, sơ đồ nối dây và hướng dẫn nạp firmware: `docs/hardware/ZONE-BEACON.md`; danh mục linh kiện kèm link mua và hướng dẫn lắp từng bước trên breadboard: `docs/hardware/parts/`.

### 3.4 Hướng dẫn biên dịch và chạy

Trình tự dưới đây tái lập được từ máy sạch (chi tiết đầy đủ trong `docs/guides/BUILD.md`; CI chạy đúng các lệnh này trên ubuntu-latest). Mọi lệnh chạy từ thư mục gốc repository.

**Bước 1 — Cài môi trường.** macOS (Homebrew): `brew install maven` (kéo theo OpenJDK), tùy chọn `brew install --cask temurin@24` để đúng JDK 24 như CI, `brew install node` (Node 26.x); sqlite3 có sẵn. Linux (Ubuntu/Debian): `sudo apt-get update && sudo apt-get install -y maven sqlite3 git`, cài Temurin 24 (adoptium.net) và Node 26 (nodejs.org hoặc nvm). Kiểm tra: `mvn -version` phải thấy JDK ≥ 24 (Maven có thể chạy trên JDK khác `java -version`).

**Bước 2 — Build và test toàn reactor.**

```bash
mvn -B -ntp verify
```

Kết quả mong đợi `BUILD SUCCESS`; số liệu test chính xác đọc từ XML trong `<module>/target/surefire-reports/` (cờ `-q` ẩn số liệu console). Kiểm kê test hiện hành của mã nguồn xem Bảng 3.14. Lệnh tắt: `./scripts/dev.sh` = `mvn -q -DskipTests package`; `./scripts/test.sh` = `mvn -q test`.

**Bước 3 — Dashboard.**

```bash
cd aegis-dashboard
npm ci            # cài đúng package-lock.json
npm run build     # production vào dist/ (Vite 8.3.8 OK; cảnh báo chunk > 500 kB của Three.js là benign)
npm test          # 68 test (logic 57 + i18n 11: 7 tab, Eco GPU, Night Sky Dome, cảm biến KY-026/MQ-2, Biên bản HTML/CSV)
cd ..

# Ứng dụng Flutter Native (macOS AEGIS-EBS.app 51,5 MB + kiểm thử):
cd aegis-app && flutter analyze && flutter test && cd ..
./run app                  # Mở AEGIS-EBS.app (thêm --build để đóng gói lại bản Release)
./run demo tamper-check    # Kiểm chứng an toàn sửa 1 byte Audit trên bản sao tạm (không chạm aegis.db live)
```

**Bước 4 — Tạo CSDL demo 26 bảng.**

```bash
./scripts/initdb.sh                 # tạo aegis.db ở gốc repo; thêm --force nếu ghi đè DB cũ
```

Script in `TABLES=26` và chạy `PRAGMA foreign_key_check` sạch. **Lưu ý:** script từ chối ghi đè tệp DB đã tồn tại nếu không truyền tường minh `--force` (cờ `--force` mới `rm -f` tệp DB cũ trước khi tạo — không trỏ vào DB thật). Server cũng tự khởi tạo schema qua `MigrationRunner` khi chạy; `seed_demo.sql` chỉ dùng cho chế độ dataset offline (MODE 2 trong chú thích đầu file — hash placeholder, không xác thực được; không nạp chồng lên DB server đã seed vì sẽ chặn mọi đăng nhập).

**Bước 5 — Sinh chứng chỉ PKI nội bộ 2 tầng (Internal Root CA).**

```bash
./scripts/gen-server-cert.sh        # certs/aegis-ca.crt/.p12 + certs/aegis-server.p12 + aegis-truststore.p12
```

keytool sinh PKI 2 tầng gồm **Internal Root CA** (`certs/aegis-ca.p12`/`.crt`) và chứng chỉ lá RSA 2048 cho nút Primary (`certs/aegis-server.p12`, `CN=AEGIS-BLD-A`, `EKU=serverAuth,clientAuth`, SAN DNS/IP, keystore PKCS12, mật khẩu mặc định `aegis-demo`) cùng `certs/aegis-truststore.p12` chứa Root CA; hỗ trợ `--node standby` cho nút Standby HA và `--client-cert` (`EKU=clientAuth`) cho mTLS — vật liệu demo/lab, đã gitignore.

**Bước 6 — Chạy server (hoặc dùng 1 lệnh `./run` / `.\run.cmd`).**

```bash
mvn -q -DskipTests package
mvn -q -pl aegis-server dependency:build-classpath -Dmdep.outputFile=cp.txt
java -cp "aegis-server/target/classes:aegis-core/target/classes:aegis-persistence/target/classes:aegis-protocol/target/classes:aegis-network-lab/target/classes:$(cat aegis-server/cp.txt)" \
  aegis.server.ServerMain --db aegis.db --keystore certs/aegis-server.p12 --storepass aegis-demo
```

Server lắng nghe 9 dịch vụ mạng: EBSP/2.0 TLS `:9443`, feed `status/1` `:9444`, Java `WebBridgeServer :9445` (khi dùng `./run`, không dùng cầu nối Python), TLS RMI `:9446`, HTTP CAP/Metrics `:9447`, HA TLS `:9448` (khi bật HA), TLS `AlertArchive :9449`, UDP discovery `:9999` và multicast `:9998`; mặc định tự seed thế giới demo (tòa AEGIS-BLD-A, 10 tầng × 4 zone × 12 thiết bị = 480 thiết bị `DEV-A-F{nn}-{A..D}-{01..12}`; operator `admin`/`secops`/`floor7`/`employee` với mật khẩu demo tương ứng `*-demo-secret`, credential thiết bị `device-demo-secret` — toàn bộ là giá trị công khai chỉ dùng lab). Các tùy chọn: `--tls-port --ws-port --building --devices-per-zone --no-seed --heartbeat-ms --retry-base-ms --require-mtls --ws-tls --db-type postgres`.

**Bước 7 — Chạy client JavaFX (máy trạm).**

```bash
mvn -pl aegis-client javafx:run -Djavafx.args="--host localhost --port 9443 \
  --device-id DEV-A-F05-A-01 --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 \
  --truststore-password aegis-demo --inbox client-inbox.db --sound"
```

*(Lưu ý: `javafx:run` chạy với working directory là `aegis-client/`, nên đường dẫn truststore dùng `../certs/aegis-truststore.p12` và phải truyền `--device-secret device-demo-secret` khớp DB seed.)* Client hiển thị banner SIMULATION/TRAINING vĩnh viễn, Hero Card đổi màu ưu tiên, popup cảnh báo (không hiển thị lại bản trùng), nút xác nhận gửi `ACK_USER` tách biệt và nút `🆘 BÁO SỰ CỐ / SOS`; `--sound` bật beep (mặc định tắt). Cần màn hình thật; phần logic/engine chạy headless được trong test.

**Bước 8 — Chạy simulator tạo tải (100 client mô phỏng).**

```bash
mvn -pl aegis-simulator org.codehaus.mojo:exec-maven-plugin:3.2.0:exec \
  -Dexec.executable=java -Dexec.args="-classpath %classpath aegis.simulator.SimulatorMain \
  --agents 100 --scenario mixed --seed 42 --host localhost --port 9443 \
  --device-secret device-demo-secret \
  --truststore ../certs/aegis-truststore.p12 --truststore-password aegis-demo --duration 30"
```

Bắt buộc dùng `exec:exec` (fork JVM riêng, working directory `aegis-simulator/` nên dùng `../certs/aegis-truststore.p12`) vì `SimulatorMain` gọi `System.exit` với mã 0/1/2 — `exec:java` sẽ giết Maven giữa chừng. Kịch bản: `clean | lossy | delayed | duplicate | flaky | mixed` (Bảng 3.18); mặc định agents=100, seed=42, duration=20s, stagger=5ms, định danh `SIM-DEV-0001…`. Đội simulator dùng credential mô phỏng và phải được server demo cho phép (demo mode + allowlist thiết bị) trước khi chạy tải; cờ `simulation` trong payload không phải ranh giới bảo mật. Kết thúc in bảng tổng kết `SimStats` (connects, reconnects, alerts received, duplicate pushes, ACK sent/dropped/delayed, disconnects, SYNC requests, heartbeats, auth rejections).

**Bước 9 — Phòng thí nghiệm mạng và benchmark.**

```bash
mvn -q -pl aegis-network-lab compile exec:java \
  -Dexec.mainClass=aegis.networklab.LabMain -Dexec.args="bench --subscribers 8 --messages 200 --iface en0"
```

Các lệnh khác: `probe` (thử multicast thật), `serve` (discovery + TLS lab), `discover`, `publish`, `subscribe`, `archive-serve`/`archive-fetch` (Bài 6) — hướng dẫn đầy đủ trong `aegis-network-lab/src/main/resources/lab-guide.md`. Benchmark ghi báo cáo JSON/MD (bản đo thật ngày 24/12/2026 trên `en0` đã được lưu tại `docs/evidence/benchmark/fanout-report.json`, trích ở mục 3.5.6). Trên một host macOS, probe multicast loopback trên `lo0` có thể thất bại — truyền `--iface en0` để kiểm chứng multicast thật hoặc để `FallbackHintBus` chuyển sang unicast UDP.

**Bước 10 — Chạy dashboard.**

```bash
cd aegis-dashboard && npm run dev     # http://localhost:5173, tự nối ws://localhost:9444
# hoặc sau khi build: npm run preview
```

Chưa có server thì dashboard chạy MOCK FEED (badge hiển thị rõ); có server thì nhận snapshot/delta thật và tô màu digital twin theo trạng thái phân phối.

**Chạy test từng module và đếm số liệu.** Từ gốc repo, dùng `-am` để Maven tự build module thượng nguồn: `mvn -B -ntp -pl aegis-protocol test`, `mvn -B -ntp -pl aegis-core -am test`, … (tương tự cho persistence/server/client/simulator/network-lab). Đếm chính xác từ surefire XML: `grep -h "tests=" <module>/target/surefire-reports/*.xml`. Lưu ý quy trình: chạy `-pl` không `-am` sẽ resolve module phụ thuộc từ jar đã install trong `~/.m2` — kết quả có thể lệch nếu jar cũ; nghiệm thu nên chạy toàn reactor hoặc `-am` (khuyến nghị R0 của peer-review server).

**Ngân sách fresh install (NFR-015).** Bảng 3.13 là ngân sách tham khảo trên máy sạch, mạng bình thường (theo `docs/guides/BUILD.md`) — đây là **ước tính lập kế hoạch**, không phải số đo; phép đo fresh install thật (T-30) ghi nhận ở mục 3.5.2.

**Bảng 3.13.** Ngân sách thời gian fresh install (ước tính tham khảo, không phải số đo).

| Bước | Thời gian ước tính |
|---|---|
| Cài JDK 24 + Maven + Node 26 + sqlite3 | 5–10 phút |
| `mvn -B -ntp verify` lần đầu (tải dependency + test toàn reactor) | 5–10 phút |
| `npm ci && npm run build` (dashboard) | 1–2 phút |
| `scripts/initdb.sh` (26 bảng) | < 1 giây |

CI đặt `timeout-minutes: 30` để bám NFR-015; các lần build sau nhanh hơn nhờ cache Maven `~/.m2` và npm `~/.npm`.

**Xử lý sự cố thường gặp** (theo `docs/guides/BUILD.md` §5): `invalid target release: 24` → JDK < 24, cài Temurin 24+ và kiểm tra `mvn -version`; `npm ci` lỗi EUSAGE/lockfile → chạy `npm install` đồng bộ lockfile; cảnh báo `native access` của sqlite-jdbc trên JDK mới là benign; cảnh báo chunk > 500 kB khi vite build là benign (Three.js bundle lớn); file `aegis.db-wal`/`aegis.db-shm` là sidecar WAL, đã gitignore, không commit; test persistence chạy song song phải dùng `@TempDir` DB riêng, không trỏ chung một file.

### 3.5 Kiểm thử và kết quả thực nghiệm

Chiến lược kiểm thử của đồ án gồm năm tầng: (i) unit test logic thuần (core, protocol) viết theo TDD với Clock/RNG tiêm được; (ii) integration test persistence trên SQLite thật (`@TempDir` DB riêng mỗi test) và server trên TLS loopback thật; (iii) ma trận 30 bài kiểm thử chấp nhận T-01…T-30 ánh xạ tới module/lệnh trong `docs/report/TEST-PLAN.md`; (iv) 16 kịch bản chaos C01…C16 tiêm lỗi có seed tái lập được; (v) peer-review độc lập từng module kèm probe đối kháng chạy thật. Mọi kết quả định lượng trình bày trong báo cáo đều kèm runId/commit SHA/máy đo (`docs/evidence/`); các phép đo mở rộng chưa thực hiện được nêu rõ là hướng phát triển, không suy diễn.

#### 3.5.1 Kiểm kê test và kết quả unit/integration

**Kiểm kê test hiện hành (kiểm chứng độc lập ngày 28/12/2026 tại `docs/evidence/verify/verify-2026-12-28.log`).** Toàn hệ sinh thái đạt **`730 / 730` test tự động PASS (`0` fail, `0` error, `0` skip)**: gồm **`618` lượt test Java** qua `mvn -q verify` (đếm từ Surefire XML của 7 module, gồm `aegis-protocol` **58** [40 loại thông điệp], `aegis-core` **76**, `aegis-persistence` **81** [26 bảng, **5/5** native PostgreSQL 18.3], `aegis-network-lab` **67** [đã khử trùng lặp `(subscriber, seq)` trên macOS 2 tuyến trong `FanoutBenchmark`], `aegis-server` **207** [`PostIncidentReportTest` **4/4**, `FacilityReportProtocolTest` **4/4**, `WebBridgeServerTest` **13/13**, **2/2** native PG 18.3 kèm `pg_try_advisory_lock`, **5/5** HA epoch/failover], `aegis-client` **109**, `aegis-simulator` **20**), **`68` test dashboard** (`node --test`: `i18n.test.js` 11 + `logic.test.js` 57, Vite 8.3.8 build OK, 0 console error), **`25` test kịch bản Python** (`test-task2.py` 14 + `test-admin-bridge.py` 11), và **`19` test Flutter (`aegis-app`)** (`flutter analyze` 0 issues, **18** unit/widget + **1** LIVE Dart↔Java 24 TLS 1.3 interop `live_interop_test.dart`, `AEGIS-EBS.app` 51,5 MB ghim đúng `aegis-ca.crt`), kèm **`8/8` env firmware ESP32-S3 `pio run` PASS** (RAM `18,0%` `58.988 B`, Flash `21,0%` `1.374.663 B` tích hợp KY-026 & MQ-2 + `hw-test` 7/7), **`./run demo tamper-check` PASS** (`seq=6` 1-byte flip → exit 1 `BROKEN`, live `aegis.db` giữ nguyên SHA-256 & `VALID 10/10`), và mốc đo phần cứng thật **12/12 `H01–H12` + HA failover `3,63 s` PASS** (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`), phân bố như Bảng 3.14. Các mốc lịch sử trước đó (`verify-347-h1h4`: 347/14, `verify-2026-12-01`: 407/22/19, `verify-2026-12-22`: 410/23/20, `verify-2026-12-24` Tier-1: 579, `verify-2026-12-25.log` Tier-2 nền: `663/663`, PR #23–#24: `695/695`) được giữ đầy đủ để truy vết tiến trình phát triển.

**Bảng 3.14.** Kiểm kê test hiện hành theo module (kiểm chứng độc lập `verify-2026-12-28.log`: **`730 / 730` PASS**).

| Module / Thành phần | Số lượt test (`28/12`) | Kết quả (Pass / Fail / Skip) | Nguồn đối chiếu |
|---|---:|---|---|
| `aegis-protocol` | 58 | 58 / 0 / 0 | `verify-2026-12-28.log` (EBSP/2.0 **40** loại thông điệp, framing `<= 64 KiB`) |
| `aegis-core` | 76 | 76 / 0 / 0 | `verify-2026-12-28.log` (RBAC, scheduler, retry, dedup) |
| `aegis-persistence` | 81 | 81 / 0 / 0 | `verify-2026-12-28.log` (**đúng 26 bảng** SQLite+PG, **5/5 native PG 18.3**, SHA-256 hash-chain) |
| `aegis-network-lab` | 67 | 67 / 0 / 0 | `verify-2026-12-28.log` (`FanoutBenchmarkTest` 8/8 đã khử trùng lặp macOS 2 tuyến, `discoverTrusted()`, TLS `AlertArchive`) |
| `aegis-server` | 207 | 207 / 0 / 0 | `verify-2026-12-28.log` (`PostIncidentReportTest` **4/4**, `FacilityReportProtocolTest` **4/4**, `WebBridgeServerTest` **13/13**, **5/5 HA**, **2/2 PG 18.3**, `AdminFrameBudgetTest` 7/7) |
| `aegis-client` | 109 | 109 / 0 / 0 | `verify-2026-12-28.log` (JavaFX `OperatorApp` & `ClientApp`, `HTTPS` SAN, mTLS, HA reconnect) |
| `aegis-simulator` | 20 | 20 / 0 / 0 | `verify-2026-12-28.log` (100-agent smoke, fault injection seed) |
| **Tổng Java (7 module)** | **618** | **618 / 0 / 0** | `mvn -q verify` (Surefire XML), **BUILD SUCCESS** |
| `aegis-dashboard` (Web 3D) | 68 | 68 / 0 / 0 | `node --test` (`i18n` 11 + `logic` 57) + Vite 8.3.8 OK (193 ms, 0 console error; Post-Incident & KY-026/MQ-2 badges) |
| Kịch bản Python (`scripts/test-*.py`) | 25 | 25 / 0 / 0 | `test-task2.py` (14) + `test-admin-bridge.py` (11) + `./run demo tamper-check` PASS |
| `aegis-app` (Flutter Native) | 19 | 19 / 0 / 0 | `flutter analyze` 0 issues · **18** unit/widget + **1** LIVE Dart↔Java 24 TLS 1.3 interop (`AEGIS-EBS.app` 51,5 MB) |
| **Tổng toàn hệ thống** | **730** | **730 / 0 / 0** | `docs/evidence/verify/verify-2026-12-28.log` (+ **`8/8` firmware `pio run` PASS** & mốc **`12/12` HW ESP32-S3 PASS**) |

**Ghi chú mốc lịch sử lưu trữ (`verify-347-h1h4` — 21/11/2026):** commit `f68f9e2` (khắc phục S-01…S-10) ghi nhận 338 test Java xanh; sau khi khắc phục 4 finding HIGH của backend-depth-audit (H1–H4), `verify-347-h1h4` ghi nhận **347 lượt Java + 14 test dashboard** (bảng lưu trữ bên dưới giữ nguyên để đối chiếu với 52 surefire XML lưu tại `docs/evidence/verify/<module>/`):

**Kết quả nghiệm thu `mvn -B -ntp verify` (mốc lưu trữ lịch sử `verify-347-h1h4`, 21/11/2026).** runId `verify-347-h1h4`, máy Apple M3 Pro (12 nhân, 18 GB RAM, arm64), macOS 15.7.3, Java 24.0.1; timestamp 2026-11-21T21:55Z; **BUILD SUCCESS**, 0 failure / 0 error / 0 skipped. Bằng chứng: `docs/evidence/verify/verify-summary.json` + surefire XML trong `docs/evidence/verify/<module>/`.

| Module | Tests (mốc 21/11) | Failures | Errors | Skipped |
|---|---|---|---|---|
| aegis-protocol | 56 | 0 | 0 | 0 |
| aegis-core | 73 | 0 | 0 | 0 |
| aegis-persistence | 59 | 0 | 0 | 0 |
| aegis-server | 65 | 0 | 0 | 0 |
| aegis-client | 43 | 0 | 0 | 0 |
| aegis-simulator | 20 | 0 | 0 | 0 |
| aegis-network-lab | 31 | 0 | 0 | 0 |
| **Tổng Java (lịch sử)** | **347** | **0** | **0** | **0** |
| aegis-dashboard (lịch sử) | 14 | 0 | 0 | 0 |

**Vòng khắc phục backend-depth-audit (H1–H4, HIGH).** Sau nghiệm thu 338, một audit tĩnh chuyên sâu độc lập (`docs/reviews/backend-depth-audit.md`, 35 finding) phát hiện 4 issue HIGH và chúng đã được sửa + kiểm chứng bằng test mới trong mốc 347: **H1** `scheduleRetry` và **H2** `markFailed` thêm guard pre-ack (`AND state IN ('PENDING','SENT','RETRY_SCHEDULED')`) giữ bất biến ACK-only-advances; **H3** re-auth trên session đã authenticated bị chặn (`ALREADY_AUTHENTICATED`) chống leak index `byDeviceId` cross-device; **H4** `WsConnection.sendText` chuyển sang bounded async writer (queue 256 + virtual thread) chống kẹt timer pool. Chi tiết file:dòng + test: `docs/reviews/backend-depth-audit-fixes.md`.

**Tiến triển test dashboard:** mốc đầu 21/11/2026 có **14/14** test (`test/logic.test.js`); mốc 01/12 tăng lên **22/22**; mốc 24/12 (Tier-1 baseline) đạt **43/43** (`35 logic + 8 i18n`); mốc nền Tier-2 25/12 đạt **52/52**; sau PR #24 đạt **61/61**; và mốc kiểm chứng độc lập 28/12/2026 đạt **68/68 pass** (`i18n.test.js` 11 + `logic.test.js` 57 — bổ sung huy hiệu cảm biến `KY-026`/`MQ-2`, bảng `Facility Reports` và xuất Biên bản Hậu kiểm HTML/CSV, 0 console error / 0 page error), Vite 8.3.8 build sạch.

**Khởi chạy nhanh 1 lệnh và kịch bản bảo vệ Hệ sinh thái 5+ thiết bị** (chi tiết 13,0 phút + phân vai TV1–TV4 xem `docs/guides/DEMO-DEFENSE-ECOSYSTEM.md` và `docs/guides/DEMO-DEFENSE-2MACHINES.md`):

```bash
# Máy 1 (MacBook — AEGIS-EBS.app Zero-CLI với Pre-Flight 6 đèn xanh & Auto-SAN --reissue-server, hoặc chạy CLI):
./run demo reset DEV-A-F05-A-02 DEV-A-F05-B-01 DEV-A-F05-C-01 DEV-A-F07-A-01
./run app                   # Mở AEGIS-EBS.app (51,5 MB) -> tab Máy chủ Mac -> Pre-Flight 6 đèn xanh
./run demo tamper-check     # Chứng minh an toàn phát hiện sửa 1 byte Audit (không chạm aegis.db live)

# Máy Windows / Android: tải AEGIS-EBS-Windows-x64.zip & AEGIS-EBS-Android.apk từ .github/workflows/release-apps.yml
# (hoặc chạy JavaFX cổ điển trên PowerShell: .\run.cmd operator-ui auto · .\run.cmd client DEV-A-F05-B-01 auto)
```

**Verify độc lập toàn hệ sinh thái (2026-12-28 — `docs/evidence/verify/verify-2026-12-28.log`) và đối chiếu mốc Tier-2 (`2026-12-25`):**
- **Mốc kiểm chứng mới nhất (`verify-2026-12-28.log`, 28/12/2026):** **`730 / 730` test tự động PASS** (`0` fail/err/skip) gồm **`618` Java** (`protocol` 58 [40 loại], `core` 76, `persistence` 81 [26 bảng, 5/5 PG], `network-lab` 67 [đã khử trùng lặp macOS 2 tuyến], `server` 207 [`PostIncidentReportTest` 4/4, `FacilityReportProtocolTest` 4/4, PG 2/2, HA 5/5], `client` 109, `simulator` 20) + **`68` Dashboard** + **`25` Python** + **`19` Flutter** (`18` unit/widget + `1` LIVE Dart↔Java 24 TLS 1.3 interop, `flutter analyze` 0 issues, `AEGIS-EBS.app` 51,5 MB khớp SHA-256 `aegis-ca.crt`), **`8/8` env firmware ESP32-S3 `pio run` PASS** (`zone-beacon` RAM **`18,0%`** `58.988 B`, Flash **`21,0%`** `1.374.663 B` tích hợp `KY-026`/`MQ-2` + `hw-test` 7/7), **`./run demo tamper-check` PASS** (`seq=6` 1-byte flip → exit 1 `BROKEN`, live `aegis.db` giữ nguyên SHA-256 & `VALID 10/10`) và 2 ảnh bằng chứng sống mới (`docs/evidence/app-v2/{web-3d-twin-v2,post-incident-report}.png`).
- **Mốc lưu trữ lịch sử Tier-2 (`verify-2026-12-25.log`, `25/12/2026` & PR #23–#24):** nền Tier-2 ghi nhận `663/663` (`586` Java / 83 XML + `52` dashboard + `25` Python); PR #23–#24 bổ sung `+32` test hồi quy (`+10` server, `+13` client, `+9` dashboard) đạt `695/695`; bản phần cứng lõi ESP32-S3 (`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`) đạt trọn vẹn **12/12 `H01–H12`** gồm `EMERGENCY` (`232,4 ms`), `Auto-Expiry` 15 s TTL (`ACK_CANCEL` `200,5 ms`), `H10` hard-reset LittleFS đọc 15 tin từ flash `3,26 s` trước Wi-Fi khi tắt server (`20/20 VALID` audit) và **Active-Standby HA `kill -9` failover trên board thật** (Standby lên `2,91 s` → ESP32 khám phá `:19443` `3,05 s`, TLS `aegis-ca.crt` `282 ms`, `ONLINE` **`3,63 s`**, `SYNC_RESULT` `3,83 s`, 0 mất tin, `14/14 VALID` audit chain, `./run archive` & `./run rmi` rc=0).
- **Smoke sống Active-Standby HA (`kill -9`) & `--require-mtls`:** Standby thăng cấp `UP/PROMOTED` trong **1,99 s** (`1.992,88 ms`, chuẩn), **2,39 s** (`2.390,52 ms`, bật `--require-mtls`) và **9,998 s** xuyên máy **Mac→Windows** (`402/402 VALID` chuỗi audit), 0 cảnh báo mất; CAP 1.2 ký W3C Enveloped XML-DSig RSA-SHA256 hợp lệ; `./run verify-audit` phát hiện chính xác 1 dòng bị sửa (exit 1, `seq=2`) và xác nhận `4/4` dòng nối tiếp `HA_PROMOTED` (exit 0); `./run rmi` không có client keystore bị từ chối `certificate_required` dưới `--require-mtls` và chạy `exit 0` với `--client-keystore`; các lệnh `--help` của `verify-audit`, `rmi`, `archive` đều thoát `0`.
- **Peer-review độc lập Tier-2 (`docs/reviews/tier2-hybrid-review.md`):** Round 1 phát hiện 14 finding (1 P0 mTLS EKU, 3 P1 split-brain/Python 3.12 CA/HA lock, 6 P2, 4 P3); toàn bộ 14/14 đã được sửa kèm regression test và Round 2 chốt **`PASS` (0 lỗi mở)**.

**Verify trước đó (Tier-1 baseline 2026-12-24 nhánh `main`):** 511 Java (76 XML) + 43 dashboard + 25 Python = 579 test (`verify-2026-12-24.log`). **Verify trước đó (2026-12-24 PR #18):** 444 Java + 23 dashboard + 21 Python = 488 test. **Verify trước đó (2026-12-22, Windows 11 x64):** 410/23/20. **Verify trước đó (2026-12-01):** 407/22/19. **Verify trước đó (2026-11-26):** 361/22/19.

#### 3.5.2 Kiểm thử chấp nhận T-01…T-30

Ma trận acceptance trong `docs/report/TEST-PLAN.md` ánh xạ 30 bài kiểm thử chấp nhận vào module phụ trách và lệnh/verify (Bảng 3.15). Nhiều kịch bản đã được phủ bởi test tự động hiện có (ví dụ: T-01…T-04 bởi 57 lượt test protocol; T-07 bởi ScopedRBACTest 13 test; T-09/T-10 bởi TransactionalPublisherTest 6 test; T-18/T-19 bởi RecoveryScannerTest 4 test và TlsLoopbackIntegrationTest crash-recovery; T-22 bởi PrioritySchedulerTest 13 test; T-23 bởi BoundedWriterQueueTest 6 test và integration slow-client; T-24/T-25 bởi DiscoveryTrustTest/MulticastLoopbackTest/UnicastFallbackTest). Cột "Kết quả chính thức" trong Bảng 3.15 đã được điền từ bằng chứng thật (surefire XML, `docs/evidence/`, peer-review); các scenario không có file run riêng ghi rõ nguồn đối chiếu tương ứng.

**Bảng 3.15.** Ma trận kiểm thử chấp nhận T-01…T-30 (theo `docs/report/TEST-PLAN.md`).

| Test | Kịch bản | Module phụ trách | Lệnh/verify | Kết quả chính thức |
|---|---|---|---|---|
| T-01…04 | Framing fragment/coalesce/oversize/invalid | aegis-protocol | `FrameCodecStreamTest` 13 + `FrameCodecValidationTest` 23 + `verify-347-h1h4` | **PASS** — 36/36, XML trong `docs/evidence/verify/aegis-protocol/` |
| T-05, 06 | TLS cert giả / device disabled | aegis-server | `ClientTlsSmokeTest` 2 + `TlsLoopbackIntegrationTest` 10 | **PASS** — 12/12, PKIX reject + disabled device |
| T-07 | RBAC out-of-scope | aegis-core/server | `ScopedRBACTest` 13 + `ServerSecurityFixesTest` 12 | **PASS** — 25/25, deny-by-default |
| T-08 | Target snapshot floors 4–6 | aegis-core/persistence | `TargetResolverTest` 14 + `TransactionalPublisherTest` 6 | **PASS** — snapshot bất biến, targets đúng tầng |
| T-09, 10 | requestId idempotency/conflict | aegis-persistence | `TransactionalPublisherTest` 6 + `PeerReviewFixesTest` 14 | **PASS** — duplicate trả alert gốc, payload khác CONFLICT |
| T-11, 12 | Durable inbox / RECEIVED ≠ ACK_USER | aegis-client | `InboxStoreTest` 12 + `AlertRecordTest` 6 | **PASS** — 18/18, reload không mất user-ack |
| T-13, 14 | Retry drop ACK / dedup | aegis-core/server | `RetryPolicyTest` 11 + `FanoutEngineTest` 8 + chaos C01/C03 | **PASS** — retry 3/6/12 + dedup; lossy 98%, duplicate 100% |
| T-15, 16, 17 | Reconnect / expire / cancel tombstone | aegis-server/client | `TlsLoopbackIntegrationTest` 10 + `ClientEngineTest` 20 + chaos C04/C05 | **PASS** — 21/21 reconnect flaky, tombstone không hồi sinh |
| T-18, 19 | Crash recovery | aegis-persistence/server | `RecoveryScannerTest` 4 + `TlsLoopbackIntegrationTest` crashRecovery | **PASS** — outbox commit trước enqueue, delivery dở giao lại |
| T-20, 21 | 100 client / latency | aegis-simulator/server | `docs/evidence/benchmark/276dedf5…/summary.json` | **PASS** — 100/100 ACK, p50=773/p95=1307/p99=1334 ms |
| T-22 | Priority burst | aegis-core | `PrioritySchedulerTest` 13 (probe flood 5000) | **PASS** — không starvation |
| T-23 | Slow client queue | aegis-server | `BoundedWriterQueueTest` 6 + TlsLoopback slowClient | **PASS** — evict + SLOW_CLIENT_DISCONNECT audit |
| T-24, 25 | UDP spoof / multicast block | aegis-network-lab | DiscoveryTrustTest 6 + DiscoveryNonceEchoTest 6 + UnicastFallbackTest 2 + benchmark 3 chế độ | **PASS** — nonce/TLS pin; fallback; multicast −87,5% gói |
| T-26, 27 | Digital twin counts / replay | aegis-dashboard/server | `npm test` **68/68** (mốc gốc 14/14) + `docs/evidence/app-v2/web-3d-twin-v2.png` & `twin-live-overview.{png,json}` | **PASS** — 7 tab, severity/funnel/replay, Eco GPU, Night Sky Dome, KY-026/MQ-2 SOS & Facility Reports, Biên bản HTML/CSV, 0 console error & 100% VI/EN |
| T-28 | Secrets in logs | aegis-server | `ServerSecurityFixesTest` 12 + review-c/d grep probe | **PASS** — sanitized INTERNAL, không secret trong log |
| T-29 | Deterministic chaos | aegis-simulator | `FaultInjectorTest` 9 + `SimulatorSmokeTest` 5 + 5 chaos run | **PASS** — 4000 draw/1000 decisions; 5 preset failed=[] |
| T-30 | Fresh install | scripts/README | fresh clone + verify + dashboard + DB + certs + server ready | **PASS** — 451 s (7m31s) từ clone đến `AEGIS EBS server ready` với Maven repo và npm cache lạnh, toolchain có sẵn (chưa tính thời gian cài toolchain); 361 Java/1 skipped, 22 dashboard, `TABLES=26`, 480 device seed; runId `fresh-1795688539` |

Tất cả dòng trên đối chiếu với `docs/evidence/verify/verify-summary.json` (runId `verify-347-h1h4`, commit working tree sau H1–H4, Apple M3 Pro/Java 24.0.1) và `docs/evidence/{benchmark,chaos,dashboard}/`. Không có số liệu nào suy diễn; các ô PASS là kết quả test/evidence có file cụ thể.

#### 3.5.3 Peer-review độc lập và vòng lặp khắc phục

Bốn module/nhóm module được review bởi các reviewer độc lập **không phải tác giả**, cùng ngày 21/11/2026, theo quy trình: chạy lại test và đối chiếu surefire XML (không dựa console `-q`), audit đọc từng dòng mã nguồn trọng tâm, viết probe đối kháng chạy thật trong scratch (không sửa source module, không git commit), đối chiếu ngữ nghĩa với PROTOCOL/SECURITY/status-contract. Kết quả lưu trong `docs/reviews/` (Bảng 3.16).

**Bảng 3.16.** Kết quả peer-review độc lập (nguồn: `docs/reviews/*.md`, ngày 21/11/2026).

| Review | Module | Commit được review | Chạy lại test | Kiểm thử đối kháng | Verdict ban đầu | Issue | Commit khắc phục |
|---|---|---|---|---|---|---|---|
| review-a | protocol + core | `5eeca68` / `a6e7b04` (HEAD `1f6777d`) | 129/129 pass (56 + 73) | 249 check: 249 PASS / 0 FAIL / 7 quirk xác nhận | PASS | 0 critical, 0 major, 11 minor | khuyến nghị hardening (một phần còn mở — mục 3.6) |
| review-b | persistence | `5bf5feb` | 35/35 pass × 2 lần | 27 check: 15 PASS / 5 WEAK / 7 INFO / 0 FAIL | PASS | 1 MEDIUM + 4 LOW + 8 INFO | `df0241b` (M1, L1–L4; 49 test) |
| review-c | server | `251b2a8` | 52 test: 2 fail (jar persistence cũ); 4 fail × 2 lần (jar đã fix M1) | 33 probe wire TLS loopback thật: 33 PASS / 0 FAIL (gap được xác nhận tồn tại) | **FAIL** | 1 HIGH + 9 MEDIUM + 12 LOW + 6 INFO | `f68f9e2` (S-01…S-10; server 63 test) |
| review-d | client + simulator | `251b2a8` | 56/56 pass (37 client + 19 simulator) | 6 probe (RNG draw, tombstone, watchdog…) | PASS | 1 MEDIUM + 4 LOW + 6 INFO | `4d1bd69` (M1, L1–L4; 63 test) |

Vòng lặp **review → khắc phục → chạy lại** là một đóng góp quy trình đáng kể của đồ án. Các phát hiện quan trọng nhất và cách khắc phục (đã kiểm chứng bằng test mới):

- **M1 (persistence, MEDIUM):** `recordAck` không ràng buộc delivery ↔ device/alert/revision, cho phép thiết bị này ACK nhầm delivery của thiết bị khác. Khắc phục `df0241b`: SELECT guard sở hữu + UPDATE bind đủ bộ khóa; đồng thời L1 (thứ tự pragma busy_timeout trước WAL), L2 (timestamp fixed-width), L3 (ACK lặp idempotent bằng `ON CONFLICT DO NOTHING`), L4 (payload_hash canonical v2 phủ đủ trường).
- **S-01 (server, HIGH — regression tích hợp tất định):** router suy `duplicate=true` bằng cách bắt ngoại lệ UNIQUE, nhưng fix M1 đổi INSERT sang `ON CONFLICT DO NOTHING` làm mất tín hiệu này. Khắc phục `f68f9e2`: chốt hợp đồng `recordAck` trả cờ `inserted`, router báo wire `duplicate` và audit `DUPLICATE` đúng; test integration cập nhật.
- **S-02 (server, MEDIUM — race trạng thái):** dispatcher ghi SENT sau khi frame lên socket, có thể commit muộn hơn ACK và kéo RECEIVED thụt lùi về SENT. Khắc phục: chuyển trạng thái dispatcher bị guard vào các trạng thái pre-ack (`updateDispatchState`), test poll SENT trước khi ACK.
- **S-04…S-10:** sanitize lỗi INTERNAL không lộ `e.getMessage()` ra wire; phân quyền read-plane (STATUS_SUBSCRIBE theo role/scope, WS giới hạn 64 subscriber); xác minh `userId` của ACK_USER; TTL pre-auth 10s + giới hạn 512 kết nối; timestamp fixed-width phía server; update/cancel/incident ghi nguyên tử một giao dịch; chốt ngân sách retry khi recovery.
- **Client M1 (MEDIUM):** controller thread chết lặng khi gặp frame malformed (push thiếu title giết engine vĩnh viễn, state vẫn ONLINE). Khắc phục `4d1bd69`: bọc dispatch chịu lỗi frame dị dạng + regression test; kèm L1 watchdog theo interval đàm phán, L2 cột User-ACK bền vững sau reload, L3 javadoc `exec:exec`, L4 agent fail-fast khi auth bị từ chối.

Sau khắc phục, kiểm kê test tăng tương ứng: server 52 → 63 (thêm `ServerSecurityFixesTest` 10 test), persistence 35 → 49 → 52, client 37 → 43, simulator 19 → 20; commit `f68f9e2` ghi nhận toàn reactor **338 test xanh**. Peer-review cũng xác nhận bằng probe nhiều bảo đảm cốt lõi: oversize-before-allocation, readFully/coalesced, strict UTF-8 (9 mẫu dị dạng bị từ chối, tiếng Việt + emoji round-trip nguyên vẹn), dedup atomic 64 thread, RBAC không bypass, scheduler không starvation (flood 5000 CRITICAL + 3 tầng dưới, relief đúng chu kỳ), retry đúng cửa sổ 3/6/12 + jitter (đo với base 200 ms: 260/522/989 ms), 4 messageId phân biệt mỗi attempt, TLS cert lạ bị từ chối (PKIX), slow-client eviction có audit/metric, không log secret thật. Các issue mức minor/LOW còn mở được ghi nhận trung thực ở mục 3.6.

#### 3.5.4 Kiểm thử chaos C01…C16

Mười sáu kịch bản chaos (blueprint §12, ánh xạ trong `docs/report/TEST-PLAN.md`) được tiêm lỗi qua simulator (FaultInjector có seed), các adapter của gateway và điều khiển mạng lab. Bảng 3.17 ghi cơ chế tiêm và nguồn bằng chứng: C01–C05 có run thật (`docs/evidence/chaos/*.json`, runId e1943406/d04af662/04c97420/8e92ca3c/3fe99b11); C06–C16 có unit/integration + probe trong surefire/`docs/reviews/`, **không có file chaos-run riêng** (đã nêu rõ trong `docs/report/TEST-PLAN.md:45`). Không suy diễn kết quả end-to-end cho các scenario chưa có run riêng.

**Bảng 3.17.** Ma trận chaos C01…C16 và ánh xạ kiểm thử.

| Mã | Kịch bản | Cơ chế tiêm | Module/test liên quan hiện có | Kết quả chính thức |
|---|---|---|---|---|
| C01 | Drop ACK | simulator `lossy` (dropRate 0,3) | RetryPolicyTest, FanoutEngineTest, ClientEngineTest (T-13) | **ĐẠT (đo thật fleet 50, seed 42, runId e1943406):** 15 ACK bị drop → 15 retry, ACK_RECEIVED 98% (49/50), 1 FAILED sau attempt 4 (SIM-DEV-0044), 14 duplicate push bị dedup; p50=493/p95=6026/p99=13575 ms. `docs/evidence/chaos/lossy.json` |
| C02 | Delay ACK | simulator `delayed` (500 ms + jitter 1500) | MetricsRegistry percentile; dashboard DELAY_ACK (mock) | **ĐẠT (đo thật fleet 50, seed 42, runId d04af662):** 50 ACK delayed, ACK_RECEIVED 100% (50/50), 0 retry; p50=1585/p95=2703/p99=2707 ms. `docs/evidence/chaos/delayed.json` |
| C03 | Duplicate | simulator `duplicate` (rate 0,5 × 2 bản) | DedupIndexTest, InboxStoreTest concurrent, TlsLoopback idempotent replay (T-14) | **ĐẠT (đo thật fleet 50, seed 42, runId 04c97420):** 22 duplicate ACK bị khử trùng (ON CONFLICT DO NOTHING), ACK_RECEIVED 100%, 0 retry, không xử lý trùng; p50=189/p95=301/p99=306 ms. `docs/evidence/chaos/duplicate.json` |
| C04 | Disconnect 20% | simulator `flaky` 0,3 / `mixed` 0,2 | SessionRegistryTest, ClientEngineTest reconnect | **ĐẠT (đo thật fleet 50, seed 42, runId 8e92ca3c):** 21 fault disconnect → 21 reconnect, ACK_RECEIVED 100% (50/50), 0 retry, p50=599/p95=1016/p99=1033 ms. `docs/evidence/chaos/flaky.json` |
| C05 | Reconnect | simulator + backoff client engine | ClientEngineTest reconnect/SYNC, resendPendingAcks (T-15) | **ĐẠT (đo thật fleet 50, seed 42, runId 8e92ca3c + 3fe99b11):** flaky reconnect 21/21, mixed 13/13; NFR-007 reconnect ≤15s thỏa (cả 50 delivery ACK trong cửa sổ 15s); 21/20 duplicate push bị dedup. `docs/evidence/chaos/{flaky,mixed}.json` |
| C06 | Kill sau commit | restart server; enqueuer lỗi sau COMMIT | TransactionalPublisherTest 6, RecoveryScannerTest 4, TlsLoopback `crashRecoveryRedeliversAfterRestart` | **PASS (kiểm chứng unit/integration, 21/11):** transactional outbox commit trước enqueue; recovery giao lại. `docs/reviews/server-review.md` + surefire |
| C07 | Kill sau write | client crash giữa commit inbox và ACK | `ClientEngineTest.crashBetweenCommitAndAckResendsPendingAckOnReconnect` (20 test engine) | **PASS (surefire 347):** pending ACK gửi lại sau reconnect, dedup phía server |
| C08 | Unauthorized | lệnh ngoài scope / EMPLOYEE publish | ScopedRBACTest 13, RbacServiceTest 5, ServerSecurityFixesTest 12 | **PASS** — deny-by-default + audit; review-c probe 33/33 |
| C09 | Cert giả | truststore chỉ chứa chứng chỉ khác | ClientTlsSmokeTest.untrustedServerCertificateIsRejected, DiscoveryTrustTest, TlsLoopback | **PASS** — PKIX từ chối cert lạ (probe review-c/d) |
| C10 | Oversize fuzz | prefix 0/65537/0x80000000/0xFFFFFFFF; UTF-8 dị dạng; JSON thừa token | FrameCodecValidationTest 23, FrameCodecStreamTest 13 | **PASS** — chặn oversize trước cấp phát, 9 mẫu UTF-8 dị dạng bị từ chối (probe review-a) |
| C11 | Priority burst | flood CRITICAL + INFO | PrioritySchedulerTest 13, BoundedWriterQueueTest 6, FanoutEngineTest 8 | **PASS** — flood 5000 CRITICAL + 3 tầng dưới vẫn relief đúng chu kỳ (probe review-a) |
| C12 | Cancel offline | ALERT_CANCEL khi device offline → tombstone + SYNC | SyncService, ClientEngineTest cancelTombstone, TlsLoopback (T-16/17) | **PASS** — tombstone hủy không hồi sinh alert cũ (surefire + review-c) |
| C13 | UDP forged | discovery response giả mạo nonce/serverId | DiscoveryTrustTest 6, DiscoveryNonceEchoTest 6, T-24 | **PASS** — nonce echo + CN==serverId + TLS pin |
| C14 | Multicast block | probe thất bại / chặn nhóm → fallback | MulticastLoopbackTest 1, UnicastFallbackTest 2, VerifiedAlertSubscriberTest 2 | **PASS** — unicast fallback; benchmark thật 3 chế độ (Bảng 3.20) |
| C15 | SQLite contention | nhiều writer đồng thời; first-open race | DbTest 3, PeerReviewFixesTest$ConcurrentFirstOpen, busy_timeout | **PASS** — 26 bảng FK sạch, first-open mutex, probe 64 thread |
| C16 | Slow client | client không drain socket, flood 320 × 8 KB | BoundedWriterQueueTest 6, TlsLoopback slowClientIsDisconnectedWhenQueueOverflows | **PASS** — eviction ưu tiên + SLOW_CLIENT_DISCONNECT audit (dedicated high-tolerance server) |

**Preset tiêm lỗi của simulator** (`FaultProfile.preset`, mọi rate ∈ [0,1], delay theo ms):

**Bảng 3.18.** Preset kịch bản lỗi của aegis-simulator.

| Scenario | dropRate | delayBase + jitter | duplicateRate × count | disconnectRate |
|---|---|---|---|---|
| clean | 0 | 0 + 0 | 0 × 1 | 0 |
| lossy | 0,3 | 0 + 0 | 0 × 1 | 0 |
| delayed | 0 | 500 + 1500 | 0 × 1 | 0 |
| duplicate | 0 | 0 + 0 | 0,5 × 2 | 0 |
| flaky | 0 | 0 + 0 | 0 × 1 | 0,3 |
| mixed | 0,15 | 300 + 1200 | 0,3 × 2 | 0,2 |

**Tính tất định (T-29).** `FaultInjector.decide()` tiêu thụ **đúng 4 số ngẫu nhiên double theo thứ tự cố định** (drop, delay-jitter, duplicate, disconnect) bất kể rate/timing/thread; mỗi agent nhận RNG dẫn xuất tất định từ master seed (`master.nextLong()` theo index). Probe độc lập của review-d đếm 1000 quyết định → đúng 4000 draw, hai fleet cùng seed cho chuỗi quyết định giống hệt; smoke `lossy` hai lần chạy seed 99 cho **số liệu tổng kết giống hệt end-to-end**; `hundredAgentFleetSmoke` chạy thật 100 agent với 200 ACK chính xác. Giới hạn trung thực (INFO I3 của review-d): với kịch bản có disconnect (`flaky`/`mixed`), chuỗi quyết định vẫn tất định nhưng **số liệu tổng kết có thể dao động** giữa các run cùng seed vì backoff reconnect dùng jitter thời gian thực và deadline wall-clock; muốn tái lập tuyệt đối cả mixed cần tiêm seeded RNG vào backoff và dùng virtual clock (hướng phát triển, Chương 4). Ba lệnh chaos của dashboard (DROP_ACK/DELAY_ACK/DISCONNECT) hoạt động trên mock feed, chỉ phục vụ trình diễn UI — không phải tiêm lỗi mạng thật.

**Kết quả chaos đo thật (C01–C05, fleet 50, seed 42, máy Apple M3 Pro/Java 24.0.1, commit `17ea534`, cổng 29443/29444).** Chạy bằng `scripts/chaos-run.sh lossy delayed duplicate` và `scripts/chaos-run.sh flaky mixed` (FLEET=50 DURATION=15 SEED=42); mỗi kịch bản DB mới + fleet đúng N thiết bị + một FIRE_DRILL toàn tòa nhà, chờ ngân sách retry settle rồi xuất summary + db_stats + audit. Bằng chứng: `docs/evidence/chaos/{lossy,delayed,duplicate,flaky,mixed}.json` + `docs/evidence/chaos/runs/<scenario>-<runId>/{chaos.db,server.log,sim.log,audit.json}`; 5/5 kịch bản `failed=[]`.

| Kịch bản | runId | ACK_RECEIVED | Retry | FAILED | Duplicate | p50/p95/p99 (ms) | Bất biến xác nhận |
|---|---|---|---|---|---|---|---|
| C01 lossy (drop 0,3) | e1943406 | 98% (49/50) | 15 | 1 (attempt 4) | 14 push dedup | 493/6026/13575 | retry khôi phục ACK mất; FAILED đúng ngân sách (≤4 attempt); audit RETRY 14 + DELIVERY_FAILED 1 |
| C02 delayed (500+jitter1500) | d04af662 | 100% (50/50) | 0 | 0 | 0 | 1585/2703/2707 | ACK trễ vẫn về đủ, không retry thừa; percentile phản ánh delay thật |
| C03 duplicate (0,5×2) | 04c97420 | 100% (50/50) | 0 | 0 | 22 ACK dedup | 189/301/306 | khử trùng idempotent (ON CONFLICT DO NOTHING), không xử lý trùng, không popup trùng |
| C04 flaky (disconnect 0,3) | 8e92ca3c | 100% (50/50) | 0 | 0 | 21 push dedup | 599/1016/1033 | 21 disconnect → 21 reconnect, SYNC khôi phục déja-vu; NFR-007 ≤15s |
| C05 mixed (tổng hợp) | 3fe99b11 | 100% (50/50) | 12 | 0 | 20 push + 16 ACK dedup | 1286/3506/5008 | 8 drop, 62 delay, 13 disconnect/reconnect — tất cả delivery RECEIVED |

C04/C05 chứng minh reconnect + SYNC khôi phục sau fault: flaky 21 disconnect → 21 reconnect và mixed 13 reconnect, ACK_RECEIVED vẫn 100%, duplicate push/ACK bị khử trùng. Các kịch bản C06–C16 (crash/RBAC/cert/fuzz/priority/cancel/UDP/multicast/contention/slow-client) đã có test tự động phủ và peer-review probe đối kháng (Bảng 3.17) — không phải chạy chaos-run.sh riêng lẻ nhưng có bằng chứng surefire/review tương ứng.

#### 3.5.5 Tải 100 client và độ trễ phân phối

**Phương pháp đo (đã cài đặt sẵn trong hệ thống).** Chạy simulator đội 100 agent (`--agents 100 --scenario clean --seed 42`, sau đó lặp với `mixed` và các preset lỗi) nối TLS thật tới server; server đo độ trễ đầu-cuối publish → ACK_RECEIVED bằng `MetricsRegistry` (reservoir 4096 mẫu gần nhất, percentile nearest-rank p50/p95/p99, đồng hồ monotonic) và các bộ đếm published/ackReceived/ackUser/retries/failed/slowClient; simulator in tổng kết `SimStats` (connects ok/failed, reconnects, alerts received, duplicate pushes, ACK sent/dropped/delayed/extra copies, fault disconnects, SYNC requests, heartbeats answered, auth rejections). Tỷ lệ ACK tính trên **target snapshot** (số thiết bị đích của alert), không trên số client online. Dashboard đối chiếu funnel targeted/written/received/user-ack từ bản ghi delivery thật.

**Bằng chứng hiện có.** `SimulatorSmokeTest` (5 test; toàn module simulator 20/20 pass trên surefire) chạy thật đội 30/12/8/100 agent trên TLS loopback (~30 s), trong đó `hundredAgentFleetSmoke` xác nhận 100 agent hoàn thành với 200 ACK chính xác và `sameSeedReproducesIdenticalFaultAccounting` xác nhận tái lập số liệu lossy. Đây là bằng chứng năng lực chịu tải ở mức smoke, **chưa phải phép đo định lượng chính thức** với đầy đủ metrics và điều kiện máy đo.

**Bảng 3.19.** Chỉ số tải 100 client — số đo thật (nguồn: `docs/evidence/benchmark/276dedf5-fa83-4022-b7be-f3a47fccf591/summary.json`).

Điều kiện đo: runId `276dedf5-fa83-4022-b7be-f3a47fccf591`, commit `c1dbab5`, máy Apple M3 Pro (12 nhân, 18 GB RAM, arm64), macOS 15.7.3, Java 24.0.1, Python 3.14.2, host Macbook-Tinh; bắt đầu 2026-11-21T13:58:01Z; fleet 100, scenario `clean`, seed 42, duration 30 s, cổng TLS 29443/WS 29444, retry maxRetries=3 base 3000 ms (3s/6s/12s). Publish FIRE_DRILL CRITICAL toàn tòa nhà (deliveryCount 100) lúc 13:58:12.029Z sau khi 100/100 thiết bị xác thực (3,36 s).

| Chỉ số | Đơn vị | Giá trị (đo thật) |
|---|---|---|
| Độ trễ phân phối p50 (publish → ACK_RECEIVED) | ms | **773,142** (100 mẫu) |
| Độ trễ phân phối p95 | ms | **1307,147** |
| Độ trễ phân phối p99 | ms | **1333,894** (max 1335,663) |
| Tỷ lệ ACK_RECEIVED (received/targeted) | % | **100,0** (100/100 delivery RECEIVED) |
| Tỷ lệ ACK_USER (user-ack/targeted) | % | 0 — simulator headless không phát ACK_USER (cần client GUI có người bấm); không suy diễn |
| Số lần thử lại / số delivery FAILED | lượt | **0 retry / 0 FAILED** (attemptHistogram {1:100}) |
| Thông lượng phân phối | delivery/s | 100 delivery hoàn tất trong ~1,34 s (≈75 delivery/s, suy từ max latency) |
| CPU / RSS / số thread của server | % / MB / thread | chưa capture trong summary lần này (bổ sung lần đo sau) |
| Kích thước WAL sau tải | MB | chưa capture trong summary lần này (bổ sung lần đo sau) |
| Thời gian reconnect sau phục hồi mạng (NFR-007 ≤ 15s) | s | 0 reconnect ở scenario clean (đo reconnect ở chaos flaky/mixed) |

Bằng chứng kèm theo: `bench.db` (SQLite thật, 100 delivery RECEIVED), `server.log`, `sim.log` (SimStats: 100 connect ok, 100 alerts received, 100 ACK sent, 0 dropped/delayed/duplicate, 300 heartbeat); audit `ACK_RECEIVED` 100 OK + `ALERT_FULLY_ACKED` 1 + `AUTH_DEVICE_SUCCESS` 100 + `PUBLISH` 1. Metrics server ghi nhận delivery_latency_p50=773/p95=1311/p99=1338 ms, transport_retries=0.

**Nhận xét.** Ở tải 100 client sạch, hệ thống giao đủ 100/100 cảnh báo với ACK_RECEIVED 100%, không retry, p99 ≈ 1,33 s (gồm thời gian xếp hàng fanout + ghi durable inbox phía client). Độ trễ p50 < 1 s phù hợp mục tiêu cảnh báo khẩn cấp trong LAN. Các chỉ số tài nguyên (CPU/RSS/WAL) chưa được capture trong lần chạy này và sẽ bổ sung; không điền số ước đoán.

**Loạt thực nghiệm lõi E1–E5 và tải 100–150 client mới nhất (23/12/2026).** Nhằm bổ sung bằng chứng trực tiếp cho ưu tiên cắt hàng đợi, quy mô 150 client, phục hồi `kill -9` và lịch sử dài, nhóm chạy bổ sung `scripts/core_experiments.py` và `scripts/bench-load.sh` trên máy Apple Silicon macOS 15.7.3 (`docs/evidence/core/cdc4c40107b1.json`, `docs/evidence/benchmark/12299999843e/summary.json`, commit `cefecfa`):

- **E1 (Ưu tiên `CRITICAL` vượt hàng đợi `INFO`):** 100 thiết bị, đẩy trước 100 cảnh báo `INFO` (10.000 lượt giao) rồi chèn 1 `CRITICAL` → trung vị độ trễ `CRITICAL` là **176,5 ms** (max **316,5 ms**), trong khi trung vị `INFO` là **10.939,5 ms**; tại thời điểm `CRITICAL` hoàn tất 100%, vẫn còn **9.932/10.000** lượt `INFO` chưa xong (0 retry).
- **E2 (Quy mô 100 và 150 client — 3 lần chạy mỗi mức):** tải 100 client đạt p95 **297–322 ms**; tải 150 client đạt p95 **432–505 ms** (runId `12299999843e`: p50 = 255,6 ms, p95 = 504,6 ms, p99 = 520,7 ms), **100% `ACK_RECEIVED`**, 0 retry, 0 mất delivery.
- **E3 (Gửi lại, offline SYNC và `kill -9`):** thiết bị không trả ACK chạy đúng 4 lần thử rồi `FAILED`; thiết bị offline nối lại nhận qua `SYNC` và chuyển `RECEIVED`; tiến trình server bị `kill -9` giữa lần thử 2 sau khi khởi động lại tự gửi tiếp thành công ở lần thử 3; các delivery đã `FAILED` không bị hồi sinh sau restart.
- **E4 (Ma trận RBAC):** kiểm chứng 4 vai trò × trong/ngoài phạm vi × 4 thao tác (`publish`/`update`/`status`/`cancel`) qua TLS thật trong `CoreLimitsTest.permissionMatrix`.
- **E5 (Lịch sử dài):** với 1.000 cảnh báo cũ đã đóng và 100 cảnh báo đang hiệu lực, phiên `SYNC_REQUEST` hoàn tất trong **0,27 giây** (trả đúng 100 cảnh báo hiệu lực, 0 tombstone thừa).
- **Benchmark Tier-2 quy mô 500 client với Sharded `FanoutEngine` (`docs/evidence/benchmark/tier2-500client-bench.json`, 25/12/2026, `runId=9e81b02c9c68`):** cấu hình `--fanout-workers 4`, OWASP Argon2id 19 MiB, SQLite WAL, seed 42 → **500/500 thiết bị TLS** xác thực trong **10,85 s** (0 lỗi/từ chối), `POST /api/publish` Bearer mất **32,79 ms**, đạt **500/500 `ACK_RECEIVED` (100,0%)**, **0 retry** (`attemptHistogram: {"1": 500}`), độ trễ publish→ACK đo từ DB **`p50 = 428,30 ms · p95 = 828,97 ms · p99 = 855,13 ms · max = 859,94 ms`** (Prometheus: p50=436 / p95=836 / p99=877 ms), và kiểm định hậu tải `./run verify-audit` trả **VALID (exit 0)** trên toàn bộ **1.003/1.003** bản ghi chuỗi băm SHA-256 (`headHash=b32394c6...6e793da`).

#### 3.5.6 Benchmark fanout: TCP so với multicast và unicast UDP (số liệu thật)

**Nguồn bằng chứng.** Báo cáo benchmark thật được lưu lâu dài trong repository tại **`docs/evidence/benchmark/fanout-report.json`**, sinh bởi `FanoutBenchmark` (`LabMain bench --subscribers 8 --messages 200 --payload-bytes 512 --iface en0`) ngày `2026-12-23T23:40:12Z` (24/12/2026 giờ VN); môi trường `Mac OS X 15.7.3 (aarch64), Java 25.0.5.1, host Macbook-Tinh`; nhóm `239.10.10.10:9998`, TTL = 1, interface `en0`, probe multicast **AVAILABLE** (xác minh ở attempt 1). Ba chế độ đo cùng JVM/host bằng `System.nanoTime`: `TCP_FANOUT` chở toàn bộ nội dung (khung EBSP `ALERT_PUSH`) N lần; `MULTICAST` chở một datagram `ALERT_HINT` advisory cho mỗi thông điệp; `UNICAST_UDP_FALLBACK` chở N bản hint phi liên kết.

**Bảng 3.20.** Kết quả benchmark fanout thật trên `en0` (nguồn: `docs/evidence/benchmark/fanout-report.json`, 24/12/2026; 8 thuê bao × 200 thông điệp × 512 B).

| Chế độ | Gói tại nguồn | Byte tại nguồn | Bản nhận (tổng thuê bao) | Byte nhận | Latency avg (µs) | p50 (µs) | p95 (µs) | max (µs) | Wall fanout (ms) |
|---|---|---|---|---|---|---|---|---|---|
| `TCP_FANOUT` | 1600 | 823872 | 1600 | 823872 | 15134,9 | 15100,8 | 19395,5 | 20358,0 | 36 |
| `MULTICAST` (`en0`) | 200 | 17892 | 1600 | 143136 | 21607,8 | 23788,9 | 31852,9 | 32782,0 | 25 |
| `UNICAST_UDP_FALLBACK` | 1600 | 143136 | 1600 | 143136 | 56,5 | 52,1 | 94,6 | 484,0 | 13 |

**Phân tích.** Multicast trên `en0` giảm **87,5% số lượt ghi/gói** (1600 → 200) và **97,8% số byte** (823.872 → 17.892) trên link nguồn so với TCP fanout, trong khi vẫn giao đủ **1.600/1.600 bản** tới 8 thuê bao (thời gian wall 25 ms so với 36 ms) — bằng chứng định lượng trực tiếp cho lý thuyết cây phân phối multicast [1, Bài 8.1.1, Hình 8.1]. Cần đọc đúng hai khác biệt ngữ nghĩa: (i) TCP chở **toàn bộ nội dung** (~512 byte payload + phong bì), còn multicast/unicast chở **hint advisory nhỏ** (~89 byte/gói) — kiến trúc thật kết hợp scoped Ed25519 `AlertHint` (lọc `floorNumber`/`zoneCode` chống bão `SYNC_REQUEST`) để kích hoạt fetch nội dung thẩm quyền qua TLS, chi phí fetch đó không tính trong benchmark transport này; (ii) unicast UDP có latency thấp nhất trên cùng máy nhưng vẫn nhân bản N lần tại nguồn và không đảm bảo giao hàng [1, Bài 7.1.3].

**Các lưu ý bắt buộc & Benchmark E2E `MULTICAST_HINT_PLUS_TLS_SYNC` (25/12/2026 — so sánh ngang phạm vi trung thực).** Phép đo Bảng 3.20 chỉ tính tầng phát hint trên `en0`. Để đánh giá công bằng **chi phí đầu-cuối (kể cả bước kéo nội dung qua TLS)** và tránh so lệch phạm vi, Tier-2 đo đầy đủ cả `MULTICAST_HINT_PLUS_TLS_SYNC` lẫn chuẩn đối chiếu cùng phạm vi **`TCP_SCOPED_FANOUT`** (16 thuê bao × 100 thông điệp × 512 B trên `239.10.10.10`, ttl=1):
- **Scoped 10% (`docs/evidence/benchmark/fanout-tier2-scoped10.json`, `targetRatio=0.10`, 2/16 đúng phạm vi, 0 TLS fetch ngoài phạm vi, 1.400 hint bị lọc):** tổng ứng dụng phía server là **500 frame / 163.901 B** (100 hint + 200 TLS `SYNC_REQUEST` + 200 TLS `SYNC_RESULT`).
  - *So với `Full 100%` kéo TLS không lọc (`3.300 frame / 1.134.238 B`):* **giảm −84,8% frame và −85,5% byte** (loại bỏ 2.800 frame bão `SYNC` ngoài phạm vi).
  - *So với `TCP_SCOPED_FANOUT` cùng đúng 2 đích (`200 frame / 102.762 B`):* **tăng +150,0% frame và +59,5% byte** — chứng minh minh bạch rằng multicast+TLS pull không rẻ hơn TCP unicast đã lọc sẵn đích, mà giữ vai trò **kênh đánh thức phụ trợ** trên nền TLS push uy quyền.
- **Full 100% toàn tòa nhà (`docs/evidence/benchmark/fanout-tier2-full100.json`, `targetRatio=1.00`, 16/16 đúng phạm vi):** tổng phía server là **3.300 frame / 1.134.238 B** (100 hint + 1.600 TLS `SYNC_REQUEST` + 1.600 TLS `SYNC_RESULT`) → **tăng +106,3% frame và +38,0% byte** so với `TCP_FANOUT` (`1.600 frame / 822.144 B`).

Kết luận kỹ thuật trung thực: gắn phạm vi `floorNumber`/`zoneCode` ký Ed25519 trên `ALERT_HINT` **chặn hoàn toàn bão `SYNC` ngoài phạm vi (−84,8% frame / −85,5% byte so với kéo TLS không lọc)**, trong khi đối chiếu ngang phạm vi cho thấy đẩy trực tiếp trên kết nối TLS sẵn có (`TCP_SCOPED_FANOUT` / `TCP_FANOUT`) luôn tiết kiệm frame hơn và multicast giữ đúng vai trò kênh đánh thức/hồi phục phụ trợ. Chưa có phép đo tải multicast định lượng trên LAN đa máy thật, được liệt kê ở hướng mở rộng.

#### 3.5.7 Dashboard digital twin và quan sát

Các chức năng dashboard đã được kiểm chứng bằng **68 test** (mục 3.5.1, `node --test` + Vite 8.3.8 build OK, 0 console error / 0 page error) và hợp đồng `status/1`: dựng tòa nhà 10 tầng × 4 zone bằng Three.js [7] với **7 tab** (`Twin` · `Sự cố` · `Chaos` · `Báo cáo` · `Phễu` · `Vận hành` · `Quản trị`), bổ sung **Eco GPU Mode** (tự điều tiết 0/2/10/30 vs 60 FPS & `pixelRatio ≤ 1.5`), **Night Sky Dome**, **Operator Bearer token lưu RAM**, tìm kiếm/lọc tầng trên 480 thiết bị + nút đăng xuất Admin (`POST /api/admin/logout`), nút **Verify Audit Chain**, **huy hiệu song ngữ cho cảm biến `🔥 Cảm biến lửa KY-026` / `💨 Cảm biến khí MQ-2`**, **bảng `Facility Reports`**, **nút xuất Biên bản Hậu kiểm Sự cố (HTML/PDF & UTF-8 BOM CSV)** ngay trong bảng Roll-Call, 100% song ngữ VI/EN, funnel nhận `received`/`acknowledged` thật không đếm trùng sau retry. Ảnh chụp nghiệm thu sống gồm Hình 3.8 (mốc nền LIVE), **Hình 3.10** (Web 3D Digital Twin v2 sống ngày 28/12/2026) và **Hình 3.11** (Biên bản Hậu kiểm Sự cố HTML/PDF kèm Con dấu SHA-256 `VALID 35/35`):

**Hình 3.8.** Dashboard digital twin 3D ở trạng thái **LIVE** (ảnh chụp thật từ lần chạy server + simulator fleet, không phải mock).

![AEGIS-EBS digital twin LIVE](../evidence/dashboard/twin-live-overview.png)

Điều kiện chụp: commit `9dfede1`, máy Apple M3 Pro (12 nhân, 18 GB, macOS 15.7.3, Java 24.0.1), 2026-11-21T21:32 (+07); server thật `target/live-demo.db` building AEGIS-BLD-A (TLS 9443/WS 9444), fleet simulator 40 thiết bị scenario `mixed` seed 7 (**Connected 40**), feed `live-ws://localhost:9444`. Bốn cảnh báo active driving severity zone: **F05 CRITICAL FIRE_DRILL (đỏ)**, **F04 WARNING HAZMAT (vàng)**, **F07 EMERGENCY SECURITY (đỏ)**, **F02 INFO ANNOUNCEMENT (xanh)**; Zone Status 28 online / 1 critical / 11 offline (tổng 40), metrics p95/p99 ≈ 42,8 s (do fault mixed + retry), Retries 6. Tòa nhà 3D dựng từ 12 module thật (kết cấu bê tông/thép, curtain-wall kính, nội thất 40 zone, mái HVAC, cảnh quan đô thị, ánh sáng ngày/đêm), HUD floor selector + OVERVIEW/CUTAWAY/EXPLODE/NIGHT + legend + active alerts. Metadata đầy đủ: `docs/evidence/dashboard/twin-live-overview.json`. Nhãn SIMULATION/TRAINING hiển thị xuyên suốt.

**Hình 3.10.** Dashboard 3D Digital Twin v2 ở trạng thái **LIVE** (`28/12/2026`, 21 thiết bị TLS thật, `CRITICAL` Tầng 5, thẻ `🔥 Cảm biến lửa KY-026` SOS và `[OPEN] NET_OUTAGE` Facility Report, 0 console error).

![Web 3D Digital Twin v2 LIVE](../evidence/app-v2/web-3d-twin-v2.png)

**Hình 3.11.** Biên bản Hậu kiểm Sự cố & Roll-Call HTML/PDF (xuất qua `GET /api/reports/post-incident`, gồm độ trễ, bảng Roll-Call, SOS `SENSOR_FIRE`, Facility `NET_OUTAGE` và Con dấu SHA-256 `VALID 35/35`).

![Biên bản Hậu kiểm Sự cố HTML/PDF](../evidence/app-v2/post-incident-report.png)

#### 3.5.8 Tổng hợp bằng chứng thực nghiệm

**Bảng 3.21.** Danh mục bằng chứng: hiện trạng và hạng mục còn thiếu.

| Hạng mục | Nguồn hiện có | Trạng thái |
|---|---|---|
| Kiểm kê test toàn hệ thống | `docs/evidence/verify/verify-2026-12-28.log` (**618 Java + 68 dashboard + 25 Python + 19 Flutter = 730 test**, 0 lỗi + **`8/8` env firmware `pio run` PASS** + `./run demo tamper-check` PASS); mốc lịch sử PR #23–#24 (`695/695`), nền Tier-2 `verify-2026-12-25.log` (`663/663`), Tier-1 `verify-2026-12-24` (`579`), `verify-347-h1h4` (`347/14`) | **Đạt 730/730 PASS** |
| Ứng dụng đa OS & Đổi mạng `--reissue-server` | `AEGIS-EBS.app` (macOS **51,5 MB**, SHA-256 `aegis-ca.crt` khớp 3/3 bản `50d228bc...9634a`), `.github/workflows/release-apps.yml` (`AEGIS-EBS-Windows-x64.zip` & `AEGIS-EBS-Android.apk`), `scripts/build-windows-app.ps1`, `live_interop_test.dart` (Dart↔Java TLS 1.3) | **PASS 19/19 Flutter** |
| Biên bản Hậu kiểm & Audit Tamper Sandbox | `PostIncidentReportTest` (**4/4**), `docs/evidence/app-v2/post-incident-report.png` (`VALID 35/35`); `./run demo tamper-check` bắt sửa 1 byte `seq=6` (`exit 1 BROKEN`), live `aegis.db` giữ nguyên SHA-256 (`VALID 10/10`) | **Đã kiểm chứng sống** |
| Benchmark 500 client & Active-Standby HA (`kill -9`) | `docs/evidence/benchmark/tier2-500client-bench.json` (**500/500 ACK**, 0 retry, p50 428,3 / p95 829,0 / p99 855,1 ms, 1.003/1.003 audit chain); `smoke-2026-12-25.log` & `smoke-mtls-2026-12-25.log` (**1,99 s** thường / **2,39 s** mTLS failover, 0 mất tin) + ESP32-S3 thật failover **`3,63 s`** (`14/14 VALID`) + xuyên máy Mac→Windows **`9,998 s`** (`402/402 VALID`) | **Đã đo thật Tier-2** |
| Benchmark E2E Multicast + TLS SYNC | `fanout-tier2-scoped10.json` (**−84,8% frame / −85,5% B** vs `full100` pull; **+150,0% / +59,5%** vs `TCP_SCOPED_FANOUT` cùng đích) & `fanout-tier2-full100.json` (**+106,3% / +38,0%** vs `TCP_FANOUT`); `fanout-report.json` (`en0` hint-only −87,5% / −97,8%); đã sửa dedup macOS 2 tuyến (`aegis-network-lab` 67/67) | **Đã lưu vết thật**; LAN đa máy mở rộng |
| Peer-review & audit độc lập | `docs/reviews/tier2-hybrid-review.md` (**PASS 0 lỗi mở** sau sửa 14/14 finding) + `docs/reviews/final-council-verdict.md` + 8 báo cáo peer-review & audit nền tảng | **PASS 100%** |
| Acceptance T-01…T-30 | `verify-2026-12-28.log` + `verify-2026-12-25.log` + `verify-347-h1h4` + benchmark + chaos + dashboard | **Đã điền Bảng 3.15** |
| Chaos C01…C16 có seed | C01–C05 đo thật (`docs/evidence/chaos/*.json`, runId e1943406/d04af662/04c97420/8e92ca3c/3fe99b11); C06–C16 unit/integration + probe | **Đã điền Bảng 3.17** |
| Tải 100–150 client & Thực nghiệm lõi E1–E5 | `docs/evidence/benchmark/276dedf5…` (100 client) + `docs/evidence/benchmark/12299999843e` (150 client p95 504,6 ms) + `docs/evidence/core/cdc4c40107b1.json` (E1 `CRITICAL` 176,5 ms vs `INFO` 10,9 s; E3/E5 `SYNC` 0,27 s) | Đạt E1–E5 & 150 client (100% ACK); CPU/RSS/WAL mở rộng |
| Phần cứng thật ESP32-S3 & Cảm biến `KY-026`/`MQ-2` | `verify-2026-12-28.log` (**`8/8` env `pio run` PASS**: `zone-beacon` RAM 18,0% `58.988 B`, Flash 21,0% `1.374.663 B` tích hợp KY-026/MQ-2 + `hw-test` 7/7); mốc phần cứng thật `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`: **`12/12` `H01–H12` + HA `kill -9` failover `3,63 s`** (`H10` LittleFS 15 tin `3,26 s` offline, `14/14 VALID` audit) | **`8/8` PIO + `12/12` HW PASS** *(bench KY-026/MQ-2 sẵn sàng trước giờ G)* |
| Fresh install < 30 phút (T-30) | `docs/evidence/fresh-install/fresh-1795688539/report.json` — 451 s từ clone đến server ready (cold cache); `fresh-install-warm.{json,txt}` — 1,74 s warm-cache | **Đáp ứng NFR-015** (ngân sách 1800 s); toolchain có sẵn |
| Ảnh dashboard 3D & Biên bản nghiệm thu | `docs/evidence/app-v2/{web-3d-twin-v2,post-incident-report}.png` (28/12/2026, 0 console error) + `docs/evidence/dashboard/{twin-live-overview,twin-current-overview,tier2-twin-night,tier2-admin-audit}.png` | Đã có trọn bộ LIVE |
| Thư mục bằng chứng chuẩn hóa | `docs/evidence/`: `app-v2/`, `benchmark/`, `chaos/`, `dashboard/`, `hardware/`, `verify/verify-2026-12-28.log` (kèm runId/commit/máy/timestamp) | Đã có; mở rộng CPU/RSS + LAN thật |

### 3.6 Ưu điểm và hạn chế

#### 3.6.1 Ưu điểm

- **Giao thức ứng dụng tự xây dựng, hợp đồng tường minh và bất biến.** EBSP/2.0 đóng khung length-prefix chặt, UTF-8 REPORT, validate version/enum/trường bắt buộc, **40** loại thông điệp (tương thích ngược v2, gồm 3 lệnh `Facility Report` theo ADR-0005); từ chối oversize trước cấp phát và liên thông byte-by-byte giữa Java 24, Flutter Dart `dart:io` và C++ ESP32-S3. Hợp đồng được kiểm thử độc lập (**58** lượt test protocol, fixture round-trip mọi thông điệp mẫu) và peer-review đối kháng 249 check — đúng trục đánh giá tự xây dựng giao thức trên TCP/UDP của CMP180 [1].
- **100% Java end-to-end, bảo mật chiều sâu & Trải nghiệm vận hành thực tế cao (Command Center v2 + Tier-2 2A + Hybrid).** Bỏ hoàn toàn cầu nối Python khỏi runtime nhờ `WebBridgeServer` (`:9445`, có heartbeat nền giữ Admin, giới hạn `adminSessions <= 32`, `POST /api/admin/logout`, auth `/api/fleet/*`, Operator Bearer RAM-only 8h TTL, Admin search & `/api/admin/audit/verify`); áp ngân sách khung `ADMIN_QUERY(DEVICES) <= 50 KiB` + tìm kiếm/đếm trực tiếp DB (`totalCount`/`query`/`floorNumber`); bổ sung `OperatorApp` 3 tab tiếng Việt (`"— Toàn tầng —"`, tìm kiếm 480 thiết bị + `150/N`) + `ClientApp` (`PopupActionController` tái dùng đa chu kỳ `ACK_USER`, AWT-free `javax.sound.sampled`, dòng trạng thái SOS riêng, giữ ưu tiên popup khi `SYNC` & HA failover reconnect) + `.\run.cmd` auto-skip build trên Windows; 3D Twin **7 tab**, **Eco GPU Mode**, **Night Sky Dome**, đỏ nhấp nháy + beacon theo `activeAlerts`/`userAcknowledged`, tooltip 40 phòng thật, click phòng 3D chọn đích Operator, HUD `aria-pressed`, 1 Legend có `INFO #38bdf8`, **0 console error / 0 Three.js warning** và 100% song ngữ VI/EN; **SOS bền vững 30 phút qua server restart** (`audit_events`, không đổi 26 bảng); khóa tài khoản/thiết bị đóng socket TLS ngay lập tức (`SessionRegistry.closeUser()` đo **3,5 ms**); Active-Standby HA `:9448` (`haEpoch` đơn điệu + khóa `pg_try_advisory_lock` trên PostgreSQL 18.3, xuyên máy Mac→Win **`9,998 s`** `402/402 VALID`); TLS RMI (`:9446`) & TLS `AlertArchive` (`:9449`) gắn JEP 290 `ObjectInputFilter` + mTLS; multicast `AlertHint` ký Ed25519 kèm phạm vi `floorNumber`/`zoneCode` chống bão `SYNC`; và ESP32-S3 ghim `certs/aegis-ca.crt`, kiểm chặt `SERVER_HELLO` `nonce`/`serverId`, đồng bộ UTC offline chạy **100% LAN offline** (TLS `282–319 ms`, đạt **12/12 `H01–H12` + HA failover `3,63 s`**).
- **Tin cậy phân phối ở tầng ứng dụng, không tuyên bố quá mức.** Transactional outbox trên bảng deliveries (commit trước enqueue), ACK hai tầng tách biệt máy-người, rank guard bảo vệ "chỉ tiến" ở cả hai chiều ghi, retry idempotent 3/6/12s + jitter có ngân sách, khử trùng phía nhận seed từ inbox bền vững, tombstone chặn tin cũ, recovery sau crash — ngữ nghĩa at-least-once + dedup được phát biểu trung thực, không claim exactly-once.
- **Tài nguyên bị chặn ở mọi tầng.** Frame 64 KiB, hàng đợi writer 256/phiên với chính sách slow-client tất định (evict ưu tiên thấp, ngắt client chậm kèm audit/metric), reservoir 4096 mẫu, giới hạn 512 kết nối TLS + TTL pre-auth 10s, 64 subscriber WS — chống cạn kiệt bộ nhớ và DoS pre-auth bằng thiết kế, đã probe xác nhận.
- **Bảo mật nhiều lớp phù hợp ngữ cảnh LAN lab.** TLS ghim chứng chỉ (không trust-all), RBAC năm vai trò với scope suy từ CSDL, Argon2id + wipe mảng mật khẩu, audit append-only cả lần từ chối, lỗi typed sanitize không lộ nội bộ, không secret trong log (peer-review grep + probe xác nhận).
- **Quan sát được và trực quan.** Metrics monotonic + percentile cửa sổ trượt, feed `status/1` chuẩn tắc (snapshot/delta, severity suy từ delivery thật, funnel không double-count), digital twin 3D [7] phản ánh trạng thái từng tầng/zone theo thời gian thực, replay incident chỉ đọc.
- **Thực nghiệm tái lập và quy trình kiểm chứng độc lập.** Chaos seed với 4 RNG draw cố định thứ tự, benchmark ghi báo cáo JSON/MD kèm environment; bốn vòng peer-review độc lập chạy lại surefire + probe đối kháng thật đã phát hiện và khắc phục cả regression tích hợp tất định (S-01) lẫn race trạng thái (S-02) — minh chứng giá trị của quy trình review chéo trong đồ án nhóm.
- **Kiến trúc kiểm thử được.** Logic thuần tách I/O (aegis-core) test tất định với Clock/RNG tiêm; persistence test trên SQLite thật @TempDir; server test trên TLS loopback thật; toàn bộ test Java headless chạy CI không cần X server; schema 26 bảng kiểm chứng bằng test migration + foreign_key_check.
- **Tài liệu đặc tả đầy đủ, ánh xạ hai chiều.** ARCHITECTURE/ERD/PROTOCOL/SECURITY/TEST-PLAN/BUILD/RUNBOOK đối chiếu trực tiếp với mã nguồn và test; báo cáo này trích dẫn đúng nguồn cho mọi khẳng định.

#### 3.6.2 Hạn chế (sau nâng cấp Tier-2 2A + Hybrid)

Các hạn chế lớn của bản nền tảng đã được **giải quyết có bằng chứng ở Tier-2** gồm: Active-Standby HA 2 nút (`:9448`, `kill -9` failover **1,99 s** thường / **2,39 s** mTLS / **3,63 s** ESP32-S3 thật, chặn split-brain bằng `haEpoch` đơn điệu + khóa `pg_try_advisory_lock`), Hybrid Persistence PostgreSQL 18.3 + HikariCP (**7/7** test native PG 18.3), Internal Root CA + `HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId` chặt (Java & ESP32) + `--require-mtls` + `--ws-tls`, OWASP Argon2id **19 MiB mặc định**, Operator absolute TTL 8 giờ & Bearer RAM-only, SHA-256 Audit Hash-Chain (`004` + `./run verify-audit`), W3C Enveloped CAP 1.2 XML-DSig, Sharded `FanoutEngine` 4 shard (500/500 ACK), TLS RMI/AlertArchive, Eco GPU 3D và **12/12 kiểm chứng phần cứng ESP32-S3 (`H01–H12`, gồm `H10` LittleFS)**. Các hạn chế **còn lại thực sự** được nêu trung thực:

- **RPO ngắn ở chế độ SQLite HA & phạm vi cụm:** ở chế độ Edge SQLite WAL HA, snapshot `VACUUM INTO` truyền theo sự kiện/chu kỳ (không đồng bộ active-active nên có cửa sổ RPO nhỏ nếu Primary chết trước khi snapshot tới Standby; chế độ Hybrid `--db-type postgres` dùng chung DB + `pg_try_advisory_lock` loại bỏ cửa sổ này). Chưa hỗ trợ cụm Active-Active đa trung tâm dữ liệu.
- **Internal Root CA tự quản lý & mật khẩu demo:** không phải CA công cộng (không OCSP/CRL; `--ws-tls` yêu cầu trình duyệt tin cậy `aegis-ca.crt`); chế độ chạy nhanh vẫn seed mật khẩu demo công khai (dù đã có `--unique-device-secrets` tạo tệp `0600` và `--require-mtls`). Chuỗi băm SHA-256 phát hiện sửa đổi dữ liệu nhưng cần neo `headHash` ra ngoài DB để chống administrator viết lại toàn bộ lịch sử.
- **Multicast giới hạn LAN & đánh đổi băng thông:** TTL = 1, phụ thuộc IGMP router; dù `Scoped 10%` loại bỏ **−84,8% frame / −85,5% byte** bão `SYNC` so với `Full 100%` kéo TLS không lọc, so sánh ngang phạm vi cho thấy hint+TLS pull vẫn tốn **+150,0% frame / +59,5% byte** so với `TCP_SCOPED_FANOUT` (và `Full 100%` tăng **+38,0% byte** so với `TCP_FANOUT`), nên multicast đóng vai trò kênh đánh thức phụ trợ thay vì thay thế TLS unicast.
- **Một số hạng mục vận hành production chưa làm:** quota frame/giây ở tầng wire, masking filter log tập trung, dual-approval, eviction `AckLedger`/`DedupIndex` dài ngày, CAP `geocode`/`polygon`, và phần cứng ESP32-S3 mới thử trên 1 board nguyên mẫu (hộp thư 16 tin, chưa OTA ký số hay cấp phát hàng loạt dù đã đạt trọn vẹn **12/12 `H01–H12` + HA failover `3,63 s`**).
- **Phạm vi đo lường mở rộng:** chưa capture CPU/RSS/WAL chi tiết và chưa chạy benchmark định lượng multicast trên LAN đa máy vật lý (mới chạy demo chức năng 2 máy thật + thử phần cứng ESP32-S3 qua Wi-Fi thật).

## CHƯƠNG 4. KẾT LUẬN VÀ KIẾN NGHỊ

### 4.1 Kết quả đạt được so với mục tiêu

Đối chiếu với mười mục tiêu cụ thể đã đặt ra ở mục 1.2.3, kết quả của đồ án như sau:

1. **Giao thức EBSP/2.0 trên TCP/TLS — đạt.** Khung length-prefix uint32 big-endian L ∈ 1…65536, thân JSON UTF-8 chặt, phong bì `{version, type, messageId, correlationId, sentAt, payload}`, danh mục **40** loại thông điệp (28 lõi và 12 mở rộng tương thích ngược v2, gồm `REPORT_LIST`, `REPORT_STATUS_UPDATE`, `REPORT_UPDATE`); từ chối khung quá cỡ trước cấp phát. Bằng chứng: **58** lượt test protocol (fixture/stream/validation), LIVE Dart↔Java TLS 1.3 interop PASS, peer-review PASS với 249 check đối kháng, Đoạn mã 3.1.
2. **Phân phối một-nhiều theo mục tiêu, bốn mức ưu tiên có công bằng — đạt.** Target snapshot bất biến theo tòa nhà/tầng/zone; PriorityScheduler ưu tiên nghiêm ngặt + MAX_BURST 8 chống bỏ đói; hàng đợi writer 256 với chính sách slow-client. Bằng chứng: TargetResolverTest 14, PrioritySchedulerTest 13, BoundedWriterQueueTest 6, FanoutEngineTest; probe flood 5000 CRITICAL + 20.000 ops ngẫu nhiên không starvation.
3. **ACK hai tầng, trạng thái chỉ tiến — đạt.** ACK_RECEIVED tách biệt ACK_USER; rank guard SQL chiều ACK + guard pre-ack chiều dispatcher (sau khắc phục S-02); client commit inbox trước ACK. Bằng chứng: ClientEngineTest/InboxStoreTest, peer-review review-d xác nhận từng dòng thứ tự durable-first.
4. **Thử lại idempotent — đạt.** Lịch 3s/6s/12s + jitter, tối đa 3 retry rồi FAILED; messageId mới mỗi attempt, deliveryId/alertId/revision ổn định; client khử trùng không hiển thị lặp. Bằng chứng: RetryPolicyTest 11, probe đo cửa sổ retry khớp PROTOCOL (base 200 ms → 260/522/989 ms), 4 messageId phân biệt.
5. **Kết nối lại và đồng bộ — đạt.** Heartbeat 10s/suspect sau 3 lần lỡ; reconnect SYNC kèm knownRevisions; tombstone hủy/hết hạn chặn tin cũ; watchdog client theo interval đàm phán (sau khắc phục L1). Bằng chứng: ClientEngineTest reconnect/watchdog, probe tombstone C/D của review-d.
6. **Khôi phục sau sự cố — đạt.** Công bố nguyên tử BEGIN IMMEDIATE, enqueue chỉ sau COMMIT; RecoveryScanner dựng lại lịch từ PENDING/SENT/RETRY_SCHEDULED/FAILED; không tuyên bố exactly-once. Bằng chứng: TransactionalPublisherTest 6, RecoveryScannerTest 4, TlsLoopback crashRecoveryRedeliversAfterRestart, harness review-b "enqueuer chết sau COMMIT vẫn bền vững và recover đủ".
7. **Bảo mật và phân quyền — đạt cấp Tier-2 (PKI nội bộ, mTLS, Audit Hash-Chain, XML-DSig).** Internal Root CA (`aegis-ca.p12`/`.crt`) + `HTTPS` SAN + kiểm chặt `SERVER_HELLO` `nonce`/`serverId` (trên cả Java & ESP32-S3) + tùy chọn `--require-mtls` & `--ws-tls`; RBAC năm vai trò scope từ CSDL; **OWASP Argon2id mặc định 19 MiB (`19.456 KiB`)** + `--unique-device-secrets` (`0600`); Operator absolute TTL 8 giờ & Bearer RAM-only; giới hạn tần suất đăng nhập theo IP (`AuthRateLimiter` trên cả `:9443` & `:9448`) kiểm trước Argon2id; chuỗi băm SHA-256 kiểm toán (`004_audit_hash_chain.sql` + `./run verify-audit`); W3C Enveloped CAP 1.2 XML-DSig (`RSA-SHA256`); duyệt/thu hồi quyền bằng lệnh server `ADMIN_GRANT_*` chỉ `SYSTEM_ADMIN` trong 1 transaction. Bằng chứng: `Tier2SecurityAndFeaturesTest` (14), `TlsLoopbackIntegrationTest`, `RbacServiceTest`, `ServerSecurityFixesTest`, `Argon2idHasherTest`, `AuditHashChainTest`, `CapXmlTest`, `smoke-mtls-2026-12-25.log`, peer-review Tier-2 `PASS`.
8. **Phòng thí nghiệm UDP/multicast — đạt.** Discovery `discoverTrusted()` kiểm nonce + `HTTPS` SAN + `CN==AEGIS-BLD-A` + `SERVER_HELLO` echo chặt trên cả Java lẫn ESP32-S3; scoped multicast `ALERT_HINT` (`floorNumber`/`zoneCode` ký Ed25519) lọc ngoài phạm vi chống bão `SYNC_REQUEST`; probe multicast thật + fallback unicast. Bằng chứng: **67 lượt test `aegis-network-lab`** (`DiscoveryTrustTest`, `MulticastLoopbackTest`, `AlertHintScopeTest`, `HintSignerTest`, `UnicastFallbackTest`, `VerifiedAlertSubscriberTest`, `FanoutBenchmarkTest`, `AlertArchiveTest`), benchmark hint-only trên `en0` (`fanout-report.json`: −87,5% writes / −97,8% bytes, Bảng 3.20) và benchmark E2E ngang phạm vi `fanout-tier2-scoped10.json` (**−84,8% frame / −85,5% B** vs `full100` pull; **+150,0% / +59,5%** vs `TCP_SCOPED_FANOUT`) & `fanout-tier2-full100.json` (**+106,3% / +38,0%** vs `TCP_FANOUT`).
9. **Đo lường tin cậy (100–500 client, p50/p95/p99, tỷ lệ ACK, chaos) — đạt với bằng chứng đầy đủ.** Hạ tầng đo (`MetricsRegistry`, `SimStats`, `FaultInjector` seed) đã chạy thật: **benchmark 500 client Sharded `FanoutEngine`** (`tier2-500client-bench.json`, `runId=9e81b02c9c68`: **500/500 ACK 100%**, 0 retry, `POST /api/publish` `32,79 ms`, DB `p50=428,30 / p95=828,97 / p99=855,13 ms`, `1.003/1.003` audit chain hợp lệ); tải 100–150 client & loạt E1–E5 (E1 `CRITICAL` 176,5 ms vs `INFO` 10,9 s; E2 100 client p95 297–322 ms và 150 client p95 432–505 ms; E5 `SYNC` 0,27 s); chaos C01–C05 (lossy/delayed/duplicate/flaky/mixed) fleet 50 chạy `failed=[]`; C06–C16 kiểm chứng bằng unit/integration test + probe peer-review. Giới hạn trung thực: chưa đo CPU/RSS/WAL chi tiết và benchmark định lượng multicast trên LAN đa máy thật — không kết luận vượt quá bằng chứng.
10. **Dashboard digital twin — đạt.** Tòa nhà 10 tầng × 4 zone Three.js [7] ráp từ 12 module thật với **7 tab** (`Twin` · `Sự cố` · `Chaos` · `Báo cáo` · `Phễu` · `Vận hành` · `Quản trị`), feed `status/1` snapshot/delta (`ws://` hoặc `--ws-tls` `wss://`), **Eco GPU Mode** (0/2/10/30 vs 60 FPS, `pixelRatio ≤ 1.5`), **Night Sky Dome**, Operator Bearer token lưu RAM, tìm kiếm/lọc tầng 480 thiết bị + nút đăng xuất Admin (`POST /api/admin/logout`), nút Verify Audit Chain + lọc `HA_PROMOTED`/`RECOVERY`/`SESSION_TTL_EXPIRED`, **đỏ nhấp nháy + beacon theo `activeAlerts`/`userAcknowledged`, tooltip 40 phòng thật, click phòng 3D chọn đích Operator, HUD `aria-pressed` độc lập, 1 Legend có `INFO #38bdf8`, 0 console error / 0 Three.js warning và 100% VI/EN**, funnel nhận `received`/`acknowledged` thật, replay/chaos mock/reports. Bằng chứng: **68/68 test dashboard pass** (`i18n` 11 + `logic` 57, gồm huy hiệu cảm biến `KY-026`/`MQ-2`, bảng `Facility Reports` và xuất Biên bản Hậu kiểm HTML/CSV); `npm run build` OK (Vite 8.3.8, 0 console error); ảnh LIVE thật `docs/evidence/app-v2/{web-3d-twin-v2,post-incident-report}.png` và `docs/evidence/dashboard/{twin-live-overview,twin-current-overview,tier2-twin-night,tier2-admin-audit}.png`.

Ngoài mười mục tiêu trên, đồ án mở rộng thêm bốn trụ cột thực tế lớn: (1) **Kiến trúc Tier-2 2A + Hybrid** (`ADR-0003`: Active-Standby HA `:9448` với `haEpoch` đơn điệu + khóa PostgreSQL `pg_try_advisory_lock`, failover `1,99 s` thường / `2,39 s` mTLS / `3,63 s` ESP32-S3 / `9,998 s` Mac→Win `402/402 VALID`, PostgreSQL 18.3 + HikariCP **7/7 native IT PASS** giữ đúng 26 bảng, Internal Root CA/mTLS/`wss://`, OWASP Argon2id 19 MiB, SHA-256 Audit Hash-Chain + `./run demo tamper-check`, W3C CAP 1.2 XML-DSig, TLS RMI `:9446` & TLS `AlertArchive` `:9449`, Sharded `FanoutEngine` 500/500 ACK); (2) **Hệ sinh thái Ứng dụng Cài đặt Thực thụ Flutter Native & `Facility Report` 26 bảng** (`ADR-0004`, `ADR-0005`: `aegis-app/` nối thẳng EBSP/2.0 TLS/UDP bằng `dart:io`, `AEGIS-EBS.app` **51,5 MB** tích hợp tab **Máy chủ Mac** với **Pre-Flight 6 đèn xanh** & tự chạy `--reissue-server` đổi mạng Nhà ↔ Hotspot giữ nguyên Root CA, CI `.github/workflows/release-apps.yml` xuất `AEGIS-EBS-Windows-x64.zip` + `AEGIS-EBS-Android.apk`, chạy nền System Tray + 4 tầng hiển thị `Mute 30s`, `Facility Report` 2 chiều hàng đợi offline tái chiếu từ `audit_events` giữ đúng 26 bảng, **Biên bản Hậu kiểm HTML/PDF & CSV** có Con dấu SHA-256); (3) **Trung tâm Chỉ huy v2 100% Java** (`ADR-0001`, `ADR-0002`: `WebBridgeServer`, Desktop JavaFX `OperatorApp` & `ClientApp` 109 tests, `ALL-CLEAR` 1 chạm, `SessionRegistry.closeUser()` 3,5 ms); và (4) **thiết bị phần cứng thật Zone Beacon trên ESP32-S3 tích hợp cảm biến `KY-026`/`MQ-2`** (`ADR-0006`, mục 3.3.5: biên dịch **`8/8` env `pio run` PASS**, RAM `18,0%` `58.988 B` / Flash `21,0%` `1.374.663 B`, **Local Pre-Alarm** tức thì tại phòng + `SENSOR_FIRE`/`SENSOR_GAS` SOS chờ Operator xác minh 1 chạm `Escalate`, cùng mốc đo phần cứng thật **`12/12` `H01–H12` + HA `kill -9` failover `3,63 s`** tại `docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`).

Tóm lại, đồ án đã **hoàn thành toàn diện cả 70% nền tảng Lập trình mạng (Bài 1–9) lẫn 30% mức độ hoàn thiện, độ sẵn sàng cao (Tier-2 2A+Hybrid), giao diện và tính ứng dụng thực tế** với bằng chứng kiểm chứng độc lập đầy đủ tại `docs/evidence/verify/verify-2026-12-28.log` (**`730 / 730` test tự động PASS**: `618` Java gồm **7/7** native PostgreSQL 18.3 & **5/5** HA & **67/67** `aegis-network-lab` sau sửa dedup macOS 2 tuyến + `68` dashboard + `25` Python + `19` Flutter gồm LIVE Dart↔Java 24 TLS 1.3 interop + **`8/8` env firmware `pio run` PASS** + `./run demo tamper-check` PASS; lưu giữ mốc nền `663/663` ngày 25/12 & `695/695` PR #23–#24; **12/12 kiểm chứng phần cứng thật ESP32-S3 `H01–H12` + HA failover `3,63 s` PASS**; peer-review độc lập Tier-2 `PASS` 0 lỗi mở; tải **500 client** đạt **500/500 ACK**; Active-Standby HA `kill -9` failover **1,99 s** / **2,39 s** mTLS / **9,998 s** Mac→Windows; Scoped 10% Multicast+TLS SYNC **−84,8% frame / −85,5% byte** vs `Full 100%` và **+150,0% / +59,5%** vs `TCP_SCOPED_FANOUT`). Các hạn chế còn lại được nêu thẳng thắn ở mục 4.2–4.3.

### 4.2 Hạn chế chính

Các hạn chế lớn nhất sau khi hoàn thiện Tier-2 2A + Hybrid, được thừa nhận tường minh:

- **Giới hạn vận hành HA & RPO ở chế độ Edge SQLite:** Active-Standby HA (`:9448`) đã xóa điểm lỗi đơn (failover **1,99 s** / **2,39 s** mTLS / **3,63 s** ESP32-S3 thật / **9,998 s** xuyên máy Mac→Windows, chặn split-brain bằng `haEpoch` đơn điệu) và chế độ Hybrid PostgreSQL (`--db-type postgres`) kết hợp khóa `pg_try_advisory_lock` xóa điểm nghẽn single-writer; tuy nhiên trên SQLite WAL vẫn có cửa sổ RPO ngắn giữa hai snapshot `VACUUM INTO`, và chưa triển khai cụm Active-Active đa site.
- **Multicast phạm vi LAN & đánh đổi băng thông:** nhóm `239.10.10.10` (`TTL=1`) phụ thuộc IGMP router; dù `Scoped 10%` loại bỏ `−84,8%` frame / `−85,5%` byte bão `SYNC` so với `Full 100%` không lọc, so sánh ngang phạm vi cho thấy hint+TLS pull vẫn tốn `+150,0%` frame / `+59,5%` byte so với `TCP_SCOPED_FANOUT` (và `Full 100%` tăng `+38,0%` byte so với `TCP_FANOUT`), nên multicast đóng vai trò kênh đánh thức phụ trợ thay vì thay thế TLS unicast.
- **Internal Root CA tự quản lý & hardening vận hành:** dù đã nâng lên Internal Root CA + `HTTPS` SAN + `SERVER_HELLO` `nonce`/`serverId` chặt + `--require-mtls` + `--ws-tls` + OWASP Argon2id 19 MiB + Operator TTL 8h + SHA-256 Audit Hash-Chain + CAP XML-DSig, hệ thống vẫn dùng CA nội bộ (không OCSP/CRL), chưa neo `headHash` ra ngoài DB, chưa có quota frame/giây và log masking filter tập trung.
- **Thiết bị phần cứng & nền Mobile 100% LAN offline:** dù ESP32-S3 lõi đã hoàn tất trọn vẹn **12/12 `H01–H12` + HA failover `3,63 s`** và bản mở rộng cảm biến `KY-026`/`MQ-2` đã biên dịch sạch **`8/8` env `pio run` PASS**, vẫn là 1 board nguyên mẫu (hộp thư 16 tin, MQ-2 đo độ lệch mV tương đối, sẵn sàng kiểm tra bàn thử vật lý trước giờ bảo vệ, chưa có OTA ký số hay cấp phát hàng loạt). Trên di động LAN offline không dùng Cloud Push, iOS bị HĐH tạm treo socket nền và tự đồng bộ đủ qua `SYNC_REQUEST` ngay khi mở app. Ngoài ra chưa có phép đo CPU/RSS/WAL chi tiết và benchmark định lượng multicast trên LAN đa máy thật.

### 4.3 Kiến nghị và hướng phát triển

1. **Mở rộng HA & Cloud-native:** nâng từ Active-Standby 2 nút lên cụm Active-Active với consensus/floor relay cho tầng mất kết nối cục bộ và tự động sao lưu điểm neo `headHash` audit ra kho bất biến ngoài hệ thống.
2. **Mở rộng chuẩn CAP 1.2 [2]:** đã hoàn thiện ký **W3C Enveloped XML-DSig (RSA-SHA256)** và XSD validation; bước tiếp theo là bổ sung `geocode`/`polygon` tọa độ tòa nhà và thử liên thông aggregator ngoài (IPAWS/EU-Alert).
3. **Hardening bảo mật cấp doanh nghiệp:** tích hợp KMS/HSM & OCSP/CRL thay CA nội bộ; bổ sung quota frame/giây, bộ lọc masking log tập trung, dual-approval cho kịch bản diễn tập rộng và eviction `AckLedger`/`DedupIndex` cho vận hành dài ngày.
4. **Mở rộng đo lường & phần cứng:** đo CPU/RSS/WAL chi tiết và benchmark multicast trên LAN 2 máy + switch vật lý; phát triển cấp phát hàng loạt và cập nhật firmware OTA ký số cho Zone Beacon ESP32-S3.

### 4.4 Kết luận chung

Đồ án đã xây dựng thành công AEGIS-EBS (**Hệ sinh thái Thực tế Tier-2: 2A + Hybrid**) — hệ thống thông báo khẩn cấp mô phỏng/đào tạo hoàn chỉnh theo mô hình client–server với giao thức EBSP/2.0 (**40** loại thông điệp) tự xây dựng trên TCP/TLS, kết hợp Active-Standby HA (`:9448`, `haEpoch` đơn điệu + khóa PostgreSQL `pg_try_advisory_lock`), lưu trữ lai SQLite WAL / PostgreSQL 18.3 HikariCP trên **đúng 26 bảng**, Internal Root CA (`--reissue-server`) / mTLS / `wss://`, Sharded `FanoutEngine`, chuỗi băm SHA-256 kiểm toán (`./run demo tamper-check`), Biên bản Hậu kiểm Sự cố HTML/CSV, W3C Enveloped CAP 1.2 XML-DSig, TLS RMI/AlertArchive JEP 290, ứng dụng Flutter Native đa nền tảng (`AEGIS-EBS.app` 51,5 MB + CI `.exe`/`.apk`), bản sao số 3D Eco GPU 7 tab (0 console error) và thiết bị phần cứng ESP32-S3 gắn cảm biến lửa `KY-026` & khí/khói `MQ-2`. Mọi kết luận định lượng trong báo cáo đều bám chặt vào bằng chứng kiểm chứng độc lập lưu trong `docs/evidence/verify/verify-2026-12-28.log` (**`730 / 730` test tự động PASS**: `618` Java + `68` dashboard + `25` Python + `19` Flutter gồm LIVE Dart↔Java 24 TLS 1.3 interop + **`8/8` env firmware `pio run` PASS** + `./run demo tamper-check` PASS; **12/12 kiểm chứng phần cứng ESP32-S3 `H01–H12` + HA failover `3,63 s` PASS** tại `2026-12-25-tier2-zone-beacon.md`; peer-review Tier-2 `PASS` 0 lỗi mở; 500 client đạt **500/500 ACK**; Active-Standby `kill -9` failover **1,99 s** / **2,39 s** mTLS / **9,998 s** Mac→Windows `402/402 VALID`; Scoped 10% Multicast+TLS SYNC **−84,8% frame / −85,5% byte** vs `Full 100%` kéo TLS và **+150,0% / +59,5%** vs `TCP_SCOPED_FANOUT`; loạt E1–E5, chaos C01–C05, dashboard LIVE). Hệ thống là **SIMULATION/TRAINING** — không thay thế hệ thống báo cháy, cảnh báo sơ tán hay thiết bị an toàn sinh mạng đã được chứng nhận.

## TÀI LIỆU THAM KHẢO

[1] Văn Thiên Hoàng (biên soạn). *Lập trình mạng* — giáo trình học phần CMP180. Trường Đại học Công nghệ TP.HCM (HUTECH), 2021. Mã tài liệu 1.2021.CMP180, 105 trang, 9 bài (Bài 1: Tổng quan về lập trình mạng; Bài 2: Quản lý các luồng nhập xuất; Bài 3: Lập trình đa tuyến; Bài 4: Quản lý địa chỉ kết nối mạng; Bài 5: Lập trình socket cho giao thức TCP; Bài 6: Kỹ thuật đa tiến trình và tuần tự hóa đối tượng trong ứng dụng mạng; Bài 7: Lập trình socket cho giao thức UDP; Bài 8: Lập trình multicast; Bài 9: Phân tán đối tượng trong Java bằng RMI). Bản lưu học phần: `CMP180.md` / `CMP180.pdf`.

[2] OASIS. *Common Alerting Protocol Version 1.2*. OASIS Standard, 01/07/2010. https://docs.oasis-open.org/emergency/cap/v1.2/CAP-v1.2-os.html

[3] Oracle. *Java Secure Socket Extension (JSSE) Reference Guide* (JDK 24); *SSLSocket/SSLServerSocket — Java SE 24 Javadoc*; *ExecutorService — Java SE 24 Javadoc*. https://docs.oracle.com/en/java/javase/24/security/java-secure-socket-extension-jsse-reference-guide.html ; https://docs.oracle.com/en/java/javase/24/docs/api/java.base/javax/net/ssl/SSLSocket.html ; https://docs.oracle.com/en/java/javase/24/docs/api/java.base/java/util/concurrent/ExecutorService.html

[4] SQLite. *Write-Ahead Logging*. https://www.sqlite.org/wal.html

[5] OWASP. *Authorization Cheat Sheet*; *Session Management Cheat Sheet*; *Password Storage Cheat Sheet*. https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html ; https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html ; https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html

[6] L. Eggert, G. Fairhurst, G. Shepherd. *UDP Usage Guidelines*. BCP 145, RFC 8085, IETF, 03/2017. https://www.rfc-editor.org/info/rfc8085/

[7] Three.js. *Three.js Documentation* (thư viện đồ họa 3D nền web, dùng cho dashboard digital twin của đồ án). https://threejs.org/docs/

## PHỤ LỤC: MÃ NGUỒN CHƯƠNG TRÌNH (trích đoạn tiêu biểu)

Toàn bộ mã nguồn nằm trong repository `aegis-ebs/` (**7 module Java** + `aegis-dashboard` + `firmware/zone-beacon`). Dưới đây là sáu trích đoạn tiêu biểu, sao chép nguyên từ source tại mốc nền `ae9fd45`; đường dẫn và số dòng được ghi để đối chiếu.

### A.1 Đóng khung EBSP/2.0 — chặn oversize trước khi cấp phát
`aegis-protocol/src/main/java/aegis/protocol/FrameCodecImpl.java:46-68`
```java
@Override
public Envelope decode(byte[] frame) throws FrameException {
  if (frame == null) throw new FrameException("null frame");
  if (frame.length < Protocol.PREFIX_BYTES + 1) {
    throw new FrameException("frame too short: " + frame.length + " bytes");
  }
  int len = readLength(frame, 0);
  checkLength(len); // reject before allocating/copying the body
  if (frame.length != Protocol.PREFIX_BYTES + len) {
    throw new FrameException("length prefix " + len + " does not match actual body "
        + (frame.length - Protocol.PREFIX_BYTES));
  }
  byte[] body = new byte[len];
  System.arraycopy(frame, Protocol.PREFIX_BYTES, body, 0, len);
  return decodeBody(body);
}

@Override
public Envelope readFrame(InputStream in) throws FrameException, IOException {
  DataInputStream din = (in instanceof DataInputStream d) ? d : new DataInputStream(in);
  byte[] header = new byte[Protocol.PREFIX_BYTES];
  din.readFully(header); // handles partial header reads (e.g. 4 x 1-byte chunks)
  int len = readLength(header, 0);
  // ... checkLength(len) rồi din.readFully(body)
}
```

### A.2 Chính sách retry 3s/6s/12s + jitter có tiêm RNG
`aegis-core/src/main/java/aegis/core/RetryPolicy.java:53-74`
```java
public boolean shouldRetry(int attemptsSoFar) {
    requireNonNegative(attemptsSoFar);
    return attemptsSoFar < maxAttempts;
}

/** Delay before the next attempt: exponential backoff plus bounded jitter, saturating. */
public long delayMs(int attemptsSoFar) {
    requireNonNegative(attemptsSoFar);
    long exponential = Math.min(baseDelayMs, DELAY_CAP);
    int shifts = Math.min(attemptsSoFar, 63);
    for (int i = 0; i < shifts && exponential < DELAY_CAP; i++) {
        exponential = exponential > DELAY_CAP / 2 ? DELAY_CAP : exponential * 2;
    }
    long jitter = 0;
    if (baseDelayMs > 0) {
        RandomGenerator rng = jitterSource != null ? jitterSource : ThreadLocalRandom.current();
        jitter = rng.nextLong(baseDelayMs);
    }
    long total = exponential + jitter;
    return total < 0 ? Long.MAX_VALUE : total; // overflow guard for huge baseDelayMs
}
```

### A.3 Rank guard chống lùi trạng thái (sửa H2 từ audit)
`aegis-persistence/src/main/java/aegis/persistence/DeliveryRepo.java:134-142`
```java
public boolean markFailed(String id) throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "UPDATE deliveries SET state='FAILED', next_retry_at=NULL WHERE id=? "
                 + "AND state IN ('PENDING','SENT','RETRY_SCHEDULED')")) {
      ps.setString(1, id);
      return ps.executeUpdate() == 1;
    }
}
```
`markFailed` bị guard ở pre-ack; ACK đã commit (RECEIVED/ACKNOWLEDGED) không thể bị đè thành FAILED; `FanoutEngine.markFailed` chỉ đếm metric/audit khi hàm trả `true`.

### A.4 Từ chối re-auth trên session đã xác thực (sửa H3)
`aegis-server/src/main/java/aegis/server/MessageRouter.java:143-153`
```java
private void authOperator(ClientSession session, Envelope env) throws SQLException {
    if (session.isAuthenticated()) {
      audit.append(actor(session), "AUTH_OPERATOR_REJECTED", "already-authenticated", "DENIED", env.messageId());
      reply(session, "AUTH_RESULT", env.messageId(),
          Json.obj().put("ok", false).put("code", "ALREADY_AUTHENTICATED"));
      return;
    }
    // ... xác thực bình thường
}
```
`authDevice` có guard tương tự. Client/simulator chỉ auth đúng một lần trên mỗi socket mới, nên thay đổi không phá luồng reconnect (review độc lập §3.3).

### A.5 Bounded async writer cho WebSocket status feed (sửa H4)
`aegis-server/src/main/java/aegis/server/WsConnection.java:48-68`
```java
public boolean sendText(String text) {
    if (closed) return false;
    if (!outQueue.offer(text)) {
      // Slow subscriber: backlog full. Drop it instead of blocking the feed (H4).
      close();
      return false;
    }
    return true;
}

/** Drains the outbound queue on a dedicated thread; blocking writes live here only. */
private void writeLoop() {
    try {
      while (!closed) {
        String text = outQueue.take();
        if (!writeFrame(text)) return;
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt(); // close() interrupted us
    }
}
```
`outQueue` có sức chứa 256; subscriber chậm bị đóng thay vì làm kẹt timer pool phát snapshot/delta.

### A.6 Digital twin 3D nhận trạng thái thật
`aegis-dashboard/src/main.js:240-253` (trích rút gọn)
```js
if (statusVizApi) {
  statusVizApi.setStatus(s); // zone tint + heatmap + markers + beacons + ACK
}
uiApi?.setStatus?.(s); // HUD legend counts + per-floor severity dots
```
`statusViz.js` quét `userData.zoneCode` của 40 zone plate do `interior.js` tạo, tô màu theo severity chuẩn tắc; camera.js cung cấp fly-to-floor/cutaway/explode; lighting.js điều khiển ngày/đêm. Ảnh nghiệm thu LIVE: Hình 3.8.

Các module còn lại (server `FanoutEngine`, `MessageRouter`, `StatusFeedService`; client `AlertClientEngine`; simulator `SimAgent`; network-lab `MulticastHintPublisher`; persistence repos) được liệt kê đầy đủ trong `Agents.md` và `docs/design/ARCHITECTURE.md`. Mã nguồn không sao chép toàn bộ vào báo cáo để tránh trùng lặp; người đọc có thể đối chiếu trực tiếp repository kèm commit SHA ghi trong từng phần evidence.
