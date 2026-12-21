# **Đề xuất dự án CMP180: Emergency Broadcast System**

Phân tích ý tưởng • Kiến trúc hệ thống • Công nghệ • Chức năng • Lộ trình triển khai

Theo mình, chủ đề **Hệ thống thông báo khẩn cấp cho tòa nhà văn phòng (Emergency Broadcast System – EBS)** có tiềm năng trở thành một đồ án rất tốt cho môn CMP180 – Lập trình mạng.

Điểm thú vị là dự án không chỉ dừng ở việc server gửi tin nhắn đến nhiều client. Bạn có thể xây dựng một hệ thống mô phỏng trung tâm điều hành an toàn của tòa nhà, nơi quản trị viên phát cảnh báo theo từng tầng, theo mức độ nguy hiểm, theo dõi máy nào đã nhận được thông báo, máy nào mất kết nối và tự động gửi lại.

Mình đề xuất phát triển theo hướng:

**EBS Command Center – Hệ thống điều phối và phát cảnh báo khẩn cấp theo thời gian thực cho tòa nhà thông minh.**

[Active Shooter emergency alert, response and communication system](https://images.openai.com/static-rsc-4/AnKFSlKQsM3WAuyZa8e4IHAKXd7-1DZTo5cC_rhJuDE8nXKsuJLFHF8T8QhQu3Uf0YbIYOwHRYMpiNJFvdji_NRaLFsJLssun_7lGHa3YeDjwUwMBgH5wvY-wSJmoJADPvrJek90dBaMP5uQLIwSvewAe0_eHR7OddNyomaqoHY?purpose=inline)

[go2blu.com](https://www.go2blu.com/notify-virtual-alert-system.html?utm_source=chatgpt.com)

Hình tham khảo định hướng giao diện trung tâm điều hành, không phải ảnh của sản phẩm đã xây dựng.

## **1. Vì sao chủ đề này rất phù hợp với CMP180?**

Từ hai tài liệu `CMP180.md` và `CMP180.pdf`, giáo trình có 9 bài và bao phủ gần như toàn bộ kiến thức để phát triển hệ thống.

| Kiến thức CMP180                   | Ứng dụng vào dự án                           |
| ---------------------------------- | -------------------------------------------- |
| Bài 1: TCP/IP, IP, DNS             | Thiết lập kết nối giữa các máy trong tòa nhà |
| Bài 2: I/O Streams                 | Gửi và nhận dữ liệu cảnh báo                 |
| Bài 3: Multithreading              | Xử lý đồng thời nhiều client                 |
| Bài 4: InetAddress                 | Xác định và quản lý địa chỉ thiết bị         |
| Bài 5: TCP Socket                  | Kênh giao tiếp chính giữa server/client      |
| Bài 6: Multi-client, Serialization | Phân phối cảnh báo có cấu trúc               |
| Bài 7: UDP Socket                  | Phát hiện hoặc thông báo trên mạng nội bộ    |
| Bài 8: Multicast                   | Phát dữ liệu đến nhóm thiết bị               |
| Bài 9: Java RMI                    | Mở rộng điều khiển dịch vụ từ xa             |

Trong đó, **Bài 3, 5, 6 và 7** nên được xem là nền tảng kỹ thuật chính.

Đặc biệt, hệ thống có thể thể hiện rõ những gì giảng viên cần đánh giá trong môn Lập trình mạng: quản lý kết nối, thiết kế giao thức, truyền nhận dữ liệu, xử lý đa luồng, kiểm soát lỗi và đồng bộ trạng thái.

## **2. Ý tưởng sản phẩm: EBS Command Center**

Hãy tưởng tượng một tòa nhà văn phòng gồm 10 tầng, mỗi tầng có nhiều máy tính nhân viên. Tất cả máy tính đều chạy ứng dụng EBS Client và kết nối về một server trung tâm qua mạng LAN.

Khi phát hiện cháy tại tầng 5, nhân viên an ninh được phân quyền có thể tạo cảnh báo:

**CẢNH BÁO CHÁY – TẦNG 5**

Mức độ: CRITICAL • Khu vực: Tầng 4–6

Hệ thống phát hiện sự cố cháy tại tầng 5. Vui lòng di chuyển theo lối thoát hiểm được hướng dẫn. Không sử dụng thang máy.

Mã cảnh báo: ALT-000128

MÔ PHỎNG

Ngay lập tức, hệ thống thực hiện:

1. Kiểm tra người phát cảnh báo có quyền hay không.
2. Xác định danh sách client thuộc khu vực cần cảnh báo.
3. Đẩy thông báo đến client đang kết nối.
4. Client hiển thị cửa sổ khẩn cấp và phát âm thanh theo mức độ.
5. Client gửi phản hồi xác nhận đã nhận về server.
6. Server theo dõi những client chưa xác nhận, gửi lại hoặc đưa vào hàng chờ.
7. Dashboard hiển thị trạng thái phân phối theo thời gian thực và lưu nhật ký.

Đó là quy trình demo có thể quan sát trực tiếp, thay vì chỉ nhìn các dòng log trong terminal.

## **3. Sáu chức năng quan trọng nhất**

**1. Broadcast cảnh báo theo khu vực**

Gửi đến toàn tòa nhà, một tầng, nhiều tầng hoặc nhóm thiết bị cụ thể. Server quản lý danh sách client theo `buildingId`, `floorId` và `deviceId`.

**2. Phân cấp mức độ ưu tiên**

Bốn mức: INFO, WARNING, EMERGENCY và CRITICAL. Cảnh báo nghiêm trọng được ưu tiên trong hàng đợi xử lý và có cách hiển thị nổi bật hơn.

**3. ACK và xác nhận người dùng**

Phân biệt client đã nhận dữ liệu (`RECEIVED`) với người dùng thực sự nhấn xác nhận (`ACKNOWLEDGED`). Hai trạng thái này không giống nhau.

**4. Tự động gửi lại khi thất bại**

Khi ACK bị mất, server gửi lại cùng mã cảnh báo. Client nhận diện bản tin trùng lặp để tránh phát thông báo nhiều lần.

**5. Phân quyền RBAC**

Admin quản lý hệ thống; Security Operator phát cảnh báo; Floor Manager có quyền theo khu vực; Employee nhận và xác nhận cảnh báo.

**6. Nhật ký và giám sát thời gian thực**

Lưu người gửi, thời gian, người nhận, kết quả phân phối, số lần retry, hoạt động xác nhận và các hành động quản trị.

Đây nên là sáu chức năng bắt buộc của phiên bản đầu tiên, vì chúng bám sát yêu cầu đề tài và tạo thành một hệ thống hoàn chỉnh.

## **4. Kiến trúc hệ thống mình đề xuất**

Mình ưu tiên kiến trúc **Java TCP Socket Client/Server**, không sử dụng MQTT hay Firebase làm kênh truyền chính trong phiên bản đầu tiên.

Lý do: nếu sử dụng hoàn toàn một dịch vụ messaging có sẵn, phần quan trọng nhất của đồ án CMP180 — tự xây dựng giao thức truyền thông và cơ chế quản lý kết nối — sẽ bị giảm đáng kể.

Kiến trúc EBS Command Center

\#chatgpt-mermaid-\_r_1b3\_{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;fill:rgb(237, 237, 237);}@keyframes edge-animation-frame{from{stroke-dashoffset:0;}}@keyframes dash{to{stroke-dashoffset:0;}}#chatgpt-mermaid-\_r_1b3\_ .edge-animation-slow{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 50s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_1b3\_ .edge-animation-fast{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 20s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_1b3\_ .error-icon{fill:rgb(48, 48, 48);}#chatgpt-mermaid-\_r_1b3\_ .error-text{fill:rgb(237, 237, 237);stroke:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_1b3\_ .edge-thickness-normal{stroke-width:1px;}#chatgpt-mermaid-\_r_1b3\_ .edge-thickness-thick{stroke-width:3.5px;}#chatgpt-mermaid-\_r_1b3\_ .edge-pattern-solid{stroke-dasharray:0;}#chatgpt-mermaid-\_r_1b3\_ .edge-thickness-invisible{stroke-width:0;fill:none;}#chatgpt-mermaid-\_r_1b3\_ .edge-pattern-dashed{stroke-dasharray:3;}#chatgpt-mermaid-\_r_1b3\_ .edge-pattern-dotted{stroke-dasharray:2;}#chatgpt-mermaid-\_r_1b3\_ .marker{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1b3\_ .marker.cross{stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1b3\_ svg{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;}#chatgpt-mermaid-\_r_1b3\_ p{margin:0;}#chatgpt-mermaid-\_r_1b3\_ .label{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_1b3\_ .cluster-label text{fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_1b3\_ .cluster-label span{color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_1b3\_ .cluster-label span p{background-color:transparent;}#chatgpt-mermaid-\_r_1b3\_ .label text,#chatgpt-mermaid-\_r_1b3\_ span{fill:rgb(237, 237, 237);color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_1b3\_ .node rect,#chatgpt-mermaid-\_r_1b3\_ .node circle,#chatgpt-mermaid-\_r_1b3\_ .node ellipse,#chatgpt-mermaid-\_r_1b3\_ .node polygon,#chatgpt-mermaid-\_r_1b3\_ .node path{fill:rgb(19, 33, 54);stroke:rgb(31, 78, 148);stroke-width:1px;}#chatgpt-mermaid-\_r_1b3\_ .rough-node .label text,#chatgpt-mermaid-\_r_1b3\_ .node .label text,#chatgpt-mermaid-\_r_1b3\_ .image-shape .label,#chatgpt-mermaid-\_r_1b3\_ .icon-shape .label{text-anchor:middle;}#chatgpt-mermaid-\_r_1b3\_ .node .katex path{fill:#000;stroke:#000;stroke-width:1px;}#chatgpt-mermaid-\_r_1b3\_ .rough-node .label,#chatgpt-mermaid-\_r_1b3\_ .node .label,#chatgpt-mermaid-\_r_1b3\_ .image-shape .label,#chatgpt-mermaid-\_r_1b3\_ .icon-shape .label{text-align:center;}#chatgpt-mermaid-\_r_1b3\_ .node.clickable{cursor:pointer;}#chatgpt-mermaid-\_r_1b3\_ .root .anchor path{fill:rgb(175, 175, 175)!important;stroke-width:0;stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1b3\_ .arrowheadPath{fill:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1b3\_ .edgePath .path{stroke:rgb(175, 175, 175);stroke-width:1px;}#chatgpt-mermaid-\_r_1b3\_ .flowchart-link{stroke:rgb(175, 175, 175);fill:none;}#chatgpt-mermaid-\_r_1b3\_ .edgeLabel{background-color:rgb(14, 14, 14);text-align:center;}#chatgpt-mermaid-\_r_1b3\_ .edgeLabel p{background-color:rgb(14, 14, 14);}#chatgpt-mermaid-\_r_1b3\_ .edgeLabel rect{opacity:0.5;background-color:rgb(14, 14, 14);fill:rgb(14, 14, 14);}#chatgpt-mermaid-\_r_1b3\_ .labelBkg{background-color:rgba(14, 14, 14, 0.5);}#chatgpt-mermaid-\_r_1b3\_ .cluster rect{fill:rgb(48, 48, 48);stroke:rgba(255, 255, 255, 0.15);stroke-width:1px;}#chatgpt-mermaid-\_r_1b3\_ .cluster text{fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_1b3\_ .cluster span{color:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_1b3\_ div.mermaidTooltip{position:absolute;text-align:center;max-width:200px;padding:2px;font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:12px;background:rgb(48, 48, 48);border:1px solid rgba(255, 255, 255, 0.15);border-radius:2px;pointer-events:none;z-index:100;}#chatgpt-mermaid-\_r_1b3\_ .flowchartTitleText{text-anchor:middle;font-size:18px;fill:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_1b3\_ rect.text{fill:none;stroke-width:0;}#chatgpt-mermaid-\_r_1b3\_ .icon-shape,#chatgpt-mermaid-\_r_1b3\_ .image-shape{background-color:rgb(14, 14, 14);text-align:center;}#chatgpt-mermaid-\_r_1b3\_ .icon-shape p,#chatgpt-mermaid-\_r_1b3\_ .image-shape p{background-color:rgb(14, 14, 14);padding:2px;}#chatgpt-mermaid-\_r_1b3\_ .icon-shape .label rect,#chatgpt-mermaid-\_r_1b3\_ .image-shape .label rect{opacity:0.5;background-color:rgb(14, 14, 14);fill:rgb(14, 14, 14);}#chatgpt-mermaid-\_r_1b3\_ .label-icon{display:inline-block;height:1em;overflow:visible;vertical-align:-0.125em;}#chatgpt-mermaid-\_r_1b3\_ .node .label-icon path{fill:currentColor;stroke:revert;stroke-width:revert;}#chatgpt-mermaid-\_r_1b3\_ .node .neo-node{stroke:rgb(31, 78, 148);}#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].node rect,#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].cluster rect,#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].node polygon{stroke:url(#chatgpt-mermaid-\_r_1b3\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].swimlane.cluster rect{filter:none;}#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].node path{stroke:url(#chatgpt-mermaid-\_r_1b3\_-gradient);stroke-width:1px;}#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].node .outer-path{filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].node .neo-line path{stroke:rgb(31, 78, 148);filter:none;}#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].node circle{stroke:url(#chatgpt-mermaid-\_r_1b3\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].node circle .state-start{fill:#000000;}#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].icon-shape .icon{fill:url(#chatgpt-mermaid-\_r_1b3\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1b3\_ [data-look="neo"].icon-shape .icon-neo path{stroke:url(#chatgpt-mermaid-\_r_1b3\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1b3\_ .node text{font-size:14px;font-weight:600;letter-spacing:normal;fill:rgb(232, 232, 232);}#chatgpt-mermaid-\_r_1b3\_ .edgeLabels text{font-size:13px;font-weight:600;letter-spacing:-0.08px;fill:rgb(232, 232, 232);}#chatgpt-mermaid-\_r_1b3\_ .node tspan[font-weight="normal"],#chatgpt-mermaid-\_r_1b3\_ .edgeLabels tspan[font-weight="normal"]{font-weight:600;}#chatgpt-mermaid-\_r_1b3\_ .edgeLabel .label rect{opacity:1;rx:13px;ry:13px;fill:rgb(19, 19, 19);stroke:rgb(47, 47, 47);stroke-width:1px;}#chatgpt-mermaid-\_r_1b3\_ .node rect,#chatgpt-mermaid-\_r_1b3\_ .node circle,#chatgpt-mermaid-\_r_1b3\_ .node ellipse,#chatgpt-mermaid-\_r_1b3\_ .node polygon,#chatgpt-mermaid-\_r_1b3\_ .node path{fill:rgb(24, 24, 24);stroke:rgba(255, 255, 255, 0.1);stroke-width:1px;}#chatgpt-mermaid-\_r_1b3\_ .node rect{rx:16px;ry:16px;}#chatgpt-mermaid-\_r_1b3\_ .mermaid-decision .label-container{fill:rgb(19, 19, 19);stroke:rgb(47, 47, 47);stroke-dasharray:2,2;}#chatgpt-mermaid-\_r_1b3\_ .edgePaths .flowchart-link{stroke:rgb(175, 175, 175);stroke-width:1px;stroke-linecap:round;stroke-linejoin:round;}#chatgpt-mermaid-\_r_1b3\_ .marker{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1b3\_ :root{--mermaid-font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";}Admin / Security OperatorDashboard quản trịEBS Central ServerAuthentication & RBACAlert DispatcherDelivery & ACK ManagerSQLite DatabaseTCP Socket GatewayClient - Tầng 1Client - Tầng 2Client - Tầng NPopup / Âm thanhPopup / Âm thanhPopup / Âm thanh

Dashboard quản trị có thể là ứng dụng JavaFX hoặc giao diện web. Các client giao tiếp với server qua Java TCP Socket.

### **Các thành phần chính**

**EBS Central Server**

Đây là bộ phận cốt lõi, có nhiệm vụ quản lý TCP connections, xử lý đăng nhập, phân quyền, hàng đợi, phân phối cảnh báo và ACK.

**EBS Desktop Client**

Ứng dụng chạy trên máy nhân viên, tự động kết nối về server, nhận thông báo, hiển thị cảnh báo, gửi ACK và kết nối lại nếu mất mạng.

**Admin Dashboard**

Cho phép quản trị tòa nhà, thiết lập người dùng, phát cảnh báo, xem sơ đồ tầng và thống kê trạng thái.

**Database**

Lưu các bản tin, thiết bị, người dùng, lịch sử phân phối, quyền truy cập và nhật ký hệ thống.

### **TCP hay UDP là phù hợp nhất?**

| Tiêu chí                         | TCP                  | UDP                                   |
| -------------------------------- | -------------------- | ------------------------------------- |
| Kết nối lâu dài                  | Phù hợp              | Không có kết nối TCP tương đương      |
| Truyền dữ liệu theo thứ tự       | Có                   | Không đảm bảo                         |
| Phát tin đến nhiều client        | Qua nhiều socket     | Có thể dùng multicast                 |
| Truyền tin cậy ở tầng vận chuyển | Có                   | Cần tự bổ sung                        |
| ACK nghiệp vụ                    | Vẫn phải tự xây dựng | Phải tự xây dựng                      |
| Vai trò đề xuất                  | Kênh cảnh báo chính  | Khám phá server, thử nghiệm multicast |

**Đề xuất:** Dùng TCP để phân phối và xác nhận cảnh báo. UDP chỉ làm chức năng bổ trợ, ví dụ server discovery trong mạng LAN hoặc một chế độ multicast thử nghiệm.

Cách này vẫn khai thác kiến thức Bài 7–8 mà không khiến hệ thống chính phụ thuộc vào multicast.

## **5. Điểm khác biệt giúp dự án nổi bật: Reliable Emergency Delivery**

Đây là phần mình đề xuất đầu tư kỹ nhất.

Thông thường, một ứng dụng chat chỉ cần gửi và hiển thị tin nhắn. Nhưng với Emergency Broadcast System, một thông báo có thể rất quan trọng, nên cần biết **đã gửi tới đâu, thiết bị nào nhận được, và có ai xác nhận hay chưa**.

### **Quy trình truyền tin và ACK**

EBS ClientEBS ServerOperatorEBS ClientEBS ServerOperator#chatgpt-mermaid-\_r_1bb\_{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;fill:rgb(237, 237, 237);}@keyframes edge-animation-frame{from{stroke-dashoffset:0;}}@keyframes dash{to{stroke-dashoffset:0;}}#chatgpt-mermaid-\_r_1bb\_ .edge-animation-slow{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 50s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_1bb\_ .edge-animation-fast{stroke-dasharray:9,5!important;stroke-dashoffset:900;animation:dash 20s linear infinite;stroke-linecap:round;}#chatgpt-mermaid-\_r_1bb\_ .error-icon{fill:rgb(48, 48, 48);}#chatgpt-mermaid-\_r_1bb\_ .error-text{fill:rgb(237, 237, 237);stroke:rgb(237, 237, 237);}#chatgpt-mermaid-\_r_1bb\_ .edge-thickness-normal{stroke-width:1px;}#chatgpt-mermaid-\_r_1bb\_ .edge-thickness-thick{stroke-width:3.5px;}#chatgpt-mermaid-\_r_1bb\_ .edge-pattern-solid{stroke-dasharray:0;}#chatgpt-mermaid-\_r_1bb\_ .edge-thickness-invisible{stroke-width:0;fill:none;}#chatgpt-mermaid-\_r_1bb\_ .edge-pattern-dashed{stroke-dasharray:3;}#chatgpt-mermaid-\_r_1bb\_ .edge-pattern-dotted{stroke-dasharray:2;}#chatgpt-mermaid-\_r_1bb\_ .marker{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1bb\_ .marker.cross{stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1bb\_ svg{font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";font-size:16px;}#chatgpt-mermaid-\_r_1bb\_ p{margin:0;}#chatgpt-mermaid-\_r_1bb\_ .actor{stroke:rgb(31, 78, 148);fill:rgb(19, 33, 54);stroke-width:1;}#chatgpt-mermaid-\_r_1bb\_ rect.actor.outer-path[data-look="neo"]{filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1bb\_ rect.note[data-look="neo"]{stroke:rgb(58, 132, 63);fill:rgb(48, 48, 48);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1bb\_ text.actor>tspan{fill:rgb(237, 237, 237);stroke:none;}#chatgpt-mermaid-\_r_1bb\_ .actor-line{stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1bb\_ .innerArc{stroke-width:1.5;stroke-dasharray:none;}#chatgpt-mermaid-\_r_1bb\_ .messageLine0{stroke-width:1.5;stroke-dasharray:none;stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1bb\_ .messageLine1{stroke-width:1.5;stroke-dasharray:2,2;stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1bb\_ [id$="-arrowhead"] path{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1bb\_ .sequenceNumber{fill:#505050;}#chatgpt-mermaid-\_r_1bb\_ [id$="-sequencenumber"]{fill:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1bb\_ [id$="-crosshead"] path{fill:rgb(175, 175, 175);stroke:rgb(175, 175, 175);}#chatgpt-mermaid-\_r_1bb\_ .messageText{fill:rgb(237, 237, 237);stroke:none;}#chatgpt-mermaid-\_r_1bb\_ .labelBox{stroke:rgba(255, 255, 255, 0.15);fill:rgb(14, 14, 14);filter:none;}#chatgpt-mermaid-\_r_1bb\_ .labelText,#chatgpt-mermaid-\_r_1bb\_ .labelText>tspan{fill:rgb(237, 237, 237);stroke:none;}#chatgpt-mermaid-\_r_1bb\_ .loopText,#chatgpt-mermaid-\_r_1bb\_ .loopText>tspan{fill:rgb(237, 237, 237);stroke:none;}#chatgpt-mermaid-\_r_1bb\_ .sectionTitle,#chatgpt-mermaid-\_r_1bb\_ .sectionTitle>tspan{fill:rgb(237, 237, 237);stroke:none;}#chatgpt-mermaid-\_r_1bb\_ .loopLine{stroke-width:2px;stroke-dasharray:2,2;stroke:rgba(255, 255, 255, 0.15);fill:rgba(255, 255, 255, 0.15);}#chatgpt-mermaid-\_r_1bb\_ .note{stroke:rgb(58, 132, 63);fill:rgb(48, 48, 48);}#chatgpt-mermaid-\_r_1bb\_ .noteText,#chatgpt-mermaid-\_r_1bb\_ .noteText>tspan{fill:rgb(237, 237, 237);stroke:none;font-weight:normal;}#chatgpt-mermaid-\_r_1bb\_ .activation0{fill:rgb(48, 48, 48);stroke:hsl(0, 0%, 8.8235294118%);}#chatgpt-mermaid-\_r_1bb\_ .activation1{fill:rgb(48, 48, 48);stroke:hsl(0, 0%, 8.8235294118%);}#chatgpt-mermaid-\_r_1bb\_ .activation2{fill:rgb(48, 48, 48);stroke:hsl(0, 0%, 8.8235294118%);}#chatgpt-mermaid-\_r_1bb\_ .actorPopupMenu{position:absolute;}#chatgpt-mermaid-\_r_1bb\_ .actorPopupMenuPanel{position:absolute;fill:rgb(19, 33, 54);box-shadow:0px 8px 16px 0px rgba(0,0,0,0.2);filter:drop-shadow(3px 5px 2px rgb(0 0 0 / 0.4));}#chatgpt-mermaid-\_r_1bb\_ .actor-man circle,#chatgpt-mermaid-\_r_1bb\_ line{fill:rgb(19, 33, 54);stroke-width:2px;}#chatgpt-mermaid-\_r_1bb\_ g rect.rect{filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));stroke:rgb(31, 78, 148);}#chatgpt-mermaid-\_r_1bb\_ .node .neo-node{stroke:rgb(31, 78, 148);}#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].node rect,#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].cluster rect,#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].node polygon{stroke:url(#chatgpt-mermaid-\_r_1bb\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].swimlane.cluster rect{filter:none;}#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].node path{stroke:url(#chatgpt-mermaid-\_r_1bb\_-gradient);stroke-width:1px;}#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].node .outer-path{filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].node .neo-line path{stroke:rgb(31, 78, 148);filter:none;}#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].node circle{stroke:url(#chatgpt-mermaid-\_r_1bb\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].node circle .state-start{fill:#000000;}#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].icon-shape .icon{fill:url(#chatgpt-mermaid-\_r_1bb\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1bb\_ [data-look="neo"].icon-shape .icon-neo path{stroke:url(#chatgpt-mermaid-\_r_1bb\_-gradient);filter:drop-shadow( 1px 2px 2px rgba(185,185,185,1));}#chatgpt-mermaid-\_r_1bb\_ :root{--mermaid-font-family:-apple-system-body,ui-sans-serif,-apple-system,system-ui,"Segoe UI",Helvetica,"Apple Color Emoji",Arial,sans-serif,"Segoe UI Emoji","Segoe UI Symbol";}opt[Người dùng xác nhận]opt[Hết thời gian chờACK_RECEIVED]CREATE_ALERTKiểm tra quyền và lưu cảnh báoALERT_PUSH (alertId)Lưu cảnh báo vào local storageACK_RECEIVED (alertId)Hiển thị popupACK_USER (alertId)ALERT_PUSH lại cùng alertIdKiểm tra trùng lặpACK_RECEIVED

### **Thiết kế trạng thái**

| Trạng thái     | Ý nghĩa                                     |
| -------------- | ------------------------------------------- |
| `PENDING`      | Chưa đưa vào kênh gửi                       |
| `SENT`         | Server đã gửi dữ liệu lên kết nối           |
| `RECEIVED`     | Client đã xác nhận lưu được bản tin         |
| `ACKNOWLEDGED` | Người dùng đã nhấn xác nhận                 |
| `RETRYING`     | Đang thử gửi lại                            |
| `FAILED`       | Chưa xác nhận thành công sau giới hạn retry |
| `EXPIRED`      | Cảnh báo không còn hiệu lực                 |

Cần nhớ rằng `SENT` không có nghĩa người nhận đã thấy thông báo. Tương tự, `RECEIVED` không có nghĩa người trong tòa nhà đã đọc hay làm theo hướng dẫn.

### **Cơ chế retry có kiểm soát**

Ví dụ chính sách demo:

- Sau 3 giây chưa nhận `ACK_RECEIVED`: gửi lại lần 1.
- Sau 6 giây tiếp theo: gửi lại lần 2.
- Sau 12 giây tiếp theo: gửi lại lần 3.
- Nếu vẫn thất bại: đánh dấu `FAILED` hoặc chuyển sang chờ client kết nối lại.
- Khi client reconnect, server gửi các cảnh báo còn hiệu lực mà thiết bị chưa nhận.

Các mốc thời gian này là tham số thử nghiệm, không phải tiêu chuẩn an toàn cho hệ thống cảnh báo thực tế.

Một điểm kỹ thuật rất quan trọng là mỗi cảnh báo phải có `alertId` duy nhất, ví dụ UUID. Khi server retry, vẫn sử dụng cùng ID.

Nếu client đã nhận thông báo nhưng ACK bị mất trên đường về server, việc gửi lại không được tạo thành ba cảnh báo khác nhau.

Cơ chế này được gọi là *idempotent processing* (xử lý lặp an toàn).

Trong nghiên cứu thực tế, giao thức MQTT có khái niệm QoS 1 (*at least once*), tức cơ chế phân phối có xác nhận và có thể gửi bản tin lặp. Bạn có thể tham khảo nguyên lý ACK/retry từ đặc tả MQTT của OASIS nhưng tự xây dựng trong Java Socket.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://docs.oasis-open.org\&sz=32)

docs.oasis-open.org+1



## **6. Thiết kế giao thức truyền thông riêng**

Đây là chi tiết rất đáng đưa vào báo cáo CMP180.

Thay vì chỉ gửi chuỗi như `FIRE ALERT`, bạn nên thiết kế một giao thức thông điệp của riêng dự án, chẳng hạn **EBSP – Emergency Broadcast System Protocol**.

Mỗi message có cấu trúc JSON và được truyền trên TCP bằng cơ chế length-prefix: 4 byte độ dài theo network byte order, tiếp theo là dữ liệu UTF-8.

Ví dụ cảnh báo:

```
{
  "protocolVersion": 1,
  "type": "ALERT_PUSH",
  "messageId": "msg-001",
  "alertId": "alert-128",
  "priority": "CRITICAL",
  "category": "FIRE",
  "target": {
    "buildingId": "B01",
    "floors": [4, 5, 6]
  },
  "title": "Fire Emergency",
  "message": "Evacuate using designated exits.",
  "createdAt": "2026-11-20T10:00:00Z",
  "expiresAt": "2026-11-20T11:00:00Z"
}
```

Đây là ví dụ thiết kế mới, không phải định dạng có sẵn trong tài liệu CMP180.

Các loại thông điệp cần hỗ trợ:

| Message         | Chức năng                           |
| --------------- | ----------------------------------- |
| `AUTH_REQUEST`  | Đăng nhập hoặc xác thực thiết bị    |
| `AUTH_RESPONSE` | Trả kết quả xác thực                |
| `HEARTBEAT`     | Kiểm tra tình trạng kết nối         |
| `CREATE_ALERT`  | Tạo cảnh báo mới                    |
| `ALERT_PUSH`    | Server gửi cảnh báo                 |
| `ACK_RECEIVED`  | Xác nhận client nhận và lưu bản tin |
| `ACK_USER`      | Người dùng xác nhận                 |
| `SYNC_REQUEST`  | Đồng bộ sau khi reconnect           |
| `ALERT_CANCEL`  | Hủy cảnh báo có kiểm soát           |
| `ERROR`         | Thông báo lỗi giao thức             |

Vì TCP là byte stream, không có ranh giới thông điệp JSON tự nhiên, việc thiết kế framing như length-prefix là phần kiến thức rất đáng thể hiện.

### **Tham khảo tiêu chuẩn cảnh báo thực tế**

Có một tiêu chuẩn liên quan trực tiếp đến chủ đề này là **Common Alerting Protocol (CAP) 1.2**, do OASIS công bố.

CAP định nghĩa cách biểu diễn và trao đổi thông báo cảnh báo khẩn cấp, với các thông tin như loại sự kiện, mức độ nguy hiểm, tính khẩn cấp, độ chắc chắn, khu vực ảnh hưởng và thời gian hiệu lực.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://www.oasis-open.org\&sz=32)

OASIS Open+1



Bạn không cần triển khai đầy đủ CAP cho đồ án, nhưng có thể lấy cảm hứng để thiết kế metadata và thêm chức năng xuất bản tin theo CAP như một phần mở rộng.

## **7. Giao diện demo nên xây dựng**

Mình đề xuất có hai giao diện tách biệt.

### **Dashboard quản trị**

EBS Command Center

Demo • Building B01

&#x20;Server online

Thiết bị

# **120**

Đã đăng ký

Online

# **114**

Đang kết nối

Offline

# **6**

Chờ đồng bộ

**Cảnh báo đang theo dõi**

CRITICAL

**Fire Emergency**

Target: Floors 4, 5, 6

ACTIVE

## **45**

Delivered

## **38**

Confirmed

## **7**

Pending

Ví dụ dữ liệu minh họa: 45 thiết bị thuộc khu vực nhận cảnh báo; 38 người đã xác nhận.

Các tính năng nên có trên dashboard: tạo thông báo, chọn tầng, lọc theo mức ưu tiên, xem danh sách thiết bị và tình trạng ACK, xem lịch sử, quản lý người dùng.

### **EBS Client**

EBS Client — Floor 05

Connected

## **FIRE EMERGENCY**

CRITICAL • Floor 05

Please evacuate immediately using the designated emergency exits. Do not use elevators.

Received

Acknowledge

Mockup minh họa, chưa phải giao diện chạy thật. Nút Acknowledge sẽ được lập trình gửi ACK_USER về server.

Để tạo sự khác biệt so với đồ án chat thông thường, bạn có thể thêm **Building Floor Monitor**: sơ đồ các tầng trong tòa nhà, mỗi tầng có màu trạng thái tương ứng và số lượng client online/đã xác nhận.

Đây là phần rất trực quan khi thuyết trình.

## **8. Công nghệ nên sử dụng**

Vì đây là đồ án Lập trình mạng Java, mình đề xuất ưu tiên công nghệ dễ kiểm soát và thể hiện rõ mã nguồn tự viết.

| Thành phần         | Đề xuất                        | Lý do                                    |
| ------------------ | ------------------------------ | ---------------------------------------- |
| Ngôn ngữ           | Java 21                        | Có các API mạng và concurrency cần thiết |
| Network core       | Java `Socket` / `ServerSocket` | Đúng trọng tâm CMP180                    |
| Đa luồng           | `ExecutorService`              | Quản lý các tác vụ đồng thời             |
| Giao thức          | TCP + JSON + length-prefix     | Dễ kiểm thử và mở rộng                   |
| GUI                | JavaFX                         | Phù hợp ứng dụng desktop Java            |
| Database           | SQLite                         | Gọn nhẹ, dễ demo                         |
| Build              | Maven                          | Quản lý dependency                       |
| Logging            | SLF4J + Logback                | Ghi log có cấu trúc                      |
| Testing            | JUnit 5                        | Kiểm thử cơ chế truyền tin               |
| Transport security | TLS                            | Bảo vệ kênh truyền                       |

`ExecutorService` là API được Java hỗ trợ để quản lý tác vụ bất đồng bộ và vòng đời thực thi; có thể sử dụng thay cho việc tự tạo vô hạn các thread riêng lẻ.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://docs.oracle.com\&sz=32)

docs.oracle.com+1



Về bảo mật, RBAC phải được kiểm tra tại server cho từng thao tác quan trọng, không chỉ ẩn nút trên giao diện client. Nên có giới hạn kích thước message, xác thực kết nối, kiểm tra input và audit log. Đây cũng là các nguyên tắc được OWASP khuyến nghị cho những hệ thống giao tiếp thời gian thực.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://cheatsheetseries.owasp.org\&sz=32)

OWASP Cheat Sheet Series+1



## **9. Cấu trúc dự án**

Mình đề xuất tổ chức theo dạng Maven multi-module, để tách rõ phần dùng chung, server, client và dashboard.

```

ebs-command-center/
├── ebs-common/
│   ├── protocol/
│   ├── dto/
│   └── enums/
│
├── ebs-server/
│   ├── network/
│   │   ├── TcpServer.java
│   │   ├── ClientSession.java
│   │   └── MessageHandler.java
│   ├── auth/
│   ├── alert/
│   │   ├── AlertService.java
│   │   ├── AlertDispatcher.java
│   │   └── RetryManager.java
│   ├── delivery/
│   │   └── AckTracker.java
│   ├── persistence/
│   └── ServerMain.java
│
├── ebs-client/
│   ├── network/
│   │   ├── TcpClient.java
│   │   └── ReconnectManager.java
│   ├── notification/
│   ├── persistence/
│   └── ClientMain.java
│
├── ebs-dashboard/
│   ├── controller/
│   ├── view/
│   └── DashboardMain.java
│
├── docs/
│   ├── architecture.md
│   ├── protocol.md
│   └── test-plan.md
│
└── pom.xml

```

Nếu có 3 thành viên, có thể chia tương đối độc lập:

| Thành viên | Phụ trách                                             |
| ---------- | ----------------------------------------------------- |
| 1          | TCP Server, đa luồng, giao thức và phân phối cảnh báo |
| 2          | EBS Client, popup, ACK, reconnect và lưu cục bộ       |
| 3          | Dashboard, RBAC, database và báo cáo                  |

Cả nhóm cùng thống nhất giao thức JSON, model dữ liệu và các test tích hợp trước khi phát triển riêng.

## **10. Lộ trình triển khai trong 8 tuần**

1. **Tuần 1 — Phân tích yêu cầu và kiến trúc**

   Viết use case, sơ đồ mạng, thiết kế protocol, database schema và trạng thái cảnh báo. Thống nhất phạm vi MVP.
2. **Tuần 2 — TCP Client/Server**

   Xây dựng server chấp nhận nhiều kết nối, gửi/nhận message, xác thực client và quản lý trạng thái online.
3. **Tuần 3 — Broadcast và phân quyền**

   Gửi thông báo theo nhóm tầng, triển khai mức ưu tiên, RBAC và lưu cảnh báo.
4. **Tuần 4 — ACK và Retry**

   Xây dựng `AckTracker`, timeout, retry, chống trùng lặp và đồng bộ sau reconnect.
5. **Tuần 5 — Giao diện JavaFX**

   Xây dựng dashboard, popup client, danh sách thiết bị và sơ đồ các tầng.
6. **Tuần 6 — Logging và nâng cấp an toàn**

   Hoàn thiện audit log, xử lý lỗi, heartbeat, phân quyền thao tác và TLS.
7. **Tuần 7 — Kiểm thử đa client**

   Mô phỏng mất kết nối, chậm ACK, gửi trùng, nhiều client cùng lúc và xung đột mức ưu tiên.
8. **Tuần 8 — Hoàn thiện đồ án**

   Viết báo cáo, chuẩn bị sơ đồ kiến trúc, test result, ảnh chụp giao diện và kịch bản demo.

## **11. Kịch bản demo gây ấn tượng khi bảo vệ**

Mình đề xuất chuẩn bị một demo có thể tái hiện liên tục, với các client giả lập chạy trên một máy và một vài client thực trên các máy khác.

**Danh sách kiểm thử demo**

6/6 hoàn thành

Broadcast toàn tòa nhà

Phát 1 thông báo đến 20 client và quan sát toàn bộ trạng thái

Đo lường: Tỷ lệ nhận và ACK

Mất kết nối giữa chừng

Ngắt mạng một client trước khi phát thông báo, sau đó cho kết nối lại

Đo lường: Thời gian đồng bộ lại

Mất ACK

Giả lập client nhận thông báo nhưng không gửi ACK_RECEIVED lần đầu

Đo lường: Retry và chống trùng lặp

Cảnh báo ưu tiên cao

Gửi CRITICAL khi hệ thống đang xử lý nhiều INFO

Đo lường: Thứ tự xử lý

Người không có quyền

Cho Employee thử phát thông báo khẩn cấp

Đo lường: Server từ chối và ghi log

Stress test

Tạo 100–200 client giả lập và đo khả năng phân phối

Đo lường: Latency p50/p95, lỗi, CPU

Kết quả kiểm thử nên ghi nhận bằng số liệu thực tế, không chỉ đánh giá là hệ thống chạy được hay không.

Ví dụ, thay vì nói “server xử lý được 100 client”, bạn nên trình bày số client thực sự kết nối thành công, thời gian phân phối trung vị/p95, tỷ lệ ACK và mức sử dụng tài nguyên trong điều kiện thử nghiệm.

Để không nhầm lẫn giữa mô phỏng và hệ thống thực tế, cần nêu rõ: **đây là nguyên mẫu học thuật, không thay thế hệ thống báo cháy, phát thanh sơ tán hoặc thiết bị cảnh báo đã được chứng nhận**. Đặc biệt không dùng hệ thống thử nghiệm để phát cảnh báo giả đến người không tham gia demo.

## **12. Các ý tưởng mở rộng đáng cân nhắc**

Sau khi hoàn thành sáu chức năng cốt lõi, mình thấy ba hướng mở rộng có giá trị nhất:

**Building Digital Twin**

Sơ đồ tòa nhà với các tầng đổi màu theo vùng nguy hiểm, kèm tỷ lệ xác nhận cảnh báo. Đây là tính năng có tác động mạnh về mặt trình bày.

**UDP Discovery & Multicast Lab**

Client tìm server trong LAN bằng UDP discovery; bổ sung thí nghiệm multicast để so sánh với TCP unicast. Phần này giúp bao phủ cả Bài 7 và Bài 8.

**Two-Person Approval**

Với cảnh báo toàn tòa nhà ở mức CRITICAL, yêu cầu hai người có thẩm quyền phê duyệt. Đây là phần mở rộng RBAC có giá trị về bảo mật, nhưng không nên làm chậm những cảnh báo cần phát ngay trong hệ thống thực tế nếu chưa có quy trình an toàn phù hợp.

## **13. Chọn phạm vi dự án như thế nào?**

Mình chia thành ba mức để bạn dễ quyết định:

MVPDễ hoàn thiện • 4–5 tuầnTCP Socket, multi-client, broadcast, priority, ACK, retry, SQLite, đăng nhập cơ bảnStandard+Đề xuấtMình đề xuất • 6–8 tuầnToàn bộ MVP + RBAC, reconnect, heartbeat, audit log, dashboard JavaFX, mô phỏng nhiều tầng, test đa clientAdvancedNâng cao • 8–12+ tuầnToàn bộ Standard+ + UDP discovery, multicast, CAP-inspired schema, TLS, floor visualization nâng caoLập kế hoạch chi tiết cho Advanced

## **Kết luận**

Mình chọn hướng **EBS Command Center – Reliable Emergency Broadcast System**, triển khai bằng Java TCP Socket, làm đồ án theo phạm vi Standard+.

Lợi thế lớn nhất của ý tưởng này không nằm ở giao diện đẹp hay số lượng chức năng, mà ở việc bạn có thể chứng minh các tính chất kỹ thuật thực sự của lập trình mạng:

- Nhiều client nhận cảnh báo đồng thời.
- Mạng gián đoạn không khiến dữ liệu bị xử lý trùng.
- Server biết chính xác trạng thái phân phối và xác nhận ở tầng ứng dụng.
- Cảnh báo có ưu tiên, có phân quyền và có nhật ký truy vết.
- Hệ thống có thể đo lường và kiểm thử thay vì chỉ demo gửi tin nhắn thành công.

**Nếu làm tốt phần TCP Socket + ACK/Retry + Multithreading + Dashboard, đây sẽ là một đồ án đủ chiều sâu, có tính ứng dụng rõ ràng và bám sát nội dung CMP180.** Mình sẽ ưu tiên xây dựng lõi truyền tin đáng tin cậy trước, sau đó mới đầu tư vào giao diện và các tính năng mở rộng.