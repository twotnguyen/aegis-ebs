import 'dart:convert';
import 'dart:io';

import 'package:intl/intl.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

import '../models/field_report.dart';
import 'operator_engine.dart';

/// Input bundle for generating a Post-Incident Roll-Call Report (HTML print-to-PDF & UTF-8 BOM CSV).
class PostIncidentReportInput {
  const PostIncidentReportInput({
    required this.rollCall,
    this.alert,
    this.sosReports = const [],
    this.facilityReports = const [],
    this.auditHeadHash,
    this.buildingId = 'AEGIS-BLD-A',
    this.operatorUsername = '',
    this.serverHost = '',
    this.simulation = true,
    this.fallbackTitle,
    this.fallbackPriority,
    this.fallbackFloor,
    this.fallbackZone,
    this.generatedAt,
  });

  final RollCallResult rollCall;
  final ActiveAlertSummary? alert;
  final List<FieldReport> sosReports;
  final List<FieldReport> facilityReports;
  final String? auditHeadHash;
  final String buildingId;
  final String operatorUsername;
  final String serverHost;
  final bool simulation;
  final String? fallbackTitle;
  final String? fallbackPriority;
  final int? fallbackFloor;
  final String? fallbackZone;
  final DateTime? generatedAt;
}

/// Pure-Dart Post-Incident Roll-Call Report generator & local file exporter.
/// Works from ANY Desktop/Mobile client in the LAN using live EBSP/2.0 TLS Roll-Call & Report state.
class PostIncidentExporter {
  static const String utf8Bom = '\uFEFF';

  /// Escapes HTML special characters strictly against XSS injection.
  static String escapeHtml(String? raw) {
    if (raw == null || raw.isEmpty) return '';
    return raw
        .replaceAll('&', '&amp;')
        .replaceAll('<', '&lt;')
        .replaceAll('>', '&gt;')
        .replaceAll('"', '&quot;')
        .replaceAll("'", '&#39;');
  }

  static final RegExp _csvFormulaLeadRe = RegExp(r'^[=+\-@\t\r]');

  /// Escapes a single CSV cell following RFC 4180 while neutralizing spreadsheet formula injection.
  static String escapeCsvCell(Object? raw) {
    var value = raw == null ? '' : raw.toString();
    if (raw is! num && _csvFormulaLeadRe.hasMatch(value)) {
      value = "'$value";
    }
    final needsQuote = value.contains(',') ||
        value.contains('"') ||
        value.contains('\n') ||
        value.contains('\r');
    if (!needsQuote) return value;
    return '"${value.replaceAll('"', '""')}"';
  }

  static String _csvRow(List<Object?> cells) => cells.map(escapeCsvCell).join(',');

  static String _pct(int part, int total) {
    if (total <= 0) return '0.0%';
    return '${((part * 100.0) / total).toStringAsFixed(1)}%';
  }

  static String _formatScope(PostIncidentReportInput input) {
    final floor = input.alert?.floor ?? input.fallbackFloor ?? 0;
    final zone = (input.alert?.zone ?? input.fallbackZone ?? '').trim();
    if (floor <= 0) return 'Toàn tòa nhà (${input.buildingId})';
    if (zone.isEmpty || zone.toUpperCase() == 'ALL') return 'Tầng $floor (Toàn tầng)';
    return 'Tầng $floor · Phòng/Zone $zone';
  }

  static String _effectiveTitle(PostIncidentReportInput input) {
    final alertMsg = input.alert?.message.trim() ?? '';
    if (alertMsg.isNotEmpty) return alertMsg;
    final fb = input.fallbackTitle?.trim() ?? '';
    if (fb.isNotEmpty) return fb;
    return 'Cảnh báo sự cố ${input.rollCall.alertId}';
  }

  static String _effectiveSeverity(PostIncidentReportInput input) {
    final sev = input.alert?.severity.trim() ?? '';
    if (sev.isNotEmpty) return sev.toUpperCase();
    final fb = input.fallbackPriority?.trim() ?? '';
    return fb.isNotEmpty ? fb.toUpperCase() : 'INFO';
  }

  static String _fmtIso(String? iso) {
    if (iso == null || iso.trim().isEmpty) return '—';
    final dt = DateTime.tryParse(iso)?.toLocal();
    return dt == null ? iso : DateFormat('HH:mm:ss dd/MM/yyyy').format(dt);
  }

  /// Builds a self-contained, XSS-safe, printable Vietnamese HTML5 Post-Incident Report.
  static String buildHtmlReport(PostIncidentReportInput input) {
    final rc = input.rollCall;
    final generated = (input.generatedAt ?? DateTime.now()).toLocal();
    final generatedText = DateFormat('HH:mm:ss dd/MM/yyyy').format(generated);
    final title = _effectiveTitle(input);
    final severity = _effectiveSeverity(input);
    final scope = _formatScope(input);
    final issuedAt = _fmtIso(input.alert?.ts);
    final auditHash = (input.auditHeadHash ?? '').trim();

    final buf = StringBuffer()
      ..writeln('<!DOCTYPE html>')
      ..writeln('<html lang="vi">')
      ..writeln('<head>')
      ..writeln('  <meta charset="UTF-8">')
      ..writeln('  <meta name="viewport" content="width=device-width, initial-scale=1.0">')
      ..writeln('  <title>Biên bản Hậu kiểm Sự cố — ${escapeHtml(rc.alertId)}</title>')
      ..writeln('  <style>')
      ..writeln('    :root { --ink:#0f172a; --muted:#475569; --border:#cbd5e1; --bg:#f8fafc; --red:#dc2626; --amber:#d97706; --green:#059669; --blue:#0284c7; }')
      ..writeln('    * { box-sizing: border-box; }')
      ..writeln('    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Arial, sans-serif; color: var(--ink); background: #fff; margin: 0; padding: 24px; line-height: 1.45; }')
      ..writeln('    .page { max-width: 980px; margin: 0 auto; }')
      ..writeln('    .toolbar { display:flex; justify-content:space-between; align-items:center; gap:12px; padding:12px 16px; background:#0f172a; color:#fff; border-radius:10px; margin-bottom:18px; }')
      ..writeln('    .toolbar button { background:#10b981; color:#052e16; border:0; padding:9px 16px; border-radius:8px; font-weight:700; cursor:pointer; font-size:14px; }')
      ..writeln('    .sim-banner { background:#fef3c7; border:2px solid #f59e0b; color:#92400e; padding:10px 14px; border-radius:8px; font-weight:700; margin-bottom:16px; }')
      ..writeln('    .header { border-bottom: 2px solid var(--ink); padding-bottom: 14px; margin-bottom: 18px; }')
      ..writeln('    .header h1 { margin: 0 0 6px; font-size: 22px; letter-spacing: 0.2px; }')
      ..writeln('    .meta-grid { display:grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap:8px 16px; font-size:13px; color:var(--muted); margin-top:10px; }')
      ..writeln('    .meta-grid strong { color:var(--ink); }')
      ..writeln('    .kpi-grid { display:grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap:12px; margin: 16px 0 22px; }')
      ..writeln('    .kpi { border:1px solid var(--border); border-radius:10px; padding:12px 14px; background:var(--bg); }')
      ..writeln('    .kpi .label { font-size:12px; color:var(--muted); }')
      ..writeln('    .kpi .val { font-size:24px; font-weight:800; margin-top:4px; }')
      ..writeln('    .ok { color: var(--green); } .warn { color: var(--amber); } .crit { color: var(--red); } .info { color: var(--blue); }')
      ..writeln('    h2 { font-size:16px; margin:22px 0 10px; padding-bottom:6px; border-bottom:1px solid var(--border); }')
      ..writeln('    table { width:100%; border-collapse:collapse; font-size:13px; margin-bottom:14px; }')
      ..writeln('    th, td { border:1px solid var(--border); padding:8px 10px; text-align:left; vertical-align:top; }')
      ..writeln('    th { background:#f1f5f9; font-weight:700; }')
      ..writeln('    .badge { display:inline-block; padding:2px 8px; border-radius:999px; font-size:11.5px; font-weight:700; }')
      ..writeln('    .b-fire { background:#fee2e2; color:#991b1b; border:1px solid #ef4444; }')
      ..writeln('    .b-gas { background:#ffedd5; color:#9a3412; border:1px solid #f97316; }')
      ..writeln('    .b-sos { background:#fce7f3; color:#9d174d; border:1px solid #ec4899; }')
      ..writeln('    .b-fac { background:#fef3c7; color:#92400e; border:1px solid #f59e0b; }')
      ..writeln('    .seal { margin-top:22px; padding:14px 16px; border-radius:10px; border:1.5px solid #10b981; background:#ecfdf5; }')
      ..writeln('    .seal code { display:block; margin-top:6px; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size:12px; word-break:break-all; background:#fff; padding:8px; border-radius:6px; border:1px solid #a7f3d0; }')
      ..writeln('    .footer { margin-top:24px; font-size:12px; color:var(--muted); display:flex; justify-content:space-between; border-top:1px solid var(--border); padding-top:10px; }')
      ..writeln('    @media print { body { padding: 0; } .no-print { display: none !important; } }')
      ..writeln('  </style>')
      ..writeln('</head>')
      ..writeln('<body>')
      ..writeln('<div class="page">')
      ..writeln('  <div class="toolbar no-print">')
      ..writeln('    <div><strong>AEGIS-EBS · Biên bản Hậu kiểm Sự cố &amp; Điểm danh An toàn</strong></div>')
      ..writeln('    <button type="button" onclick="window.print()">In / Lưu PDF (Print to PDF)</button>')
      ..writeln('  </div>');

    if (input.simulation) {
      buf.writeln(
          '  <div class="sim-banner">CHẾ ĐỘ MÔ PHỎNG / DIỄN TẬP — SIMULATION / TRAINING ONLY (KHÔNG PHẢI BÁO ĐỘNG THẬT)</div>');
    }

    buf
      ..writeln('  <div class="header">')
      ..writeln('    <h1>BIÊN BẢN HẬU KIỂM SỰ CỐ &amp; ĐIỂM DANH AN TOÀN (SAFETY ROLL-CALL)</h1>')
      ..writeln('    <div><strong>Tiêu đề cảnh báo:</strong> ${escapeHtml(title)}</div>')
      ..writeln('    <div class="meta-grid">')
      ..writeln('      <div><strong>Mã cảnh báo (Alert ID):</strong> ${escapeHtml(rc.alertId)}</div>')
      ..writeln('      <div><strong>Phiên bản / Trạng thái:</strong> Rev ${rc.revision} · ${escapeHtml(rc.state)}</div>')
      ..writeln('      <div><strong>Mức ưu tiên:</strong> ${escapeHtml(severity)}</div>')
      ..writeln('      <div><strong>Phạm vi tác động:</strong> ${escapeHtml(scope)}</div>')
      ..writeln('      <div><strong>Tòa nhà:</strong> ${escapeHtml(input.buildingId)}</div>')
      ..writeln('      <div><strong>Thời điểm phát:</strong> ${escapeHtml(issuedAt)}</div>')
      ..writeln('      <div><strong>Trực ban xuất báo cáo:</strong> ${escapeHtml(input.operatorUsername.isEmpty ? 'Operator' : input.operatorUsername)}</div>')
      ..writeln('      <div><strong>Máy chủ / Thời điểm xuất:</strong> ${escapeHtml(input.serverHost.isEmpty ? 'LAN TLS' : input.serverHost)} · ${escapeHtml(generatedText)}</div>')
      ..writeln('    </div>')
      ..writeln('  </div>')
      ..writeln('  <div class="kpi-grid">')
      ..writeln('    <div class="kpi"><div class="label">Tổng thiết bị mục tiêu</div><div class="val info">${rc.targeted}</div></div>')
      ..writeln('    <div class="kpi"><div class="label">Máy đã nhận (ACK_RECEIVED)</div><div class="val">${rc.received} <small>(${escapeHtml(_pct(rc.received, rc.targeted))})</small></div></div>')
      ..writeln('    <div class="kpi"><div class="label">Người đã xác nhận (ACK_USER)</div><div class="val ok">${rc.userAcked} <small>(${escapeHtml(_pct(rc.userAcked, rc.targeted))})</small></div></div>')
      ..writeln('    <div class="kpi"><div class="label">Thất bại (FAILED)</div><div class="val ${rc.failed > 0 ? 'crit' : 'ok'}">${rc.failed}</div></div>')
      ..writeln('    <div class="kpi"><div class="label">Chưa xác nhận ACK_USER</div><div class="val ${rc.unconfirmed.isNotEmpty ? 'warn' : 'ok'}">${rc.unconfirmed.length}</div></div>')
      ..writeln('  </div>')
      ..writeln('  <h2>1. Kết quả Điểm danh An toàn (Safety Roll-Call)</h2>');

    if (rc.unconfirmed.isEmpty) {
      buf.writeln(
          '  <p class="ok"><strong>✓ 100% thiết bị mục tiêu đã xác nhận đã đọc (ACK_USER) — không còn thiết bị tồn đọng.</strong></p>');
    } else {
      buf
        ..writeln('  <p class="warn"><strong>Danh sách thiết bị chưa xác nhận ACK_USER (${rc.unconfirmed.length}):</strong></p>')
        ..writeln('  <table>')
        ..writeln('    <thead><tr><th>#</th><th>Mã thiết bị</th><th>Tầng</th><th>Phòng / Zone</th><th>Trạng thái phân phối</th><th>Số lần thử</th></tr></thead>')
        ..writeln('    <tbody>');
      for (var i = 0; i < rc.unconfirmed.length; i++) {
        final u = rc.unconfirmed[i];
        final code = (u['deviceCode'] ?? '').toString();
        final floor = (u['floorNumber'] ?? '').toString();
        final zoneCode = (u['zoneCode'] ?? '').toString();
        final zoneLabel = (u['zoneLabel'] ?? '').toString();
        final zoneDisplay = zoneLabel.isNotEmpty && zoneLabel != zoneCode
            ? '$zoneCode ($zoneLabel)'
            : zoneCode;
        final state = (u['state'] ?? '').toString();
        final attempts = (u['attempts'] ?? 0).toString();
        buf.writeln(
            '      <tr><td>${i + 1}</td><td><strong>${escapeHtml(code)}</strong></td><td>Tầng ${escapeHtml(floor)}</td><td>${escapeHtml(zoneDisplay)}</td><td>${escapeHtml(state)}</td><td>${escapeHtml(attempts)}</td></tr>');
      }
      buf
        ..writeln('    </tbody>')
        ..writeln('  </table>');
    }

    // Section 2: Related SOS Reports (including KY-026 / MQ-2 sensor reports)
    buf.writeln('  <h2>2. Báo khẩn Sinh mạng &amp; Cảm biến liên quan (SOS Reports — ${input.sosReports.length})</h2>');
    if (input.sosReports.isEmpty) {
      buf.writeln('  <p style="color:#475569">Không có tín hiệu SOS / cảm biến nào được ghi nhận.</p>');
    } else {
      buf
        ..writeln('  <table>')
        ..writeln('    <thead><tr><th>Mã báo cáo</th><th>Nguồn / Phân loại</th><th>Trạng thái</th><th>Thiết bị &amp; Khu vực</th><th>Nội dung &amp; Phản hồi trực ban</th><th>Thời điểm</th></tr></thead>')
        ..writeln('    <tbody>');
      for (final r in input.sosReports) {
        final badgeClass = r.isSensorFire
            ? 'b-fire'
            : (r.isSensorGas ? 'b-gas' : 'b-sos');
        final badgeText = r.sensorBadgeLabel ?? 'SOS · ${r.category}';
        final noteHtml = StringBuffer(escapeHtml(r.note));
        if (r.operatorNote != null && r.operatorNote!.trim().isNotEmpty) {
          noteHtml.write(
              '<br><small><strong>Xử lý (${escapeHtml(r.updatedBy ?? 'Operator')}):</strong> ${escapeHtml(r.operatorNote)}</small>');
        }
        buf.writeln(
            '      <tr><td>${escapeHtml(r.reportId)}</td><td><span class="badge $badgeClass">${escapeHtml(badgeText)}</span></td><td>${escapeHtml(r.status.labelVi)}</td><td><strong>${escapeHtml(r.deviceCode)}</strong><br>Tầng ${r.affectedFloor} · ${escapeHtml(r.affectedZone)}</td><td>$noteHtml</td><td>${escapeHtml(_fmtIso(r.at))}</td></tr>');
      }
      buf
        ..writeln('    </tbody>')
        ..writeln('  </table>');
    }

    // Section 3: Related Facility Reports
    buf.writeln('  <h2>3. Báo cáo Sự cố Vận hành liên quan (Facility Reports — ${input.facilityReports.length})</h2>');
    if (input.facilityReports.isEmpty) {
      buf.writeln('  <p style="color:#475569">Không có báo cáo sự cố vận hành nào được ghi nhận.</p>');
    } else {
      buf
        ..writeln('  <table>')
        ..writeln('    <thead><tr><th>Mã báo cáo</th><th>Danh mục</th><th>Trạng thái</th><th>Khu vực &amp; Tài sản</th><th>Mô tả &amp; Xử lý</th><th>Thời điểm</th></tr></thead>')
        ..writeln('    <tbody>');
      for (final r in input.facilityReports) {
        final assetPart = r.affectedAsset.trim().isNotEmpty
            ? ' · ${escapeHtml(r.affectedAsset)}'
            : '';
        final noteHtml = StringBuffer(escapeHtml(r.note));
        if (r.operatorNote != null && r.operatorNote!.trim().isNotEmpty) {
          noteHtml.write(
              '<br><small><strong>Xử lý (${escapeHtml(r.updatedBy ?? 'Operator')}):</strong> ${escapeHtml(r.operatorNote)}</small>');
        }
        buf.writeln(
            '      <tr><td>${escapeHtml(r.reportId)}</td><td><span class="badge b-fac">${escapeHtml(r.category)}</span></td><td>${escapeHtml(r.status.labelVi)}</td><td>Tầng ${r.affectedFloor} · ${escapeHtml(r.affectedZone)}$assetPart<br><small>Gửi từ: ${escapeHtml(r.deviceCode)}</small></td><td>$noteHtml</td><td>${escapeHtml(_fmtIso(r.at))}</td></tr>');
      }
      buf
        ..writeln('    </tbody>')
        ..writeln('  </table>');
    }

    // Section 4: SHA-256 Audit Hash-Chain Seal
    buf.writeln('  <div class="seal">');
    if (auditHash.isNotEmpty) {
      buf
        ..writeln('    <strong>🔒 CON DẤU TOÀN VẸN CHUỖI AUDIT SHA-256 (TAMPER-EVIDENT SEAL)</strong>')
        ..writeln('    <div>Chuỗi nhật ký kiểm toán được neo bằng hàm băm SHA-256 nối tiếp (Head Hash):</div>')
        ..writeln('    <code>${escapeHtml(auditHash)}</code>');
    } else {
      buf
        ..writeln('    <strong>🔒 CON DẤU TOÀN VẸN CHUỖI AUDIT SHA-256</strong>')
        ..writeln('    <div>Biên bản được xuất từ phiên điều hành EBSP/2.0 TLS. Đối chiếu độc lập toàn chuỗi trên máy chủ bằng lệnh <code>./run verify-audit --json</code>.</div>');
    }
    buf
      ..writeln('  </div>')
      ..writeln('  <div class="footer">')
      ..writeln('    <span>AEGIS-EBS Enterprise Emergency Broadcast System · EBSP/2.0 TLS 1.3</span>')
      ..writeln('    <span>Xuất lúc ${escapeHtml(generatedText)}</span>')
      ..writeln('  </div>')
      ..writeln('</div>')
      ..writeln('</body>')
      ..writeln('</html>');

    return buf.toString();
  }

  /// Builds a UTF-8 BOM CSV report compatible with Microsoft Excel (Vietnamese diacritics safe).
  static String buildCsvReport(PostIncidentReportInput input) {
    final rc = input.rollCall;
    final generated = (input.generatedAt ?? DateTime.now()).toLocal();
    final generatedIso = generated.toIso8601String();
    final buf = StringBuffer(utf8Bom);

    buf.writeln(_csvRow(['Section', 'Field', 'Value']));
    buf.writeln(_csvRow(['SUMMARY', 'AlertId', rc.alertId]));
    buf.writeln(_csvRow(['SUMMARY', 'Revision', rc.revision]));
    buf.writeln(_csvRow(['SUMMARY', 'State', rc.state]));
    buf.writeln(_csvRow(['SUMMARY', 'Severity', _effectiveSeverity(input)]));
    buf.writeln(_csvRow(['SUMMARY', 'Title', _effectiveTitle(input)]));
    buf.writeln(_csvRow(['SUMMARY', 'Scope', _formatScope(input)]));
    buf.writeln(_csvRow(['SUMMARY', 'BuildingId', input.buildingId]));
    buf.writeln(_csvRow(['SUMMARY', 'Simulation', input.simulation]));
    buf.writeln(_csvRow(['SUMMARY', 'Operator', input.operatorUsername]));
    buf.writeln(_csvRow(['SUMMARY', 'ServerHost', input.serverHost]));
    buf.writeln(_csvRow(['SUMMARY', 'GeneratedAt', generatedIso]));
    buf.writeln(_csvRow(['SUMMARY', 'Targeted', rc.targeted]));
    buf.writeln(_csvRow(['SUMMARY', 'AckReceived', rc.received]));
    buf.writeln(_csvRow(['SUMMARY', 'AckUser', rc.userAcked]));
    buf.writeln(_csvRow(['SUMMARY', 'Failed', rc.failed]));
    buf.writeln(_csvRow(['SUMMARY', 'UnconfirmedCount', rc.unconfirmed.length]));
    buf.writeln(_csvRow(['SUMMARY', 'AuditHeadHash', (input.auditHeadHash ?? '').trim()]));
    buf.writeln();

    buf.writeln(_csvRow([
      'ROLLCALL_UNCONFIRMED',
      'DeviceCode',
      'FloorNumber',
      'ZoneCode',
      'ZoneLabel',
      'DeliveryState',
      'Attempts',
    ]));
    for (final u in rc.unconfirmed) {
      buf.writeln(_csvRow([
        'UNCONFIRMED',
        u['deviceCode'] ?? '',
        u['floorNumber'] ?? '',
        u['zoneCode'] ?? '',
        u['zoneLabel'] ?? '',
        u['state'] ?? '',
        u['attempts'] ?? 0,
      ]));
    }
    buf.writeln();

    buf.writeln(_csvRow([
      'SOS_REPORTS',
      'ReportId',
      'Category',
      'SensorBadge',
      'Status',
      'DeviceCode',
      'AffectedFloor',
      'AffectedZone',
      'Note',
      'OperatorNote',
      'At',
    ]));
    for (final r in input.sosReports) {
      buf.writeln(_csvRow([
        'SOS',
        r.reportId,
        r.category,
        r.sensorBadgeLabel ?? '',
        r.status.wire,
        r.deviceCode,
        r.affectedFloor,
        r.affectedZone,
        r.note,
        r.operatorNote ?? '',
        r.at,
      ]));
    }
    buf.writeln();

    buf.writeln(_csvRow([
      'FACILITY_REPORTS',
      'ReportId',
      'Category',
      'Status',
      'DeviceCode',
      'AffectedFloor',
      'AffectedZone',
      'AffectedAsset',
      'Note',
      'OperatorNote',
      'At',
    ]));
    for (final r in input.facilityReports) {
      buf.writeln(_csvRow([
        'FACILITY',
        r.reportId,
        r.category,
        r.status.wire,
        r.deviceCode,
        r.affectedFloor,
        r.affectedZone,
        r.affectedAsset,
        r.note,
        r.operatorNote ?? '',
        r.at,
      ]));
    }

    return buf.toString();
  }

  /// Builds a filesystem-safe filename for exported reports.
  static String suggestedFileName(String alertId, String ext, {DateTime? now}) {
    final safeId = alertId.replaceAll(RegExp(r'[^A-Za-z0-9_-]'), '_');
    final shortId = safeId.isEmpty
        ? 'incident'
        : safeId.substring(0, safeId.length.clamp(0, 16));
    final stamp = DateFormat('yyyyMMdd-HHmmss').format((now ?? DateTime.now()).toLocal());
    return 'aegis-post-incident-$shortId-$stamp.$ext';
  }

  /// Resolves a writable report directory: Documents/AEGIS-EBS-Reports -> Desktop -> Temp.
  static Future<Directory> resolveReportDirectory({Directory? override}) async {
    if (override != null) {
      await override.create(recursive: true);
      return override;
    }
    try {
      final docs = await getApplicationDocumentsDirectory();
      final out = Directory(p.join(docs.path, 'AEGIS-EBS-Reports'));
      await out.create(recursive: true);
      return out;
    } catch (_) {
      final home = Platform.environment['HOME'] ?? Platform.environment['USERPROFILE'] ?? '';
      if (home.isNotEmpty) {
        final desktop = Directory(p.join(home, 'Desktop'));
        if (await desktop.exists()) {
          final out = Directory(p.join(desktop.path, 'AEGIS-EBS-Reports'));
          try {
            await out.create(recursive: true);
            return out;
          } catch (_) {}
        }
      }
      final tmp = Directory(p.join(Directory.systemTemp.path, 'AEGIS-EBS-Reports'));
      await tmp.create(recursive: true);
      return tmp;
    }
  }

  static Future<File> saveHtmlReport(
    PostIncidentReportInput input, {
    Directory? targetDirectory,
  }) async {
    final dir = await resolveReportDirectory(override: targetDirectory);
    final file = File(p.join(dir.path, suggestedFileName(input.rollCall.alertId, 'html', now: input.generatedAt)));
    final html = buildHtmlReport(input);
    await file.writeAsBytes(utf8.encode(html), flush: true);
    return file;
  }

  static Future<File> saveCsvReport(
    PostIncidentReportInput input, {
    Directory? targetDirectory,
  }) async {
    final dir = await resolveReportDirectory(override: targetDirectory);
    final file = File(p.join(dir.path, suggestedFileName(input.rollCall.alertId, 'csv', now: input.generatedAt)));
    final csv = buildCsvReport(input);
    await file.writeAsBytes(utf8.encode(csv), flush: true);
    return file;
  }

  /// Opens the saved report file using the native OS launcher (macOS `open`, Windows `explorer.exe`, Linux `xdg-open`).
  static Future<bool> openFile(File file) async {
    try {
      if (Platform.isMacOS) {
        final res = await Process.run('open', [file.path]);
        return res.exitCode == 0;
      }
      if (Platform.isWindows) {
        final res = await Process.run('explorer.exe', [file.path]);
        return res.exitCode == 0;
      }
      if (Platform.isLinux) {
        final res = await Process.run('xdg-open', [file.path]);
        return res.exitCode == 0;
      }
    } catch (_) {}
    return false;
  }
}
