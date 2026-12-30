import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:path/path.dart' as p;

import '../protocol/udp_discovery.dart';
import 'app_update_service.dart';

/// Status of a single Pre-Flight 6-Green-Lights readiness check.
enum PreFlightStatus { idle, checking, pass, warn, fail }

/// Server execution topology selectable from the Desktop Control Center.
enum ServerRunMode { sqliteEdge, postgres, haPrimary, haStandby }

/// One item in the local machine Toolchain Doctor check.
class ToolchainCheckItem {
  const ToolchainCheckItem({
    required this.id,
    required this.name,
    required this.available,
    required this.required,
    this.version = '',
    this.hint = '',
  });

  final String id;
  final String name;
  final bool available;
  final bool required;
  final String version;
  final String hint;
}

/// One item in the 6-Green-Lights Pre-Flight readiness checklist.
class PreFlightCheckItem {
  const PreFlightCheckItem({
    required this.id,
    required this.title,
    required this.status,
    required this.detail,
  });

  final String id;
  final String title;
  final PreFlightStatus status;
  final String detail;
}

class _BridgeHealthProbe {
  const _BridgeHealthProbe({
    required this.reachable,
    this.statusCode = 0,
    this.payload = const {},
    this.error,
  });

  final bool reachable;
  final int statusCode;
  final Map<String, dynamic> payload;
  final String? error;

  bool get ok => reachable && statusCode == 200 && payload['ok'] == true;
}

class _AuditVerifyProbe {
  const _AuditVerifyProbe({
    required this.executed,
    required this.valid,
    this.totalRows = 0,
    this.chainedRows = 0,
    this.headHash = '',
    this.detail = '',
  });

  final bool executed;
  final bool valid;
  final int totalRows;
  final int chainedRows;
  final String headHash;
  final String detail;
}

class _HttpReachProbe {
  const _HttpReachProbe({required this.reachable, this.statusCode = 0, this.body = ''});

  final bool reachable;
  final int statusCode;
  final String body;
}

/// Cross-platform Desktop Host Server & Project Control Center controller
/// (macOS, Windows, Linux):
/// - Locates the local `aegis-ebs` workspace & verifies local toolchain (Java/Maven/Node/Python/PIO/ADB).
/// - Detects current machine LAN IPs & checks/reissues `certs/aegis-server.crt` SAN (preserving Root CA).
/// - Detects both app-managed AND externally-running servers on `:9443/:9445/:5173`.
/// - Starts/Restarts/Stops `aegis-server` (SQLite WAL, PostgreSQL, HA Primary, HA Standby).
/// - Controls virtual Fleet simulator, Clean DB Wipe (`./run demo wipe`), Pre-Flight 6-Green-Lights,
///   Audit Verify / Tamper Sandbox, RMI/Archive inspection, JavaFX launchers, and LAN OTA publishing.
class HostServerController extends ChangeNotifier {
  HostServerController({this.caPemBytes})
      : _preFlightItems = defaultIdlePreFlightItems();

  /// Pinned Internal Root CA (`aegis-ca.crt`) used for loopback HTTPS `:9445` / `:9447`
  /// when the server runs with `--ws-tls`.
  final Uint8List? caPemBytes;

  Process? _serverProcess;
  String _repoPath = '';
  bool _running = false;
  bool _externalServerRunning = false;
  bool _liveBridgeHttps = false;
  bool _busy = false;
  bool _preFlightRunning = false;
  bool _toolchainRunning = false;
  bool _requireMtls = false;
  bool _wsTls = false;
  bool _startDashboard = true;
  bool _lanStatus = true;
  bool _forceBuild = false;
  ServerRunMode _serverMode = ServerRunMode.sqliteEdge;
  String _haPrimaryHost = '127.0.0.1:9448';
  String _pgUrl = 'jdbc:postgresql://127.0.0.1:5432/aegis';
  String _pgUser = 'aegis';
  String _pgPass = 'aegis';
  List<String> _lanIps = const [];
  List<String> _certSans = const [];
  String _liveHaRole = '';
  int? _liveHaEpoch;
  String _liveDbDialect = '';
  int? _liveOnlineDevices;
  int _liveFleetCount = 0;
  int _liveFleetSilentFloor = 0;
  bool _liveWeb3dUp = false;
  String _auditStatus = '';
  String _auditHeadHash = '';
  String _tamperDemoResult = '';
  bool? _tamperDemoOk;
  String _lanUpdateStatus = '';
  bool? _lanUpdateOk;
  String _dbWipeStatus = '';
  bool? _dbWipeOk;
  String _fleetStatus = '';
  bool? _fleetOk;
  String _diagnosticOutput = '';
  bool? _diagnosticOk;
  DateTime? _lastPreFlightAt;
  List<PreFlightCheckItem> _preFlightItems;
  List<ToolchainCheckItem> _toolchainItems = const [];
  final List<String> _logs = [];

  String get repoPath => _repoPath;
  bool get running => _running;
  bool get externalServerRunning => _externalServerRunning;
  bool get liveBridgeHttps => _liveBridgeHttps;
  bool get isServerActive => _running || _externalServerRunning;
  bool get isExternalServer => !_running && _externalServerRunning;
  bool get busy => _busy;
  bool get preFlightRunning => _preFlightRunning;
  bool get toolchainRunning => _toolchainRunning;
  bool get requireMtls => _requireMtls;
  bool get wsTls => _wsTls;
  bool get startDashboard => _startDashboard;
  bool get lanStatus => _lanStatus;
  bool get forceBuild => _forceBuild;
  ServerRunMode get serverMode => _serverMode;
  String get haPrimaryHost => _haPrimaryHost;
  String get pgUrl => _pgUrl;
  String get pgUser => _pgUser;
  String get pgPass => _pgPass;
  List<String> get lanIps => _lanIps;
  List<String> get certSans => _certSans;
  String get liveHaRole => _liveHaRole;
  int? get liveHaEpoch => _liveHaEpoch;
  String get liveDbDialect => _liveDbDialect;
  int? get liveOnlineDevices => _liveOnlineDevices;
  int get liveFleetCount => _liveFleetCount;
  int get liveFleetSilentFloor => _liveFleetSilentFloor;
  bool get liveWeb3dUp => _liveWeb3dUp;
  String get auditStatus => _auditStatus;
  String get auditHeadHash => _auditHeadHash;
  String get tamperDemoResult => _tamperDemoResult;
  bool? get tamperDemoOk => _tamperDemoOk;
  String get lanUpdateStatus => _lanUpdateStatus;
  bool? get lanUpdateOk => _lanUpdateOk;
  String get dbWipeStatus => _dbWipeStatus;
  bool? get dbWipeOk => _dbWipeOk;
  String get fleetStatus => _fleetStatus;
  bool? get fleetOk => _fleetOk;
  String get diagnosticOutput => _diagnosticOutput;
  bool? get diagnosticOk => _diagnosticOk;
  DateTime? get lastPreFlightAt => _lastPreFlightAt;
  List<PreFlightCheckItem> get preFlightItems => List.unmodifiable(_preFlightItems);
  List<ToolchainCheckItem> get toolchainItems => List.unmodifiable(_toolchainItems);
  List<String> get logs => List.unmodifiable(_logs);
  String get allLogsText => _logs.join('\n');

  int get preFlightPassCount =>
      _preFlightItems.where((item) => item.status == PreFlightStatus.pass).length;

  bool get allPreFlightGreen =>
      _preFlightItems.length == 6 && preFlightPassCount == 6;

  String get primaryLanIp => _lanIps.isNotEmpty ? _lanIps.first : '127.0.0.1';

  /// LAN URL for the built-in browser Web Client (`http(s)://<IP>:9445/client`).
  String get webClientUrl => buildWebClientUrl(
        primaryLanIp,
        useHttps: _wsTls || _liveBridgeHttps,
      );

  static String buildWebClientUrl(
    String host, {
    int bridgePort = 9445,
    bool useHttps = false,
  }) {
    final cleanHost = host.trim().isEmpty ? '127.0.0.1' : host.trim();
    final scheme = useHttps ? 'https' : 'http';
    return '$scheme://$cleanHost:$bridgePort/client';
  }

  /// Builds a loopback Bridge/API URI honoring active TLS mode (`--ws-tls`).
  static Uri buildLoopbackBridgeUri(
    String path, {
    required bool useHttps,
    int port = 9445,
  }) {
    final scheme = useHttps ? 'https' : 'http';
    final normalizedPath = path.startsWith('/') ? path : '/$path';
    return Uri.parse('$scheme://127.0.0.1:$port$normalizedPath');
  }

  /// True when every active LAN IP on this Mac is already present in `aegis-server.crt` SAN.
  bool get allLanIpsInCertSan {
    if (_lanIps.isEmpty) return true;
    return _lanIps.every((ip) => _certSans.contains(ip));
  }

  static List<PreFlightCheckItem> defaultIdlePreFlightItems({
    PreFlightStatus status = PreFlightStatus.idle,
    String detail = 'Chưa kiểm tra — bấm "Kiểm tra sẵn sàng".',
  }) {
    return [
      PreFlightCheckItem(
        id: 'lan_ip',
        title: '1. IP LAN máy Mac',
        status: status,
        detail: detail,
      ),
      PreFlightCheckItem(
        id: 'tls_san',
        title: '2. TLS SAN & Root CA',
        status: status,
        detail: detail,
      ),
      PreFlightCheckItem(
        id: 'server_bridge',
        title: '3. Server :9443 & Bridge :9445',
        status: status,
        detail: detail,
      ),
      PreFlightCheckItem(
        id: 'audit_chain',
        title: '4. Chuỗi Audit SHA-256',
        status: status,
        detail: detail,
      ),
      PreFlightCheckItem(
        id: 'web_3d',
        title: '5. Web 3D Digital Twin (:5173)',
        status: status,
        detail: detail,
      ),
      PreFlightCheckItem(
        id: 'online_devices',
        title: '6. Thiết bị đang ONLINE',
        status: status,
        detail: detail,
      ),
    ];
  }

  Future<void> initialize({String? savedRepoPath}) async {
    _repoPath = await _detectRepoPath(savedRepoPath);
    await Future.wait([
      refreshNetworkAndCert(),
      refreshLiveStatus(),
    ]);
  }

  Future<void> setRepoPath(String path) async {
    _repoPath = path.trim();
    await Future.wait([
      refreshNetworkAndCert(),
      refreshLiveStatus(),
    ]);
  }

  void setOptions({
    bool? requireMtls,
    bool? wsTls,
    bool? startDashboard,
    bool? lanStatus,
    bool? forceBuild,
    ServerRunMode? serverMode,
    String? haPrimaryHost,
    String? pgUrl,
    String? pgUser,
    String? pgPass,
  }) {
    if (requireMtls != null) _requireMtls = requireMtls;
    if (wsTls != null) _wsTls = wsTls;
    if (startDashboard != null) _startDashboard = startDashboard;
    if (lanStatus != null) _lanStatus = lanStatus;
    if (forceBuild != null) _forceBuild = forceBuild;
    if (serverMode != null) _serverMode = serverMode;
    if (haPrimaryHost != null) _haPrimaryHost = haPrimaryHost.trim();
    if (pgUrl != null) _pgUrl = pgUrl.trim();
    if (pgUser != null) _pgUser = pgUser.trim();
    if (pgPass != null) _pgPass = pgPass;
    notifyListeners();
  }

  void clearLogs() {
    _logs.clear();
    notifyListeners();
  }

  void appendExternalLog(String line) => _appendLog(line);

  Future<void> refreshNetworkAndCert() async {
    _lanIps = await UdpDiscoveryService.detectLocalLanIps();
    _certSans = await _readCertSanIps();
    notifyListeners();
  }

  /// Probes local ports (`:9443`, `:9445/api/health`, `:5173`, `:9447/metrics`)
  /// so the Desktop Control Center detects externally started servers & live fleet state automatically.
  /// Never calls unauthenticated `/api/fleet/stats` (fleet count comes from `/api/health`).
  Future<void> refreshLiveStatus() async {
    final results = await Future.wait<Object?>([
      _probeTcpPort('127.0.0.1', 9443), // 0
      _probeBridgeHealth(), // 1
      _probeWeb3dDashboard(), // 2
      _probePrometheusMetrics(), // 3
    ]);
    final tcp9443 = results[0]! as bool;
    final bridge = results[1]! as _BridgeHealthProbe;
    final web3d = results[2]! as _HttpReachProbe;
    final metrics = results[3]! as _HttpReachProbe;

    _externalServerRunning = !_running && (tcp9443 || bridge.ok);
    _liveWeb3dUp = web3d.reachable && web3d.statusCode >= 200 && web3d.statusCode < 400;

    if (bridge.ok) {
      _liveHaRole = (bridge.payload['haRole'] ?? '').toString();
      _liveHaEpoch = (bridge.payload['haEpoch'] as num?)?.toInt();
      _liveDbDialect = (bridge.payload['dbDialect'] ?? '').toString();
      final head = (bridge.payload['auditHeadHash'] ?? '').toString().trim();
      if (head.isNotEmpty) _auditHeadHash = head;
      _liveFleetCount = (bridge.payload['fleetCount'] as num?)?.toInt() ?? 0;
    } else if (!tcp9443) {
      _liveHaRole = '';
      _liveHaEpoch = null;
      _liveDbDialect = '';
      _liveFleetCount = 0;
      _liveFleetSilentFloor = 0;
      _liveBridgeHttps = false;
    }

    _liveOnlineDevices = metrics.reachable
        ? parsePrometheusGauge(metrics.body, 'aegis_devices_online')
        : null;
    notifyListeners();
  }

  /// Runs all 6 Pre-Flight readiness checks concurrently in parallel.
  Future<List<PreFlightCheckItem>> runPreFlightCheck() async {
    if (_preFlightRunning) return preFlightItems;
    _preFlightRunning = true;
    _preFlightItems = defaultIdlePreFlightItems(
      status: PreFlightStatus.checking,
      detail: 'Đang kiểm tra trực tiếp...',
    );
    notifyListeners();

    try {
      final results = await Future.wait<Object?>([
        UdpDiscoveryService.detectLocalLanIps(), // 0
        _readCertSanIps(), // 1
        _rootCaExists(), // 2
        _probeTcpPort('127.0.0.1', 9443), // 3
        _probeBridgeHealth(), // 4
        _probeAuditChain(), // 5
        _probeWeb3dDashboard(), // 6
        _probePrometheusMetrics(), // 7
      ]);

      final lanIps = results[0]! as List<String>;
      final certSans = results[1]! as List<String>;
      final hasRootCa = results[2]! as bool;
      final tcp9443Ok = results[3]! as bool;
      final bridge = results[4]! as _BridgeHealthProbe;
      final audit = results[5]! as _AuditVerifyProbe;
      final web3d = results[6]! as _HttpReachProbe;
      final metrics = results[7]! as _HttpReachProbe;

      _lanIps = lanIps;
      _certSans = certSans;

      final bridgeAuditHead = (bridge.payload['auditHeadHash'] ?? '').toString().trim();
      if (audit.headHash.isNotEmpty) {
        _auditHeadHash = audit.headHash;
      } else if (bridgeAuditHead.isNotEmpty) {
        _auditHeadHash = bridgeAuditHead;
      }
      if (audit.executed) {
        _auditStatus = audit.valid
            ? 'VALID — ${audit.chainedRows}/${audit.totalRows} bản ghi${_auditHeadHash.isNotEmpty ? ' (${_shortHash(_auditHeadHash)})' : ''}'
            : 'CẢNH BÁO — ${audit.detail}';
      }

      final onlineDevices = metrics.reachable
          ? parsePrometheusGauge(metrics.body, 'aegis_devices_online')
          : null;
      final openSessions = metrics.reachable
          ? parsePrometheusGauge(metrics.body, 'aegis_sessions_open')
          : null;
      final fleetCount = (bridge.payload['fleetCount'] as num?)?.toInt();

      _preFlightItems = evaluatePreFlightResults(
        lanIps: lanIps,
        certSans: certSans,
        rootCaPresent: hasRootCa,
        tcp9443Ok: tcp9443Ok,
        bridgeOk: bridge.ok,
        bridgeHaRole: (bridge.payload['haRole'] ?? '').toString(),
        bridgeHaEpoch: (bridge.payload['haEpoch'] as num?)?.toInt(),
        bridgeDbDialect: (bridge.payload['dbDialect'] ?? '').toString(),
        auditExecuted: audit.executed,
        auditValid: audit.valid,
        auditTotalRows: audit.totalRows,
        auditChainedRows: audit.chainedRows,
        auditHeadHash: _auditHeadHash,
        auditDetail: audit.detail,
        web3dReachable: web3d.reachable && web3d.statusCode >= 200 && web3d.statusCode < 400,
        web3dStatusCode: web3d.statusCode,
        onlineDevices: onlineDevices,
        openSessions: openSessions,
        fleetCount: fleetCount,
      );
      _lastPreFlightAt = DateTime.now();

      final passCount = preFlightPassCount;
      _appendLog('🚦 Pre-Flight 6 Đèn xanh: $passCount/6 đạt chuẩn '
          '(${_preFlightItems.map((e) => '${e.id}=${e.status.name}').join(', ')}).');
      return preFlightItems;
    } finally {
      _preFlightRunning = false;
      notifyListeners();
    }
  }

  /// Pure deterministic evaluator for the 6 Pre-Flight readiness checks (unit-testable).
  static List<PreFlightCheckItem> evaluatePreFlightResults({
    required List<String> lanIps,
    required List<String> certSans,
    required bool rootCaPresent,
    required bool tcp9443Ok,
    required bool bridgeOk,
    String bridgeHaRole = '',
    int? bridgeHaEpoch,
    String bridgeDbDialect = '',
    required bool auditExecuted,
    required bool auditValid,
    int auditTotalRows = 0,
    int auditChainedRows = 0,
    String auditHeadHash = '',
    String auditDetail = '',
    required bool web3dReachable,
    int web3dStatusCode = 0,
    int? onlineDevices,
    int? openSessions,
    int? fleetCount,
  }) {
    // 1. Mac LAN IP detected
    final lanItem = lanIps.isNotEmpty
        ? PreFlightCheckItem(
            id: 'lan_ip',
            title: '1. IP LAN máy Mac',
            status: PreFlightStatus.pass,
            detail: 'Đã phát hiện IP LAN: ${lanIps.join(', ')}',
          )
        : const PreFlightCheckItem(
            id: 'lan_ip',
            title: '1. IP LAN máy Mac',
            status: PreFlightStatus.warn,
            detail: 'Chỉ có loopback 127.0.0.1 — hãy kết nối Wi-Fi hoặc Hotspot.',
          );

    // 2. TLS SAN contains current LAN IP(s) preserving Root CA
    final missingIps = lanIps.where((ip) => !certSans.contains(ip)).toList();
    final PreFlightCheckItem sanItem;
    if (certSans.isEmpty || !rootCaPresent) {
      sanItem = PreFlightCheckItem(
        id: 'tls_san',
        title: '2. TLS SAN & Root CA',
        status: PreFlightStatus.fail,
        detail: !rootCaPresent
            ? 'Thiếu certs/aegis-ca.crt — cần khởi tạo chứng chỉ bằng gen-server-cert.sh.'
            : 'Chưa đọc được SAN từ certs/aegis-server.crt.',
      );
    } else if (lanIps.isEmpty) {
      sanItem = PreFlightCheckItem(
        id: 'tls_san',
        title: '2. TLS SAN & Root CA',
        status: PreFlightStatus.warn,
        detail: 'Root CA OK · SAN: ${certSans.join(', ')} (chưa có IP LAN để đối chiếu).',
      );
    } else if (missingIps.isEmpty) {
      sanItem = PreFlightCheckItem(
        id: 'tls_san',
        title: '2. TLS SAN & Root CA',
        status: PreFlightStatus.pass,
        detail: 'SAN khớp đủ IP (${certSans.join(', ')}) · Root CA aegis-ca.crt giữ nguyên.',
      );
    } else {
      sanItem = PreFlightCheckItem(
        id: 'tls_san',
        title: '2. TLS SAN & Root CA',
        status: PreFlightStatus.warn,
        detail: 'Thiếu IP ${missingIps.join(', ')} trong SAN (${certSans.join(', ')}) — bấm "Cập nhật SAN".',
      );
    }

    // 3. aegis-server TCP :9443 + Bridge HTTP :9445/api/health
    final PreFlightCheckItem serverItem;
    if (tcp9443Ok && bridgeOk) {
      final metaParts = <String>[
        if (bridgeHaRole.isNotEmpty)
          '$bridgeHaRole${bridgeHaEpoch != null ? ' epoch=$bridgeHaEpoch' : ''}',
        if (bridgeDbDialect.isNotEmpty) bridgeDbDialect,
      ];
      final suffix = metaParts.isEmpty ? '' : ' (${metaParts.join(' · ')})';
      serverItem = PreFlightCheckItem(
        id: 'server_bridge',
        title: '3. Server :9443 & Bridge :9445',
        status: PreFlightStatus.pass,
        detail: 'TCP :9443 OK · Bridge /api/health OK$suffix',
      );
    } else if (tcp9443Ok || bridgeOk) {
      serverItem = PreFlightCheckItem(
        id: 'server_bridge',
        title: '3. Server :9443 & Bridge :9445',
        status: PreFlightStatus.warn,
        detail: tcp9443Ok
            ? 'TLS :9443 mở nhưng Bridge :9445/api/health chưa phản hồi.'
            : 'Bridge :9445 phản hồi nhưng TCP :9443 chưa mở.',
      );
    } else {
      serverItem = const PreFlightCheckItem(
        id: 'server_bridge',
        title: '3. Server :9443 & Bridge :9445',
        status: PreFlightStatus.fail,
        detail: 'Server chưa chạy — bấm "Khởi động Server (SQLite WAL)".',
      );
    }

    // 4. SHA-256 Audit Chain VALID
    final PreFlightCheckItem auditItem;
    if (!auditExecuted) {
      auditItem = PreFlightCheckItem(
        id: 'audit_chain',
        title: '4. Chuỗi Audit SHA-256',
        status: PreFlightStatus.fail,
        detail: auditDetail.isNotEmpty
            ? auditDetail
            : 'Không thể chạy ./run verify-audit --json (kiểm tra thư mục repo).',
      );
    } else if (auditValid) {
      final headPart = auditHeadHash.isNotEmpty ? ' · head=${_shortHash(auditHeadHash)}' : '';
      final rowsPart = auditTotalRows > 0 ? '$auditChainedRows/$auditTotalRows bản ghi' : 'chuỗi sạch';
      auditItem = PreFlightCheckItem(
        id: 'audit_chain',
        title: '4. Chuỗi Audit SHA-256',
        status: PreFlightStatus.pass,
        detail: 'VALID ($rowsPart$headPart)',
      );
    } else {
      auditItem = PreFlightCheckItem(
        id: 'audit_chain',
        title: '4. Chuỗi Audit SHA-256',
        status: PreFlightStatus.fail,
        detail: auditDetail.isNotEmpty ? 'BROKEN — $auditDetail' : 'Chuỗi Audit SHA-256 không hợp lệ!',
      );
    }

    // 5. Web 3D Digital Twin http://localhost:5173
    final web3dItem = web3dReachable
        ? PreFlightCheckItem(
            id: 'web_3d',
            title: '5. Web 3D Digital Twin (:5173)',
            status: PreFlightStatus.pass,
            detail: 'Sẵn sàng tại http://localhost:5173 (HTTP $web3dStatusCode)',
          )
        : const PreFlightCheckItem(
            id: 'web_3d',
            title: '5. Web 3D Digital Twin (:5173)',
            status: PreFlightStatus.fail,
            detail: 'Chưa truy cập được http://localhost:5173 — bật "Chạy kèm Web 3D Twin".',
          );

    // 6. Online devices count from Bridge health / Prometheus metrics
    final effectiveOnline = onlineDevices ?? fleetCount;
    final PreFlightCheckItem devicesItem;
    if (!bridgeOk && onlineDevices == null) {
      devicesItem = const PreFlightCheckItem(
        id: 'online_devices',
        title: '6. Thiết bị đang ONLINE',
        status: PreFlightStatus.fail,
        detail: 'Chưa đọc được trạng thái thiết bị vì Bridge :9445 chưa phản hồi.',
      );
    } else if ((effectiveOnline ?? 0) > 0) {
      final extra = <String>[
        if (openSessions != null) 'phiên TLS: $openSessions',
        if (fleetCount != null && fleetCount > 0) 'fleet ảo: $fleetCount',
      ];
      final suffix = extra.isEmpty ? '' : ' (${extra.join(' · ')})';
      devicesItem = PreFlightCheckItem(
        id: 'online_devices',
        title: '6. Thiết bị đang ONLINE',
        status: PreFlightStatus.pass,
        detail: '$effectiveOnline thiết bị đang ONLINE$suffix',
      );
    } else {
      devicesItem = const PreFlightCheckItem(
        id: 'online_devices',
        title: '6. Thiết bị đang ONLINE',
        status: PreFlightStatus.warn,
        detail: '0 thiết bị ONLINE — kết nối Laptop/Điện thoại/ESP32 hoặc bật Fleet.',
      );
    }

    return [lanItem, sanItem, serverItem, auditItem, web3dItem, devicesItem];
  }

  /// Extracts a JSON object from CLI stdout even if surrounding log lines exist.
  static Map<String, dynamic>? tryExtractJsonObject(String text) {
    final trimmed = text.trim();
    if (trimmed.isEmpty) return null;
    try {
      final direct = jsonDecode(trimmed);
      if (direct is Map<String, dynamic>) return direct;
    } catch (_) {}
    final start = trimmed.indexOf('{');
    final end = trimmed.lastIndexOf('}');
    if (start >= 0 && end > start) {
      try {
        final sub = jsonDecode(trimmed.substring(start, end + 1));
        if (sub is Map<String, dynamic>) return sub;
      } catch (_) {}
    }
    return null;
  }

  /// Parses an integer gauge value from Prometheus exposition text (e.g. `aegis_devices_online 3`).
  static int? parsePrometheusGauge(String body, String metricName) {
    for (final rawLine in body.split('\n')) {
      final line = rawLine.trim();
      if (line.isEmpty || line.startsWith('#')) continue;
      if (line.startsWith('$metricName ')) {
        final valStr = line.substring(metricName.length).trim().split(RegExp(r'\s+')).first;
        final asNum = num.tryParse(valStr);
        if (asNum != null) return asNum.toInt();
      }
    }
    return null;
  }

  static String _shortHash(String hash) {
    if (hash.length <= 14) return hash;
    return '${hash.substring(0, 14)}…';
  }

  /// Runs `./run demo tamper-check` on a temporary sandbox copy of SQLite DB (live DB untouched!).
  Future<bool> runAuditTamperDemo() async {
    if (_repoPath.isEmpty) {
      _tamperDemoOk = false;
      _tamperDemoResult = 'Chưa tìm thấy thư mục dự án aegis-ebs.';
      _appendLog('✕ Demo Tamper Sandbox: $_tamperDemoResult');
      notifyListeners();
      return false;
    }
    _busy = true;
    _tamperDemoResult = 'Đang chạy sandbox sửa 1 byte trên bản sao tạm (DB gốc giữ nguyên)...';
    _tamperDemoOk = null;
    notifyListeners();
    try {
      _appendLog('🧪 Bắt đầu Demo sửa 1 byte Audit (Sandbox): ./run demo tamper-check');
      final res = await Process.run(
        launcherExecutable(),
        buildLauncherInvocation(_repoPath, ['demo', 'tamper-check']),
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      final combined = '${res.stdout}\n${res.stderr}';
      final lines = combined
          .split('\n')
          .map((l) => l.trim())
          .where((l) => l.isNotEmpty)
          .toList();
      for (final line in lines) {
        _appendLog(line);
      }
      final ok = res.exitCode == 0;
      _tamperDemoOk = ok;
      final highlight = lines.reversed.firstWhere(
        (l) =>
            l.contains('BROKEN') ||
            l.contains('PASS') ||
            l.contains('VALID') ||
            l.contains('untouched') ||
            l.contains('nguyên vẹn'),
        orElse: () => lines.isNotEmpty ? lines.last : '',
      );
      _tamperDemoResult = ok
          ? 'PASS — Phát hiện sai lệch 1 byte trên bản sao tạm & DB gốc còn nguyên vẹn.${highlight.isNotEmpty ? ' ($highlight)' : ''}'
          : 'FAIL (exit ${res.exitCode})${highlight.isNotEmpty ? ' — $highlight' : ''}';
      return ok;
    } catch (e) {
      _tamperDemoOk = false;
      _tamperDemoResult = 'Lỗi chạy tamper-check: $e';
      _appendLog('✕ $_tamperDemoResult');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  /// Re-signs ONLY `aegis-server.p12/.crt` with current Mac LAN IP(s), preserving `aegis-ca.crt`!
  Future<bool> reissueServerCertForCurrentNetwork() async {
    if (_repoPath.isEmpty) {
      _appendLog('✕ Chưa tìm thấy thư mục mã nguồn aegis-ebs.');
      return false;
    }
    _busy = true;
    notifyListeners();
    try {
      await refreshNetworkAndCert();
      final args = <String>[
        p.join(_repoPath, 'scripts', 'gen-server-cert.sh'),
        'certs',
        'aegis-demo',
        '--reissue-server',
      ];
      for (final ip in _lanIps) {
        args.addAll(['--extra-san', 'ip:$ip']);
      }
      _appendLog('🔐 Đang cập nhật SAN chứng chỉ server cho IP ${_lanIps.join(', ')} (giữ nguyên Root CA)...');
      final res = await Process.run(
        _bashExecutable(),
        args,
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      for (final line in '${res.stdout}\n${res.stderr}'.split('\n')) {
        if (line.trim().isNotEmpty) _appendLog(line.trim());
      }
      await refreshNetworkAndCert();
      if (res.exitCode == 0) {
        _appendLog('✓ Đã cập nhật SAN thành công (Root CA aegis-ca.crt giữ nguyên, app không cần cài lại).');
        return true;
      }
      _appendLog('✕ Lỗi cập nhật SAN (exit ${res.exitCode}).');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  static String _bashExecutable() {
    if (!Platform.isWindows) return '/bin/bash';
    const candidates = [
      r'C:\Program Files\Git\bin\bash.exe',
      r'C:\Program Files\Git\usr\bin\bash.exe',
      r'C:\Program Files (x86)\Git\bin\bash.exe',
    ];
    for (final c in candidates) {
      if (File(c).existsSync()) return c;
    }
    return 'bash';
  }

  /// Cross-platform shell launcher invocation (`./run` on macOS/Linux, `run.cmd` on Windows).
  static String launcherExecutable({bool? isWindows}) =>
      (isWindows ?? Platform.isWindows) ? 'cmd.exe' : '/bin/bash';

  /// Executable used by `startServer()`.
  /// Uses direct `mvn` (no shell interpolation) for headless POSIX SQLite launches (mitigates APP-10).
  static String startServerExecutable({
    required bool startDashboard,
    ServerRunMode mode = ServerRunMode.sqliteEdge,
    bool? isWindows,
  }) {
    final win = isWindows ?? Platform.isWindows;
    if (!win && !startDashboard && mode == ServerRunMode.sqliteEdge) {
      return 'mvn';
    }
    return launcherExecutable(isWindows: win);
  }

  /// Builds cross-platform arguments to invoke `./run <subArgs...>` (pure & unit-testable).
  static List<String> buildLauncherInvocation(
    String repoPath,
    List<String> subArgs, {
    bool? isWindows,
  }) {
    if (isWindows ?? Platform.isWindows) {
      return <String>['/c', p.join(repoPath, 'run.cmd'), ...subArgs];
    }
    return <String>[p.join(repoPath, 'run'), ...subArgs];
  }

  /// Builds exact launch arguments for `startServer()` (pure & unit-testable).
  /// Preserves exact bash `./run` contract on macOS/Linux, `run.cmd` on Windows, and uses direct
  /// `mvn` argument arrays (zero shell string interpolation) for headless POSIX SQLite mode.
  static List<String> buildStartServerArgs({
    required String repoPath,
    required bool startDashboard,
    required bool lanStatus,
    required bool wsTls,
    required bool requireMtls,
    ServerRunMode mode = ServerRunMode.sqliteEdge,
    String haPrimaryHost = '127.0.0.1:9448',
    bool forceBuild = false,
    bool isWindows = false,
  }) {
    if (mode == ServerRunMode.haStandby) {
      final host = haPrimaryHost.trim().isEmpty ? '127.0.0.1:9448' : haPrimaryHost.trim();
      final sub = <String>[
        'ha-standby',
        host,
        if (lanStatus) '--lan-status',
        if (wsTls) '--ws-tls',
        if (requireMtls) '--require-mtls',
      ];
      return buildLauncherInvocation(repoPath, sub, isWindows: isWindows);
    }

    if (startDashboard || mode != ServerRunMode.sqliteEdge) {
      final sub = <String>[
        if (mode == ServerRunMode.postgres) 'postgres',
        if (mode == ServerRunMode.haPrimary) 'ha-primary',
        lanStatus ? '--lan-status' : '--loopback-only',
        if (wsTls) '--ws-tls',
        if (requireMtls) '--require-mtls',
        if (forceBuild) '--build',
      ];
      return buildLauncherInvocation(repoPath, sub, isWindows: isWindows);
    }

    if (isWindows) {
      return buildLauncherInvocation(
        repoPath,
        [
          lanStatus ? '--lan-status' : '--loopback-only',
          if (wsTls) '--ws-tls',
          if (requireMtls) '--require-mtls',
          if (forceBuild) '--build',
        ],
        isWindows: true,
      );
    }

    final execArgs = <String>[
      '--db',
      'aegis.db',
      '--keystore',
      'certs/aegis-server.p12',
      '--storepass',
      'aegis-demo',
      '--truststore',
      'certs/aegis-truststore.p12',
      '--trustpass',
      'aegis-demo',
      '--bridge-port',
      '9445',
      if (lanStatus) '--lan-status',
      if (wsTls) '--ws-tls',
      if (requireMtls) '--require-mtls',
    ];
    return <String>[
      '-q',
      '-pl',
      'aegis-server',
      'exec:java',
      '-Dexec.mainClass=aegis.server.ServerMain',
      '-Dexec.args=${execArgs.join(' ')}',
    ];
  }

  Map<String, String> _serverEnv() {
    final env = _hostEnv();
    if (_serverMode == ServerRunMode.postgres) {
      if (_pgUrl.isNotEmpty) env['AEGIS_PG_URL'] = _pgUrl;
      if (_pgUser.isNotEmpty) env['AEGIS_PG_USER'] = _pgUser;
      if (_pgPass.isNotEmpty) env['AEGIS_PG_PASS'] = _pgPass;
    }
    return env;
  }

  Future<void> startServer() async {
    if (_running || _busy) return;
    if (_repoPath.isEmpty || !await File(p.join(_repoPath, 'run')).exists()) {
      _appendLog('✕ Không tìm thấy tệp ./run tại "$_repoPath". Hãy chọn đúng thư mục repo aegis-ebs.');
      notifyListeners();
      return;
    }
    if (_externalServerRunning) {
      _appendLog('ℹ Server đang chạy sẵn từ bên ngoài trên :9443 — hãy bấm "Khởi động lại" hoặc "Dừng Server" trước.');
      notifyListeners();
      return;
    }
    _busy = true;
    notifyListeners();
    try {
      await refreshNetworkAndCert();
      if (!allLanIpsInCertSan) {
        _appendLog('⚡ Phát hiện IP mạng mới (${_lanIps.join(', ')}) chưa có trong SAN → tự động cập nhật SAN...');
        final ok = await reissueServerCertForCurrentNetwork();
        if (!ok) {
          _busy = false;
          notifyListeners();
          return;
        }
      }

      final args = buildStartServerArgs(
        repoPath: _repoPath,
        startDashboard: _startDashboard,
        lanStatus: _lanStatus,
        wsTls: _wsTls,
        requireMtls: _requireMtls,
        mode: _serverMode,
        haPrimaryHost: _haPrimaryHost,
        forceBuild: _forceBuild,
        isWindows: Platform.isWindows,
      );

      final modeName = switch (_serverMode) {
        ServerRunMode.sqliteEdge => 'SQLite WAL',
        ServerRunMode.postgres => 'PostgreSQL',
        ServerRunMode.haPrimary => 'HA Primary :9448',
        ServerRunMode.haStandby => 'HA Standby -> $_haPrimaryHost',
      };
      _appendLog('🚀 Khởi động AEGIS-EBS Server ($modeName · LAN IP: $primaryLanIp)...');
      final proc = await Process.start(
        startServerExecutable(
          startDashboard: _startDashboard,
          mode: _serverMode,
          isWindows: Platform.isWindows,
        ),
        args,
        workingDirectory: _repoPath,
        environment: _serverEnv(),
      );
      _serverProcess = proc;
      _running = true;
      _externalServerRunning = false;
      _busy = false;
      notifyListeners();

      proc.stdout.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendLog);
      proc.stderr.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendLog);
      unawaited(Future<void>.delayed(const Duration(seconds: 3), refreshLiveStatus));
      unawaited(proc.exitCode.then((code) {
        if (_serverProcess == proc) {
          _serverProcess = null;
          _running = false;
          _appendLog('⏹ Server đã dừng (exit $code).');
          notifyListeners();
          unawaited(refreshLiveStatus());
        }
      }));
    } catch (e) {
      _busy = false;
      _running = false;
      _appendLog('✕ Không thể khởi động server: $e');
      notifyListeners();
    }
  }

  /// Stops either the app-managed server OR an externally-started local `aegis-server` instance.
  Future<void> stopServer({bool includeExternal = true}) async {
    final proc = _serverProcess;
    if (proc == null && (!includeExternal || !_externalServerRunning)) return;
    _busy = true;
    notifyListeners();
    try {
      _appendLog('⏹ Đang dừng AEGIS-EBS Server${proc == null ? ' (tiến trình ngoài)' : ''}...');
      if (proc != null) {
        proc.kill(ProcessSignal.sigint);
        await Future<void>.delayed(const Duration(milliseconds: 1400));
        if (_serverProcess == proc) {
          proc.kill(ProcessSignal.sigterm);
        }
      }
      // Clean up child/external ServerMain & Vite dev server spawned by ./run
      try {
        if (Platform.isWindows) {
          await Process.run('powershell', [
            '-NoProfile',
            '-Command',
            'Get-CimInstance Win32_Process | Where-Object { \$_.CommandLine -match "aegis\\.server\\.ServerMain" } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force -ErrorAction SilentlyContinue }',
          ]);
        } else {
          await Process.run('/bin/bash', [
            '-lc',
            'pkill -f "aegis.server.ServerMain" 2>/dev/null || true; '
                'pkill -f "aegis-dashboard.*vite" 2>/dev/null || true',
          ]);
        }
      } catch (_) {}
      _serverProcess = null;
      _running = false;
      _externalServerRunning = false;
      await Future<void>.delayed(const Duration(milliseconds: 500));
      await refreshLiveStatus();
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  /// Gracefully stops any running local server and immediately starts a fresh instance.
  Future<void> restartServer() async {
    if (_busy) return;
    _appendLog('🔄 Khởi động lại AEGIS-EBS Server...');
    if (isServerActive) {
      await stopServer(includeExternal: true);
      for (var i = 0; i < 8; i++) {
        if (!await _probeTcpPort('127.0.0.1', 9443)) break;
        await Future<void>.delayed(const Duration(milliseconds: 500));
      }
    }
    await startServer();
  }

  Future<void> _openExternalTarget(String target, String label) async {
    try {
      if (target.startsWith('http://') || target.startsWith('https://')) {
        await AppUpdateService.openExternalUrl(target);
        return;
      }
      if (Platform.isMacOS) {
        await Process.run('open', [target]);
      } else if (Platform.isWindows) {
        await Process.run('explorer.exe', [target]);
      } else {
        await Process.run('xdg-open', [target]);
      }
    } catch (e) {
      _appendLog('✕ Không mở được $label: $e');
    }
  }

  Future<void> openWeb3dDashboard() => _openExternalTarget('http://localhost:5173', 'Web 3D Twin');

  Future<void> openWebClient() => _openExternalTarget(webClientUrl, 'Web Client');

  Future<void> openRepoFolder() async {
    if (_repoPath.isEmpty) {
      _appendLog('✕ Chưa cấu hình thư mục dự án aegis-ebs.');
      return;
    }
    await _openExternalTarget(_repoPath, 'thư mục dự án');
  }

  /// Launches the JavaFX Employee Workstation (`./run client`) in a separate background process.
  Future<void> launchJavaFxClient() async {
    if (_repoPath.isEmpty) return;
    _appendLog('🖥 Đang mở JavaFX Employee Client (./run client)...');
    try {
      final proc = await Process.start(
        launcherExecutable(),
        buildLauncherInvocation(_repoPath, ['client']),
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      proc.stderr.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendLog);
    } catch (e) {
      _appendLog('✕ Không mở được JavaFX Client: $e');
    }
  }

  /// Launches the JavaFX Operator & Admin Console (`./run operator-ui`) in a separate process.
  Future<void> launchJavaFxOperatorUi() async {
    if (_repoPath.isEmpty) return;
    _appendLog('🎛 Đang mở JavaFX Operator UI (./run operator-ui)...');
    try {
      final proc = await Process.start(
        launcherExecutable(),
        buildLauncherInvocation(_repoPath, ['operator-ui']),
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      proc.stderr.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendLog);
    } catch (e) {
      _appendLog('✕ Không mở được JavaFX Operator UI: $e');
    }
  }

  // ---- Direct Virtual Fleet Simulator Control (:9445) ----------------------

  Future<bool> startFleet({
    required int count,
    int silentFloor = 0,
    String username = 'admin',
    String? password,
  }) async {
    final resolvedPassword = (password != null && password.isNotEmpty)
        ? password
        : (Platform.environment['AEGIS_ADMIN_PASSWORD'] ?? '');
    if (resolvedPassword.isEmpty) {
      _fleetOk = false;
      _fleetStatus =
          'Vui lòng nhập mật khẩu Admin (hoặc đặt biến môi trường AEGIS_ADMIN_PASSWORD) để bật Fleet ảo.';
      _appendLog('✕ $_fleetStatus');
      notifyListeners();
      return false;
    }
    _busy = true;
    _fleetOk = null;
    _fleetStatus = 'Đang khởi động đội máy ảo ($count thiết bị)...';
    notifyListeners();
    try {
      final resp = await _postLoopbackBridgeJson(
        '/api/fleet/start',
        {
          'username': username.trim().isEmpty ? 'admin' : username.trim(),
          'password': resolvedPassword,
          'count': count.clamp(1, 200),
          'silentFloor': silentFloor.clamp(0, 10),
        },
        timeout: const Duration(seconds: 15),
      );
      final parsed = tryExtractJsonObject(resp.body) ?? const <String, dynamic>{};
      final ok = resp.statusCode == 200 && parsed['ok'] != false;
      _fleetOk = ok;
      if (ok) {
        final active = (parsed['active'] as num?)?.toInt() ??
            (parsed['started'] as num?)?.toInt() ??
            count;
        _liveFleetCount = active;
        _liveFleetSilentFloor = silentFloor;
        _fleetStatus =
            'Đang chạy $active máy ảo${silentFloor > 0 ? ' (Tầng $silentFloor mô phỏng mất kết nối)' : ''}.';
        _appendLog('🤖 Fleet Simulator: $_fleetStatus');
      } else {
        _fleetStatus = 'Không bật được Fleet (${resp.statusCode}): ${parsed['error'] ?? resp.body}';
        _appendLog('✕ $_fleetStatus');
      }
      await refreshLiveStatus();
      return ok;
    } catch (e) {
      _fleetOk = false;
      _fleetStatus = 'Lỗi bật Fleet (kiểm tra Server :9445 đã chạy chưa): $e';
      _appendLog('✕ $_fleetStatus');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  Future<bool> stopFleet({
    String username = 'admin',
    String? password,
  }) async {
    final resolvedPassword = (password != null && password.isNotEmpty)
        ? password
        : (Platform.environment['AEGIS_ADMIN_PASSWORD'] ?? '');
    if (resolvedPassword.isEmpty) {
      _fleetOk = false;
      _fleetStatus =
          'Vui lòng nhập mật khẩu Admin (hoặc đặt biến môi trường AEGIS_ADMIN_PASSWORD) để dừng Fleet ảo.';
      _appendLog('✕ $_fleetStatus');
      notifyListeners();
      return false;
    }
    _busy = true;
    _fleetOk = null;
    _fleetStatus = 'Đang dừng đội máy ảo...';
    notifyListeners();
    try {
      final resp = await _postLoopbackBridgeJson(
        '/api/fleet/stop',
        {
          'username': username.trim().isEmpty ? 'admin' : username.trim(),
          'password': resolvedPassword,
        },
        timeout: const Duration(seconds: 10),
      );
      final parsed = tryExtractJsonObject(resp.body) ?? const <String, dynamic>{};
      final ok = resp.statusCode == 200 && parsed['ok'] == true;
      _fleetOk = ok;
      _fleetStatus = ok
          ? 'Đã dừng toàn bộ đội máy ảo (${parsed['stopped'] ?? 0} phiên đã đóng).'
          : 'Không dừng được Fleet (${resp.statusCode}): ${parsed['error'] ?? resp.body}';
      _appendLog('${ok ? '✓' : '✕'} Fleet Simulator: $_fleetStatus');
      await refreshLiveStatus();
      return ok;
    } catch (e) {
      _fleetOk = false;
      _fleetStatus = 'Lỗi dừng Fleet: $e';
      _appendLog('✕ $_fleetStatus');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  // ---- Project Diagnostics, Build Helpers & Toolchain Doctor ---------------

  Future<bool> runRmiStats() => _runDiagnosticLauncher(['rmi'], 'Thống kê RMI TLS (:9446)');

  Future<bool> runAlertArchiveInspect() =>
      _runDiagnosticLauncher(['archive'], 'Kho lưu trữ JEP 290 (:9449)');

  Future<bool> _runDiagnosticLauncher(List<String> subArgs, String title) async {
    if (_repoPath.isEmpty || _busy) return false;
    _busy = true;
    _diagnosticOk = null;
    _diagnosticOutput = 'Đang chạy $title...';
    notifyListeners();
    try {
      _appendLog('🔎 $title: ./run ${subArgs.join(' ')}');
      final res = await Process.run(
        launcherExecutable(),
        buildLauncherInvocation(_repoPath, subArgs),
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      ).timeout(const Duration(seconds: 20));
      final combined = '${res.stdout}\n${res.stderr}'.trim();
      for (final l in combined.split('\n')) {
        if (l.trim().isNotEmpty) _appendLog(l.trim());
      }
      _diagnosticOk = res.exitCode == 0;
      _diagnosticOutput = combined.isNotEmpty
          ? combined
          : (res.exitCode == 0 ? '$title thành công.' : '$title thất bại (exit ${res.exitCode}).');
      return res.exitCode == 0;
    } catch (e) {
      _diagnosticOk = false;
      _diagnosticOutput = 'Lỗi chạy $title: $e';
      _appendLog('✕ $_diagnosticOutput');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  Future<bool> rebuildServerJars() async {
    if (_repoPath.isEmpty || _busy) return false;
    _busy = true;
    notifyListeners();
    _appendLog('🔨 Đang build lại Maven JARs cho aegis-server...');
    try {
      final proc = await Process.start(
        Platform.isWindows ? 'mvn.cmd' : 'mvn',
        ['-q', '-pl', 'aegis-server', '-am', '-Dmaven.test.skip=true', 'install'],
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      proc.stdout.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendLog);
      proc.stderr.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendLog);
      final code = await proc.exitCode;
      _appendLog(code == 0
          ? '✓ Build lại aegis-server JARs thành công.'
          : '✕ Build aegis-server thất bại (exit $code).');
      return code == 0;
    } catch (e) {
      _appendLog('✕ Không chạy được mvn: $e');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  Future<bool> buildWebDashboard() async {
    if (_repoPath.isEmpty || _busy) return false;
    final dashDir = p.join(_repoPath, 'aegis-dashboard');
    if (!await Directory(dashDir).exists()) {
      _appendLog('✕ Không tìm thấy thư mục aegis-dashboard.');
      return false;
    }
    _busy = true;
    notifyListeners();
    _appendLog('🌐 Đang build Web 3D Digital Twin (npm run build)...');
    try {
      final proc = await Process.start(
        Platform.isWindows ? 'npm.cmd' : 'npm',
        ['run', 'build'],
        workingDirectory: dashDir,
        environment: _hostEnv(),
      );
      proc.stdout.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendLog);
      proc.stderr.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendLog);
      final code = await proc.exitCode;
      _appendLog(code == 0
          ? '✓ Build Web 3D Dashboard thành công.'
          : '✕ Build Web 3D Dashboard thất bại (exit $code).');
      return code == 0;
    } catch (e) {
      _appendLog('✕ Không chạy được npm: $e');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  /// Checks every local CLI tool needed by teammates cloning `aegis-ebs` on macOS/Windows/Linux.
  Future<List<ToolchainCheckItem>> runToolchainDoctor() async {
    if (_toolchainRunning) return _toolchainItems;
    _toolchainRunning = true;
    notifyListeners();
    try {
      final specs = <(String, String, String, List<String>, bool, String)>[
        ('java', 'Java JDK', 'java', ['-version'], true, 'Cần JDK 24+ để chạy aegis-server'),
        ('mvn', 'Maven', Platform.isWindows ? 'mvn.cmd' : 'mvn', ['-version'], true, 'Build & đóng gói các module Java'),
        ('node', 'Node.js', 'node', ['-v'], true, 'Chạy Web 3D Digital Twin (:5173)'),
        ('python', 'Python 3', Platform.isWindows ? 'python' : 'python3', ['--version'], true, 'Chạy demo wipe, tamper-check & ESP32 USB'),
        ('openssl', 'OpenSSL', 'openssl', ['version'], true, 'Cấp lại TLS SAN khi đổi mạng Wi-Fi'),
        ('pio', 'PlatformIO', 'pio', ['--version'], false, 'Biên dịch & nạp firmware xuống ESP32-S3'),
        ('adb', 'Android ADB', 'adb', ['version'], false, 'Cài APK trực tiếp lên điện thoại Android'),
        ('flutter', 'Flutter SDK', Platform.isWindows ? 'flutter.bat' : 'flutter', ['--version'], false, 'Build lại app desktop / Android APK'),
      ];
      final checked = await Future.wait(specs.map((s) async {
        final (id, name, exe, args, req, hint) = s;
        try {
          final res = await Process.run(exe, args, environment: _hostEnv())
              .timeout(const Duration(seconds: 6));
          final raw = '${res.stdout}\n${res.stderr}'
              .split('\n')
              .map((l) => l.trim())
              .firstWhere((l) => l.isNotEmpty, orElse: () => '');
          final ok = res.exitCode == 0;
          return ToolchainCheckItem(
            id: id,
            name: name,
            available: ok,
            required: req,
            version: raw.length > 52 ? '${raw.substring(0, 52)}…' : raw,
            hint: hint,
          );
        } catch (_) {
          return ToolchainCheckItem(
            id: id,
            name: name,
            available: false,
            required: req,
            hint: hint,
          );
        }
      }));
      _toolchainItems = checked;
      final readyCount = checked.where((i) => i.available).length;
      _appendLog('🩺 Toolchain Doctor: $readyCount/${checked.length} công cụ sẵn sàng.');
      return _toolchainItems;
    } finally {
      _toolchainRunning = false;
      notifyListeners();
    }
  }

  Future<void> runVerifyAudit() async {
    if (_repoPath.isEmpty) return;
    _busy = true;
    notifyListeners();
    try {
      final probe = await _probeAuditChain();
      if (probe.headHash.isNotEmpty) _auditHeadHash = probe.headHash;
      _auditStatus = probe.valid
          ? 'VALID — ${probe.chainedRows}/${probe.totalRows} bản ghi${probe.headHash.isNotEmpty ? ' · ${probe.headHash}' : ''}'
          : 'CẢNH BÁO — ${probe.detail}';
      _appendLog('🔍 Verify Audit SHA-256: $_auditStatus');
    } catch (e) {
      _auditStatus = 'Lỗi kiểm tra: $e';
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  /// Builds `/bin/bash` arguments for `./run demo wipe [--history-only]` (pure & unit-testable).
  static List<String> buildWipeArgs({
    required String repoPath,
    bool historyOnly = false,
  }) {
    return <String>[
      p.join(repoPath, 'run'),
      'demo',
      'wipe',
      if (historyOnly) '--history-only',
    ];
  }

  /// Runs `./run demo wipe [--history-only]` so macOS Host Server can reset the DB cleanly
  /// whether `aegis-server` is currently running (via TLS) or stopped (rebuilding clean 26-table DB).
  Future<bool> runFullDatabaseWipe({bool historyOnly = false}) async {
    if (_repoPath.isEmpty || !await File(p.join(_repoPath, 'run')).exists()) {
      _dbWipeOk = false;
      _dbWipeStatus = 'Chưa tìm thấy thư mục dự án aegis-ebs chứa ./run.';
      _appendLog('✕ Database Wipe: $_dbWipeStatus');
      notifyListeners();
      return false;
    }
    _busy = true;
    _dbWipeOk = null;
    final modeLabel = historyOnly ? 'HISTORY_ONLY' : 'FACTORY';
    _dbWipeStatus = 'Đang xóa sạch Database ($modeLabel)...';
    notifyListeners();
    try {
      final args = Platform.isWindows
          ? buildLauncherInvocation(_repoPath, ['demo', 'wipe', if (historyOnly) '--history-only'])
          : buildWipeArgs(repoPath: _repoPath, historyOnly: historyOnly);
      _appendLog('🧹 Xóa sạch Database ($modeLabel): ./run demo wipe${historyOnly ? ' --history-only' : ''}');
      final res = await Process.run(
        launcherExecutable(),
        args,
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      final combined = '${res.stdout}\n${res.stderr}';
      final lines = combined
          .split('\n')
          .map((l) => l.trim())
          .where((l) => l.isNotEmpty)
          .toList();
      for (final line in lines) {
        _appendLog(line);
      }
      final ok = res.exitCode == 0;
      _dbWipeOk = ok;
      final summaryLine = lines.isNotEmpty ? lines.last : '';
      _dbWipeStatus = ok
          ? 'Đã xóa sạch Database ($modeLabel) thành công.${summaryLine.isNotEmpty ? ' ($summaryLine)' : ''}'
          : 'Xóa sạch Database thất bại (exit ${res.exitCode})${summaryLine.isNotEmpty ? ' — $summaryLine' : ''}';
      if (ok) unawaited(refreshLiveStatus());
      return ok;
    } catch (e) {
      _dbWipeOk = false;
      _dbWipeStatus = 'Lỗi chạy ./run demo wipe: $e';
      _appendLog('✕ $_dbWipeStatus');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  Future<void> runDemoResetTwoDevices() async {
    if (_repoPath.isEmpty) return;
    _busy = true;
    notifyListeners();
    try {
      final res = await Process.run(
        launcherExecutable(),
        buildLauncherInvocation(
          _repoPath,
          ['demo', 'reset', 'DEV-A-F05-A-02', 'DEV-A-F05-B-01', 'DEV-A-F05-C-01'],
        ),
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      _appendLog(res.exitCode == 0
          ? '✓ Đã reset nhanh chỉ bật 3 thiết bị Tầng 5 (ESP32 DEV-A-F05-A-02 · Android DEV-A-F05-B-01 · Windows DEV-A-F05-C-01).'
          : '✕ Reset thất bại: ${res.stderr}');
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  /// Packages the built macOS `.app` (plus any Windows `.zip` / Android `.apk` in `updates/` or repo root)
  /// and writes SHA-256 verified `updates/latest.json` served by `aegis-server :9447/updates/`.
  Future<bool> publishLanUpdate({String? version, String? notes}) async {
    if (_repoPath.isEmpty) {
      _lanUpdateOk = false;
      _lanUpdateStatus = 'Chưa tìm thấy thư mục dự án aegis-ebs.';
      notifyListeners();
      return false;
    }
    _busy = true;
    _lanUpdateOk = null;
    _lanUpdateStatus = 'Đang đóng gói gói cập nhật và tính SHA-256 cho updates/latest.json...';
    notifyListeners();
    try {
      final subArgs = <String>['publish-update'];
      if (version != null && version.trim().isNotEmpty) {
        subArgs.addAll(['--version', version.trim()]);
      }
      if (notes != null && notes.trim().isNotEmpty) {
        subArgs.addAll(['--notes', notes.trim()]);
      }
      _appendLog('📦 Phát hành bản cập nhật LAN: ./run ${subArgs.join(' ')}');
      final res = await Process.run(
        launcherExecutable(),
        buildLauncherInvocation(_repoPath, subArgs),
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      for (final line in '${res.stdout}\n${res.stderr}'.split('\n')) {
        if (line.trim().isNotEmpty) _appendLog(line.trim());
      }
      final ok = res.exitCode == 0;
      _lanUpdateOk = ok;
      final lanScheme = (_wsTls || _liveBridgeHttps) ? 'https' : 'http';
      _lanUpdateStatus = ok
          ? 'Đã sẵn sàng phát hành LAN tại $lanScheme://$primaryLanIp:9447/updates/latest.json (cổng LAN :9447${(_wsTls || _liveBridgeHttps) ? ' · HTTPS --ws-tls' : ''}).'
          : 'Đóng gói thất bại (exit ${res.exitCode}) — xem nhật ký bên dưới.';
      return ok;
    } catch (e) {
      _lanUpdateOk = false;
      _lanUpdateStatus = 'Lỗi publish-lan-update: $e';
      _appendLog('✕ $_lanUpdateStatus');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  // ---- Parallel Pre-Flight Probes ------------------------------------------

  Future<bool> _rootCaExists() async {
    if (_repoPath.isEmpty) return false;
    return File(p.join(_repoPath, 'certs', 'aegis-ca.crt')).exists();
  }

  Future<bool> _probeTcpPort(String host, int port) async {
    try {
      final sock = await Socket.connect(host, port, timeout: const Duration(seconds: 2));
      sock.destroy();
      return true;
    } catch (_) {
      return false;
    }
  }

  Future<Uint8List?> _resolvePinnedCaBytes() async {
    if (caPemBytes != null && caPemBytes!.isNotEmpty) return caPemBytes;
    if (_repoPath.isNotEmpty) {
      final f = File(p.join(_repoPath, 'certs', 'aegis-ca.crt'));
      if (await f.exists()) {
        try {
          return await f.readAsBytes();
        } catch (_) {}
      }
    }
    return null;
  }

  HttpClient _createLoopbackHttpClient({
    required Duration timeout,
    Uint8List? pinnedCa,
  }) {
    if (pinnedCa != null && pinnedCa.isNotEmpty) {
      final ctx = SecurityContext(withTrustedRoots: false);
      ctx.setTrustedCertificatesBytes(pinnedCa);
      return HttpClient(context: ctx)
        ..connectionTimeout = timeout
        ..badCertificateCallback = (_, _, _) => false;
    }
    return HttpClient()..connectionTimeout = timeout;
  }

  Future<({int statusCode, String body})> _postLoopbackBridgeJson(
    String path,
    Map<String, dynamic> payload, {
    required Duration timeout,
  }) async {
    final pinnedCa = await _resolvePinnedCaBytes();
    final preferHttps = _wsTls || _liveBridgeHttps;
    final schemes = <bool>[
      if (preferHttps && pinnedCa != null) true,
      false,
      if (!preferHttps && pinnedCa != null) true,
    ];
    Object? lastError;
    for (final useHttps in schemes) {
      final client = _createLoopbackHttpClient(
        timeout: const Duration(seconds: 3),
        pinnedCa: useHttps ? pinnedCa : null,
      );
      try {
        final uri = buildLoopbackBridgeUri(path, useHttps: useHttps);
        final req = await client.postUrl(uri).timeout(timeout);
        req.headers.contentType = ContentType.json;
        req.write(jsonEncode(payload));
        final resp = await req.close().timeout(timeout);
        final body = await resp.transform(utf8.decoder).join().timeout(const Duration(seconds: 5));
        _liveBridgeHttps = useHttps;
        return (statusCode: resp.statusCode, body: body);
      } catch (e) {
        lastError = e;
      } finally {
        client.close(force: true);
      }
    }
    throw lastError ?? const SocketException('Bridge :9445 unreachable');
  }

  Future<({_HttpReachProbe probe, bool usedHttps})> _httpGetLoopback(
    int port,
    String path, {
    required bool preferHttps,
  }) async {
    final pinnedCa = await _resolvePinnedCaBytes();
    final schemes = <bool>[
      if (preferHttps && pinnedCa != null) true,
      false,
      if (!preferHttps && pinnedCa != null) true,
    ];
    for (final useHttps in schemes) {
      final uri = buildLoopbackBridgeUri(path, useHttps: useHttps, port: port);
      final res = await _httpGet(
        uri.toString(),
        pinnedCa: useHttps ? pinnedCa : null,
      );
      if (res.reachable) {
        return (probe: res, usedHttps: useHttps);
      }
    }
    return (probe: const _HttpReachProbe(reachable: false), usedHttps: false);
  }

  Future<_BridgeHealthProbe> _probeBridgeHealth() async {
    final attempt = await _httpGetLoopback(
      9445,
      '/api/health',
      preferHttps: _wsTls || _liveBridgeHttps,
    );
    if (!attempt.probe.reachable) {
      return const _BridgeHealthProbe(reachable: false, error: 'connection refused');
    }
    _liveBridgeHttps = attempt.usedHttps;
    final map = tryExtractJsonObject(attempt.probe.body) ?? const <String, dynamic>{};
    return _BridgeHealthProbe(
      reachable: true,
      statusCode: attempt.probe.statusCode,
      payload: map,
    );
  }

  Future<_HttpReachProbe> _probeWeb3dDashboard() async {
    final res = await _httpGet('http://127.0.0.1:5173');
    if (res.reachable) return res;
    return _httpGet('http://localhost:5173');
  }

  Future<_HttpReachProbe> _probePrometheusMetrics() async {
    final attempt = await _httpGetLoopback(
      9447,
      '/metrics',
      preferHttps: _wsTls || _liveBridgeHttps,
    );
    return attempt.probe;
  }

  Future<_HttpReachProbe> _httpGet(String url, {Uint8List? pinnedCa}) async {
    final client = _createLoopbackHttpClient(
      timeout: const Duration(seconds: 2),
      pinnedCa: pinnedCa,
    );
    try {
      final req = await client.getUrl(Uri.parse(url)).timeout(const Duration(seconds: 2));
      final resp = await req.close().timeout(const Duration(seconds: 2));
      final body = await resp.transform(utf8.decoder).join().timeout(const Duration(seconds: 2));
      return _HttpReachProbe(reachable: true, statusCode: resp.statusCode, body: body);
    } catch (_) {
      return const _HttpReachProbe(reachable: false);
    } finally {
      client.close(force: true);
    }
  }

  Future<_AuditVerifyProbe> _probeAuditChain() async {
    if (_repoPath.isEmpty || !await File(p.join(_repoPath, 'run')).exists()) {
      return const _AuditVerifyProbe(
        executed: false,
        valid: false,
        detail: 'Chưa cấu hình thư mục dự án chứa ./run.',
      );
    }
    try {
      final res = await Process.run(
        launcherExecutable(),
        buildLauncherInvocation(_repoPath, ['verify-audit', '--json']),
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      ).timeout(const Duration(seconds: 15));
      final stdoutStr = '${res.stdout}'.trim();
      final stderrStr = '${res.stderr}'.trim();
      final parsed = tryExtractJsonObject(stdoutStr);
      if (parsed != null) {
        final valid = parsed['valid'] == true && res.exitCode == 0;
        final totalRows = (parsed['totalRows'] as num?)?.toInt() ?? 0;
        final chainedRows = (parsed['chainedRows'] as num?)?.toInt() ?? 0;
        final headHash = (parsed['headHash'] ?? '').toString().trim();
        final reason = (parsed['reason'] ?? '').toString().trim();
        final brokenSeq = parsed['firstBrokenSeq'];
        final detail = valid
            ? 'VALID'
            : (reason.isNotEmpty
                ? '$reason${brokenSeq != null ? ' (seq=$brokenSeq)' : ''}'
                : stdoutStr);
        return _AuditVerifyProbe(
          executed: true,
          valid: valid,
          totalRows: totalRows,
          chainedRows: chainedRows,
          headHash: headHash,
          detail: detail,
        );
      }
      return _AuditVerifyProbe(
        executed: true,
        valid: res.exitCode == 0,
        detail: stdoutStr.isNotEmpty ? stdoutStr : stderrStr,
      );
    } catch (e) {
      return _AuditVerifyProbe(
        executed: false,
        valid: false,
        detail: 'Lỗi verify-audit: $e',
      );
    }
  }

  Future<List<String>> _readCertSanIps() async {
    if (_repoPath.isEmpty) return const [];
    final crt = File(p.join(_repoPath, 'certs', 'aegis-server.crt'));
    if (!await crt.exists()) return const [];
    try {
      final res = await Process.run(
        'openssl',
        ['x509', '-in', crt.path, '-noout', '-text'],
        environment: _hostEnv(),
      );
      final text = '${res.stdout}';
      final ips = <String>[];
      for (final m in RegExp(r'IP Address:([0-9]+\.[0-9]+\.[0-9]+\.[0-9]+)').allMatches(text)) {
        final ip = m.group(1);
        if (ip != null && !ips.contains(ip)) ips.add(ip);
      }
      return ips;
    } catch (_) {
      return const [];
    }
  }

  Future<String> _detectRepoPath(String? saved) async {
    final home = Platform.environment['HOME'] ?? Platform.environment['USERPROFILE'] ?? '';
    final candidates = <String>[
      if (saved != null && saved.isNotEmpty) saved,
      Directory.current.path,
      p.dirname(Directory.current.path),
      if (home.isNotEmpty) p.join(home, 'Documents', 'CODE', 'aegis-ebs'),
      if (home.isNotEmpty) p.join(home, 'Documents', 'aegis-ebs'),
      if (home.isNotEmpty) p.join(home, 'aegis-ebs'),
      if (home.isNotEmpty) p.join(home, 'source', 'repos', 'aegis-ebs'),
    ];
    // Walk up from executable path when launched from a built macOS .app / Windows .exe inside the repo
    var cursor = p.dirname(Platform.resolvedExecutable);
    for (var i = 0; i < 9; i++) {
      candidates.add(cursor);
      final parent = p.dirname(cursor);
      if (parent == cursor) break;
      cursor = parent;
    }
    for (final dir in candidates) {
      if (dir.isEmpty) continue;
      if (await File(p.join(dir, 'run')).exists() &&
          await File(p.join(dir, 'pom.xml')).exists()) {
        return dir;
      }
    }
    return '';
  }

  /// Cross-platform PATH-enriched environment shared with `Esp32ControlService`.
  static Map<String, String> buildHostEnvironment() {
    final env = Map<String, String>.from(Platform.environment);
    if (Platform.isWindows) {
      final home = env['USERPROFILE'] ?? '';
      final extra = [
        if (home.isNotEmpty) p.join(home, '.platformio', 'penv', 'Scripts'),
        if (home.isNotEmpty) p.join(home, 'AppData', 'Local', 'Android', 'Sdk', 'platform-tools'),
      ].join(';');
      if (extra.isNotEmpty) {
        env['PATH'] = '${env['PATH'] ?? ''};$extra';
      }
      return env;
    }
    final home = env['HOME'] ?? '';
    final extraParts = <String>[
      '/opt/homebrew/bin',
      '/opt/homebrew/sbin',
      '/Library/Frameworks/Python.framework/Versions/Current/bin',
      '/usr/local/bin',
      if (home.isNotEmpty) '$home/.platformio/penv/bin',
      if (home.isNotEmpty) '$home/Library/Android/sdk/platform-tools',
      if (home.isNotEmpty) '$home/Development/flutter/bin',
      if (home.isNotEmpty) '$home/flutter/bin',
      '/usr/bin',
      '/bin',
      '/usr/sbin',
      '/sbin',
    ];
    final existing = env['PATH'] ?? '';
    env['PATH'] = existing.isEmpty ? extraParts.join(':') : '${extraParts.join(':')}:$existing';
    return env;
  }

  Map<String, String> _hostEnv() => buildHostEnvironment();

  void _appendLog(String line) {
    _logs.add(line);
    if (_logs.length > 350) {
      _logs.removeRange(0, _logs.length - 350);
    }
    notifyListeners();
  }

  @override
  void dispose() {
    unawaited(stopServer(includeExternal: false));
    super.dispose();
  }
}
