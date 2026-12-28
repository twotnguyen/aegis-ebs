import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:uuid/uuid.dart';

import '../models/building_topology.dart';
import '../models/field_report.dart';
import '../models/server_profile.dart';
import '../protocol/ebsp_tls_client.dart';
import '../protocol/udp_discovery.dart';

class ActiveAlertSummary {
  const ActiveAlertSummary({
    required this.alertId,
    required this.severity,
    required this.floor,
    required this.zone,
    required this.message,
    required this.ts,
    this.targeted = 0,
    this.userAcknowledged = 0,
  });

  final String alertId;
  final String severity;
  final int floor;
  final String zone;
  final String message;
  final String ts;
  final int targeted;
  final int userAcknowledged;

  factory ActiveAlertSummary.fromJson(Map<String, dynamic> j) => ActiveAlertSummary(
        alertId: (j['alertId'] ?? '').toString(),
        severity: (j['severity'] ?? j['priority'] ?? 'INFO').toString(),
        floor: (j['scopeFloorNumber'] as num?)?.toInt() ?? (j['floorNumber'] as num?)?.toInt() ?? 0,
        zone: (j['scopeZoneCode'] ?? j['zoneCode'] ?? 'ALL').toString(),
        message: (j['message'] ?? j['title'] ?? '').toString(),
        ts: (j['ts'] ?? '').toString(),
        targeted: (j['targeted'] as num?)?.toInt() ?? 0,
        userAcknowledged: (j['userAcknowledged'] as num?)?.toInt() ?? 0,
      );
}

class RollCallResult {
  const RollCallResult({
    required this.alertId,
    required this.revision,
    required this.state,
    required this.targeted,
    required this.received,
    required this.userAcked,
    required this.failed,
    required this.unconfirmed,
  });

  final String alertId;
  final int revision;
  final String state;
  final int targeted;
  final int received;
  final int userAcked;
  final int failed;
  final List<Map<String, dynamic>> unconfirmed;
}

class SensorAutoPolicy {
  const SensorAutoPolicy({
    this.mode = 'COUNTDOWN',
    this.countdownSec = 10,
    this.cooldownSec = 60,
    this.fireScope = 'BUILDING',
    this.gasScope = 'FLOOR',
  });

  final String mode; // MANUAL | COUNTDOWN | INSTANT
  final int countdownSec;
  final int cooldownSec;
  final String fireScope; // BUILDING | FLOOR
  final String gasScope; // FLOOR | BUILDING

  factory SensorAutoPolicy.fromJson(Map<String, dynamic> j) => SensorAutoPolicy(
        mode: (j['mode'] ?? 'MANUAL').toString().toUpperCase(),
        countdownSec: (j['countdownSec'] as num?)?.toInt() ?? 10,
        cooldownSec: (j['cooldownSec'] as num?)?.toInt() ?? 60,
        fireScope: (j['fireScope'] ?? 'BUILDING').toString().toUpperCase(),
        gasScope: (j['gasScope'] ?? 'FLOOR').toString().toUpperCase(),
      );
}

class PendingSensorCountdown {
  const PendingSensorCountdown({
    required this.reportId,
    required this.deviceCode,
    required this.category,
    required this.floorNumber,
    required this.zoneCode,
    required this.zoneLabel,
    required this.note,
    required this.triggerAt,
    required this.remainingSeconds,
    required this.totalSeconds,
    required this.targetPriority,
    required this.targetScope,
  });

  final String reportId;
  final String deviceCode;
  final String category;
  final int floorNumber;
  final String zoneCode;
  final String zoneLabel;
  final String note;
  final DateTime? triggerAt;
  final int remainingSeconds;
  final int totalSeconds;
  final String targetPriority;
  final String targetScope;

  bool get isFire => category.toUpperCase() == 'SENSOR_FIRE';

  int liveRemainingSeconds([DateTime? now]) {
    if (triggerAt == null) return remainingSeconds;
    final diffMs = triggerAt!.difference((now ?? DateTime.now()).toUtc()).inMilliseconds;
    if (diffMs <= 0) return 0;
    return (diffMs / 1000).ceil();
  }

  factory PendingSensorCountdown.fromJson(Map<String, dynamic> j) => PendingSensorCountdown(
        reportId: (j['reportId'] ?? '').toString(),
        deviceCode: (j['deviceCode'] ?? 'ESP32').toString(),
        category: (j['category'] ?? 'SENSOR_FIRE').toString(),
        floorNumber: (j['floorNumber'] as num?)?.toInt() ?? 0,
        zoneCode: (j['zoneCode'] ?? '').toString(),
        zoneLabel: (j['zoneLabel'] ?? '').toString(),
        note: (j['note'] ?? '').toString(),
        triggerAt: DateTime.tryParse((j['triggerAt'] ?? '').toString())?.toUtc(),
        remainingSeconds: (j['remainingSeconds'] as num?)?.toInt() ?? 0,
        totalSeconds: (j['totalSeconds'] as num?)?.toInt() ?? 10,
        targetPriority: (j['targetPriority'] ?? 'CRITICAL').toString(),
        targetScope: (j['targetScope'] ?? 'BUILDING').toString(),
      );
}

/// Full Operator & System Admin Command Console engine over a single pinned EBSP/2.0 TLS socket (:9443).
class OperatorEngine extends ChangeNotifier {
  OperatorEngine({required this.caPemBytes});

  final Uint8List caPemBytes;
  final Uuid _uuid = const Uuid();

  EbspTlsClient? _client;
  Timer? _heartbeatTimer;
  Timer? _pollTimer;

  bool _connected = false;
  bool _connecting = false;
  String _username = '';
  String _role = '';
  String _buildingId = 'AEGIS-BLD-A';
  String _host = '';
  int _port = 9443;
  String _lastLog = 'Chưa đăng nhập chế độ Điều hành / Quản trị.';

  List<SopTemplate> _templates = const [];
  List<FloorInfo> _floors = const [];
  List<ZoneInfo> _zones = const [];
  List<ActiveAlertSummary> _activeAlerts = const [];
  List<FieldReport> _sosReports = const [];
  List<FieldReport> _facilityReports = const [];
  SensorAutoPolicy _sensorPolicy = const SensorAutoPolicy();
  List<PendingSensorCountdown> _pendingSensorCountdowns = const [];
  RollCallResult? _rollCall;
  String? _selectedAlertId;

  // SYSTEM_ADMIN state
  Map<String, dynamic> _overview = const {};
  List<Map<String, dynamic>> _users = const [];
  List<Map<String, dynamic>> _grants = const [];
  List<Map<String, dynamic>> _devices = const [];
  int _devicesTotal = 0;
  bool _devicesTruncated = false;
  List<Map<String, dynamic>> _audit = const [];

  bool get connected => _connected;
  bool get connecting => _connecting;
  bool get isAdmin => _role == 'SYSTEM_ADMIN';
  bool get canEditSensorPolicy => _role == 'SYSTEM_ADMIN' || _role == 'SECURITY_OPERATOR';
  String get username => _username;
  String get role => _role;
  String get buildingId => _buildingId;
  String get host => _host;
  int get port => _port;
  String get lastLog => _lastLog;

  List<SopTemplate> get templates => _templates;
  List<FloorInfo> get floors => _floors;
  List<ZoneInfo> get zones => _zones;
  List<ActiveAlertSummary> get activeAlerts => _activeAlerts;
  List<FieldReport> get sosReports => _sosReports;
  List<FieldReport> get facilityReports => _facilityReports;
  SensorAutoPolicy get sensorPolicy => _sensorPolicy;
  List<PendingSensorCountdown> get pendingSensorCountdowns => _pendingSensorCountdowns;
  RollCallResult? get rollCall => _rollCall;
  String? get selectedAlertId => _selectedAlertId;

  Map<String, dynamic> get overview => _overview;
  List<Map<String, dynamic>> get users => _users;
  List<Map<String, dynamic>> get grants => _grants;
  List<Map<String, dynamic>> get devices => _devices;
  int get devicesTotal => _devicesTotal;
  bool get devicesTruncated => _devicesTruncated;
  List<Map<String, dynamic>> get audit => _audit;

  /// Best-effort SHA-256 audit chain head hash from loaded admin overview or audit rows.
  String? get latestAuditHeadHash {
    final fromOverview = _overview['auditHeadHash']?.toString().trim();
    if (fromOverview != null && fromOverview.isNotEmpty) return fromOverview;
    for (final row in _audit) {
      final h = (row['entryHash'] ?? row['headHash'])?.toString().trim();
      if (h != null && h.isNotEmpty) return h;
    }
    return null;
  }

  Future<String?> login({
    required ServerProfile server,
    required String username,
    required String password,
  }) async {
    await logout();
    _connecting = true;
    _lastLog = 'Đang đăng nhập "$username" tới ${server.host}:${server.port}...';
    notifyListeners();
    try {
      var targetHost = server.host.trim();
      var targetPort = server.port;
      String? nonce;
      String? expectedServerId;

      if (server.autoDiscover || targetHost.toLowerCase() == 'auto' || targetHost.isEmpty) {
        final found = await UdpDiscoveryService.scanLan();
        if (found.isEmpty) {
          throw const EbspTlsException('Không tìm thấy Server qua UDP :9999.');
        }
        targetHost = found.first.serverHost;
        targetPort = found.first.tlsPort;
        nonce = found.first.nonce;
        expectedServerId = found.first.serverId;
      }

      final cli = await EbspTlsClient.connect(
        host: targetHost,
        port: targetPort,
        caPemBytes: caPemBytes,
      );
      final hello = await cli.hello(
        clientType: 'OPERATOR',
        nonce: nonce,
        expectedServerId: expectedServerId,
      );
      _buildingId = (hello.payload['serverId'] ?? 'AEGIS-BLD-A').toString();

      final auth = await cli.request('AUTH_OPERATOR', {
        'username': username.trim(),
        'password': password,
      });
      if (auth.payload['ok'] != true) {
        final code = (auth.payload['code'] ?? 'AUTH_FAILED').toString();
        await cli.close();
        _connecting = false;
        _lastLog = 'Đăng nhập thất bại: $code';
        notifyListeners();
        return _lastLog;
      }

      final role = (auth.payload['role'] ?? '').toString();
      if (role == 'EMPLOYEE' || role == 'DEVICE') {
        await cli.close(sendLogout: true);
        _connecting = false;
        _lastLog = 'Tài khoản "$username" ($role) không có quyền truy cập Command Console.';
        notifyListeners();
        return _lastLog;
      }

      _client = cli;
      _connected = true;
      _connecting = false;
      _username = username.trim();
      _role = role;
      _host = targetHost;
      _port = targetPort;
      _lastLog = 'Đã đăng nhập $_username ($role) tại $targetHost:$targetPort.';

      cli.onClosed.listen((_) {
        if (_client == cli) {
          _connected = false;
          _heartbeatTimer?.cancel();
          _pollTimer?.cancel();
          _lastLog = 'Phiên TLS điều hành đã đóng.';
          notifyListeners();
        }
      });

      final hbMs = (hello.payload['heartbeatIntervalMs'] as num?)?.toInt() ?? 10000;
      _heartbeatTimer = Timer.periodic(Duration(milliseconds: hbMs), (_) {
        try {
          _client?.send('HEARTBEAT', {'sentAt': EbspTlsClient.utcNowIso()});
        } catch (_) {}
      });

      await loadTemplates();
      await refreshLiveStatus();
      if (isAdmin) {
        await refreshAdminAll();
      }
      _pollTimer = Timer.periodic(const Duration(seconds: 2), (_) {
        if (_connected) unawaited(refreshLiveStatus());
      });
      notifyListeners();
      return null;
    } catch (e) {
      _connecting = false;
      _connected = false;
      _lastLog = 'Lỗi kết nối Command Console: $e';
      notifyListeners();
      return _lastLog;
    }
  }

  Future<void> logout() async {
    _heartbeatTimer?.cancel();
    _heartbeatTimer = null;
    _pollTimer?.cancel();
    _pollTimer = null;
    final old = _client;
    _client = null;
    _connected = false;
    _connecting = false;
    _role = '';
    _username = '';
    _rollCall = null;
    _pendingSensorCountdowns = const [];
    _overview = const {};
    _users = const [];
    _grants = const [];
    _devices = const [];
    _audit = const [];
    if (old != null) {
      await old.close(sendLogout: true);
    }
    notifyListeners();
  }

  Future<void> loadTemplates() async {
    final cli = _client;
    if (cli == null || !_connected) return;
    final res = await cli.request('TEMPLATE_LIST', const {});
    if (res.payload['ok'] != true) return;
    final tpls = res.payload['templates'];
    if (tpls is List) {
      _templates = tpls.whereType<Map<String, dynamic>>().map(SopTemplate.fromJson).toList();
    }
    final fl = res.payload['floors'];
    if (fl is List) {
      _floors = fl.whereType<Map<String, dynamic>>().map(FloorInfo.fromJson).toList();
    }
    final zn = res.payload['zones'];
    if (zn is List) {
      _zones = zn.whereType<Map<String, dynamic>>().map(ZoneInfo.fromJson).toList();
    }
    notifyListeners();
  }

  Future<void> refreshLiveStatus() async {
    final cli = _client;
    if (cli == null || !_connected) return;
    try {
      final snap = await cli.request('STATUS_SUBSCRIBE', const {});
      if (snap.type == 'STATUS_SNAPSHOT') {
        final active = snap.payload['activeAlerts'];
        if (active is List) {
          _activeAlerts = active
              .whereType<Map<String, dynamic>>()
              .map(ActiveAlertSummary.fromJson)
              .toList();
        }
        final sos = snap.payload['sosReports'];
        if (sos is List) {
          _sosReports = sos.whereType<Map<String, dynamic>>().map(FieldReport.fromJson).toList();
        }
        final fac = snap.payload['facilityReports'];
        if (fac is List) {
          _facilityReports =
              fac.whereType<Map<String, dynamic>>().map(FieldReport.fromJson).toList();
        }
        final pol = snap.payload['sensorPolicy'];
        if (pol is Map<String, dynamic>) {
          _sensorPolicy = SensorAutoPolicy.fromJson(pol);
        }
        final cds = snap.payload['pendingSensorCountdowns'];
        if (cds is List) {
          _pendingSensorCountdowns = cds
              .whereType<Map<String, dynamic>>()
              .map(PendingSensorCountdown.fromJson)
              .toList();
        }
      }
      if (_selectedAlertId != null && _selectedAlertId!.isNotEmpty) {
        await fetchRollCall(_selectedAlertId!);
      }
      notifyListeners();
    } catch (_) {}
  }

  Future<String> publishAlert({
    required String priority,
    required String category,
    required String title,
    required String instruction,
    int? floorNumber,
    String? zoneCode,
    int? expiresInMinutes,
    bool simulation = true,
  }) async {
    final cli = _client;
    if (cli == null || !_connected) return 'Chưa kết nối server.';
    final p = <String, dynamic>{
      'requestId': _uuid.v4(),
      'buildingId': _buildingId,
      'priority': priority,
      'category': category,
      'title': title.trim(),
      'instruction': instruction.trim(),
      'simulation': simulation,
    };
    if (floorNumber != null && floorNumber > 0) p['floorNumber'] = floorNumber;
    if (zoneCode != null && zoneCode.isNotEmpty) p['zoneCode'] = zoneCode;
    if (expiresInMinutes != null && expiresInMinutes > 0) {
      p['expiresAt'] = DateTime.now()
          .toUtc()
          .add(Duration(minutes: expiresInMinutes))
          .toIso8601String();
    }
    final res = await cli.request('ALERT_PUBLISH', p);
    if (res.payload['ok'] == true) {
      final id = (res.payload['alertId'] ?? '').toString();
      final count = res.payload['deliveryCount'] ?? 0;
      _selectedAlertId = id;
      _lastLog = 'Đã phát cảnh báo [$priority] $id tới $count thiết bị.';
      await refreshLiveStatus();
      return _lastLog;
    }
    _lastLog = 'Phát cảnh báo bị từ chối: ${res.payload['code']} — ${res.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> updateAlert({
    required String alertId,
    required String title,
    required String instruction,
  }) async {
    final cli = _client;
    if (cli == null || !_connected) return 'Chưa kết nối server.';
    final res = await cli.request('ALERT_UPDATE', {
      'requestId': _uuid.v4(),
      'alertId': alertId,
      'title': title.trim(),
      'instruction': instruction.trim(),
    });
    if (res.payload['ok'] == true) {
      _lastLog = 'Đã cập nhật rev ${res.payload['revision']} cho $alertId.';
      await refreshLiveStatus();
      return _lastLog;
    }
    _lastLog = 'Cập nhật thất bại: ${res.payload['code']} — ${res.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> cancelAlert(String alertId, {String reason = 'Hủy bởi trực ban'}) async {
    final cli = _client;
    if (cli == null || !_connected) return 'Chưa kết nối server.';
    final res = await cli.request('ALERT_CANCEL', {
      'requestId': _uuid.v4(),
      'alertId': alertId,
      'reason': reason,
    });
    if (res.payload['ok'] == true) {
      _lastLog = 'Đã hủy cảnh báo $alertId (tombstone).';
      await refreshLiveStatus();
      return _lastLog;
    }
    _lastLog = 'Hủy thất bại: ${res.payload['code']} — ${res.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  /// Compound All-Clear pattern (ADR-0002): cancels active alert + publishes 10m INFO ALL_CLEAR.
  Future<String> sendAllClear({
    String? alertId,
    int? floorNumber,
    String? zoneCode,
  }) async {
    final cli = _client;
    if (cli == null || !_connected) return 'Chưa kết nối server.';
    if (alertId != null && alertId.isNotEmpty) {
      await cancelAlert(alertId, reason: 'ALL_CLEAR — Khu vực đã an toàn');
    }
    return publishAlert(
      priority: 'INFO',
      category: 'ALL_CLEAR',
      title: 'BÁO AN TOÀN (ALL-CLEAR) — Khu vực đã trở lại bình thường',
      instruction:
          'Sự cố đã được xử lý an toàn. Nhân viên có thể quay lại làm việc bình thường. (MÔ PHỎNG)',
      floorNumber: floorNumber,
      zoneCode: zoneCode,
      expiresInMinutes: 10,
    );
  }

  Future<void> fetchRollCall(String alertId) async {
    final cli = _client;
    if (cli == null || !_connected || alertId.isEmpty) return;
    _selectedAlertId = alertId;
    final res = await cli.request('ALERT_STATUS', {'alertId': alertId});
    if (res.payload['ok'] == true) {
      final unconf = (res.payload['unconfirmed'] as List? ?? const [])
          .whereType<Map<String, dynamic>>()
          .toList();
      _rollCall = RollCallResult(
        alertId: (res.payload['alertId'] ?? alertId).toString(),
        revision: (res.payload['revision'] as num?)?.toInt() ?? 1,
        state: (res.payload['state'] ?? 'ACTIVE').toString(),
        targeted: (res.payload['targeted'] as num?)?.toInt() ?? 0,
        received: (res.payload['received'] as num?)?.toInt() ?? 0,
        userAcked: (res.payload['userAcked'] as num?)?.toInt() ?? 0,
        failed: (res.payload['failed'] as num?)?.toInt() ?? 0,
        unconfirmed: unconf,
      );
      notifyListeners();
    }
  }

  Future<String> updateReportStatus({
    required String reportId,
    required String status,
    String? operatorNote,
    String? escalatedAlertId,
  }) async {
    final cli = _client;
    if (cli == null || !_connected) return 'Chưa kết nối server.';
    final req = <String, dynamic>{
      'reportId': reportId,
      'status': status,
    };
    if (operatorNote != null && operatorNote.trim().isNotEmpty) {
      req['operatorNote'] = operatorNote.trim();
    }
    if (escalatedAlertId != null && escalatedAlertId.trim().isNotEmpty) {
      req['escalatedAlertId'] = escalatedAlertId.trim();
    }
    final res = await cli.request('REPORT_STATUS_UPDATE', req);
    if (res.payload['ok'] == true) {
      _lastLog = 'Đã cập nhật báo cáo $reportId → $status (đã phản hồi về máy gửi).';
      await refreshLiveStatus();
      return _lastLog;
    }
    _lastLog = 'Không thể cập nhật báo cáo: ${res.payload['code']} — ${res.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  // ---- Sensor Auto-Alert Policy & Countdown Actions ------------------------

  Future<String> updateSensorPolicy({
    required String mode,
    required int countdownSec,
    required String fireScope,
    required String gasScope,
  }) async {
    final cli = _client;
    if (cli == null || !_connected) return 'Chưa kết nối server.';
    final res = await cli.request('ADMIN_QUERY', {
      'kind': 'SENSOR_POLICY_SET',
      'mode': mode,
      'countdownSec': countdownSec,
      'fireScope': fireScope,
      'gasScope': gasScope,
    });
    if (res.payload['ok'] == true) {
      final pol = res.payload['sensorPolicy'];
      if (pol is Map<String, dynamic>) {
        _sensorPolicy = SensorAutoPolicy.fromJson(pol);
      }
      _lastLog = 'Đã cập nhật chính sách cảm biến: $mode ($countdownSec giây · Lửa=$fireScope · Gas=$gasScope).';
      await refreshLiveStatus();
      return _lastLog;
    }
    _lastLog = 'Không thể đổi chế độ cảm biến: ${res.payload['code']} — ${res.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> dismissSensorCountdown(String reportId, {String? operatorNote}) async {
    final cli = _client;
    if (cli == null || !_connected) return 'Chưa kết nối server.';
    final req = <String, dynamic>{
      'kind': 'SENSOR_COUNTDOWN_DISMISS',
      'reportId': reportId,
    };
    if (operatorNote != null && operatorNote.trim().isNotEmpty) {
      req['operatorNote'] = operatorNote.trim();
    }
    final res = await cli.request('ADMIN_QUERY', req);
    if (res.payload['ok'] == true) {
      _lastLog = 'Đã hủy đếm ngược cảm biến (xác nhận báo giả) cho $reportId.';
      await refreshLiveStatus();
      return _lastLog;
    }
    _lastLog = 'Hủy đếm ngược thất bại: ${res.payload['code']} — ${res.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> fireSensorCountdownNow(String reportId) async {
    final cli = _client;
    if (cli == null || !_connected) return 'Chưa kết nối server.';
    final res = await cli.request('ADMIN_QUERY', {
      'kind': 'SENSOR_COUNTDOWN_FIRE',
      'reportId': reportId,
    });
    if (res.payload['ok'] == true) {
      final alertId = (res.payload['alertId'] ?? '').toString();
      if (alertId.isNotEmpty) _selectedAlertId = alertId;
      _lastLog = 'Đã phát cảnh báo khẩn ngay từ cảm biến (alertId=$alertId).';
      await refreshLiveStatus();
      return _lastLog;
    }
    _lastLog = 'Phát cảnh báo thất bại: ${res.payload['code']} — ${res.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  // ---- SYSTEM_ADMIN Operations ---------------------------------------------

  Future<void> refreshAdminAll({String deviceQuery = '', int? deviceFloor}) async {
    if (!isAdmin || _client == null || !_connected) return;
    await Future.wait([
      refreshAdminOverview(),
      refreshAdminUsers(),
      refreshAdminGrants(),
      refreshAdminDevices(query: deviceQuery, floorNumber: deviceFloor),
      refreshAdminAudit(),
    ]);
  }

  Future<void> refreshAdminOverview() async {
    if (!isAdmin || _client == null) return;
    final r = await _client!.request('ADMIN_QUERY', const {'kind': 'OVERVIEW'});
    if (r.payload['ok'] == true) {
      _overview = Map<String, dynamic>.from(r.payload);
      notifyListeners();
    }
  }

  Future<void> refreshAdminUsers() async {
    if (!isAdmin || _client == null) return;
    final r = await _client!.request('ADMIN_QUERY', const {'kind': 'USERS'});
    if (r.payload['ok'] == true) {
      _users = (r.payload['users'] as List? ?? const []).whereType<Map<String, dynamic>>().toList();
      notifyListeners();
    }
  }

  Future<void> refreshAdminGrants() async {
    if (!isAdmin || _client == null) return;
    final r = await _client!.request('ADMIN_QUERY', const {'kind': 'GRANTS'});
    if (r.payload['ok'] == true) {
      _grants =
          (r.payload['grants'] as List? ?? const []).whereType<Map<String, dynamic>>().toList();
      notifyListeners();
    }
  }

  Future<void> refreshAdminDevices({String query = '', int? floorNumber}) async {
    if (!isAdmin || _client == null) return;
    final req = <String, dynamic>{'kind': 'DEVICES', 'limit': 150};
    if (query.trim().isNotEmpty) req['query'] = query.trim();
    if (floorNumber != null && floorNumber > 0) req['floorNumber'] = floorNumber;
    final r = await _client!.request('ADMIN_QUERY', req);
    if (r.payload['ok'] == true) {
      _devices =
          (r.payload['devices'] as List? ?? const []).whereType<Map<String, dynamic>>().toList();
      _devicesTotal = (r.payload['totalCount'] as num?)?.toInt() ?? _devices.length;
      _devicesTruncated = r.payload['truncated'] == true;
      notifyListeners();
    }
  }

  Future<void> refreshAdminAudit({String? action}) async {
    if (!isAdmin || _client == null) return;
    final req = <String, dynamic>{'kind': 'AUDIT', 'limit': 100};
    if (action != null && action.isNotEmpty && action != 'ALL') req['action'] = action;
    final r = await _client!.request('ADMIN_QUERY', req);
    if (r.payload['ok'] == true) {
      _audit = (r.payload['audit'] as List? ?? const []).whereType<Map<String, dynamic>>().toList();
      notifyListeners();
    }
  }

  Future<Map<String, dynamic>> enrollDevice({
    required String deviceCode,
    required int floorNumber,
    required String zoneCode,
  }) async {
    final cli = _client;
    if (cli == null || !isAdmin) return {'ok': false, 'message': 'Cần quyền SYSTEM_ADMIN'};
    final r = await cli.request('ADMIN_DEVICE_ENROLL', {
      'deviceCode': deviceCode.trim(),
      'buildingId': _buildingId,
      'floorNumber': floorNumber,
      'zoneCode': zoneCode.trim(),
    });
    if (r.payload['ok'] == true) {
      _lastLog = 'Đã cấp phát thiết bị mới $deviceCode ($zoneCode).';
      await refreshAdminDevices();
      await refreshAdminOverview();
    }
    return Map<String, dynamic>.from(r.payload);
  }

  Future<String> toggleDevice(String deviceId, bool enabled) async {
    final cli = _client;
    if (cli == null || !isAdmin) return 'Cần quyền SYSTEM_ADMIN';
    final r = await cli.request('ADMIN_DEVICE_TOGGLE', {'deviceId': deviceId, 'enabled': enabled});
    await refreshAdminDevices();
    await refreshAdminOverview();
    _lastLog = r.payload['ok'] == true
        ? 'Đã ${enabled ? 'mở khóa' : 'khóa & ngắt socket'} thiết bị ${r.payload['deviceCode']}.'
        : 'Lỗi: ${r.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> toggleUser(String userId, bool enabled) async {
    final cli = _client;
    if (cli == null || !isAdmin) return 'Cần quyền SYSTEM_ADMIN';
    final r = await cli.request('ADMIN_USER_TOGGLE', {'userId': userId, 'enabled': enabled});
    await refreshAdminUsers();
    _lastLog = r.payload['ok'] == true
        ? 'Đã ${enabled ? 'mở khóa' : 'khóa tức thời'} tài khoản ${r.payload['username']}.'
        : 'Lỗi: ${r.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> approveGrant({required String username, int? floorNumber}) async {
    final cli = _client;
    if (cli == null || !isAdmin) return 'Cần quyền SYSTEM_ADMIN';
    final p = <String, dynamic>{
      'username': username.trim(),
      'buildingId': _buildingId,
      'scope': 'PUBLISH',
    };
    if (floorNumber != null && floorNumber > 0) p['floorNumber'] = floorNumber;
    final r = await cli.request('ADMIN_GRANT_APPROVE', p);
    await refreshAdminGrants();
    _lastLog = r.payload['ok'] == true
        ? 'Đã cấp quyền phát cho $username${floorNumber != null ? ' (Tầng $floorNumber)' : ' (Toàn tòa nhà)'}.'
        : 'Lỗi cấp quyền: ${r.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> revokeGrant(String grantId) async {
    final cli = _client;
    if (cli == null || !isAdmin) return 'Cần quyền SYSTEM_ADMIN';
    final r = await cli.request('ADMIN_GRANT_REVOKE', {'grantId': grantId});
    await refreshAdminGrants();
    _lastLog = r.payload['ok'] == true
        ? 'Đã thu hồi quyền $grantId.'
        : 'Lỗi thu hồi: ${r.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  @override
  void dispose() {
    unawaited(logout());
    super.dispose();
  }
}
