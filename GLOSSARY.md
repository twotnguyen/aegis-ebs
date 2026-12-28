# AEGIS-EBS Domain Glossary

Ngôn ngữ nghiệp vụ thống nhất cho hệ thống cảnh báo khẩn cấp và điều hành an toàn tòa nhà văn phòng AEGIS-EBS. Mọi tài liệu thiết kế, kịch bản bảo vệ và mã nguồn dùng chung các thuật ngữ này để tránh nhập nhằng giữa vai trò, trạng thái và trách nhiệm.

## Không gian & Chủ thể

**Building** (Tòa nhà):
Đơn vị tổ chức cao nhất của không gian được bảo vệ, gồm nhiều **Floor** và là phạm vi phân quyền của quản trị an toàn tòa nhà.
_Avoid_: Site, campus, workspace

**Floor** (Tầng):
Một mặt bằng vật lý thuộc một **Building**, chứa tập hợp các **Zone** và có thể được gán làm phạm vi phát lệnh riêng cho một **Operator**.
_Avoid_: Level, story

**Zone** (Khu vực / Phòng):
Đơn vị địa lý nhỏ nhất mà một **Alert** có thể nhắm tới, gắn với nhãn không gian thực tế như phòng kỹ thuật, phòng họp hoặc sảnh lễ tân.
_Avoid_: Area, sector, channel, room-group

**Zone Beacon** (Đèn còi khu vực):
Thiết bị phần cứng gắn cố định tại hành lang hoặc phòng (**Zone**) để hiển thị **Alert**, phát đèn–còi báo động, nhận **Human Acknowledgement**, cung cấp nút bấm **SOS Report** nhanh tại chỗ và có thể gắn kèm cảm biến lửa/khí kích hoạt **Local Pre-Alarm** đồng thời gửi **SOS Report** về trung tâm chỉ huy (không bao giờ tự phát quảng bá sang **Device** khác).
_Avoid_: IoT node, board, sensor

**Workstation Client** (Máy trạm nhân viên):
Ứng dụng cài đặt trên máy tính công ty trong một **Zone**, tự chạy nền ở khay hệ thống khi khởi động để nhận **Alert** theo 4 mức hiển thị, gửi **Human Acknowledgement**, kích hoạt **SOS Report** và gửi **Facility Report** về trung tâm chỉ huy.
_Avoid_: User app, receiver, agent

**Mobile Client** (Ứng dụng di động nội bộ):
Ứng dụng cài trên điện thoại trong mạng LAN của **Building**, cho phép nhân viên nhận **Alert** và gửi **SOS Report** hoặc **Facility Report**, đồng thời chuyển sang giao diện điều hành khi đăng nhập bằng tài khoản **Operator** hoặc **System Administrator**.
_Avoid_: Companion app, remote webview

**Device** (Thiết bị đầu cuối):
Tên gọi chung cho **Zone Beacon**, **Workstation Client** và **Mobile Client** đã được cấp danh tính trong một **Zone** và là đối tượng đích của mỗi **Delivery**.
_Avoid_: Endpoint, client, node

**Server Launcher** (Trình khởi chạy máy chủ):
Giao diện đồ họa trên máy chủ cục bộ của **Building** cho phép khởi động, dừng, theo dõi trạng thái dịch vụ và mở bảng điều khiển trực quan mà không cần nhập lệnh dòng lệnh.
_Avoid_: CLI wrapper, daemon script

**Operator** (Điều hành viên):
Người được cấp **Scoped Grant** để phát, cập nhật, hủy **Alert**, thực hiện **Safety Roll-Call** và xử lý **SOS Report** trong phạm vi không gian của mình.
_Avoid_: Dispatcher, sender, moderator

**System Administrator** (Quản trị hệ thống):
Người có toàn quyền quản trị danh tính **Operator** và **Device**, phê duyệt hoặc thu hồi **Scoped Grant**, thực hiện **Device Enrollment** và kiểm toán **Audit Trail**.
_Avoid_: Superuser, root, owner

## Vòng đời Cảnh báo & Sự cố

**Incident** (Sự cố):
Biến cố vận hành hoặc an toàn thực tế xảy ra trong **Building** (như cháy, rò rỉ nước, mất điện hay sự cố y tế) có thể gắn với một hoặc nhiều **Alert** liên tiếp.
_Avoid_: Event, ticket, case

**Alert** (Cảnh báo):
Thông điệp có mức **Priority Tier**, phạm vi đích cố định tại thời điểm phát và vòng đời quản lý chặt chẽ (đang hiệu lực, đã hủy hoặc hết hạn) được phát tới các **Device**.
_Avoid_: Notification, message, broadcast, popup

**Priority Tier** (Mức độ ưu tiên):
Thang phân cấp bốn mức gồm `CRITICAL` (khẩn cấp tối đa), `EMERGENCY` (khẩn cấp), `WARNING` (cảnh báo vận hành) và `INFO` (thông tin), quyết định thứ tự phát trước, cường độ báo động và màu sắc hiển thị của **Alert**.
_Avoid_: Severity level, urgency tag, weight

**SOP Template** (Mẫu kịch bản vận hành chuẩn):
Bộ khung **Alert** soạn sẵn song ngữ (9 mẫu VI/EN theo quy trình ứng phó tiêu chuẩn như sơ tán cháy, rò rỉ khí, mất điện tầng, rò rỉ nước hay báo an toàn) giúp **Operator** phát lệnh chính xác trong vài giây.
_Avoid_: Preset, macro, draft

**Alert Revision** (Phiên bản cảnh báo):
Số thứ tự tăng đơn điệu của nội dung một **Alert** mỗi khi **Operator** cập nhật chỉ dẫn mới, giúp **Device** phân biệt bản tin mới nhất và bỏ qua bản cũ.
_Avoid_: Version, edit, patch

**Cancellation** (Hủy cảnh báo / Tombstone):
Lệnh chấm dứt hiệu lực một **Alert** đang hoạt động và lưu dấu mốc chấm dứt để các **Device** kết nối lại sau đó không bao giờ hiển thị lại cảnh báo đã hủy.
_Avoid_: Delete, dismiss, revoke alert

**All-Clear** (Báo an toàn):
Thao tác nghiệp vụ kép kết hợp một **Cancellation** cho **Alert** khẩn cấp đang hiệu lực với một **Alert** thông báo an toàn ngắn hạn, vừa dừng báo động ngay vừa xác nhận khu vực đã trở lại bình thường.
_Avoid_: Resolve, close alert, green mode

## Giao nhận, Điểm danh & Báo khẩn

**Delivery** (Lượt giao nhận):
Bản ghi theo dõi quá trình đưa một **Alert Revision** tới đúng một **Device** mục tiêu, chuyển trạng thái một chiều từ chờ gửi sang đã gửi, đã nhận hoặc thất bại.
_Avoid_: Push, attempt, transmission

**Receipt Acknowledgement** (Xác nhận thiết bị đã nhận):
Bằng chứng do **Device** gửi lại chỉ sau khi đã lưu bền vững **Alert** cục bộ, khẳng định bản tin không bị mất ngay cả khi mất điện hay đứt mạng.
_Avoid_: Transport ACK, delivered flag, read receipt

**Human Acknowledgement** (Xác nhận con người đã đọc):
Bằng chứng từ thao tác chủ động của người tại **Zone** (nhấn nút trên **Zone Beacon** hoặc bấm xác nhận trên **Workstation Client**), hoàn toàn tách biệt với **Receipt Acknowledgement**.
_Avoid_: Seen, click, auto-ACK

**Safety Roll-Call** (Điểm danh an toàn):
Bức tranh trực tiếp cho một **Alert** chỉ rõ tổng số **Device** mục tiêu, số đã có **Receipt Acknowledgement**, số đã có **Human Acknowledgement** và danh sách đích danh các **Device** chưa xác nhận kèm tên **Zone**.
_Avoid_: Checklist, attendance, ping list

**Local Pre-Alarm** (Báo động cục bộ tại chỗ):
Trạng thái đèn–còi và thông báo khẩn cấp bật ngay tại một **Zone Beacon** khi cảm biến lửa hoặc khí/khói phát hiện bất thường, đồng thời gửi **SOS Report** về trung tâm chỉ huy chờ **Operator** xác minh và quyết định **Escalation**. Báo động này có thể tắt còi tại chỗ và không bao giờ tự phát **Alert** sang các **Device** khác.
_Avoid_: Auto-broadcast, local alert, sensor broadcast

**SOS Report** (Báo khẩn sinh mạng từ hiện trường):
Tín hiệu cầu cứu khẩn cấp hai chiều do người tại **Zone** hoặc cảm biến gắn trên **Zone Beacon** kích hoạt từ **Zone Beacon**, **Workstation Client** hoặc **Mobile Client** khi gặp tình huống nguy hiểm (cháy, khí độc, an ninh, y tế) để trung tâm chỉ huy xác minh và xử lý ngay; thiết bị không tự phát quảng bá.
_Avoid_: Panic alert, reverse broadcast, ticket

**Facility Report** (Báo cáo sự cố vận hành):
Báo cáo sự cố hạ tầng hoặc kỹ thuật hai chiều do nhân viên gửi từ **Workstation Client** hoặc **Mobile Client** (như mất mạng, mất điện, cúp/rò nước, hỏng máy), ghi nhận tách biệt **Zone** của **Device** gửi với **Zone** hoặc thiết bị bị ảnh hưởng, tự xếp hàng đợi khi ngoại tuyến và nhận lại cập nhật trạng thái xử lý từ **Operator** hoặc **System Administrator**.
_Avoid_: Ticket, chat message, SOS, reverse alert

**Escalation** (Nâng cấp thành cảnh báo toàn khu):
Hành động có chủ đích của **Operator** biến một **SOS Report** hoặc **Facility Report** đã xác minh thành một **Alert** chính thức phát tới **Zone**, **Floor** hoặc toàn **Building**.
_Avoid_: Auto-forward, relay, promote

## Quản trị, Tin cậy & Diễn tập

**Scoped Grant** (Quyền phát theo phạm vi):
Giấy phép rõ ràng cho phép một **Operator** phát, cập nhật hoặc hủy **Alert** trong đúng một **Building** hoặc một **Floor** cụ thể, có thể được phê duyệt hoặc thu hồi ngay lập tức bởi **System Administrator**.
_Avoid_: Role, permission flag, token

**Device Enrollment** (Cấp phát thiết bị mới):
Quy trình **System Administrator** đăng ký một **Device** mới vào một **Zone** cụ thể và nhận đúng một lần mã bí mật ban đầu để cấu hình lên thiết bị ngoài hiện trường.
_Avoid_: Auto-register, device signup, pairing

**Audit Trail** (Nhật ký truy vết bất biến):
Chuỗi bản ghi chỉ thêm mới lưu lại mọi hành động xác thực, phát lệnh, xác nhận, báo khẩn và thay đổi quyền hạn cùng tác nhân và thời điểm để phục vụ đối soát hậu kiểm.
_Avoid_: Debug log, console output, history

**Advisory Hint** (Tín hiệu đánh thức tham khảo):
Tín hiệu quảng bá nhẹ ký **Ed25519** trong mạng nội bộ không chứa nội dung **Alert**, mang phạm vi tầng/khu vực tùy chọn (`floorNumber`/`zoneCode`) để **Device** ngoài phạm vi bỏ qua và **Device** trong phạm vi chủ động `SYNC` bản tin chính thức từ máy chủ qua TLS.
_Avoid_: Fast broadcast, UDP alert, push notification

**Drill** (Diễn tập):
Đợt vận hành mô phỏng được gắn nhãn tường minh là diễn tập trên mọi giao diện và dữ liệu xuất ra, nhằm kiểm tra phản ứng của người dùng và **Device** mà không gây nhầm lẫn với sự cố thật.
_Avoid_: Fake alarm, test fire, mock alert

**Post-Incident Report** (Biên bản hậu kiểm sự cố):
Hồ sơ tổng kết chính thức của một **Alert** hoặc đợt **Drill** sau khi kết thúc, tổng hợp tiến độ **Delivery**, kết quả **Safety Roll-Call**, các **SOS Report** và **Facility Report** liên quan cùng dấu chứng thực toàn vẹn của **Audit Trail** phục vụ bàn giao và đối soát.
_Avoid_: Export log, summary dump, incident ticket

## Sẵn sàng cao, Lưu trữ Lai & Chuỗi tin cậy

**Active-Standby HA** (Dự phòng Chủ–Phụ):
Mô hình vận hành gồm một nút chính (Primary) phục vụ **Alert** và một nút dự phòng (Standby) đồng bộ dữ liệu liên tục qua TLS (`:9448`) để tự động tiếp quản khi nút chính gặp sự cố, có chặn thăng cấp sai (split-brain) bằng nhiệm kỳ đơn điệu `haEpoch` (Edge) hoặc khóa lãnh đạo `pg_try_advisory_lock` (Enterprise Hybrid).
_Avoid_: Active-Active cluster, load balancer, master-slave

**Hybrid Persistence** (Lưu trữ Lai Edge–Enterprise):
Khả năng dùng cùng một lược đồ dữ liệu **đúng 26 bảng** (`001..004`) trên hai động cơ lưu trữ: chế độ Edge nhẹ mặc định tại chỗ (SQLite WAL, không cần Docker) hoặc cơ sở dữ liệu doanh nghiệp dùng chung (PostgreSQL + HikariCP) cho cụm nhiều nút.
_Avoid_: Dual-write DB, polyglot storage, cache sync

**Internal Root CA** (Tổ chức Chứng thực Gốc Nội bộ):
Thực thể chứng thực riêng của **Building** dùng để ký danh tính tin cậy cho máy chủ chính, máy chủ dự phòng và **Device**, thay cho chứng chỉ tự ký rời rạc.
_Avoid_: Public CA, self-signed cert, wildcard cert

**Mutual TLS** (mTLS / Xác thực TLS hai chiều):
Cơ chế bắt buộc cả máy chủ lẫn **Device** hoặc ứng dụng quản trị đều xuất trình chứng chỉ do **Internal Root CA** cấp trước khi trao đổi lệnh.
_Avoid_: One-way TLS, passwordless login, SSL pin

**Audit Hash-Chain** (Chuỗi băm kiểm toán):
Cơ chế gắn kết từng bản ghi trong **Audit Trail** với mã băm của bản ghi liền trước để phát hiện ngay mọi hành vi sửa đổi hoặc xóa trái phép dữ liệu lịch sử.
_Avoid_: Blockchain, log rotation, checksum file

**CAP XML-DSig** (Chữ ký số CAP XML-DSig):
Chữ ký mật mã gắn trực tiếp bên trong tài liệu **Alert** chuẩn OASIS CAP 1.2 để bên tiếp nhận xác minh nguồn gốc và tính toàn vẹn của bản tin.
_Avoid_: Encrypted XML, PDF signature, checksum header

**Sharded FanoutEngine** (Bộ phát phân mảnh):
Thành phần phân phối **Delivery** chia tải song song theo từng **Device** mục tiêu để tăng thông lượng gửi cảnh báo mà vẫn bảo toàn thứ tự từng bản tin trên mỗi thiết bị.
_Avoid_: Broadcast loop, thread-per-alert, message broker

**Eco GPU Mode** (Chế độ Tiết kiệm GPU):
Cơ chế tự điều chỉnh tốc độ khung hình hiển thị của bản sao số tòa nhà theo mức độ tương tác và trạng thái **Alert** nhằm giảm tiêu thụ đồ họa khi màn hình đang tĩnh.
_Avoid_: Low-quality mode, static view, power-saving sleep
