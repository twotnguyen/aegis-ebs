import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:intl/intl.dart';

import '../../core/models/offsite_models.dart';
import '../../core/services/operator_engine.dart';
import '../../core/services/post_incident_exporter.dart';
import '../theme/aegis_theme.dart';

/// Semantic grouping for visual color-coding and 1-click filtering in the Audit Log tab.
enum AuditCategory {
  securityBlock,
  alertFlow,
  ackSafety,
  adminOps,
  authSession,
}

/// Resolved presentation metadata (color, Vietnamese outcome badge, severity/incidentType,
/// and human-readable note) for a single `audit_events` row.
class AuditRowMeta {
  const AuditRowMeta({
    required this.category,
    required this.accentColor,
    required this.highlightRow,
    required this.outcomeLabel,
    required this.noteVi,
    required this.icon,
    required this.severity,
    required this.incidentType,
  });

  final AuditCategory category;
  final Color accentColor;
  final bool highlightRow;
  final String outcomeLabel;
  final String noteVi;
  final IconData icon;
  final String severity; // CRITICAL | EMERGENCY | WARNING | INFO
  final String incidentType; // FIRE | GAS_LEAK | EVAC_SOS | SECURITY | INFRASTRUCTURE | ALL_CLEAR | OFFSITE | ADMIN_SECURITY

  static const Color _violet = Color(0xFF7C3AED);

  static String inferSeverity(Map<String, dynamic> row) {
    final raw = (row['severity'] ?? '').toString().trim().toUpperCase();
    if (const {'CRITICAL', 'EMERGENCY', 'WARNING', 'INFO'}.contains(raw)) {
      return raw;
    }
    final action = (row['action'] ?? '').toString().trim().toUpperCase();
    final outcome = (row['outcome'] ?? '').toString().trim().toUpperCase();
    final detail = (row['detail'] ?? '').toString().toUpperCase();
    if (detail.contains('CRITICAL') ||
        detail.contains('SENSOR_FIRE') ||
        action == 'MANUAL_EVAC_BROADCAST' ||
        action == 'DELIVERY_FAILED' ||
        action == 'DB_RESET' ||
        outcome == 'FORBIDDEN' ||
        outcome == 'DENIED') {
      return 'CRITICAL';
    }
    if (detail.contains('EMERGENCY') ||
        detail.contains('SENSOR_GAS') ||
        (action == 'DEVICE_SOS' && !detail.contains('FACILITY'))) {
      return 'EMERGENCY';
    }
    if (detail.contains('WARNING') ||
        detail.contains('FACILITY') ||
        action == 'RETRY' ||
        action == 'SENSOR_AUTO_ARMED' ||
        outcome == 'FAILED' ||
        outcome == 'PARTIAL' ||
        outcome == 'TIMEOUT' ||
        outcome == 'CONFLICT') {
      return 'WARNING';
    }
    return 'INFO';
  }

  static String inferIncidentType(Map<String, dynamic> row) {
    final raw = (row['incidentType'] ?? '').toString().trim().toUpperCase();
    if (const {
      'FIRE',
      'GAS_LEAK',
      'EVAC_SOS',
      'SECURITY',
      'INFRASTRUCTURE',
      'ALL_CLEAR',
      'OFFSITE',
      'ADMIN_SECURITY',
    }.contains(raw)) {
      return raw;
    }
    final action = (row['action'] ?? '').toString().trim().toUpperCase();
    final detail = (row['detail'] ?? '').toString().toUpperCase();
    if (action == 'OFFSITE_DISPATCH' || action == 'OFFSITE_CONFIG_UPDATED') return 'OFFSITE';
    if (detail.contains('SENSOR_FIRE') || detail.contains('FIRE')) return 'FIRE';
    if (detail.contains('SENSOR_GAS') || detail.contains('GAS_LEAK')) return 'GAS_LEAK';
    if (detail.contains('ALL_CLEAR') || action == 'CANCEL' || action == 'ACK_CANCEL') {
      return 'ALL_CLEAR';
    }
    if (action == 'MANUAL_EVAC_BROADCAST' ||
        detail.contains('EMERGENCY_EVAC') ||
        (action == 'DEVICE_SOS' && !detail.contains('FACILITY'))) {
      return 'EVAC_SOS';
    }
    if (detail.contains('SECURITY')) return 'SECURITY';
    if (detail.contains('POWER_OUTAGE') ||
        detail.contains('WATER_LEAK') ||
        detail.contains('NET_OUTAGE') ||
        detail.contains('HARDWARE') ||
        detail.contains('HVAC') ||
        detail.contains('FACILITY') ||
        action == 'REPORT_STATUS_UPDATE') {
      return 'INFRASTRUCTURE';
    }
    return 'ADMIN_SECURITY';
  }

  static String incidentTypeLabelVi(String code) => switch (code.toUpperCase()) {
        'FIRE' => 'Cháy / Lửa',
        'GAS_LEAK' => 'Khí gas',
        'EVAC_SOS' => 'Sơ tán / SOS',
        'SECURITY' => 'An ninh',
        'INFRASTRUCTURE' => 'Hạ tầng',
        'ALL_CLEAR' => 'Báo an toàn',
        'OFFSITE' => 'Ngoài LAN',
        'ADMIN_SECURITY' => 'Quản trị / Bảo mật',
        _ => code,
      };

  static Color severityColor(String severity) => switch (severity.toUpperCase()) {
        'CRITICAL' => AegisColors.critical,
        'EMERGENCY' => AegisColors.emergency,
        'WARNING' => AegisColors.warning,
        _ => AegisColors.info,
      };

  static AuditRowMeta fromRow(Map<String, dynamic> row) {
    final action = (row['action'] ?? '').toString().trim().toUpperCase();
    final outcome = (row['outcome'] ?? '').toString().trim().toUpperCase();
    final actor = (row['actor'] ?? row['actorId'] ?? 'Hệ thống').toString().trim();
    final scope = (row['scope'] ?? '—').toString().trim();
    final detail = (row['detail'] ?? '').toString().trim();
    final severity = inferSeverity(row);
    final incidentType = inferIncidentType(row);

    final isFailureOutcome = outcome == 'FORBIDDEN' ||
        outcome == 'DENIED' ||
        outcome == 'FAILED' ||
        outcome == 'TIMEOUT' ||
        outcome == 'CONFLICT' ||
        outcome == 'ERROR';

    final outcomeLabel = switch (outcome) {
      'OK' => 'THÀNH CÔNG',
      'PARTIAL' => 'MỘT PHẦN',
      'FORBIDDEN' => 'BỊ CHẶN RBAC',
      'DENIED' => 'TỪ CHỐI',
      'FAILED' => 'THẤT BẠI',
      'TIMEOUT' => 'QUÁ HẠN',
      'DUPLICATE' => 'TRÙNG LẶP',
      'EXPIRED' => 'HẾT HẠN',
      'SENT' => 'GỬI LẠI',
      'CANCELLED' => 'ĐÃ HỦY',
      'SUPPRESSED' => 'ĐÃ CHẶN TRÙNG',
      'CONFLICT' => 'XUNG ĐỘT',
      _ => outcome.isEmpty ? 'KHÁC' : outcome,
    };

    if (isFailureOutcome ||
        action == 'DELIVERY_FAILED' ||
        action == 'AUTH_OPERATOR_FAILURE' ||
        action == 'AUTH_DEVICE_FAILURE' ||
        action == 'AUTH_OPERATOR_REJECTED' ||
        action == 'AUTH_DEVICE_REJECTED' ||
        action == 'PUBLISH_CONFLICT') {
      final note = _failureNote(action, outcome, actor, scope, detail);
      return AuditRowMeta(
        category: AuditCategory.securityBlock,
        accentColor: AegisColors.critical,
        highlightRow: true,
        outcomeLabel: outcomeLabel,
        noteVi: note,
        icon: outcome == 'FORBIDDEN'
            ? Icons.gpp_bad_outlined
            : (action == 'DELIVERY_FAILED' ? Icons.wifi_off_rounded : Icons.error_outline_rounded),
        severity: severity,
        incidentType: incidentType,
      );
    }

    if (action == 'PUBLISH' ||
        action == 'ALERT_PUBLISH' ||
        action == 'MANUAL_EVAC_BROADCAST' ||
        action == 'SENSOR_AUTO_ESCALATED' ||
        action == 'UPDATE' ||
        action == 'CANCEL' ||
        action == 'DEVICE_SOS' ||
        action == 'RETRY' ||
        action == 'ALERT_EXPIRED' ||
        action == 'SUPERSEDED' ||
        action == 'DEDUP_SUPPRESS' ||
        action == 'PUBLISH_DUPLICATE' ||
        action == 'OFFSITE_DISPATCH') {
      final color = action == 'OFFSITE_DISPATCH'
          ? AegisColors.remoteRelay
          : ((action == 'PUBLISH' ||
                  action == 'ALERT_PUBLISH' ||
                  action == 'MANUAL_EVAC_BROADCAST' ||
                  action == 'SENSOR_AUTO_ESCALATED' ||
                  action == 'DEVICE_SOS')
              ? AegisColors.emergency
              : AegisColors.warning);
      final note = _alertNote(action, actor, scope, detail);
      return AuditRowMeta(
        category: AuditCategory.alertFlow,
        accentColor: color,
        highlightRow: action == 'PUBLISH' ||
            action == 'ALERT_PUBLISH' ||
            action == 'MANUAL_EVAC_BROADCAST' ||
            action == 'SENSOR_AUTO_ESCALATED' ||
            action == 'DEVICE_SOS' ||
            action == 'RETRY' ||
            action == 'OFFSITE_DISPATCH',
        outcomeLabel: outcomeLabel,
        noteVi: note,
        icon: action == 'OFFSITE_DISPATCH'
            ? Icons.cloud_sync_outlined
            : (action == 'RETRY'
                ? Icons.replay_rounded
                : ((action == 'DEVICE_SOS' || action == 'MANUAL_EVAC_BROADCAST')
                    ? Icons.sos_rounded
                    : Icons.campaign_outlined)),
        severity: severity,
        incidentType: incidentType,
      );
    }

    if (action.startsWith('ACK_') ||
        action == 'ALERT_FULLY_ACKED' ||
        action == 'SYNC') {
      final note = _ackNote(action, outcome, actor, scope);
      return AuditRowMeta(
        category: AuditCategory.ackSafety,
        accentColor: AegisColors.ok,
        highlightRow: action == 'ALERT_FULLY_ACKED',
        outcomeLabel: outcomeLabel,
        noteVi: note,
        icon: action == 'SYNC' ? Icons.sync_rounded : Icons.check_circle_outline_rounded,
        severity: severity,
        incidentType: incidentType,
      );
    }

    if (action.startsWith('USER_') ||
        action.startsWith('DEVICE_') ||
        action.startsWith('OPERATOR_GRANT_') ||
        action == 'DB_RESET' ||
        action == 'SENSOR_POLICY_UPDATE' ||
        action == 'SYSTEM_MODE_UPDATE' ||
        action == 'REPORT_STATUS_UPDATE' ||
        action == 'OFFSITE_CONFIG_UPDATED' ||
        action.startsWith('INCIDENT_')) {
      final note = _adminNote(action, actor, scope, detail);
      return AuditRowMeta(
        category: AuditCategory.adminOps,
        accentColor: action == 'OFFSITE_CONFIG_UPDATED' ? AegisColors.remoteRelay : AegisColors.info,
        highlightRow: action == 'DB_RESET' ||
            action == 'SYSTEM_MODE_UPDATE' ||
            action == 'OFFSITE_CONFIG_UPDATED',
        outcomeLabel: outcomeLabel,
        noteVi: note,
        icon: action == 'OFFSITE_CONFIG_UPDATED'
            ? Icons.cloud_done_outlined
            : (action == 'DB_RESET'
                ? Icons.restart_alt_rounded
                : (action == 'DEVICE_HW_TEST'
                    ? Icons.memory_rounded
                    : Icons.admin_panel_settings_outlined)),
        severity: severity,
        incidentType: incidentType,
      );
    }

    final note = _authNote(action, actor, scope, detail);
    return AuditRowMeta(
      category: AuditCategory.authSession,
      accentColor: _violet,
      highlightRow: action == 'HA_PROMOTED',
      outcomeLabel: outcomeLabel,
      noteVi: note,
      icon: action == 'LOGOUT' ? Icons.logout_rounded : Icons.vpn_key_outlined,
      severity: severity,
      incidentType: incidentType,
    );
  }

  static String _failureNote(
    String action,
    String outcome,
    String actor,
    String scope,
    String detail,
  ) {
    final suffix = detail.isNotEmpty ? ' ($detail)' : '';
    if (outcome == 'FORBIDDEN') {
      return 'Bị chặn phân quyền RBAC: "$actor" không đủ quyền thực hiện $action tại phạm vi $scope.$suffix';
    }
    if (action == 'DELIVERY_FAILED') {
      return 'Gửi cảnh báo thất bại sau khi hết số lần tự động gửi lại (Retry 3s→6s→12s).$suffix';
    }
    if (action == 'OFFSITE_DISPATCH') {
      return 'Gửi thông báo ngoài LAN gặp lỗi [$outcome] tại phạm vi $scope.$suffix';
    }
    if (action == 'AUTH_OPERATOR_FAILURE' || action == 'AUTH_OPERATOR_REJECTED') {
      return 'Từ chối đăng nhập tài khoản điều hành "$scope" (sai mật khẩu, bị khóa hoặc quá giới hạn).$suffix';
    }
    if (action == 'AUTH_DEVICE_FAILURE' || action == 'AUTH_DEVICE_REJECTED') {
      return 'Từ chối kết nối thiết bị "$scope" (sai mã bí mật hoặc thiết bị đã bị vô hiệu hóa).$suffix';
    }
    if (action == 'DEVICE_HW_TEST' && outcome == 'TIMEOUT') {
      return 'Lệnh kiểm tra phần cứng ESP32 "$scope" hết thời gian chờ phản hồi.$suffix';
    }
    if (action == 'PUBLISH_CONFLICT') {
      return 'Phát cảnh báo xung đột mã yêu cầu (idempotency conflict) từ "$actor".$suffix';
    }
    return 'Hành động $action gặp lỗi [$outcome] bởi "$actor" tại $scope.$suffix';
  }

  static String _alertNote(String action, String actor, String scope, String detail) {
    final suffix = detail.isNotEmpty ? ' — $detail' : '';
    return switch (action) {
      'PUBLISH' || 'ALERT_PUBLISH' =>
        'Phát cảnh báo khẩn cấp mới tới phạm vi $scope bởi "$actor"$suffix.',
      'MANUAL_EVAC_BROADCAST' =>
        'Nút SOS giữ 3 giây từ "$actor" kích hoạt sơ tán khẩn cấp toàn tòa nhà$suffix.',
      'SENSOR_AUTO_ESCALATED' =>
        'Cảm biến tự động kích hoạt phát cảnh báo khẩn cấp$suffix.',
      'OFFSITE_DISPATCH' =>
        'Gửi thông báo ngoài LAN (Relay E2EE / Telegram / Email / Webhook) tại $scope$suffix.',
      'UPDATE' => 'Cập nhật nội dung cảnh báo (Rev+1) tại $scope bởi "$actor"$suffix.',
      'CANCEL' => 'Hủy / thu hồi cảnh báo (tombstone) tại $scope bởi "$actor"$suffix.',
      'DEVICE_SOS' => 'Thiết bị "$actor" gửi báo khẩn SOS / cảm biến tại $scope$suffix.',
      'RETRY' => 'Máy chủ tự động gửi lại cảnh báo (Retry Backoff) do chưa có ACK$suffix.',
      'ALERT_EXPIRED' => 'Cảnh báo tự động hết hiệu lực theo TTL (Auto-Expiry).',
      'SUPERSEDED' => 'Bản tin cũ bị thay thế bởi phiên bản cập nhật (Revision) mới hơn.',
      'DEDUP_SUPPRESS' => 'Bỏ qua gửi trùng bản tin cùng Revision tới thiết bị đã nhận.',
      'PUBLISH_DUPLICATE' => 'Nhận yêu cầu phát trùng requestId (chống gửi lặp idempotent).',
      _ => 'Sự kiện luồng cảnh báo $action tại $scope$suffix.',
    };
  }

  static String _ackNote(String action, String outcome, String actor, String scope) {
    final dup = outcome == 'DUPLICATE' ? ' (gói xác nhận lặp đã được ghi nhận trước đó)' : '';
    return switch (action) {
      'ACK_USER' => 'Người dùng / trạm "$actor" đã bấm xác nhận đã đọc cảnh báo an toàn$dup.',
      'ACK_RECEIVED' => 'Thiết bị "$actor" đã nhận gói tin qua TLS và lưu bền vững cục bộ$dup.',
      'ACK_CANCEL' => 'Thiết bị "$actor" xác nhận đã dọn cảnh báo bị hủy / All-Clear$dup.',
      'ALERT_FULLY_ACKED' => 'Toàn bộ thiết bị mục tiêu đã hoàn tất xác nhận (100% ACK_USER).',
      'SYNC' => 'Thiết bị "$actor" đồng bộ lại cảnh báo & trạng thái sau khi kết nối lại.',
      _ => 'Xác nhận $action từ "$actor" ($scope)$dup.',
    };
  }

  static String _adminNote(String action, String actor, String scope, String detail) {
    final suffix = detail.isNotEmpty ? ' — $detail' : '';
    return switch (action) {
      'DB_RESET' => 'Quản trị "$actor" xóa sạch DB và niêm phong lại mốc SHA-256 gốc (seq #1)$suffix.',
      'OFFSITE_CONFIG_UPDATED' =>
        'Quản trị "$actor" cập nhật cấu hình Thông báo ngoài LAN (Relay / Telegram / Email / Webhook)$suffix.',
      'USER_CREATED' => 'Tạo tài khoản mới bởi "$actor"$suffix.',
      'USER_ROLE_UPDATED' => 'Cập nhật vai trò / phân quyền tài khoản bởi "$actor"$suffix.',
      'USER_PASSWORD_RESET' => 'Đặt lại mật khẩu tài khoản (Argon2id) bởi "$actor"$suffix.',
      'USER_STATUS_UPDATED' => 'Bật/khóa trạng thái hoạt động tài khoản bởi "$actor"$suffix.',
      'DEVICE_ENROLLED' => 'Đăng ký thiết bị mới vào SQLite bởi "$actor"$suffix.',
      'DEVICE_SECRET_ROTATED' => 'Xoay khóa bí mật thiết bị (ngắt phiên cũ ngay) bởi "$actor"$suffix.',
      'DEVICE_STATUS_UPDATED' => 'Bật/khóa thiết bị (thu hồi kết nối tức thì) bởi "$actor"$suffix.',
      'DEVICE_HW_TEST' => 'Chạy kiểm tra linh kiện phần cứng ESP32 "$scope" bởi "$actor"$suffix.',
      'OPERATOR_GRANT_APPROVED' => 'Cấp quyền phát cảnh báo theo phạm vi cho điều hành bởi "$actor"$suffix.',
      'OPERATOR_GRANT_REVOKED' => 'Thu hồi quyền phát cảnh báo (đóng TLS nếu đang online) bởi "$actor"$suffix.',
      'SENSOR_POLICY_UPDATE' => 'Cập nhật chính sách tự phát cảm biến KY-026 & MQ-2 bởi "$actor"$suffix.',
      'SYSTEM_MODE_UPDATE' => 'Chuyển chế độ vận hành hệ thống (DRILL / LIVE) bởi "$actor"$suffix.',
      'REPORT_STATUS_UPDATE' => 'Cập nhật tiến độ xử lý báo cáo hiện trường bởi "$actor"$suffix.',
      'INCIDENT_CREATE' => 'Khởi tạo hồ sơ sự cố mới bởi "$actor"$suffix.',
      'INCIDENT_TRANSITION' => 'Chuyển trạng thái hồ sơ sự cố bởi "$actor"$suffix.',
      _ => 'Thao tác quản trị $action bởi "$actor" tại $scope$suffix.',
    };
  }

  static String _authNote(String action, String actor, String scope, String detail) {
    final suffix = detail.isNotEmpty ? ' — $detail' : '';
    return switch (action) {
      'AUTH_OPERATOR_SUCCESS' => 'Tài khoản "$actor" ($scope) đăng nhập thành công qua TLS :9443.',
      'AUTH_DEVICE_SUCCESS' => 'Thiết bị "$actor" (khu $scope) xác thực và trực tuyến qua TLS :9443.',
      'LOGOUT' => '"$actor" đăng xuất chủ động và đóng kết nối TLS an toàn.',
      'RECOVERY' => 'Máy chủ khôi phục hàng đợi gửi chưa hoàn tất sau khi khởi động lại$suffix.',
      'HA_PROMOTED' => 'Nút Standby tiếp quản quyền Primary HA thành công$suffix.',
      _ => 'Sự kiện hệ thống $action bởi "$actor" tại $scope$suffix.',
    };
  }
}

/// Dedicated full-screen Audit Log & SHA-256 Hash-Chain Inspector tab.
/// Supports unified server-side SQL filtering (time presets + custom date range,
/// incidentType, severity, outcome, action, floorNumber, debounced search),
/// clickable DB severityCounts chips, CSV export with severity & incident_type,
/// and live SHA-256 chain verification.
class AuditLogTab extends StatefulWidget {
  const AuditLogTab({
    super.key,
    required this.engine,
    required this.viewportWidth,
  });

  final OperatorEngine engine;
  final double viewportWidth;

  /// Builds CSV export text including `severity` and `incident_type`, with formula-injection neutralization.
  static String buildAuditCsv(List<Map<String, dynamic>> rows) {
    final buf = StringBuffer(
      'seq_no,occurred_at,severity,incident_type,outcome,action,actor,scope,note_vi,sha256_hash,prev_hash\n',
    );
    String esc(Object? s) => PostIncidentExporter.escapeCsvCell(s);
    for (final r in rows) {
      final meta = AuditRowMeta.fromRow(r);
      buf.writeln([
        esc(r['seqNo']),
        esc((r['occurredAt'] ?? '').toString()),
        esc(meta.severity),
        esc(meta.incidentType),
        esc((r['outcome'] ?? '').toString()),
        esc((r['action'] ?? '').toString()),
        esc((r['actor'] ?? '').toString()),
        esc((r['scope'] ?? '').toString()),
        esc(meta.noteVi),
        esc((r['hash'] ?? r['entryHash'] ?? '').toString()),
        esc((r['prevHash'] ?? '').toString()),
      ].join(','));
    }
    return buf.toString();
  }

  @override
  State<AuditLogTab> createState() => _AuditLogTabState();
}

class _AuditLogTabState extends State<AuditLogTab> {
  final _searchCtrl = TextEditingController();
  Timer? _searchDebounce;

  LogTimePreset _timePreset = LogTimePreset.all;
  DateTimeRange? _customRange;
  String _incidentTypeFilter = 'ALL';
  String _severityFilter = 'ALL';
  String _outcomeFilter = 'ALL';
  String _actionFilter = 'ALL';
  int _floorFilter = 0; // 0 = ALL, 1..10 = Floor
  AuditCategory? _selectedCategory;
  int _targetLimit = 1000;
  bool _hideDuplicates = true;
  final Set<String> _expandedRowIds = {};
  bool _didInitialLoad = false;

  static const List<(String, String)> _incidentTypeItems = [
    ('ALL', 'Tất cả loại sự cố'),
    ('FIRE', 'Cháy / Lửa (FIRE)'),
    ('GAS_LEAK', 'Khí gas (GAS_LEAK)'),
    ('EVAC_SOS', 'Sơ tán / SOS (EVAC_SOS)'),
    ('SECURITY', 'An ninh (SECURITY)'),
    ('INFRASTRUCTURE', 'Hạ tầng (INFRASTRUCTURE)'),
    ('ALL_CLEAR', 'Báo an toàn (ALL_CLEAR)'),
    ('OFFSITE', 'Ngoài LAN (OFFSITE)'),
    ('ADMIN_SECURITY', 'Quản trị & Bảo mật'),
  ];

  static const List<(String, String)> _severityItems = [
    ('ALL', 'Tất cả mức độ'),
    ('CRITICAL', 'CRITICAL (Tối khẩn)'),
    ('EMERGENCY', 'EMERGENCY (Khẩn cấp)'),
    ('WARNING', 'WARNING (Cảnh báo)'),
    ('INFO', 'INFO (Thông tin)'),
  ];

  static const List<(String, String)> _outcomeItems = [
    ('ALL', 'Tất cả kết quả'),
    ('OK', 'OK (Thành công)'),
    ('PARTIAL', 'PARTIAL (Một phần)'),
    ('FAILED', 'FAILED (Thất bại)'),
    ('FORBIDDEN', 'FORBIDDEN (Bị chặn RBAC)'),
    ('DENIED', 'DENIED (Từ chối)'),
    ('TIMEOUT', 'TIMEOUT (Quá hạn)'),
    ('DUPLICATE', 'DUPLICATE (Trùng lặp)'),
    ('CONFLICT', 'CONFLICT (Xung đột)'),
  ];

  static const List<String> _actionItems = [
    'ALL',
    'PUBLISH',
    'ALERT_PUBLISH',
    'MANUAL_EVAC_BROADCAST',
    'SENSOR_AUTO_ESCALATED',
    'UPDATE',
    'CANCEL',
    'ACK_USER',
    'ACK_RECEIVED',
    'RETRY',
    'DELIVERY_FAILED',
    'DEVICE_SOS',
    'REPORT_STATUS_UPDATE',
    'OFFSITE_DISPATCH',
    'OFFSITE_CONFIG_UPDATED',
    'AUTH_OPERATOR_SUCCESS',
    'AUTH_OPERATOR_FAILURE',
    'AUTH_DEVICE_SUCCESS',
    'SENSOR_POLICY_UPDATE',
    'SYSTEM_MODE_UPDATE',
    'USER_CREATED',
    'USER_ROLE_UPDATED',
    'USER_PASSWORD_RESET',
    'DEVICE_ENROLLED',
    'DEVICE_SECRET_ROTATED',
    'DEVICE_HW_TEST',
    'OPERATOR_GRANT_APPROVED',
    'OPERATOR_GRANT_REVOKED',
    'DB_RESET',
    'SYNC',
    'HA_PROMOTED',
  ];

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || _didInitialLoad) return;
      _didInitialLoad = true;
      final eng = widget.engine;
      if (eng.isAdmin && eng.connected) {
        if (eng.audit.isEmpty) {
          _reload();
        }
        if (eng.auditVerification == null) {
          eng.verifyAdminAuditChain();
        }
      }
    });
  }

  @override
  void dispose() {
    _searchDebounce?.cancel();
    _searchCtrl.dispose();
    super.dispose();
  }

  bool get _hasActiveFilters =>
      _timePreset != LogTimePreset.all ||
      _searchCtrl.text.trim().isNotEmpty ||
      _incidentTypeFilter != 'ALL' ||
      _severityFilter != 'ALL' ||
      _outcomeFilter != 'ALL' ||
      _actionFilter != 'ALL' ||
      _floorFilter > 0 ||
      _selectedCategory != null ||
      !_hideDuplicates;

  Future<void> _reload({bool append = false}) async {
    final bounds = computeLogTimePresetBounds(
      _timePreset,
      customStartLocal: _customRange?.start,
      customEndLocal: _customRange?.end,
    );
    await widget.engine.refreshAdminAudit(
      action: _actionFilter,
      outcome: _outcomeFilter,
      query: _searchCtrl.text.trim(),
      fromIso: bounds.fromIso ?? '',
      toIso: bounds.toIso ?? '',
      incidentType: _incidentTypeFilter,
      severity: _severityFilter,
      floorNumber: _floorFilter,
      excludeDuplicates: _hideDuplicates,
      targetCount: _targetLimit,
      append: append,
    );
  }

  void _onSearchChanged(String _) {
    setState(() {});
    _searchDebounce?.cancel();
    _searchDebounce = Timer(const Duration(milliseconds: 320), () {
      if (mounted) _reload();
    });
  }

  Future<void> _pickCustomDateRange() async {
    final now = DateTime.now();
    final picked = await showDateRangePicker(
      context: context,
      firstDate: DateTime(now.year - 3),
      lastDate: DateTime(now.year + 1),
      initialDateRange: _customRange ??
          DateTimeRange(
            start: now.subtract(const Duration(days: 6)),
            end: now,
          ),
      helpText: 'Chọn khoảng thời gian lọc nhật ký',
      confirmText: 'Áp dụng',
      cancelText: 'Hủy',
    );
    if (picked == null || !mounted) return;
    setState(() {
      _customRange = picked;
      _timePreset = LogTimePreset.custom;
    });
    await _reload();
  }

  Future<void> _resetAllFilters() async {
    _searchDebounce?.cancel();
    setState(() {
      _timePreset = LogTimePreset.all;
      _customRange = null;
      _searchCtrl.clear();
      _incidentTypeFilter = 'ALL';
      _severityFilter = 'ALL';
      _outcomeFilter = 'ALL';
      _actionFilter = 'ALL';
      _floorFilter = 0;
      _selectedCategory = null;
      _hideDuplicates = true;
    });
    await _reload();
  }

  Future<void> _verifyChain() async {
    final messenger = ScaffoldMessenger.of(context);
    final v = await widget.engine.verifyAdminAuditChain();
    if (!mounted) return;
    if (v == null) {
      messenger.showSnackBar(
        const SnackBar(content: Text('Không thể xác minh chuỗi Audit SHA-256 lúc này.')),
      );
      return;
    }
    messenger.showSnackBar(
      SnackBar(
        backgroundColor: v.valid ? AegisColors.ok : AegisColors.critical,
        content: Text(
          v.valid
              ? 'Chuỗi Audit SHA-256 HỢP LỆ: ${v.chainedRows}/${v.totalRows} bản ghi niêm phong nguyên vẹn.'
              : 'CẢNH BÁO GIẢ MẠO: Lỗi chuỗi tại seq #${v.firstBrokenSeq} (${v.reason ?? 'hash mismatch'}).',
        ),
      ),
    );
  }

  Future<void> _copyCsv(List<_DecoratedAuditRow> rows) async {
    final csv = AuditLogTab.buildAuditCsv(rows.map((e) => e.row).toList());
    await Clipboard.setData(ClipboardData(text: csv));
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text('Đã sao chép ${rows.length} dòng nhật ký kiểm toán (CSV gồm severity & incident_type).'),
      ),
    );
  }

  String _fmtTime(String? iso) {
    if (iso == null || iso.isEmpty) return '—';
    final dt = DateTime.tryParse(iso)?.toLocal();
    return dt == null ? iso : DateFormat('HH:mm:ss dd/MM').format(dt);
  }

  String _customRangeLabel() {
    final r = _customRange;
    if (r == null) return LogTimePreset.custom.labelVi;
    final f = DateFormat('dd/MM');
    return '${f.format(r.start)} – ${f.format(r.end)}';
  }

  @override
  Widget build(BuildContext context) {
    final eng = widget.engine;
    final p = AegisPalette.of(context);

    if (!eng.isAdmin) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 520),
            child: Card(
              child: Padding(
                padding: const EdgeInsets.all(24),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(Icons.lock_outline_rounded, size: 42, color: p.semanticText(AegisColors.warning)),
                    const SizedBox(height: 12),
                    Text(
                      'Nhật ký kiểm toán & Chuỗi băm SHA-256 yêu cầu SYSTEM_ADMIN',
                      textAlign: TextAlign.center,
                      style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15, color: p.text),
                    ),
                    const SizedBox(height: 8),
                    Text(
                      'Tài khoản hiện tại (${eng.username} · ${eng.role}) không được phép truy vấn '
                      'nhật ký kiểm toán toàn hệ thống (bảo vệ bởi phân quyền RBAC tại máy chủ).',
                      textAlign: TextAlign.center,
                      style: TextStyle(fontSize: 13, color: p.muted, height: 1.45),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      );
    }

    final decoratedAll = eng.audit.map((r) => _DecoratedAuditRow(r, AuditRowMeta.fromRow(r))).toList();
    final counts = <AuditCategory, int>{
      for (final c in AuditCategory.values) c: 0,
    };
    final localSevCounts = <String, int>{
      'CRITICAL': 0,
      'EMERGENCY': 0,
      'WARNING': 0,
      'INFO': 0,
    };
    for (final item in decoratedAll) {
      counts[item.meta.category] = (counts[item.meta.category] ?? 0) + 1;
      localSevCounts[item.meta.severity] = (localSevCounts[item.meta.severity] ?? 0) + 1;
    }

    // Prefer DB-level severityCounts when returned by server; fall back to loaded rows if all zeros while rows exist.
    final serverSev = eng.auditSeverityCounts;
    final hasServerSev = serverSev.values.any((v) => v > 0);
    final effectiveSevCounts = hasServerSev ? serverSev : localSevCounts;

    final visibleRows = _selectedCategory == null
        ? decoratedAll
        : decoratedAll.where((e) => e.meta.category == _selectedCategory).toList();

    return LayoutBuilder(
      builder: (context, constraints) {
        final w = constraints.maxWidth;
        final isMobile = w < 720;
        final isWide = w >= 1160;
        final pad = isMobile ? 12.0 : 18.0;
        final totalDb = eng.auditTotal;
        final headerText = _selectedCategory == null
            ? 'Đang hiển thị ${visibleRows.length} / $totalDb bản ghi trong DB'
            : 'Đang lọc ${visibleRows.length} bản ghi thuộc nhóm màu đã chọn (tổng đã tải ${eng.audit.length} / $totalDb)';

        return Align(
          alignment: Alignment.topCenter,
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 1560),
            child: CustomScrollView(
              slivers: [
                SliverPadding(
                  padding: EdgeInsets.fromLTRB(pad, pad, pad, 10),
                  sliver: SliverToBoxAdapter(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        _buildIntegrityBanner(context, eng, visibleRows, isMobile, isWide),
                        const SizedBox(height: 10),
                        _buildFilterAndLegendCard(
                          context,
                          eng,
                          decoratedAll.length,
                          counts,
                          effectiveSevCounts,
                          w < 920,
                        ),
                        const SizedBox(height: 10),
                        Container(
                          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                          decoration: BoxDecoration(
                            color: p.surfaceHigh,
                            borderRadius: BorderRadius.circular(12),
                            border: Border.all(color: p.border),
                          ),
                          child: Row(
                            children: [
                              Icon(Icons.receipt_long_rounded, size: 17, color: p.brand),
                              const SizedBox(width: 8),
                              Expanded(
                                child: Text(
                                  headerText,
                                  maxLines: 2,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    fontSize: 12.5,
                                    fontWeight: FontWeight.w700,
                                    color: p.textSecondary,
                                    fontFeatures: const [FontFeature.tabularFigures()],
                                  ),
                                ),
                              ),
                              if (eng.auditLoading)
                                const SizedBox(
                                  width: 15,
                                  height: 15,
                                  child: CircularProgressIndicator(strokeWidth: 2),
                                )
                              else if (w >= 780)
                                Text(
                                  'Bấm vào từng dòng để xem chi tiết SHA-256',
                                  style: TextStyle(fontSize: 11.5, color: p.muted),
                                ),
                            ],
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
                if (visibleRows.isEmpty)
                  SliverPadding(
                    padding: EdgeInsets.symmetric(horizontal: pad, vertical: 24),
                    sliver: SliverToBoxAdapter(
                      child: Card(
                        margin: EdgeInsets.zero,
                        child: Padding(
                          padding: const EdgeInsets.all(28),
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Icon(Icons.inbox_outlined, size: 36, color: p.muted),
                              const SizedBox(height: 8),
                              Text(
                                eng.auditLoading
                                    ? 'Đang tải nhật ký kiểm toán từ máy chủ...'
                                    : 'Chưa có bản ghi kiểm toán nào khớp bộ lọc hiện tại.',
                                textAlign: TextAlign.center,
                                style: TextStyle(fontSize: 13, color: p.muted),
                              ),
                              if (_hasActiveFilters) ...[
                                const SizedBox(height: 10),
                                OutlinedButton.icon(
                                  onPressed: _resetAllFilters,
                                  icon: const Icon(Icons.filter_alt_off_outlined, size: 16),
                                  label: const Text('Đặt lại bộ lọc'),
                                ),
                              ],
                            ],
                          ),
                        ),
                      ),
                    ),
                  )
                else
                  SliverPadding(
                    padding: EdgeInsets.fromLTRB(pad, 0, pad, 16),
                    sliver: SliverList.builder(
                      itemCount: visibleRows.length + (eng.auditHasMore ? 1 : 0),
                      itemBuilder: (ctx, idx) {
                        if (idx >= visibleRows.length) {
                          return Padding(
                            padding: const EdgeInsets.symmetric(vertical: 12),
                            child: Center(
                              child: OutlinedButton.icon(
                                onPressed: eng.auditLoading ? null : () => _reload(append: true),
                                icon: const Icon(Icons.expand_more_rounded, size: 18),
                                label: Text(
                                  'Tải thêm nhật ký (đã tải ${eng.audit.length} / $totalDb dòng)',
                                ),
                              ),
                            ),
                          );
                        }
                        return _buildAuditRowTile(context, visibleRows[idx], isMobile);
                      },
                    ),
                  ),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _buildIntegrityBanner(
    BuildContext context,
    OperatorEngine eng,
    List<_DecoratedAuditRow> visibleRows,
    bool isMobile,
    bool isWide,
  ) {
    final p = AegisPalette.of(context);
    final v = eng.auditVerification;
    final headHash = eng.latestAuditHeadHash ?? '';
    final shortHead = headHash.length > 20
        ? '${headHash.substring(0, 12)}…${headHash.substring(headHash.length - 8)}'
        : (headHash.isEmpty ? '—' : headHash);

    final Color bannerColor;
    final String statusBadge;
    final String subtitle;
    if (v == null) {
      bannerColor = AegisColors.info;
      statusBadge = 'CHƯA KIỂM TRA';
      subtitle = 'Bấm "Kiểm tra toàn vẹn SHA-256" để quét và xác minh từng mắt xích audit_events.';
    } else if (v.valid) {
      bannerColor = AegisColors.ok;
      statusBadge = 'CHUỖI HỢP LỆ (VALID)';
      subtitle =
          '${v.chainedRows} / ${v.totalRows} bản ghi niêm phong SHA-256 liên tục · Không phát hiện sửa đổi trái phép.';
    } else {
      bannerColor = AegisColors.critical;
      statusBadge = 'PHÁT HIỆN GIẢ MẠO (BROKEN)';
      subtitle =
          'Đứt gãy chuỗi băm tại seq #${v.firstBrokenSeq} (${v.reason ?? 'hash mismatch'}) — Cần kiểm tra DB ngay!';
    }

    final actions = Wrap(
      spacing: 8,
      runSpacing: 6,
      children: [
        FilledButton.icon(
          style: FilledButton.styleFrom(
            backgroundColor: v?.valid == false ? AegisColors.critical : AegisColors.ok,
            foregroundColor: Colors.white,
            visualDensity: VisualDensity.compact,
          ),
          onPressed: eng.auditVerifying ? null : _verifyChain,
          icon: eng.auditVerifying
              ? const SizedBox(
                  width: 14,
                  height: 14,
                  child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white),
                )
              : const Icon(Icons.verified_user_rounded, size: 16),
          label: Text(eng.auditVerifying ? 'Đang quét...' : 'Kiểm tra toàn vẹn SHA-256'),
        ),
        OutlinedButton.icon(
          style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
          onPressed: eng.auditLoading ? null : () => _reload(),
          icon: const Icon(Icons.refresh_rounded, size: 16),
          label: const Text('Tải lại'),
        ),
        OutlinedButton.icon(
          style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
          onPressed: visibleRows.isEmpty ? null : () => _copyCsv(visibleRows),
          icon: const Icon(Icons.download_outlined, size: 16),
          label: const Text('Sao chép CSV'),
        ),
      ],
    );

    return Container(
      padding: EdgeInsets.symmetric(horizontal: isMobile ? 12 : 16, vertical: 12),
      decoration: BoxDecoration(
        color: bannerColor.withValues(alpha: p.isDark ? 0.14 : 0.08),
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: bannerColor.withValues(alpha: 0.45)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Container(
                padding: const EdgeInsets.all(8),
                decoration: BoxDecoration(
                  color: bannerColor.withValues(alpha: p.isDark ? 0.24 : 0.15),
                  borderRadius: BorderRadius.circular(10),
                ),
                child: Icon(
                  v?.valid == false ? Icons.gpp_bad_rounded : Icons.verified_user_outlined,
                  color: p.semanticText(bannerColor),
                  size: 20,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Wrap(
                      spacing: 8,
                      runSpacing: 4,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        Text(
                          'Nhật ký kiểm toán & Chuỗi băm chống giả mạo SHA-256',
                          style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15, color: p.text),
                        ),
                        AegisStatusBadge(label: statusBadge, color: bannerColor, compact: true),
                        if (headHash.isNotEmpty)
                          InkWell(
                            borderRadius: BorderRadius.circular(6),
                            onTap: () {
                              Clipboard.setData(ClipboardData(text: headHash));
                              ScaffoldMessenger.of(context).showSnackBar(
                                SnackBar(content: Text('Đã sao chép SHA-256 Head Hash: $shortHead')),
                              );
                            },
                            child: Container(
                              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                              decoration: BoxDecoration(
                                color: p.codeBg,
                                borderRadius: BorderRadius.circular(6),
                                border: Border.all(color: p.border),
                              ),
                              child: Row(
                                mainAxisSize: MainAxisSize.min,
                                children: [
                                  Flexible(
                                    child: Text(
                                      'HEAD: $shortHead',
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: TextStyle(
                                        fontSize: 11,
                                        fontFamily: 'monospace',
                                        fontWeight: FontWeight.w600,
                                        color: p.codeText,
                                      ),
                                    ),
                                  ),
                                  const SizedBox(width: 4),
                                  Icon(Icons.copy_rounded, size: 12, color: p.muted),
                                ],
                              ),
                            ),
                          ),
                      ],
                    ),
                    const SizedBox(height: 4),
                    Text(
                      subtitle,
                      style: TextStyle(fontSize: 12.5, color: p.textSecondary, height: 1.35),
                    ),
                  ],
                ),
              ),
              if (isWide) ...[
                const SizedBox(width: 12),
                actions,
              ],
            ],
          ),
          if (!isWide) ...[
            const SizedBox(height: 10),
            actions,
          ],
        ],
      ),
    );
  }

  Widget _buildFilterAndLegendCard(
    BuildContext context,
    OperatorEngine eng,
    int loadedCount,
    Map<AuditCategory, int> counts,
    Map<String, int> sevCounts,
    bool isMobile,
  ) {
    final p = AegisPalette.of(context);
    const violet = Color(0xFF7C3AED);

    Widget sevChip(String sev, Color color) {
      final selected = _severityFilter == sev;
      final cnt = sevCounts[sev] ?? 0;
      return ChoiceChip(
        key: ValueKey('audit_sev_chip_$sev'),
        selected: selected,
        showCheckmark: false,
        visualDensity: VisualDensity.compact,
        avatar: Container(
          width: 8,
          height: 8,
          decoration: BoxDecoration(
            color: selected ? Colors.white : color,
            shape: BoxShape.circle,
          ),
        ),
        label: Text(
          '$sev ($cnt)',
          style: TextStyle(
            fontSize: 11.5,
            fontWeight: FontWeight.w800,
            color: selected ? Colors.white : p.semanticText(color),
            fontFeatures: const [FontFeature.tabularFigures()],
          ),
        ),
        selectedColor: color,
        backgroundColor: color.withValues(alpha: p.isDark ? 0.14 : 0.07),
        side: BorderSide(color: color.withValues(alpha: selected ? 1 : 0.45)),
        onSelected: (_) {
          setState(() => _severityFilter = selected ? 'ALL' : sev);
          _reload();
        },
      );
    }

    Widget catChip(AuditCategory? cat, String label, Color color, int count) {
      final selected = _selectedCategory == cat;
      return ChoiceChip(
        selected: selected,
        showCheckmark: false,
        visualDensity: VisualDensity.compact,
        avatar: Container(
          width: 9,
          height: 9,
          decoration: BoxDecoration(
            color: selected ? Colors.white : color,
            shape: BoxShape.circle,
          ),
        ),
        label: Text(
          '$label ($count)',
          style: TextStyle(
            fontSize: 11.5,
            fontWeight: selected ? FontWeight.w700 : FontWeight.w600,
            color: selected ? Colors.white : p.semanticText(color),
          ),
        ),
        selectedColor: color,
        backgroundColor: color.withValues(alpha: p.isDark ? 0.14 : 0.07),
        side: BorderSide(color: color.withValues(alpha: selected ? 1 : 0.4)),
        onSelected: (_) => setState(() => _selectedCategory = cat),
      );
    }

    final searchField = TextField(
      key: const ValueKey('audit_search_field'),
      controller: _searchCtrl,
      onSubmitted: (_) {
        _searchDebounce?.cancel();
        _reload();
      },
      decoration: InputDecoration(
        isDense: true,
        hintText: 'Tìm người thao tác, mã máy, hành động, tiêu đề, SHA-256...',
        prefixIcon: const Icon(Icons.search_rounded, size: 18),
        suffixIcon: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            if (_searchCtrl.text.isNotEmpty)
              IconButton(
                tooltip: 'Xóa từ khóa',
                icon: const Icon(Icons.close_rounded, size: 16),
                onPressed: () {
                  _searchDebounce?.cancel();
                  _searchCtrl.clear();
                  setState(() {});
                  _reload();
                },
              ),
            IconButton(
              tooltip: 'Tìm kiếm',
              icon: const Icon(Icons.arrow_forward_rounded, size: 17),
              onPressed: () {
                _searchDebounce?.cancel();
                _reload();
              },
            ),
          ],
        ),
      ),
      onChanged: _onSearchChanged,
    );

    final incidentDropdown = DropdownButtonFormField<String>(
      key: ValueKey('audit_inc_$_incidentTypeFilter'),
      isExpanded: true,
      initialValue: _incidentTypeFilter,
      decoration: const InputDecoration(isDense: true, labelText: 'Loại sự cố'),
      items: _incidentTypeItems
          .map((e) => DropdownMenuItem(
                value: e.$1,
                child: Text(e.$2, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 12.5)),
              ))
          .toList(),
      onChanged: (v) {
        setState(() => _incidentTypeFilter = v ?? 'ALL');
        _reload();
      },
    );

    final severityDropdown = DropdownButtonFormField<String>(
      key: ValueKey('audit_sev_$_severityFilter'),
      isExpanded: true,
      initialValue: _severityFilter,
      decoration: const InputDecoration(isDense: true, labelText: 'Mức độ'),
      items: _severityItems
          .map((e) => DropdownMenuItem(
                value: e.$1,
                child: Text(e.$2, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 12.5)),
              ))
          .toList(),
      onChanged: (v) {
        setState(() => _severityFilter = v ?? 'ALL');
        _reload();
      },
    );

    final outcomeDropdown = DropdownButtonFormField<String>(
      key: ValueKey('audit_out_$_outcomeFilter'),
      isExpanded: true,
      initialValue: _outcomeFilter,
      decoration: const InputDecoration(isDense: true, labelText: 'Kết quả'),
      items: _outcomeItems
          .map((e) => DropdownMenuItem(
                value: e.$1,
                child: Text(e.$2, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 12.5)),
              ))
          .toList(),
      onChanged: (v) {
        setState(() => _outcomeFilter = v ?? 'ALL');
        _reload();
      },
    );

    final actionDropdown = DropdownButtonFormField<String>(
      key: ValueKey('audit_act_$_actionFilter'),
      isExpanded: true,
      initialValue: _actionItems.contains(_actionFilter) ? _actionFilter : 'ALL',
      decoration: const InputDecoration(isDense: true, labelText: 'Hành động'),
      items: _actionItems
          .map((a) => DropdownMenuItem(
                value: a,
                child: Text(
                  a == 'ALL' ? 'Tất cả hành động' : a,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontSize: 12.5),
                ),
              ))
          .toList(),
      onChanged: (v) {
        setState(() => _actionFilter = v ?? 'ALL');
        _reload();
      },
    );

    final floorDropdown = DropdownButtonFormField<int>(
      key: ValueKey('audit_floor_$_floorFilter'),
      isExpanded: true,
      initialValue: _floorFilter,
      decoration: const InputDecoration(isDense: true, labelText: 'Tầng'),
      items: [
        const DropdownMenuItem(value: 0, child: Text('Tất cả tầng', style: TextStyle(fontSize: 12.5))),
        for (var i = 1; i <= 10; i++)
          DropdownMenuItem(value: i, child: Text('Tầng $i', style: const TextStyle(fontSize: 12.5))),
      ],
      onChanged: (v) {
        setState(() => _floorFilter = v ?? 0);
        _reload();
      },
    );

    final limitDropdown = DropdownButtonFormField<int>(
      isExpanded: true,
      initialValue: _targetLimit,
      decoration: const InputDecoration(isDense: true, labelText: 'Số dòng'),
      items: const [100, 300, 500, 1000]
          .map((n) => DropdownMenuItem(
                value: n,
                child: Text('$n dòng', style: const TextStyle(fontSize: 12.5)),
              ))
          .toList(),
      onChanged: (v) {
        if (v == null) return;
        setState(() => _targetLimit = v);
        _reload();
      },
    );

    final dupToggle = FilterChip(
      selected: _hideDuplicates,
      visualDensity: VisualDensity.compact,
      label: const Text('Ẩn tin trùng', style: TextStyle(fontSize: 12)),
      onSelected: (v) {
        setState(() => _hideDuplicates = v);
        _reload();
      },
    );

    final resetBtn = OutlinedButton.icon(
      key: const ValueKey('audit_reset_filters_btn'),
      style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
      onPressed: _hasActiveFilters ? _resetAllFilters : null,
      icon: const Icon(Icons.filter_alt_off_outlined, size: 15),
      label: const Text('Đặt lại bộ lọc', style: TextStyle(fontSize: 12)),
    );

    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: EdgeInsets.all(isMobile ? 10 : 12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // Row 1: Quick time presets + custom date range picker
            Wrap(
              spacing: 6,
              runSpacing: 6,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Icon(Icons.calendar_today_outlined, size: 15, color: p.muted),
                Text(
                  'Thời gian:',
                  style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: p.muted),
                ),
                for (final preset in LogTimePreset.values)
                  ChoiceChip(
                    key: ValueKey('audit_time_${preset.wire}'),
                    selected: _timePreset == preset,
                    showCheckmark: false,
                    visualDensity: VisualDensity.compact,
                    label: Text(
                      preset == LogTimePreset.custom ? _customRangeLabel() : preset.labelVi,
                      style: const TextStyle(fontSize: 11.5, fontWeight: FontWeight.w600),
                    ),
                    onSelected: (_) {
                      if (preset == LogTimePreset.custom) {
                        _pickCustomDateRange();
                      } else {
                        setState(() => _timePreset = preset);
                        _reload();
                      }
                    },
                  ),
              ],
            ),
            const SizedBox(height: 10),

            // Row 2: Search + structured dropdown filters + hide duplicates + Reset
            if (isMobile) ...[
              searchField,
              const SizedBox(height: 8),
              Row(
                children: [
                  Expanded(child: incidentDropdown),
                  const SizedBox(width: 8),
                  Expanded(child: severityDropdown),
                ],
              ),
              const SizedBox(height: 8),
              Row(
                children: [
                  Expanded(child: outcomeDropdown),
                  const SizedBox(width: 8),
                  Expanded(child: floorDropdown),
                ],
              ),
              const SizedBox(height: 8),
              Row(
                children: [
                  Expanded(flex: 3, child: actionDropdown),
                  const SizedBox(width: 8),
                  Expanded(flex: 2, child: limitDropdown),
                ],
              ),
              const SizedBox(height: 8),
              Wrap(
                spacing: 8,
                runSpacing: 6,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [dupToggle, resetBtn],
              ),
            ] else ...[
              Row(
                children: [
                  Expanded(flex: 4, child: searchField),
                  const SizedBox(width: 8),
                  Expanded(flex: 3, child: incidentDropdown),
                  const SizedBox(width: 8),
                  Expanded(flex: 3, child: severityDropdown),
                  const SizedBox(width: 8),
                  Expanded(flex: 2, child: floorDropdown),
                ],
              ),
              const SizedBox(height: 8),
              Row(
                children: [
                  Expanded(flex: 3, child: actionDropdown),
                  const SizedBox(width: 8),
                  Expanded(flex: 3, child: outcomeDropdown),
                  const SizedBox(width: 8),
                  SizedBox(width: 118, child: limitDropdown),
                  const SizedBox(width: 8),
                  dupToggle,
                  const SizedBox(width: 8),
                  resetBtn,
                ],
              ),
            ],
            const SizedBox(height: 10),

            // Row 3: Clickable DB severityCounts summary chips
            Wrap(
              spacing: 8,
              runSpacing: 6,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Text(
                  'Mức độ (DB):',
                  style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: p.muted),
                ),
                sevChip('CRITICAL', AegisColors.critical),
                sevChip('EMERGENCY', AegisColors.emergency),
                sevChip('WARNING', AegisColors.warning),
                sevChip('INFO', AegisColors.info),
              ],
            ),
            const SizedBox(height: 8),

            // Row 4: Semantic color legend chips
            Wrap(
              spacing: 8,
              runSpacing: 6,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Text(
                  'Nhóm màu:',
                  style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: p.muted),
                ),
                catChip(null, 'Tất cả', p.brand, loadedCount),
                catChip(
                  AuditCategory.securityBlock,
                  'Bị chặn / Lỗi',
                  AegisColors.critical,
                  counts[AuditCategory.securityBlock] ?? 0,
                ),
                catChip(
                  AuditCategory.alertFlow,
                  'Phát tin & Ngoài LAN',
                  AegisColors.emergency,
                  counts[AuditCategory.alertFlow] ?? 0,
                ),
                catChip(
                  AuditCategory.ackSafety,
                  'Xác nhận ACK',
                  AegisColors.ok,
                  counts[AuditCategory.ackSafety] ?? 0,
                ),
                catChip(
                  AuditCategory.adminOps,
                  'Quản trị & DB',
                  AegisColors.info,
                  counts[AuditCategory.adminOps] ?? 0,
                ),
                catChip(
                  AuditCategory.authSession,
                  'Đăng nhập / Phiên',
                  violet,
                  counts[AuditCategory.authSession] ?? 0,
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildAuditRowTile(
    BuildContext context,
    _DecoratedAuditRow item,
    bool isMobile,
  ) {
    final p = AegisPalette.of(context);
    final r = item.row;
    final m = item.meta;
    final id = (r['id'] ?? '${r['seqNo']}_${r['occurredAt']}').toString();
    final expanded = _expandedRowIds.contains(id);
    final seqNo = r['seqNo'];
    final actor = (r['actor'] ?? r['actorId'] ?? '—').toString();
    final action = (r['action'] ?? '').toString();
    final scope = (r['scope'] ?? '—').toString();
    final hash = (r['hash'] ?? r['entryHash'] ?? '').toString();
    final prevHash = (r['prevHash'] ?? '').toString();
    final detail = (r['detail'] ?? '').toString();
    final sevColor = AuditRowMeta.severityColor(m.severity);

    final rowBg = m.highlightRow
        ? m.accentColor.withValues(alpha: p.isDark ? 0.12 : 0.055)
        : (expanded ? p.surfaceHigh : p.surface);

    return Container(
      margin: const EdgeInsets.symmetric(vertical: 3),
      decoration: BoxDecoration(
        color: rowBg,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(
          color: m.highlightRow
              ? m.accentColor.withValues(alpha: p.isDark ? 0.45 : 0.32)
              : p.border,
        ),
      ),
      child: InkWell(
        borderRadius: BorderRadius.circular(10),
        onTap: () => setState(() {
          if (expanded) {
            _expandedRowIds.remove(id);
          } else {
            _expandedRowIds.add(id);
          }
        }),
        child: IntrinsicHeight(
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              // Left semantic accent color bar
              Container(
                width: 4.5,
                decoration: BoxDecoration(
                  color: m.accentColor,
                  borderRadius: const BorderRadius.only(
                    topLeft: Radius.circular(9),
                    bottomLeft: Radius.circular(9),
                  ),
                ),
              ),
              Expanded(
                child: Padding(
                  padding: EdgeInsets.symmetric(
                    horizontal: isMobile ? 10 : 12,
                    vertical: 9,
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      // Row 1: Sequence, Timestamp, Severity, IncidentType, Outcome, Action, Actor, SHA
                      Wrap(
                        spacing: 7,
                        runSpacing: 5,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          if (seqNo != null)
                            Container(
                              padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                              decoration: BoxDecoration(
                                color: p.surfaceHigh,
                                borderRadius: BorderRadius.circular(5),
                                border: Border.all(color: p.border),
                              ),
                              child: Text(
                                '#$seqNo',
                                style: TextStyle(
                                  fontSize: 11,
                                  fontFamily: 'monospace',
                                  fontWeight: FontWeight.w700,
                                  color: p.textSecondary,
                                  fontFeatures: const [FontFeature.tabularFigures()],
                                ),
                              ),
                            ),
                          Text(
                            _fmtTime(r['occurredAt']?.toString()),
                            style: TextStyle(
                              fontSize: 11.5,
                              fontWeight: FontWeight.w600,
                              color: p.muted,
                              fontFeatures: const [FontFeature.tabularFigures()],
                            ),
                          ),
                          AegisStatusBadge(
                            label: m.severity,
                            color: sevColor,
                            compact: true,
                          ),
                          Container(
                            padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                            decoration: BoxDecoration(
                              color: p.surfaceHigh,
                              borderRadius: BorderRadius.circular(5),
                              border: Border.all(color: p.borderStrong),
                            ),
                            child: Text(
                              AuditRowMeta.incidentTypeLabelVi(m.incidentType),
                              style: TextStyle(
                                fontSize: 10.5,
                                fontWeight: FontWeight.w700,
                                color: p.textSecondary,
                              ),
                            ),
                          ),
                          AegisStatusBadge(
                            label: m.outcomeLabel,
                            color: m.accentColor,
                            icon: m.icon,
                            compact: true,
                          ),
                          Container(
                            padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
                            decoration: BoxDecoration(
                              color: p.codeBg,
                              borderRadius: BorderRadius.circular(5),
                              border: Border.all(color: p.border),
                            ),
                            child: Text(
                              action,
                              style: TextStyle(
                                fontSize: 11,
                                fontFamily: 'monospace',
                                fontWeight: FontWeight.w700,
                                color: p.codeText,
                              ),
                            ),
                          ),
                          Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Icon(Icons.person_outline_rounded, size: 13.5, color: p.muted),
                              const SizedBox(width: 3),
                              Text(
                                actor,
                                style: TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.w700,
                                  color: p.text,
                                ),
                              ),
                            ],
                          ),
                          if (hash.isNotEmpty)
                            Container(
                              padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                              decoration: BoxDecoration(
                                color: AegisColors.ok.withValues(alpha: p.isDark ? 0.14 : 0.08),
                                borderRadius: BorderRadius.circular(5),
                                border: Border.all(
                                  color: AegisColors.ok.withValues(alpha: 0.3),
                                ),
                              ),
                              child: Text(
                                prevHash.isNotEmpty
                                    ? 'SHA ${hash.length > 10 ? hash.substring(0, 10) : hash}… ← ${prevHash.length > 8 ? prevHash.substring(0, 8) : prevHash}…'
                                    : 'SHA ${hash.length > 12 ? hash.substring(0, 12) : hash}…',
                                style: TextStyle(
                                  fontSize: 10.5,
                                  fontFamily: 'monospace',
                                  fontWeight: FontWeight.w600,
                                  color: p.semanticText(AegisColors.ok),
                                ),
                              ),
                            ),
                        ],
                      ),
                      const SizedBox(height: 5),
                      // Row 2: Clear Vietnamese note explaining what happened
                      Text(
                        m.noteVi,
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: m.highlightRow ? FontWeight.w600 : FontWeight.w500,
                          color: p.text,
                          height: 1.35,
                        ),
                      ),
                      // Expanded technical proof drawer
                      if (expanded) ...[
                        const SizedBox(height: 8),
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.all(10),
                          decoration: BoxDecoration(
                            color: p.codeBg,
                            borderRadius: BorderRadius.circular(8),
                            border: Border.all(color: p.border),
                          ),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              SelectableText(
                                'ID: $id\n'
                                'Thứ tự chuỗi (seq_no): ${seqNo ?? '—'} · Mức độ: ${m.severity} · Loại sự cố: ${m.incidentType} · Phạm vi: $scope\n'
                                'Hash hiện tại: ${hash.isEmpty ? '—' : hash} · Hash mắt xích trước: ${prevHash.isEmpty ? '—' : prevHash}'
                                '${detail.isNotEmpty ? '\nChi tiết payload: $detail' : ''}',
                                style: TextStyle(
                                  fontSize: 11.5,
                                  fontFamily: 'monospace',
                                  color: p.codeText,
                                  height: 1.45,
                                ),
                              ),
                              const SizedBox(height: 6),
                              Align(
                                alignment: Alignment.centerRight,
                                child: TextButton.icon(
                                  style: TextButton.styleFrom(
                                    visualDensity: VisualDensity.compact,
                                  ),
                                  onPressed: () {
                                    Clipboard.setData(
                                      ClipboardData(
                                        text:
                                            '#${seqNo ?? '-'} ${_fmtTime(r['occurredAt']?.toString())} [${m.severity}/${m.incidentType}/${r['outcome']}] $action actor=$actor scope=$scope hash=$hash prev=$prevHash — ${m.noteVi}',
                                      ),
                                    );
                                    ScaffoldMessenger.of(context).showSnackBar(
                                      const SnackBar(content: Text('Đã sao chép bản ghi kiểm toán.')),
                                    );
                                  },
                                  icon: const Icon(Icons.copy_rounded, size: 14),
                                  label: const Text('Sao chép bản ghi'),
                                ),
                              ),
                            ],
                          ),
                        ),
                      ],
                    ],
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _DecoratedAuditRow {
  const _DecoratedAuditRow(this.row, this.meta);

  final Map<String, dynamic> row;
  final AuditRowMeta meta;
}
