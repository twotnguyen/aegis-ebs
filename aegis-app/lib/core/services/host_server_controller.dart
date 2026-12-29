import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:path/path.dart' as p;

import '../protocol/udp_discovery.dart';

/// Status of a single Pre-Flight 6-Green-Lights readiness check.
enum PreFlightStatus { idle, checking, pass, warn, fail }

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

/// macOS Host Server Launcher controller:
/// - Locates the local `aegis-ebs` Java 24 workspace.
/// - Detects current Mac LAN IPs (Home Wi-Fi vs Phone Hotspot) & checks `certs/aegis-server.crt` SAN.
/// - Re-signs ONLY `aegis-server.p12/.crt` with `--reissue-server` (preserving Internal Root CA `aegis-ca.crt`!).
/// - Runs 6-Green-Lights Pre-Flight checks in parallel & Audit Tamper Sandbox demo (`./run demo tamper-check`).
/// - Starts/stops `aegis-server` (Edge SQLite WAL + Web 3D Twin), runs Verify Audit & Demo Reset.
class HostServerController extends ChangeNotifier {
  HostServerController() : _preFlightItems = defaultIdlePreFlightItems();

  Process? _serverProcess;
  String _repoPath = '';
  bool _running = false;
  bool _busy = false;
  bool _preFlightRunning = false;
  bool _requireMtls = false;
  bool _wsTls = false;
  bool _startDashboard = true;
  bool _lanStatus = true;
  List<String> _lanIps = const [];
  List<String> _certSans = const [];
  String _auditStatus = '';
  String _auditHeadHash = '';
  String _tamperDemoResult = '';
  bool? _tamperDemoOk;
  String _lanUpdateStatus = '';
  bool? _lanUpdateOk;
  String _dbWipeStatus = '';
  bool? _dbWipeOk;
  DateTime? _lastPreFlightAt;
  List<PreFlightCheckItem> _preFlightItems;
  final List<String> _logs = [];

  String get repoPath => _repoPath;
  bool get running => _running;
  bool get busy => _busy;
  bool get preFlightRunning => _preFlightRunning;
  bool get requireMtls => _requireMtls;
  bool get wsTls => _wsTls;
  bool get startDashboard => _startDashboard;
  bool get lanStatus => _lanStatus;
  List<String> get lanIps => _lanIps;
  List<String> get certSans => _certSans;
  String get auditStatus => _auditStatus;
  String get auditHeadHash => _auditHeadHash;
  String get tamperDemoResult => _tamperDemoResult;
  bool? get tamperDemoOk => _tamperDemoOk;
  String get lanUpdateStatus => _lanUpdateStatus;
  bool? get lanUpdateOk => _lanUpdateOk;
  String get dbWipeStatus => _dbWipeStatus;
  bool? get dbWipeOk => _dbWipeOk;
  DateTime? get lastPreFlightAt => _lastPreFlightAt;
  List<PreFlightCheckItem> get preFlightItems => List.unmodifiable(_preFlightItems);
  List<String> get logs => List.unmodifiable(_logs);

  int get preFlightPassCount =>
      _preFlightItems.where((item) => item.status == PreFlightStatus.pass).length;

  bool get allPreFlightGreen =>
      _preFlightItems.length == 6 && preFlightPassCount == 6;

  String get primaryLanIp => _lanIps.isNotEmpty ? _lanIps.first : '127.0.0.1';

  /// LAN URL for the built-in browser Web Client (`http://<IP>:9445/client`).
  String get webClientUrl => buildWebClientUrl(primaryLanIp);

  static String buildWebClientUrl(String host, {int bridgePort = 9445}) {
    final cleanHost = host.trim().isEmpty ? '127.0.0.1' : host.trim();
    return 'http://$cleanHost:$bridgePort/client';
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
    await refreshNetworkAndCert();
  }

  Future<void> setRepoPath(String path) async {
    _repoPath = path.trim();
    await refreshNetworkAndCert();
  }

  void setOptions({
    bool? requireMtls,
    bool? wsTls,
    bool? startDashboard,
    bool? lanStatus,
  }) {
    if (requireMtls != null) _requireMtls = requireMtls;
    if (wsTls != null) _wsTls = wsTls;
    if (startDashboard != null) _startDashboard = startDashboard;
    if (lanStatus != null) _lanStatus = lanStatus;
    notifyListeners();
  }

  Future<void> refreshNetworkAndCert() async {
    _lanIps = await UdpDiscoveryService.detectLocalLanIps();
    _certSans = await _readCertSanIps();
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
        '/bin/bash',
        [p.join(_repoPath, 'run'), 'demo', 'tamper-check'],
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
        '/bin/bash',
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

  /// Builds exact `/bin/bash` launch arguments for `startServer()` (pure & unit-testable).
  static List<String> buildStartServerArgs({
    required String repoPath,
    required bool startDashboard,
    required bool lanStatus,
    required bool wsTls,
    required bool requireMtls,
  }) {
    if (startDashboard) {
      return <String>[
        p.join(repoPath, 'run'),
        lanStatus ? '--lan-status' : '--loopback-only',
        if (wsTls) '--ws-tls',
        if (requireMtls) '--require-mtls',
      ];
    }
    return <String>[
      '-lc',
      'cd "${repoPath.replaceAll('"', '\\"')}" && '
          'mvn -q -pl aegis-server exec:java -Dexec.mainClass=aegis.server.ServerMain '
          '-Dexec.args="--db aegis.db --keystore certs/aegis-server.p12 --storepass aegis-demo '
          '--truststore certs/aegis-truststore.p12 --trustpass aegis-demo --bridge-port 9445'
          '${lanStatus ? ' --lan-status' : ''}${wsTls ? ' --ws-tls' : ''}${requireMtls ? ' --require-mtls' : ''}"',
    ];
  }

  Future<void> startServer() async {
    if (_running || _busy) return;
    if (_repoPath.isEmpty || !await File(p.join(_repoPath, 'run')).exists()) {
      _appendLog('✕ Không tìm thấy tệp ./run tại "$_repoPath". Hãy chọn đúng thư mục repo aegis-ebs.');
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
      );

      _appendLog('🚀 Khởi động AEGIS-EBS Server (SQLite WAL · LAN IP: $primaryLanIp)...');
      final proc = await Process.start(
        '/bin/bash',
        args,
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      _serverProcess = proc;
      _running = true;
      _busy = false;
      notifyListeners();

      proc.stdout.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendLog);
      proc.stderr.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendLog);
      unawaited(proc.exitCode.then((code) {
        if (_serverProcess == proc) {
          _serverProcess = null;
          _running = false;
          _appendLog('⏹ Server đã dừng (exit $code).');
          notifyListeners();
        }
      }));
    } catch (e) {
      _busy = false;
      _running = false;
      _appendLog('✕ Không thể khởi động server: $e');
      notifyListeners();
    }
  }

  Future<void> stopServer() async {
    final proc = _serverProcess;
    if (proc == null) return;
    _appendLog('⏹ Đang dừng AEGIS-EBS Server...');
    proc.kill(ProcessSignal.sigint);
    await Future<void>.delayed(const Duration(seconds: 2));
    if (_serverProcess == proc) {
      proc.kill(ProcessSignal.sigterm);
      // Also clean up any child Java/Vite processes spawned by ./run on 9443/5173
      try {
        await Process.run('/bin/bash', [
          '-lc',
          'pkill -f "aegis.server.ServerMain" 2>/dev/null || true',
        ]);
      } catch (_) {}
    }
    _serverProcess = null;
    _running = false;
    notifyListeners();
  }

  Future<void> openWeb3dDashboard() async {
    try {
      await Process.run('open', ['http://localhost:5173']);
    } catch (e) {
      _appendLog('✕ Không mở được trình duyệt: $e');
    }
  }

  Future<void> openWebClient() async {
    try {
      await Process.run('open', [webClientUrl]);
    } catch (e) {
      _appendLog('✕ Không mở được Web Client: $e');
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
      final args = buildWipeArgs(repoPath: _repoPath, historyOnly: historyOnly);
      _appendLog('🧹 Xóa sạch Database ($modeLabel): ./run demo wipe${historyOnly ? ' --history-only' : ''}');
      final res = await Process.run(
        '/bin/bash',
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
        '/bin/bash',
        [p.join(_repoPath, 'run'), 'demo', 'reset', 'DEV-A-F05-A-02', 'DEV-A-F05-B-01'],
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      _appendLog(res.exitCode == 0
          ? '✓ Đã reset sạch Demo 2 thiết bị (ESP32 DEV-A-F05-A-02 & PC DEV-A-F05-B-01).'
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
      final args = <String>[p.join(_repoPath, 'scripts', 'publish-lan-update.sh')];
      if (version != null && version.trim().isNotEmpty) {
        args.addAll(['--version', version.trim()]);
      }
      if (notes != null && notes.trim().isNotEmpty) {
        args.addAll(['--notes', notes.trim()]);
      }
      _appendLog('📦 Phát hành bản cập nhật LAN: ${args.join(' ')}');
      final res = await Process.run(
        '/bin/bash',
        args,
        workingDirectory: _repoPath,
        environment: _hostEnv(),
      );
      for (final line in '${res.stdout}\n${res.stderr}'.split('\n')) {
        if (line.trim().isNotEmpty) _appendLog(line.trim());
      }
      final ok = res.exitCode == 0;
      _lanUpdateOk = ok;
      _lanUpdateStatus = ok
          ? 'Đã sẵn sàng phát hành LAN tại http://$primaryLanIp:9447/updates/latest.json (nhớ bật cổng HTTP LAN :9447).'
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

  Future<_BridgeHealthProbe> _probeBridgeHealth() async {
    final res = await _httpGet('http://127.0.0.1:9445/api/health');
    if (!res.reachable) {
      return const _BridgeHealthProbe(reachable: false, error: 'connection refused');
    }
    final map = tryExtractJsonObject(res.body) ?? const <String, dynamic>{};
    return _BridgeHealthProbe(
      reachable: true,
      statusCode: res.statusCode,
      payload: map,
    );
  }

  Future<_HttpReachProbe> _probeWeb3dDashboard() async {
    final res = await _httpGet('http://127.0.0.1:5173');
    if (res.reachable) return res;
    return _httpGet('http://localhost:5173');
  }

  Future<_HttpReachProbe> _probePrometheusMetrics() async {
    return _httpGet('http://127.0.0.1:9447/metrics');
  }

  Future<_HttpReachProbe> _httpGet(String url) async {
    final client = HttpClient()..connectionTimeout = const Duration(seconds: 2);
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
        '/bin/bash',
        [p.join(_repoPath, 'run'), 'verify-audit', '--json'],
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
        ['x509', '-in', crt.path, '-noout', '-ext', 'subjectAltName'],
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
    final candidates = <String>[
      if (saved != null && saved.isNotEmpty) saved,
      Directory.current.path,
      p.dirname(Directory.current.path),
      p.join(Platform.environment['HOME'] ?? '', 'Documents', 'CODE', 'aegis-ebs'),
      p.join(Platform.environment['HOME'] ?? '', 'aegis-ebs'),
    ];
    // Walk up from executable path when launched from a built macOS .app inside the repo
    var cursor = p.dirname(Platform.resolvedExecutable);
    for (var i = 0; i < 8; i++) {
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

  Map<String, String> _hostEnv() {
    final env = Map<String, String>.from(Platform.environment);
    const extraPath = '/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin';
    env['PATH'] = '${env['PATH'] ?? ''}:$extraPath';
    return env;
  }

  void _appendLog(String line) {
    _logs.add(line);
    if (_logs.length > 250) {
      _logs.removeRange(0, _logs.length - 250);
    }
    notifyListeners();
  }

  @override
  void dispose() {
    unawaited(stopServer());
    super.dispose();
  }
}
