// ---------------------------------------------------------------------------
// Aegis EBS — VI/EN interface translations.
//
// Headless-safe: no top-level document/window/localStorage access, so pure
// logic modules (and node --test) can import t() without a DOM. DICT.vi and
// DICT.en are built from ONE entry list — key parity is structural.
//
// Wire identifiers (status/1, INCIDENT_EVENT, EBSP/TLS, zoneCode, severity
// values, command names, API field names) are intentionally NOT translated.
// ---------------------------------------------------------------------------

const STORAGE_KEY = 'aegis.lang';
export const langList = ['vi', 'en'];

// [key, tiếng Việt, English]. Keep the third column free of DOM unless the key
// is consumed through data-i18n-html (those values are trusted static markup).
const ENTRIES = [
  ['title', 'Aegis EBS — Bảng điều khiển bản sao số', 'Aegis EBS — Digital Twin Dashboard'],
  ['brand', 'AEGIS EBS', 'AEGIS EBS'],
  ['header.subtitle', 'Bản sao số · Tòa AEGIS B01 · 10 tầng · 4 khu/tầng', 'Digital Twin · AEGIS Tower B01 · 10 floors · 4 zones/floor'],
  ['nav.aria', 'Chế độ xem bảng điều khiển', 'Dashboard views'],
  ['lang.toggleAria', 'Đổi ngôn ngữ giao diện', 'Switch interface language'],

  // tabs
  ['tab.twin', 'Twin', 'Twin'],
  ['tab.incidents', 'Sự cố', 'Incidents'],
  ['tab.chaos', 'Chaos', 'Chaos'],
  ['tab.reports', 'Báo cáo', 'Reports'],
  ['tab.funnel', 'Phễu', 'Funnel'],
  ['tab.operator', 'Vận hành', 'Operator'],
  ['tab.twin.title', 'Bản sao số 3D (phím 1)', '3D digital twin (key 1)'],
  ['tab.incidents.title', 'Dòng thời gian & phát lại sự cố (phím 2)', 'Incident timeline & replay (key 2)'],
  ['tab.chaos.title', 'Bảng điều khiển chaos (phím 3)', 'Chaos control panel (key 3)'],
  ['tab.reports.title', 'Báo cáo độ trễ & xuất file (phím 4)', 'Latency reports & export (key 4)'],
  ['tab.funnel.title', 'Phễu phân phối theo cảnh báo (phím 5)', 'Per-alert delivery funnel (key 5)'],
  ['tab.operator.title', 'Phát/hủy thật qua bridge (phím 6)', 'Real publish/cancel via bridge (key 6)'],
  ['tab.admin', 'Quản trị', 'Admin'],
  ['tab.admin.title', 'Quản trị: tổng quan, cấp quyền, audit (phím 7)', 'Admin: overview, grants, audit (key 7)'],

  // top badges + feed states
  ['badge.replay', 'PHÁT LẠI', 'REPLAY'],
  ['wallboard.enter', '🖥️ Wallboard', '🖥️ Wallboard'],
  ['wallboard.exit', 'Thoát Wallboard (Esc)', 'Exit Wallboard (Esc)'],
  ['wallboard.badge', 'GIÁM SÁT CHỈ XEM', 'READ-ONLY WALLBOARD'],
  ['wallboard.enterTitle', 'Chế độ Màn hình Giám sát chỉ-xem (?mode=wallboard): ẩn thanh 7 tab và nút thao tác cho máy chiếu', 'Read-only Wallboard mode (?mode=wallboard): hide tabs and action buttons for projector view'],
  ['wallboard.exitTitle', 'Thoát chế độ Wallboard để hiện lại đầy đủ 7 tab (phím Esc)', 'Exit Wallboard mode and restore all 7 tabs (Esc)'],
  ['badge.connecting', 'ĐANG KẾT NỐI…', 'CONNECTING…'],
  ['badge.live', 'TRỰC TIẾP', 'LIVE'],
  ['badge.reconnecting', 'ĐANG KẾT NỐI LẠI…', 'RECONNECTING…'],
  ['badge.mock', 'NGUỒN MÔ PHỎNG', 'MOCK FEED'],
  ['badge.closed', 'ĐÃ ĐÓNG', 'CLOSED'],

  // side HUD
  ['metrics.title', 'Chỉ số', 'Metrics'],
  ['metrics.connected', 'Đã kết nối', 'Connected'],
  ['metrics.p50', 'p50 (ms)', 'p50 (ms)'],
  ['metrics.p95', 'p95 (ms)', 'p95 (ms)'],
  ['metrics.p99', 'p99 (ms)', 'p99 (ms)'],
  ['metrics.retries', 'Số lần thử lại', 'Retries'],
  ['sos.title', 'SOS từ thiết bị', 'SOS from devices'],
  ['sos.item', 'Tầng {floor} · khu {zone} · {time}', 'Floor {floor} · zone {zone} · {time}'],
  ['sos.locate', 'Xem vị trí trên mô hình 3D', 'Show location on the 3D twin'],
  ['sos.badge.sensorFire', '🔥 Cảm biến lửa KY-026', '🔥 Flame Sensor KY-026'],
  ['sos.badge.sensorGas', '💨 Cảm biến khí/khói MQ-2', '💨 Gas/Smoke Sensor MQ-2'],
  ['sensor.countdown.bannerTitle', '⏳ Đếm ngược tự phát cảnh báo từ cảm biến', '⏳ Sensor auto-alert countdown'],
  ['sensor.countdown.autoText', 'Tự phát {priority} ({scope}) sau {sec}s — {device} · Tầng {floor} ({zone})', 'Auto-publishing {priority} ({scope}) in {sec}s — {device} · Floor {floor} ({zone})'],
  ['sensor.countdown.fireNow', '🚨 Phát ngay', '🚨 Escalate now'],
  ['sensor.countdown.dismiss', '✓ Hủy (Báo giả)', '✓ Dismiss (False alarm)'],
  ['sensor.policy.title', 'Chính sách tự động cảm biến (KY-026 & MQ-2)', 'Sensor Auto-Alert Policy (KY-026 & MQ-2)'],
  ['sensor.policy.hint', 'Positive Alarm Sequence: Thủ công (HITL), Đếm ngược tự phát (chặn báo giả kịp thời nhưng vẫn tự báo động nếu không có người trực), hoặc Tự phát ngay 0s.', 'Positive Alarm Sequence: Manual (HITL), Dead-man Countdown (dismiss false alarms or auto-alert unattended fires), or Instant 0s.'],
  ['sensor.policy.mode', 'Chế độ cảm biến', 'Sensor mode'],
  ['sensor.policy.mode.MANUAL', 'Thủ công (HITL — Chờ trực ban duyệt)', 'Manual (HITL — Operator approval)'],
  ['sensor.policy.mode.COUNTDOWN', 'Đếm ngược tự phát (Positive Alarm Sequence)', 'Countdown Auto-Alert (Positive Alarm Sequence)'],
  ['sensor.policy.mode.INSTANT', 'Tự phát ngay lập tức (0 giây)', 'Instant Auto-Broadcast (0s)'],
  ['sensor.policy.countdownSec', 'Đếm ngược (giây)', 'Countdown (sec)'],
  ['sensor.policy.fireScope', 'Phạm vi Lửa (KY-026)', 'Fire scope (KY-026)'],
  ['sensor.policy.gasScope', 'Phạm vi Gas (MQ-2)', 'Gas scope (MQ-2)'],
  ['sensor.policy.scope.BUILDING', 'Toàn tòa nhà', 'Entire building'],
  ['sensor.policy.scope.FLOOR', 'Tầng cảm biến', 'Sensor floor'],
  ['sensor.policy.apply', 'Áp dụng chế độ cảm biến', 'Apply sensor policy'],
  ['sensor.policy.saved', 'Đã cập nhật chính sách cảm biến: {mode} ({sec}s · Lửa={fire} · Gas={gas})', 'Sensor policy updated: {mode} ({sec}s · Fire={fire} · Gas={gas})'],
  ['sensor.countdown.dismissedLog', 'Đã hủy đếm ngược cảm biến (báo giả): {reportId}', 'Dismissed sensor countdown (false alarm): {reportId}'],
  ['sensor.countdown.firedLog', 'Đã phát cảnh báo ngay từ đếm ngược cảm biến: alertId={alertId}', 'Escalated sensor countdown immediately: alertId={alertId}'],
  ['sos.escalateTitle', 'KHẨN CẤP TỪ SOS — {room}', 'SOS EMERGENCY — {room}'],
  ['sos.escalateInstructionNote', 'Báo cáo SOS ({device}): {note}. Lập tức kiểm tra và sơ tán theo cầu thang bộ gần nhất! (MÔ PHỎNG)', 'SOS report ({device}): {note}. Immediately inspect and evacuate via the nearest stairwell! (SIMULATION)'],
  ['sos.escalateInstruction', 'Tín hiệu SOS từ {device}. Lập tức kiểm tra và sơ tán theo cầu thang bộ gần nhất! (MÔ PHỎNG)', 'SOS signal from {device}. Immediately inspect and evacuate via the nearest stairwell! (SIMULATION)'],
  ['sos.escalateLog', 'Đã nạp sẵn lệnh khẩn từ SOS: {device} ({room}) — bấm Phát cảnh báo để gửi ngay.', 'SOS escalation prefilled: {device} ({room}) — click Publish to send immediately.'],
  ['facility.title', 'Báo cáo sự cố vận hành', 'Facility reports'],
  ['facility.item', 'Ảnh hưởng: Tầng {floor} · {zone} · gửi bởi {device} · {time}', 'Affected: Floor {floor} · {zone} · sent by {device} · {time}'],
  ['facility.asset', 'Thiết bị/vị trí: {asset}', 'Asset/location: {asset}'],
  ['facility.locate', 'Xem khu vực bị ảnh hưởng trên mô hình 3D', 'Show affected zone on the 3D twin'],
  ['alerts.title', 'Cảnh báo hoạt động', 'Active alerts'],
  ['alerts.none', 'Không có cảnh báo hoạt động', 'No active alerts'],
  ['alerts.openFunnel', 'Mở phễu phân phối cho cảnh báo này', 'Open delivery funnel for this alert'],
  ['legend.title', 'Chú giải', 'Legend'],
  ['legend.online', 'Bình thường / An toàn', 'Normal / All-Clear'],
  ['legend.info', 'Thông báo (INFO)', 'Info'],
  ['legend.warning', 'Cảnh báo (WARNING)', 'Warning'],
  ['legend.critical', 'Khẩn cấp / Nghiêm trọng', 'Critical / Emergency'],
  ['legend.offline', 'Ngoại tuyến', 'Offline'],

  // shared controls
  ['common.enable', 'Bật', 'Enable'],
  ['common.disable', 'Tắt', 'Disable'],
  ['common.idle', 'NHÀN RỖI', 'IDLE'],
  ['common.active', 'ĐANG BẬT', 'ACTIVE'],
  ['common.exportCsv', 'Xuất CSV', 'Export CSV'],
  ['common.exportJson', 'Xuất JSON', 'Export JSON'],

  // incidents / replay
  ['incidents.title', 'Dòng thời gian sự cố', 'Incident timeline'],
  ['incidents.loadDemo', 'Tải sự cố demo', 'Load demo incident'],
  ['incidents.clear', 'Xóa', 'Clear'],
  ['incidents.exportJson', 'Xuất JSON', 'Export JSON'],
  ['incidents.exportCsv', 'Xuất CSV', 'Export CSV'],
  ['incidents.empty', 'Chưa có sự cố — chờ nguồn dữ liệu, tải sự cố demo hoặc bật chaos.', 'No events yet — wait for the feed, load the demo incident, or enable chaos.'],
  ['incidents.showingLast', 'hiển thị {count} sự kiện cuối trong tổng {total}', 'showing last {count} of {total} events'],
  ['incidents.clickRow', '{count} sự kiện · bấm một dòng để xem/phát lại', '{count} events · click a row to inspect/replay'],
  ['incidents.replayHint', 'Bấm ▶ để phát lại dòng thời gian trên bản sao 3D, hoặc bấm một dòng sự kiện.', 'Press ▶ to replay the timeline on the 3D twin, or click an event row.'],
  ['replay.back', 'Về đầu', 'Back to start'],
  ['replay.stepBack', 'Lùi một bước', 'Step back'],
  ['replay.playPause', 'Phát / tạm dừng', 'Play / pause'],
  ['replay.stepForward', 'Tiến một bước', 'Step forward'],
  ['replay.speed', 'Tốc độ phát lại', 'Replay speed'],
  ['replay.positionAria', 'Vị trí phát lại', 'Replay position'],
  ['replay.atStart', 'Ở đầu dòng thời gian — bấm ▶ để phát lại.', 'At start of timeline — press ▶ to replay.'],
  ['replay.actor', 'người thực hiện', 'actor'],
  ['replay.corr', 'corr', 'corr'],

  // chaos panel
  ['chaos.title', 'Điều khiển chaos', 'Chaos control'],
  ['chaos.mockCommands', 'lệnh mô phỏng', 'mock commands'],
  ['chaos.note.mock', 'Lệnh chạy trên bản mô phỏng cục bộ (status/1 không có opcode chaos). Hiệu ứng xuất hiện ở bản sao, chỉ số và dòng thời gian.', 'Commands execute on the local mock simulation (status/1 has no chaos opcode). Effects appear in the twin, metrics and timeline.'],
  ['chaos.note.live', 'Nguồn đang LIVE — lệnh chaos chỉ là mô phỏng. Bật kịch bản sẽ chuyển sang nguồn MOCK; “Về nguồn trực tiếp” tiếp tục dò máy chủ.', 'Feed is LIVE — chaos commands are mock-only. Enabling a scenario switches to the MOCK simulation; “Return to live” resumes probing the server.'],
  ['chaos.c01', 'C01 · Bỏ ACK', 'C01 · Drop ACK'],
  ['chaos.c01.hint', 'Chặn ACK → số tin chưa ACK tăng → chuyển phát cảnh báo THẤT BẠI sau 3 lần thử lại.', 'Suppress ACKs → unacked grows → deliveries FAIL after 3 retries.'],
  ['chaos.c02', 'C02 · Trễ ACK', 'C02 · Delay ACK'],
  ['chaos.c02.hint', 'Đẩy cao các phân vị độ trễ đầu-cuối (p50/p95/p99).', 'Inflate end-to-end latency percentiles (p50/p95/p99).'],
  ['chaos.c04', 'C04 · Ngắt kết nối', 'C04 · Disconnect'],
  ['chaos.c04.hint', 'Rớt một tỷ lệ thiết bị đang kết nối ở mỗi nhịp mô phỏng.', 'Drop a share of connected devices on every mock tick.'],
  ['chaos.extraDelay', 'độ trễ thêm', 'extra delay'],
  ['chaos.share', 'tỷ lệ', 'share'],
  ['chaos.allOff', 'Tắt tất cả', 'All off'],
  ['chaos.returnLive', 'Về nguồn trực tiếp', 'Return to live feed'],
  ['chaos.feed', 'nguồn', 'feed'],
  ['chaos.feedPill', 'nguồn: –', 'feed: –'],
  ['chaos.forcedMock', 'bắt buộc mock', 'forced mock'],
  ['chaos.logTitle', 'Nhật ký lệnh', 'Command log'],
  ['chaos.col.ts', 'thời gian', 'ts'],
  ['chaos.col.id', 'id', 'id'],
  ['chaos.col.command', 'lệnh', 'command'],
  ['chaos.col.params', 'tham số', 'params'],
  ['chaos.col.status', 'trạng thái', 'status'],
  ['chaos.status.sent', 'đã gửi', 'sent'],
  ['chaos.status.acknowledged', 'đã xác nhận', 'acknowledged'],
  ['chaos.result.okMock', 'OK (mô phỏng)', 'OK (mock)'],
  ['chaos.noCommands', 'Chưa có lệnh nào.', 'No commands yet.'],

  // reports
  ['reports.title', 'Báo cáo độ trễ phân phối', 'Delivery latency report'],
  ['reports.samples', '{count} mẫu', '{count} samples'],
  ['reports.samplesInitial', '0 mẫu', '0 samples'],
  ['reports.window', 'cửa sổ: {from} → {to} · lấy mẫu từ mọi snapshot/delta', 'window: {from} → {to} · sampled from every snapshot/delta'],
  ['reports.windowInitial', 'cửa sổ: –', 'window: –'],
  ['reports.noSamples', 'cửa sổ: chưa có mẫu', 'window: no samples yet'],
  ['reports.col.metric', 'chỉ số', 'metric'],
  ['reports.col.current', 'hiện tại', 'current'],
  ['reports.col.min', 'nhỏ nhất', 'min'],
  ['reports.col.avg', 'trung bình', 'avg'],
  ['reports.col.max', 'lớn nhất', 'max'],
  ['reports.exportCsv', 'Xuất chỉ số CSV', 'Export metrics CSV'],
  ['reports.exportJson', 'Xuất chỉ số JSON', 'Export metrics JSON'],
  ['reports.resetWindow', 'Đặt lại cửa sổ', 'Reset window'],
  ['reports.sparklineAria', 'đồ thị xu hướng', 'sparkline'],

  // funnel
  ['funnel.title', 'Phễu phân phối', 'Delivery funnel'],
  ['funnel.hint', 'Mỗi cảnh báo được suy ra từ bộ đếm khu vực kể từ lúc cảnh báo mở: targeted = thiết bị được cấp phát trong khu; received/acknowledged/failed = phần tăng (giới hạn bởi targeted). Xem <code>src/funnel.js</code>.', 'Per alert, derived from zone counters since the alert opened: targeted = provisioned devices in zone; received/acknowledged/failed = increments (clamped to targeted). See <code>src/funnel.js</code>.'],
  ['funnel.countInitial', '0 cảnh báo', '0 alerts'],
  ['funnel.count', '{active} hoạt động / {total} đang theo dõi', '{active} active / {total} tracked'],
  ['funnel.selectAria', 'Chọn cảnh báo', 'Select alert'],
  ['funnel.stage.targeted', 'Mục tiêu', 'Targeted'],
  ['funnel.stage.received', 'Đã nhận', 'Received'],
  ['funnel.stage.acknowledged', 'Đã xác nhận', 'Acknowledged'],
  ['funnel.stage.userAck', 'Người xác nhận (ACK_USER)', 'User ACK (ACK_USER)'],
  ['funnel.stage.failed', 'Thất bại', 'Failed'],
  ['funnel.noAlerts', 'Chưa theo dõi cảnh báo nào', 'No alerts tracked yet'],
  ['funnel.noFunnels', 'Phễu xuất hiện khi có cảnh báo hoạt động (hoặc đã hoạt động trong phiên này).', 'Funnels appear when alerts are active (or were active this session).'],
  ['funnel.chip.pending', 'chờ {count}', 'pending {count}'],
  ['funnel.chip.unacked', 'chưa ACK {count}', 'unacked {count}'],
  ['funnel.chip.ackRate', 'tỷ lệ ACK {value}', 'ack rate {value}'],
  ['funnel.chip.userAckRate', 'ACK_USER {value}', 'user ACK {value}'],
  ['funnel.chip.failRate', 'tỷ lệ lỗi {value}', 'fail rate {value}'],
  ['funnel.detail.headline', 'tiêu đề (tổng khu): {message}', 'headline (zone totals): {message}'],
  ['funnel.detail.zoneTotals', ' — nhận {received} · ACK {acknowledged} · lỗi {failed}', ' — recv {received} · ack {acknowledged} · failed {failed}'],
  ['funnel.detail.since', ' · phễu đếm lượt gửi tin từ lúc cảnh báo mở {time}', ' · funnel counts deliveries since alert opened {time}'],
  ['funnel.detail.closed', ' · đã đóng {time}', ' · closed {time}'],
  ['funnel.detail.zone', ' · khu {code} (tầng {floor})', ' · zone {code} (floor {floor})'],
  ['funnel.allAlerts', 'Tất cả cảnh báo', 'All alerts'],
  ['funnel.col.alert', 'cảnh báo', 'alert'],
  ['funnel.col.zone', 'khu', 'zone'],
  ['funnel.col.state', 'trạng thái', 'state'],
  ['funnel.col.targeted', 'mục tiêu', 'targeted'],
  ['funnel.col.received', 'đã nhận', 'received'],
  ['funnel.col.acked', 'đã ACK', 'acked'],
  ['funnel.col.failed', 'lỗi', 'failed'],
  ['funnel.col.ackPct', 'tỷ lệ ACK %', 'ack %'],
  ['funnel.active', 'hoạt động', 'active'],
  ['funnel.closed', 'đã đóng', 'closed'],
  ['funnel.exportNote', 'suy ra từ bộ đếm khu vực kể từ lúc cảnh báo mở (xem src/funnel.js)', 'derived from zone counters since alert opened (see src/funnel.js)'],

  // operator bridge
  ['operator.title', 'Trung tâm chỉ huy (Java Bridge)', 'Command Center (Java Bridge)'],
  ['operator.note', 'Lệnh thật qua EBSP/TLS (100% Java, không dùng Python); tab Chaos chỉ là mô phỏng giao diện.', 'Real commands via EBSP/TLS (100% Java, no Python); the Chaos tab is UI simulation only.'],
  ['operator.template', 'Mẫu kịch bản SOP', 'SOP template'],
  ['operator.templateNone', '-- Chọn mẫu sự cố thực tế --', '-- Pick a real-world SOP template --'],
  ['operator.update', 'Cập nhật (UPDATE)', 'Update'],
  ['operator.allClear', 'Báo an toàn (ALL-CLEAR)', 'All-Clear'],
  ['operator.rollcallBtn', 'Điểm danh (ALERT_STATUS)', 'Roll-call (ALERT_STATUS)'],
  ['operator.rollcallTitle', 'Điểm danh an toàn (ai chưa xác nhận)', 'Safety roll-call (unconfirmed devices)'],
  ['operator.rollcallTitleCancelled', 'Trạng thái điểm danh (cảnh báo đã hủy)', 'Roll-call status (alert cancelled)'],
  ['operator.rollcallTitleExpired', 'Trạng thái điểm danh (cảnh báo đã hết hạn)', 'Roll-call status (alert expired)'],
  ['operator.rollcallTitleAllClear', 'Trạng thái điểm danh (ALL-CLEAR — Đã an toàn)', 'Roll-call status (ALL-CLEAR — Safe)'],
  ['operator.rc.device', 'Thiết bị', 'Device'],
  ['operator.rc.room', 'Phòng / Khu vực', 'Room / Zone'],
  ['operator.rc.state', 'Trạng thái', 'State'],
  ['operator.rc.received', 'Máy nhận', 'Received'],
  ['operator.rc.attempts', 'Lần gửi', 'Attempts'],
  ['operator.rc.empty', 'Phát cảnh báo hoặc bấm Điểm danh để xem thiết bị chưa xác nhận.', 'Publish an alert or click Roll-call to list unconfirmed devices.'],
  ['operator.rc.allConfirmed', 'Tất cả thiết bị mục tiêu đã bấm Xác nhận an toàn!', 'Every targeted device has confirmed!'],
  ['operator.rc.summary', 'mục tiêu {targeted} · nhận {received} · xác nhận {acked} · lỗi {failed}', 'targeted {targeted} · recv {received} · acked {acked} · failed {failed}'],
  ['operator.rc.summaryCancelled', 'ĐÃ HỦY (CANCELLED) · mục tiêu {targeted} · xác nhận {acked} · đã hủy {cancelled}', 'CANCELLED · targeted {targeted} · acked {acked} · cancelled {cancelled}'],
  ['operator.rc.summaryAllClear', 'ĐÃ AN TOÀN (ALL-CLEAR){idPart}', 'ALL-CLEAR · Safe{idPart}'],
  ['operator.rc.cancelledNote', 'Cảnh báo đã bị hủy (CANCELLED) — {count} thiết bị đã dừng theo dõi xác nhận.', 'Alert cancelled (CANCELLED) — {count} device(s) are no longer awaiting confirmation.'],
  ['operator.rc.expiredNote', 'Cảnh báo đã hết hạn (EXPIRED) — đã dừng tự cập nhật điểm danh.', 'Alert expired (EXPIRED) — auto-refresh stopped.'],
  ['operator.rc.allClearNote', 'Đã phát thông báo ALL-CLEAR — khu vực đã an toàn và đã dừng tự cập nhật điểm danh.', 'ALL-CLEAR notice sent — area is safe and roll-call auto-refresh has stopped.'],
  ['operator.reportHtml', 'Biên bản Hậu kiểm (HTML/PDF)', 'Post-Incident Report (HTML/PDF)'],
  ['operator.reportHtmlTitle', 'Tải xuống biên bản hậu kiểm định dạng HTML để mở và in PDF an toàn', 'Download printable HTML/PDF post-incident report as an isolated file'],
  ['operator.reportCsv', 'Xuất CSV Roll-Call', 'Export Roll-Call CSV'],
  ['operator.reportCsvTitle', 'Tải tệp CSV điểm danh hậu kiểm (UTF-8 cho Excel)', 'Download post-incident roll-call CSV file (UTF-8 for Excel)'],
  ['operator.reportNoAlert', 'Chưa chọn cảnh báo — hãy phát cảnh báo hoặc nhập Alert ID trước khi xuất biên bản.', 'No alert selected — publish an alert or enter an Alert ID before exporting.'],
  ['operator.reportAuthRequired', 'Chưa đăng nhập phiên Vận hành/Quản trị — hãy bấm Đăng nhập phiên trước khi xuất biên bản.', 'Not signed in — click Sign in (Operator or Admin session) before exporting reports.'],
  ['operator.reportGenerating', 'Đang tạo biên bản hậu kiểm ({format}) cho {id}…', 'Generating post-incident report ({format}) for {id}…'],
  ['operator.reportHtmlReady', 'Đã tải xuống biên bản hậu kiểm (HTML/PDF) cho {id}.', 'Downloaded post-incident report (HTML/PDF) for {id}.'],
  ['operator.reportHtmlPopupFallback', 'Trình duyệt chặn mở tab mới — đã tải xuống tệp {filename} để mở/in PDF.', 'Popup blocked — downloaded {filename} so you can open and print to PDF.'],
  ['operator.reportCsvReady', 'Đã tải xuống biên bản CSV ({filename}) cho {id}.', 'Downloaded post-incident CSV ({filename}) for {id}.'],
  ['operator.reportNotFound', 'Không tìm thấy cảnh báo {id} trên máy chủ (HTTP 404).', 'Alert {id} was not found on the server (HTTP 404).'],
  ['operator.reportFailed', 'Xuất biên bản thất bại ({message}).', 'Failed to export report ({message}).'],
  ['operator.defaultTitle', 'CẢNH BÁO CHÁY — SƠ TÁN KHẨN CẤP', 'FIRE ALERT — IMMEDIATE EVACUATION'],
  ['operator.defaultInstruction', 'Di chuyển ngay theo cầu thang bộ gần nhất, không dùng thang máy. (MÔ PHỎNG)', 'Evacuate immediately via the nearest stairwell, do not use elevators. (SIMULATION)'],
  ['operator.retryDemoTitle', 'DEMO THỬ LẠI — F01-A im lặng', 'RETRY DEMO — F01-A silent'],
  ['operator.retryDemoInstruction', '1 thiết bị không tự ACK; kỳ vọng thử lại 3s/6s/12s rồi FAILED.', '1 device does not auto-ACK; expect retry 3s/6s/12s then FAILED.'],
  ['operator.rc.autoLive', ' · tự cập nhật 5s', ' · auto 5s'],
  ['operator.targetedFrom3d', 'Đã chọn đích từ 3D: {zone}{room} — bấm Publish để phát cảnh báo.', 'Targeted from 3D twin: {zone}{room} — click Publish to send.'],
  ['chaos.mockBanner', 'CHẾ ĐỘ MÔ PHỎNG GIAO DIỆN (UI Mock) — Không phải lỗi mạng thật. Để thử lỗi mạng thật (Drop ACK → Retry 3s/6s/12s → FAILED), dùng nút Demo thử lại ở tab Operator.', 'UI SIMULATION MODE (Mock) — Not a real network fault. To run a real Drop ACK → Retry 3s/6s/12s → FAILED test, use Retry demo on the Operator tab.'],
  ['sos.escalate', '⚡ Phát cảnh báo ngay', '⚡ Escalate to Alert'],
  ['admin.toggle.disable', 'Khóa', 'Disable'],
  ['admin.toggle.enable', 'Mở', 'Enable'],
  ['admin.devices.title', 'Thiết bị & cấp phát (Argon2id)', 'Devices & enrollment (Argon2id)'],
  ['admin.devices.note', 'Đăng ký thiết bị mới với mật khẩu riêng (hiển thị 1 lần) và bật/khóa thiết bị có hiệu lực tức thì qua TLS.', 'Enroll a new device with a one-time per-device secret and enable/disable devices immediately over TLS.'],
  ['admin.devices.code', 'Mã thiết bị mới', 'New device code'],
  ['admin.devices.floor', 'Tầng', 'Floor'],
  ['admin.devices.zone', 'Khu', 'Zone'],
  ['admin.devices.enroll', '+ Đăng ký thiết bị mới', '+ Enroll new device'],
  ['admin.devices.onlyEnabled', 'Chỉ thiết bị đang bật', 'Enabled devices only'],
  ['admin.devices.searchPlaceholder', 'Tìm mã thiết bị / khu (VD: DEV-WEB-QA-01, F05-A)…', 'Search device code / zone (e.g. DEV-WEB-QA-01, F05-A)…'],
  ['admin.devices.searchAria', 'Tìm kiếm thiết bị', 'Search devices'],
  ['admin.devices.floorAria', 'Lọc thiết bị theo tầng', 'Filter devices by floor'],
  ['admin.devices.allFloors', 'Tất cả tầng', 'All floors'],
  ['admin.devices.summary', 'Hiển thị {shown} / {total} thiết bị', 'Showing {shown} / {total} devices'],
  ['admin.devices.summaryTruncated', 'Hiển thị {shown} / {total} thiết bị (đã rút gọn — dùng ô tìm kiếm hoặc lọc tầng để xem thêm)', 'Showing {shown} / {total} devices (truncated — use search or floor filter)'],
  ['admin.devices.empty', 'Không có thiết bị nào', 'No devices found'],
  ['admin.devices.secretOnce', 'Mật khẩu riêng (CHỈ HIỆN 1 LẦN) cho {code}', 'One-time secret (SHOWN ONCE) for {code}'],
  ['admin.devices.col.code', 'mã thiết bị', 'deviceCode'],
  ['admin.devices.col.room', 'phòng / khu vực', 'room / zone'],
  ['admin.devices.col.enabled', 'bật', 'enabled'],
  ['admin.devices.col.online', 'online', 'online'],
  ['operator.user', 'Người dùng', 'User'],
  ['operator.password', 'Mật khẩu', 'Password'],
  ['operator.floor', 'Tầng', 'Floor'],
  ['operator.zone', 'Khu', 'Zone'],
  ['operator.priority', 'Mức ưu tiên', 'Priority'],
  ['operator.category', 'Danh mục', 'Category'],
  ['operator.titleField', 'Tiêu đề', 'Title'],
  ['operator.instruction', 'Hướng dẫn', 'Instruction'],
  ['operator.silent', 'silent — 1 thiết bị KHÔNG tự ACK (thử lại → FAILED)', 'silent — 1 device does NOT auto-ACK (retry → FAILED)'],
  ['operator.count', 'Số lượng', 'Count'],
  ['operator.alertId', 'Alert ID (publish gần nhất / để trống để cancel)', 'Alert ID (latest publish / leave empty to cancel)'],
  ['operator.alertIdPlaceholder', 'tự động điền sau publish', 'filled automatically after publish'],
  ['operator.ping', 'Ping health + stats', 'Ping health + stats'],
  ['operator.fleetStart', 'Khởi động đội thiết bị', 'Fleet start'],
  ['operator.fleetStop', 'Dừng đội thiết bị', 'Fleet stop'],
  ['operator.publish', 'Phát cảnh báo', 'Publish'],
  ['operator.retryDemo', 'Demo thử lại (F01-A + silent)', 'Retry demo (F01-A + silent)'],
  ['operator.cancel', 'Hủy cảnh báo', 'Cancel alert'],
  ['operator.login', 'Đăng nhập phiên', 'Sign in'],
  ['operator.logout', 'Đăng xuất', 'Sign out'],
  ['operator.sessionSignedOut', 'phiên: chưa đăng nhập', 'session: signed out'],
  ['operator.sessionActive', 'phiên: {user}{role}', 'session: {user}{role}'],
  ['operator.logLoginOk', 'Đăng nhập phiên thành công · {user}{role} (Bearer token trong RAM)', 'Session sign-in OK · {user}{role} (in-memory Bearer token)'],
  ['operator.logLogoutOk', 'Đã đăng xuất phiên vận hành và xóa Bearer token.', 'Signed out operator session and cleared Bearer token.'],
  ['operator.reauthRequired', 'Phiên vận hành hết hạn hoặc không hợp lệ (HTTP 401) — đã xóa token, vui lòng đăng nhập lại.', 'Operator session expired or invalid (HTTP 401) — token cleared, please sign in again.'],
  ['operator.missingCreds', 'Cần nhập tên người dùng và mật khẩu để đăng nhập phiên', 'Username and password are required to sign in'],
  ['operator.hint', 'Fleet start dùng <code>count</code> từ ô Count và <code>silentFloor=1</code> (1 device im lặng). Override bridge: <code>?bridge=http://host:port</code>.', 'Fleet start uses <code>count</code> from the Count field and <code>silentFloor=1</code> (1 silent device). Bridge override: <code>?bridge=http://host:port</code>.'],
  ['operator.logTitle', 'Nhật ký bridge', 'Bridge log'],
  ['operator.logPill', 'thời gian · alertId · deliveryCount', 'time · alertId · deliveryCount'],
  ['operator.logEmpty', 'Chưa có lệnh bridge. Bấm “Ping health + stats” để kiểm tra kết nối.', 'No bridge commands yet. Click “Ping health + stats” to check the connection.'],
  ['operator.bridge', 'bridge: {bridge}', 'bridge: {bridge}'],
  ['operator.fleet', 'đội thiết bị: {count}', 'fleet: {count}'],
  ['operator.fleetNone', 'đội thiết bị: –', 'fleet: –'],
  ['operator.fleetOnline', ' · trực tuyến {count}', ' · online {count}'],
  ['operator.fleetSilent', ' · im lặng {count}', ' · silent {count}'],
  ['operator.busy', 'đang bận', 'busy'],
  ['operator.ok', 'ổn', 'ok'],
  ['operator.error', 'lỗi', 'error'],
  ['operator.errorShort', 'LỖI', 'ERROR'],
  ['operator.sending', '{label} · đang gửi lệnh…', '{label} · sending command…'],
  ['operator.timeout', '{path} → hết giờ sau 15s', '{path} → timeout after 15s'],
  ['operator.emptyResponse', 'phản hồi rỗng', 'empty response'],
  ['operator.fleetStats', 'thống kê đội thiết bị', 'fleet stats'],
  ['operator.noAlertId', 'chưa có alertId — hãy publish trước hoặc điền ô Alert ID', 'no alertId yet — publish first or fill in the Alert ID field'],
  ['operator.idle', 'nhàn rỗi', 'idle'],
  ['operator.logOk', 'OK · alertId={id} · deliveryCount={dc}{state}', 'OK · alertId={id} · deliveryCount={dc}{state}'],
  ['operator.logState', ' · trạng thái={state}', ' · state={state}'],
  ['operator.logHealthOk', 'health OK · {data}', 'health OK · {data}'],
  ['operator.logFleetStartOk', 'fleet start OK · count={count} · silentFloor=1{data}', 'fleet start OK · count={count} · silentFloor=1{data}'],
  ['operator.logFleetStopOk', 'fleet stop OK{data}', 'fleet stop OK{data}'],
  ['operator.logRetryHint', 'retry-demo · F01-A · silent=true → 11 ACK + 1 retry→FAILED', 'retry-demo · F01-A · silent=true → 11 ACK + 1 retry→FAILED'],

  // admin tab (bridge /api/admin/*)
  ['admin.bridge', 'bridge: {bridge}', 'bridge: {bridge}'],
  ['admin.idle', 'nhàn rỗi', 'idle'],
  ['admin.loading', 'đang tải…', 'loading…'],
  ['admin.sending', 'đang gửi lệnh…', 'sending command…'],
  ['admin.ok', 'đã cập nhật', 'up to date'],
  ['admin.error', 'LỖI', 'ERROR'],
  ['admin.errorCall', 'Lỗi {path}: {message}', '{path} failed: {message}'],
  ['admin.httpError', 'Lỗi HTTP {status} ({path}): {message}', 'HTTP {status} ({path}): {message}'],
  ['admin.authFailed', 'Từ chối truy cập quản trị (HTTP {status}): {message}', 'Admin access denied (HTTP {status}): {message}'],
  ['admin.rateLimited', 'Vượt giới hạn tốc độ (HTTP 429) — thử lại sau {seconds}s', 'Rate limited (HTTP 429) — retry in {seconds}s'],
  ['admin.timeout', 'Hết thời gian chờ ({path})', 'Request timed out ({path})'],
  ['admin.bridgeOffline', 'Không kết nối được bridge tại {bridge}', 'Cannot reach the bridge at {bridge}'],
  ['admin.refresh', 'Làm mới', 'Refresh'],
  ['admin.logout', 'Đăng xuất Quản trị', 'Admin Sign Out'],
  ['admin.signedOut', 'đã đăng xuất', 'signed out'],
  ['admin.yes', 'có', 'yes'],
  ['admin.no', 'không', 'no'],

  ['admin.overview.title', 'Tổng quan hệ thống', 'System overview'],
  ['admin.overview.note', 'Số liệu đọc từ bridge quản trị. Bảng điều khiển không lưu mật khẩu hay secret.', 'Counts read from the admin bridge. The dashboard never stores passwords or secrets.'],
  ['admin.overview.users', 'Người dùng', 'Users'],
  ['admin.overview.grants', 'Quyền', 'Grants'],
  ['admin.overview.audit', 'Audit', 'Audit'],
  ['admin.overview.alerts', 'Cảnh báo', 'Alerts'],
  ['admin.overview.fleet', 'đội thiết bị: {count}', 'fleet: {count}'],
  ['admin.overview.fleetNone', 'đội thiết bị: –', 'fleet: –'],
  ['admin.overview.fleetOnline', ' · trực tuyến {count}', ' · online {count}'],
  ['admin.overview.fleetSilent', ' · im lặng {count}', ' · silent {count}'],

  ['admin.grants.title', 'Người vận hành & quyền', 'Operators & grants'],
  ['admin.grants.note', 'Cấp/thu hồi quyền PUBLISH theo buildingId + floorId. Chỉ hiện tên người dùng — không hiện băm mật khẩu.', 'Approve/revoke PUBLISH grants by buildingId + floorId. Usernames only — no password hashes are shown.'],
  ['admin.grants.countInitial', '0 người · 0 quyền', '0 users · 0 grants'],
  ['admin.grants.count', '{users} người · {grants} quyền', '{users} users · {grants} grants'],
  ['admin.grants.formTitle', 'Cấp quyền mới', 'New grant'],
  ['admin.grants.targetUser', 'Tên người dùng đích', 'Target username'],
  ['admin.grants.buildingId', 'Building ID', 'Building ID'],
  ['admin.grants.floorId', 'Floor ID', 'Floor ID'],
  ['admin.grants.floor', 'Phạm vi tầng', 'Floor scope'],
  ['admin.grants.allFloors', 'Toàn tòa nhà', 'Whole building'],
  ['admin.grants.scope', 'Phạm vi', 'Scope'],
  ['admin.grants.approve', 'Cấp quyền', 'Approve grant'],
  ['admin.grants.revoke', 'Thu hồi', 'Revoke'],
  ['admin.grants.missing', 'Cần tên người dùng và buildingId (floorId tùy chọn)', 'Target username and buildingId are required (floorId is optional)'],
  ['admin.grant.approved', 'Đã cấp quyền{data}', 'Grant approved{data}'],
  ['admin.grant.revoked', 'Đã thu hồi quyền{data}', 'Grant revoked{data}'],
  ['admin.grants.usersTitle', 'Người dùng', 'Users'],
  ['admin.grants.grantsTitle', 'Danh sách quyền', 'Grants'],
  ['admin.grants.noUsers', 'Chưa có người dùng', 'No users yet'],
  ['admin.grants.noGrants', 'Chưa có quyền nào', 'No grants yet'],
  ['admin.grants.col.username', 'tên người dùng', 'username'],
  ['admin.grants.col.role', 'vai trò', 'role'],
  ['admin.grants.col.enabled', 'bật', 'enabled'],
  ['admin.grants.col.created', 'ngày tạo', 'created_at'],
  ['admin.grants.col.building', 'buildingId', 'buildingId'],
  ['admin.grants.col.floor', 'floorId', 'floorId'],
  ['admin.grants.col.scope', 'phạm vi', 'scope'],
  ['admin.grants.col.granted', 'ngày cấp', 'granted_at'],
  ['admin.grants.col.actions', 'thao tác', 'actions'],

  ['admin.audit.title', 'Nhật ký audit', 'Audit log'],
  ['admin.audit.note', 'Nhật ký append-only: actor / action / scope / outcome (bỏ qua correlationId và payload_json).', 'Append-only log: actor / action / scope / outcome (correlationId and payload_json are omitted).'],
  ['admin.audit.countInitial', '0 dòng', '0 rows'],
  ['admin.audit.count', '{count} dòng', '{count} rows'],
  ['admin.audit.action', 'Hành động', 'Action'],
  ['admin.audit.outcome', 'Kết quả', 'Outcome'],
  ['admin.audit.limit', 'Giới hạn', 'Limit'],
  ['admin.audit.all', 'Tất cả', 'All'],
  ['admin.audit.empty', 'Không có dòng audit phù hợp bộ lọc', 'No audit rows match the filters'],
  ['admin.audit.col.time', 'thời gian', 'occurred_at'],
  ['admin.audit.col.actor', 'người thực hiện', 'actor'],
  ['admin.audit.col.action', 'hành động', 'action'],
  ['admin.audit.col.scope', 'phạm vi', 'scope'],
  ['admin.audit.col.outcome', 'kết quả', 'outcome'],
  ['admin.audit.verify', 'Kiểm tra chuỗi Audit (SHA-256)', 'Verify Audit Chain (SHA-256)'],
  ['admin.audit.verifyIntact', 'Chuỗi toàn vẹn · {count} bản ghi · Head: {head}', 'Chain intact · {count} records · Head: {head}'],
  ['admin.audit.verifyIntactLegacy', 'Chuỗi toàn vẹn · {count} bản ghi ({chained} có băm) · Head: {head}', 'Chain intact · {count} records ({chained} chained) · Head: {head}'],
  ['admin.audit.verifyTampered', 'PHÁT HIỆN GIẢ MẠO tại #{seq}{id}{reason}', 'TAMPER DETECTED at #{seq}{id}{reason}'],

  // health badges (HA cluster, DB dialect, TLS/mTLS, Audit head)
  ['health.ha.STANDALONE', 'HA: Đơn nút', 'HA: Standalone'],
  ['health.ha.PRIMARY', 'HA: PRIMARY', 'HA: PRIMARY'],
  ['health.ha.STANDBY', 'HA: STANDBY', 'HA: STANDBY'],
  ['health.ha.PROMOTED', 'HA: PROMOTED', 'HA: PROMOTED'],
  ['health.haShort.STANDALONE', 'Đơn nút', 'Standalone'],
  ['health.haShort.PRIMARY', 'PRIMARY', 'PRIMARY'],
  ['health.haShort.STANDBY', 'STANDBY', 'STANDBY'],
  ['health.haShort.PROMOTED', 'PROMOTED', 'PROMOTED'],
  ['health.db.SQLITE', 'CSDL: SQLite', 'DB: SQLite'],
  ['health.db.POSTGRESQL', 'CSDL: PostgreSQL', 'DB: PostgreSQL'],
  ['health.dbShort.SQLITE', 'SQLite', 'SQLite'],
  ['health.dbShort.POSTGRESQL', 'PostgreSQL', 'PostgreSQL'],
  ['health.wsTlsOn', 'WS: TLS (WSS)', 'WS: TLS (WSS)'],
  ['health.wsTlsOff', 'WS: thường', 'WS: Plain'],
  ['health.wsTlsShortOn', 'WSS', 'WSS'],
  ['health.wsTlsShortOff', 'WS', 'WS'],
  ['health.mtlsOn', 'mTLS: Bắt buộc', 'mTLS: Required'],
  ['health.mtlsOff', 'mTLS: Tùy chọn', 'mTLS: Optional'],
  ['health.mtlsShortOn', 'mTLS', 'mTLS'],
  ['health.mtlsShortOff', 'TLS', 'TLS'],
  ['health.auditHead', 'Audit Head: {head}', 'Audit Head: {head}'],

  ['event.mock.summary', 'FIRE_DRILL tầng 5 — zone B + lân cận', 'FIRE_DRILL on floor 5 — zone B and adjacent zones'],
  ['event.fallback.kind', 'sự cố', 'incident'],
  ['event.fallback.state', 'không rõ', 'unknown'],
  ['event.fallback.alertId', 'cảnh báo', 'alert'],
  ['event.fallback.severity', '?', '?'],

  // footer / misc
  ['feed.live', 'nguồn trực tiếp', 'live feed'],
  ['feed.mock', 'nguồn mô phỏng', 'mock feed'],
  ['feed.liveWithUrl', 'nguồn: trực tiếp {url}', 'feed: live {url}'],
  ['feed.mockOffline', 'nguồn: mô phỏng (máy chủ ngoại tuyến)', 'feed: mock (server offline)'],
  ['feed.generic', 'nguồn: {mode}', 'feed: {mode}'],
  ['footer.feed', 'nguồn: –', 'feed: –'],
  ['footer.lastUpdate', 'cập nhật lần cuối: {time}', 'last update: {time}'],
  ['footer.lastUpdateInitial', 'cập nhật lần cuối: –', 'last update: –'],
  ['footer.hint', 'kéo để xoay · cuộn để phóng to · trỏ xem phòng · nhấp chọn phát lệnh · phím 1–7 đổi tab', 'drag to orbit · scroll to zoom · hover room for details · click room to target · keys 1–7 switch views'],
  ['noscript', 'Bảng điều khiển này cần JavaScript (WebGL).', 'This dashboard requires JavaScript (WebGL).'],
  ['webgl.notice', 'WebGL không khả dụng trong trình duyệt này ({message}). Bản sao 3D bị vô hiệu hóa; các bảng dòng thời gian, chaos, báo cáo và phễu vẫn hoạt động.', 'WebGL is not available in this browser ({message}). The 3D twin is disabled; timeline, chaos, reports and funnel panels still work.'],

  // legacy fallback tooltip in main.js & 3D tooltip in src/three/ui.js
  ['tooltip.devices', 'Thiết bị', 'Devices'],
  ['tooltip.online', 'Trực tuyến', 'Online'],
  ['tooltip.onlineTotal', 'Trực tuyến / Tổng', 'Online / Total'],
  ['tooltip.received', 'Đã nhận', 'Received'],
  ['tooltip.acknowledged', 'Máy ACK (ACK_RECEIVED)', 'Device ACK'],
  ['tooltip.userAck', 'Người xác nhận (ACK_USER)', 'User ACK'],
  ['tooltip.failed', 'Thất bại', 'Failed'],
  ['tooltip.unacked', 'Chưa ACK', 'Unacked'],
  ['tooltip.alertStatus', 'Cảnh báo', 'Alert'],
  ['tooltip.noActiveAlert', 'An toàn · Không có cảnh báo đang mở', 'Clear · No open alerts'],
  ['tooltip.allClearAlert', 'ALL-CLEAR · Đã an toàn', 'ALL-CLEAR · Safe to resume'],
  ['tooltip.confirmedAlert', 'Đã xác nhận đủ ACK_USER ({acked}/{targeted})', 'All users confirmed ({acked}/{targeted})'],
  ['tooltip.moreAlerts', '+{count} cảnh báo khác', '+{count} more alert(s)'],
  ['tooltip.clickHint', 'Nhấp vào phòng để chọn đích phát lệnh', 'Click room to target in Operator'],
  ['tooltip.body', 'thiết bị {devices}/{total} trực tuyến · nhận {received} · ACK {acknowledged} · ACK_USER {userAck} · lỗi {failed}', 'devices {devices}/{total} online · recv {received} · ack {acknowledged} · ACK_USER {userAck} · failed {failed}'],
  ['zoneCard.selectedTitle', 'Phòng đang chọn trên 3D', 'Selected 3D room'],
  ['zoneCard.targetOperator', '⚡ Phát cảnh báo khu vực này', '⚡ Target in Operator'],
  ['zoneCard.focusFloor', 'Tập trung tầng', 'Focus floor'],
  ['zoneCard.close', 'Đóng', 'Close'],

  // 3D HUD (src/three/ui.js)
  ['hud.title', '{name} — BẢN SAO SỐ', '{name} — DIGITAL TWIN'],
  ['hud.simulation', 'MÔ PHỎNG', 'SIMULATION'],
  ['hud.subtitle', '{floors} tầng · {zones} khu/tầng · {sectors} khu vực', '{floors} floors · {zones} zones/floor · {sectors} sectors'],
  ['hud.floor', 'Tầng', 'Floor'],
  ['hud.floorSelector', 'Chọn tầng', 'Floor selector'],
  ['hud.showAllFloors', 'Hiện tất cả tầng', 'Show all floors'],
  ['hud.floorN', 'Tầng {n}', 'Floor {n}'],
  ['hud.all', 'TẤT CẢ', 'ALL'],
  ['hud.zoneStatus', 'Trạng thái khu vực', 'Zone status'],
  ['hud.viewMode', 'Chế độ xem bản sao', 'Twin view mode'],
  ['hud.viewTitle', 'Chế độ xem {view}', '{view} view'],
  ['hud.allWorst', 'Tất cả tầng — mức xấu nhất: {sev}', 'All floors — worst: {sev}'],
  ['hud.floorWorst', 'Tầng {n} — mức xấu nhất: {sev}', 'Floor {n} — worst: {sev}'],
  ['sev.online', 'Trực tuyến', 'Online'],
  ['sev.info', 'Thông báo', 'Info'],
  ['sev.warning', 'Cảnh báo', 'Warning'],
  ['sev.critical', 'Nghiêm trọng', 'Critical'],
  ['sev.offline', 'Ngoại tuyến', 'Offline'],
  ['sev.allClear', 'Đã an toàn', 'All-Clear'],
  ['view.overview', 'Tổng quan', 'Overview'],
  ['view.cutaway', 'Cắt bỏ', 'Cutaway'],
  ['view.explode', 'Tách tầng', 'Explode'],
  ['view.night', 'Ban đêm', 'Night'],
  ['view.ecoGpu', 'Eco GPU', 'Eco GPU'],
  ['hud.ecoGpuTitleOn', 'Eco GPU đang BẬT (tối đa 30 FPS / 10 FPS nhàn rỗi, DPR ≤ 1.5) — bấm để tắt', 'Eco GPU ON (30 FPS active / 10 FPS idle, DPR ≤ 1.5) — click to disable'],
  ['hud.ecoGpuTitleOff', 'Eco GPU đang TẮT (tối đa 60 FPS, DPR ≤ 2) — bấm để bật', 'Eco GPU OFF (up to 60 FPS, DPR ≤ 2) — click to enable'],

  // event summaries (server payload values stay verbatim)
  ['event.opened', '{kind} đã mở{summary}', '{kind} opened{summary}'],
  ['event.state', 'trạng thái → {state}{reason}', 'state → {state}{reason}'],
  ['event.published', '{id} đã phát ({severity}){message}', '{id} published ({severity}){message}'],
  ['event.updated', '{id} đã cập nhật → {severity}', '{id} updated → {severity}'],
  ['event.cancelled', '{id} đã hủy (tombstone honored)', '{id} cancelled (tombstone honored)'],
  ['event.deliverySent', '+{count} lượt chuyển phát cảnh báo đã gửi{zone}', '+{count} delivery sent{zone}'],
  ['event.ackReceived', '+{count} ACK_RECEIVED{zone}', '+{count} ACK_RECEIVED{zone}'],
  ['event.ackUser', '+{count} ACK_USER{zone}', '+{count} ACK_USER{zone}'],
  ['event.retriesScheduled', '{count} lần thử lại đã lên lịch{zone}', '{count} retries scheduled{zone}'],
  ['event.deliveryFailed', '{count} lượt chuyển phát cảnh báo THẤT BẠI sau 3 lần thử lại{zone}', '{count} delivery FAILED after 3 retries{zone}'],
  ['event.deviceOffline', '{count} thiết bị ngoại tuyến{zone}', '{count} device(s) offline{zone}'],
  ['event.deviceOnline', '{count} thiết bị kết nối lại{zone}', '{count} device(s) back online{zone}'],
  ['event.enabled', 'ĐÃ BẬT', 'ENABLED'],
  ['event.disabled', 'ĐÃ TẮT', 'DISABLED'],

  // panel surface theme toggle (Clean Light / Refined Dark)
  ['theme.toLight', '☀ Sáng', '☀ Light'],
  ['theme.toDark', '☾ Tối', '☾ Dark'],
  ['theme.toggleAria', 'Chuyển giao diện bảng Sáng / Tối', 'Toggle Light / Dark panel surface'],

  // Web Client LAN QR & quick launch
  ['webclient.btn', '📱 Web Client / QR', '📱 Web Client / QR'],
  ['webclient.btnTitle', 'Mở mã QR LAN & liên kết Web Client cho điện thoại / tab thiết bị', 'Open LAN QR code & Web Client launcher for phones or device tabs'],
  ['webclient.modalTitle', 'Web Client LAN & Mã QR', 'LAN Web Client & QR Code'],
  ['webclient.modalDesc', 'Quét mã QR bằng điện thoại cùng Wi-Fi/Hotspot hoặc mở tab trình duyệt mới để đăng nhập thiết bị tức thì (100% offline LAN).', 'Scan the QR code from any phone on the same Wi-Fi/Hotspot or open a new browser tab to connect a device immediately (100% offline LAN).'],
  ['webclient.urlLabel', 'Địa chỉ Web Client (LAN)', 'Web Client LAN URL'],
  ['webclient.openTab', 'Mở tab Thiết bị mới', 'Open Device Tab'],
  ['webclient.copyLink', 'Sao chép liên kết', 'Copy Link'],
  ['webclient.copied', 'Đã sao chép!', 'Copied!'],
  ['webclient.scanHint', 'Mã QR SVG thuần JS offline · không cần Internet/CDN', 'Offline pure-JS SVG QR · zero Internet/CDN required'],

  // collapsible technical disclosures
  ['disclosure.operatorTech', 'Chi tiết kỹ thuật & Đội thiết bị mô phỏng', 'Technical details & Simulation fleet'],
  ['disclosure.sensorPolicy', 'Chính sách tự động cảm biến (KY-026 & MQ-2)', 'Sensor Auto-Alert Policy (KY-026 & MQ-2)'],
  ['disclosure.bridgeLog', 'Nhật ký lệnh Bridge', 'Bridge command log'],
  ['disclosure.adminTech', 'Chi tiết hệ thống, Cụm HA & Bridge', 'System, HA Cluster & Bridge details'],

  // shared modal controls
  ['common.cancel', 'Hủy', 'Cancel'],
  ['common.close', 'Đóng', 'Close'],

  // Admin Account Lifecycle modals (Users, Roles, Passwords, Devices, Secrets)
  ['admin.user.createBtn', '+ Tạo tài khoản', '+ Create User'],
  ['admin.user.createTitle', 'Tạo tài khoản mới', 'Create New User'],
  ['admin.user.username', 'Tên đăng nhập (3–48 ký tự: A-Z, 0-9, ., _, -)', 'Username (3–48 chars: A-Z, 0-9, ., _, -)'],
  ['admin.user.role', 'Vai trò', 'Role'],
  ['admin.user.passwordOpt', 'Mật khẩu tùy chọn (để trống = tự sinh 1 lần)', 'Optional password (blank = auto-generate once)'],
  ['admin.user.passwordPlaceholder', 'Để trống để tự sinh mật khẩu 24 ký tự (hoặc nhập ≥ 8 ký tự)', 'Leave blank to auto-generate 24-char secret (or ≥ 8 chars)'],
  ['admin.user.autoGrant', 'Tự động cấp quyền PUBLISH phù hợp vai trò', 'Automatically create matching PUBLISH grant'],
  ['admin.user.grantFloor', 'Tầng áp dụng (bắt buộc cho FLOOR_MANAGER)', 'Target floor (required for FLOOR_MANAGER)'],
  ['admin.user.createSubmit', 'Tạo tài khoản', 'Create User'],
  ['admin.user.roleBtn', 'Đổi quyền', 'Role'],
  ['admin.user.roleTitle', 'Đổi vai trò tài khoản', 'Change User Role'],
  ['admin.user.roleSubmit', 'Cập nhật vai trò', 'Update Role'],
  ['admin.user.resetBtn', 'Đặt lại MK', 'Reset PW'],
  ['admin.user.resetTitle', 'Đặt lại mật khẩu tài khoản', 'Reset User Password'],
  ['admin.user.resetSubmit', 'Đặt lại mật khẩu', 'Reset Password'],
  ['admin.user.createdOk', 'Đã tạo tài khoản {username} ({role})', 'Created user {username} ({role})'],
  ['admin.user.roleUpdatedOk', 'Đã cập nhật vai trò {username} → {role}', 'Updated role for {username} → {role}'],
  ['admin.user.passwordResetOk', 'Đã đặt lại mật khẩu cho {username}', 'Reset password for {username}'],

  ['admin.grant.openBtn', '+ Cấp quyền mới', '+ New Grant'],
  ['admin.devices.openEnrollBtn', '+ Đăng ký thiết bị', '+ Enroll Device'],
  ['admin.devices.secretOpt', 'Secret tùy chọn (để trống = tự sinh 1 lần)', 'Optional secret (blank = auto-generate once)'],
  ['admin.devices.secretPlaceholder', 'Để trống để tự sinh secret 24 ký tự (hoặc nhập ≥ 8 ký tự)', 'Leave blank to auto-generate 24-char secret (or ≥ 8 chars)'],
  ['admin.devices.rotateBtn', 'Xoay secret', 'Rotate'],
  ['admin.devices.rotateTitle', 'Xoay secret thiết bị', 'Rotate Device Secret'],
  ['admin.devices.rotateSubmit', 'Xoay secret & ngắt phiên cũ', 'Rotate Secret & Kick Session'],
  ['admin.devices.enrolledOk', 'Đã đăng ký thiết bị {code}', 'Enrolled device {code}'],
  ['admin.devices.rotatedOk', 'Đã xoay secret thiết bị {code}', 'Rotated secret for {code}'],

  ['admin.secret.modalTitleUser', 'Mật khẩu 1 lần cho tài khoản {target}', 'One-time password for {target}'],
  ['admin.secret.modalTitleDevice', 'Secret & Magic Link cho {target}', 'Secret & Magic Link for {target}'],
  ['admin.secret.warningOnce', 'Thông tin này CHỈ HIỂN THỊ 1 LẦN và không được lưu lại. Hãy sao chép hoặc quét QR ngay.', 'Shown ONCE ONLY and never stored in plaintext. Copy or scan the QR code now.'],
  ['admin.secret.copySecret', 'Sao chép secret', 'Copy Secret'],
  ['admin.secret.magicLinkLabel', 'Magic Link đăng nhập thiết bị (fragment # — không gửi qua log HTTP)', 'Device Magic Link (fragment # — never logged by HTTP servers)'],
  ['admin.secret.openNewTab', 'Mở ngay trên tab mới', 'Open in New Tab'],
  ['admin.secret.customNotice', 'Đã áp dụng mật khẩu/secret tùy chỉnh do quản trị viên nhập.', 'Custom admin-supplied password/secret has been applied.'],

  ['admin.validation.username', 'Tên đăng nhập phải dài 3–48 ký tự và chỉ gồm chữ, số, dấu chấm, gạch dưới hoặc gạch nối.', 'Username must be 3–48 chars using letters, digits, dot, underscore, or hyphen.'],
  ['admin.validation.role', 'Vai trò không hợp lệ.', 'Invalid role selected.'],
  ['admin.validation.passwordLen', 'Mật khẩu tùy chọn phải dài từ 8 đến 128 ký tự (hoặc để trống để tự sinh).', 'Custom password must be 8–128 characters (or leave blank to auto-generate).'],
  ['admin.validation.floorRequired', 'Vui lòng chọn tầng hợp lệ (1–10) cho FLOOR_MANAGER.', 'Please select a valid floor (1–10) for FLOOR_MANAGER.'],
  ['admin.validation.deviceCode', 'Vui lòng nhập mã thiết bị và khu vực hợp lệ.', 'Please enter a valid device code and zone.'],
  ['admin.validation.secretLen', 'Secret tùy chọn phải dài từ 8 đến 128 ký tự (hoặc để trống để tự sinh).', 'Custom secret must be 8–128 characters (or leave blank to auto-generate).'],

  // Phase 2: Clean DB Reset Modal
  ['admin.dbReset.openBtn', 'Xóa sạch DB', 'Reset Database'],
  ['admin.dbReset.title', 'Xóa sạch CSDL (Chuẩn bị Demo mới)', 'Reset Database (Clean Demo Wipe)'],
  ['admin.dbReset.warning', 'Thao tác này xóa sạch lịch sử sự cố, cảnh báo, ACK, SOS và khởi tạo lại chuỗi Audit SHA-256 hợp lệ từ seq=1.', 'This wipes incident history, alerts, ACKs, and SOS reports, and seeds a fresh valid SHA-256 audit chain starting at seq=1.'],
  ['admin.dbReset.modeFactory', 'Reset sạch về mặc định (Factory Demo Reset)', 'Factory Demo Reset (Full clean defaults)'],
  ['admin.dbReset.modeFactoryDesc', 'Xóa toàn bộ cảnh báo, ACK, SOS, tài khoản tự tạo và khôi phục 4 tài khoản mẫu + thiết bị chuẩn đều đang bật.', 'Wipes all alerts, ACKs, SOS, and custom accounts; restores 4 default demo users and enabled standard devices.'],
  ['admin.dbReset.modeHistory', 'Chỉ xóa lịch sử, giữ nguyên tài khoản & thiết bị', 'History only (keep Users, Grants & Devices)'],
  ['admin.dbReset.modeHistoryDesc', 'Xóa cảnh báo, lượt gửi, SOS/Sự cố và nhật ký audit nhưng giữ lại toàn bộ Users, Grants và Devices hiện tại.', 'Wipes alerts, deliveries, SOS/Facility reports, and audit logs while preserving existing Users, Grants, and Devices.'],
  ['admin.dbReset.confirmLabel', 'Nhập chính xác RESET để xác nhận', 'Type RESET exactly to confirm'],
  ['admin.dbReset.confirmPlaceholder', 'Nhập RESET', 'Type RESET'],
  ['admin.dbReset.submit', 'Xác nhận xóa sạch DB', 'Confirm Database Reset'],
  ['admin.dbReset.success', 'Đã reset DB ({mode}) · {users} user · {devices} thiết bị · Audit {head}', 'Database reset ({mode}) · {users} users · {devices} devices · Audit {head}'],
  ['admin.dbReset.errMode', 'Chế độ reset không hợp lệ.', 'Invalid reset mode selected.'],
  ['admin.dbReset.errConfirm', 'Vui lòng nhập chính xác chữ RESET (viết hoa) để xác nhận.', 'Please type RESET in uppercase to confirm.'],

  // Phase 2: ESP32-S3 Board Hardware Self-Test Modal
  ['admin.hwtest.rowBtn', 'Test mạch', 'HW Test'],
  ['admin.hwtest.offlineTitle', 'Thiết bị đang ngoại tuyến — chỉ test mạch được khi thiết bị online qua TLS', 'Device is offline — hardware self-test requires an online TLS device'],
  ['admin.hwtest.title', 'Kiểm tra phần cứng mạch ESP32-S3', 'ESP32-S3 Hardware Self-Test'],
  ['admin.hwtest.desc', 'Gửi lệnh kiểm tra trực tiếp qua EBSP/TLS đến mạch ESP32-S3. Cảnh báo khẩn thật luôn tự động ưu tiên cắt ngang nếu phát sinh.', 'Send real-time diagnostic commands over EBSP/TLS to the ESP32-S3 board. Real emergency alerts automatically preempt any running test.'],
  ['admin.hwtest.runAll', 'Chạy Auto-Test tất cả (Auto-Test All)', 'Run Auto-Test All'],
  ['admin.hwtest.running', 'Đang chạy bài test {component} trên {device} (tối đa 12s)…', 'Running {component} test on {device} (up to 12s)…'],
  ['admin.hwtest.idleHint', 'Chọn Auto-Test All hoặc từng linh kiện bên trên để kiểm tra trực tiếp trên mạch.', 'Click Auto-Test All or any component above to run a live check on the board.'],
  ['admin.hwtest.badge.pass', 'ĐẠT (PASS)', 'PASS'],
  ['admin.hwtest.badge.fail', 'THẤT BẠI (FAIL)', 'FAIL'],
  ['admin.hwtest.badge.offline', 'NGOẠI TUYẾN', 'OFFLINE'],
  ['admin.hwtest.badge.timeout', 'HẾT GIỜ (TIMEOUT)', 'TIMEOUT'],
  ['admin.hwtest.comp.LED_RED', 'LED Đỏ · GPIO 4', 'Red LED · GPIO 4'],
  ['admin.hwtest.comp.LED_YELLOW', 'LED Vàng · GPIO 5', 'Yellow LED · GPIO 5'],
  ['admin.hwtest.comp.LED_GREEN', 'LED Xanh · GPIO 6', 'Green LED · GPIO 6'],
  ['admin.hwtest.comp.LED_ALL', 'Chạy 3 LED', '3-LED Sequence'],
  ['admin.hwtest.comp.RGB', 'LED RGB Onboard', 'Onboard RGB LED'],
  ['admin.hwtest.comp.BUZZER', 'Còi Buzzer', 'Active Buzzer'],
  ['admin.hwtest.comp.TFT', 'Màn hình TFT', 'TFT Display'],
  ['admin.hwtest.comp.TOUCH', 'Cảm ứng Touch', 'Touchscreen'],
  ['admin.hwtest.comp.BUTTONS', '3 Nút nhấn', '3 Buttons'],
  ['admin.hwtest.comp.SENSORS', 'Cảm biến KY-026 & MQ-2', 'KY-026 & MQ-2 Sensors'],
  ['admin.hwtest.comp.FLASH', 'Flash LittleFS & Wi-Fi', 'LittleFS Flash & Wi-Fi'],
  ['admin.hwtest.comp.EXIT', 'Thoát menu Test', 'Exit Test Menu'],
  ['admin.hwtest.errComponent', 'Linh kiện kiểm tra không hợp lệ.', 'Invalid hardware test component.'],
  ['admin.hwtest.telemetryTitle', 'Thông số cảm biến & hệ thống trực tiếp', 'Live Sensor & System Telemetry'],
  ['admin.hwtest.checklistTitle', 'Chi tiết từng hạng mục kiểm tra', 'Per-Item Checklist'],
];

export const DICT = {
  vi: Object.fromEntries(ENTRIES.map(([key, vi]) => [key, vi])),
  en: Object.fromEntries(ENTRIES.map(([key, , en]) => [key, en])),
};

// --- current language -----------------------------------------------------------

function readStoredLang() {
  try {
    const stored = globalThis.localStorage?.getItem(STORAGE_KEY);
    return langList.includes(stored) ? stored : null;
  } catch {
    return null; // storage disabled / security error — stay headless-safe
  }
}

let current = readStoredLang() ?? 'vi';
const listeners = new Set();

export function getLang() {
  return current;
}

export function setLang(lang) {
  const next = langList.includes(lang) ? lang : 'vi';
  const changed = next !== current;
  current = next;
  try {
    globalThis.localStorage?.setItem(STORAGE_KEY, current);
  } catch { /* storage unavailable — language still applies in memory */ }
  try {
    if (typeof document !== 'undefined' && document.documentElement) {
      document.documentElement.lang = current;
    }
  } catch { /* no DOM */ }
  if (changed) for (const fn of [...listeners]) {
    try { fn(current); } catch (err) { console.warn('[i18n] listener failed:', err); }
  }
  return current;
}

/** Translate a key, substituting {vars}. Missing keys fall back to English. */
export function t(key, vars) {
  const table = DICT[current] ?? DICT.en;
  let text = table[key];
  if (text === undefined) text = DICT.en[key];
  if (text === undefined) return String(key);
  if (vars && typeof vars === 'object') {
    text = text.replace(/\{(\w+)\}/g, (match, name) => (
      Object.hasOwn(vars, name) && vars[name] != null ? String(vars[name]) : match
    ));
  }
  return text;
}

/** Subscribe to language changes; returns an unsubscribe function. */
export function subscribe(fn) {
  if (typeof fn !== 'function') return () => {};
  listeners.add(fn);
  return () => listeners.delete(fn);
}

const I18N_ATTRS = [
  ['data-i18n', 'text'],
  ['data-i18n-html', 'html'],
  ['data-i18n-title', 'title'],
  ['data-i18n-placeholder', 'placeholder'],
  ['data-i18n-aria-label', 'aria-label'],
];

const SELECTOR = I18N_ATTRS.map(([attr]) => `[${attr}]`).join(',');

/**
 * Translate every annotated node under `root` (defaults to document).
 * Returns the number of attributes applied. Safe to call again on switch.
 */
export function applyStatic(root) {
  const scope = root ?? (typeof document !== 'undefined' ? document : null);
  if (!scope || typeof scope.querySelectorAll !== 'function') return 0;
  const nodes = [...scope.querySelectorAll(SELECTOR)];
  if (typeof scope.matches === 'function' && scope.matches(SELECTOR)) nodes.unshift(scope);
  let applied = 0;
  for (const el of nodes) {
    for (const [attr, target] of I18N_ATTRS) {
      const key = el.getAttribute?.(attr);
      if (!key) continue;
      const value = t(key);
      if (target === 'text') el.textContent = value;
      else if (target === 'html') el.innerHTML = value;
      else el.setAttribute(target, value);
      applied += 1;
    }
  }
  return applied;
}
