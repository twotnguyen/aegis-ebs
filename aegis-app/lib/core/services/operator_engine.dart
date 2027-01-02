import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:uuid/uuid.dart';

import '../models/alert_item.dart';
import '../models/building_topology.dart';
import '../models/field_report.dart';
import '../models/noc_models.dart';
import '../models/offsite_models.dart';
import '../models/server_profile.dart';
import '../protocol/ebsp_envelope.dart';
import '../protocol/ebsp_tls_client.dart';
import '../protocol/net_validators.dart';
import '../protocol/udp_discovery.dart';
import '../storage/app_settings_store.dart';
import 'remote_relay_client.dart';

class ActiveAlertSummary {
  const ActiveAlertSummary({
    required this.alertId,
    required this.severity,
    required this.floor,
    required this.zone,
    required this.message,
    required this.ts,
    this.category = '',
    this.targeted = 0,
    this.userAcknowledged = 0,
  });

  final String alertId;
  final String severity;
  final int floor;
  final String zone;
  final String message;
  final String ts;
  final String category;
  final int targeted;
  final int userAcknowledged;

  String get priority => severity;
  int? get scopeFloorNumber => floor > 0 ? floor : null;
  bool get isAllClear =>
      category.toUpperCase() == 'ALL_CLEAR' ||
      message.toUpperCase().contains('ALL-CLEAR') ||
      message.toUpperCase().contains('BÁO AN TOÀN');

  factory ActiveAlertSummary.fromJson(Map<String, dynamic> j) => ActiveAlertSummary(
        alertId: (j['alertId'] ?? '').toString(),
        severity: (j['priority'] ?? j['severity'] ?? 'INFO').toString(),
        floor: (j['scopeFloorNumber'] as num?)?.toInt() ?? (j['floorNumber'] as num?)?.toInt() ?? 0,
        zone: (j['scopeZoneCode'] ?? j['zoneCode'] ?? 'ALL').toString(),
        message: (j['message'] ?? j['title'] ?? '').toString(),
        ts: (j['ts'] ?? '').toString(),
        category: (j['category'] ?? '').toString(),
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

class AuditChainVerification {
  const AuditChainVerification({
    required this.valid,
    required this.totalRows,
    required this.chainedRows,
    required this.legacyUnchainedRows,
    required this.headHash,
    this.firstBrokenId,
    this.firstBrokenSeq = 0,
    this.reason,
    required this.checkedAt,
  });

  final bool valid;
  final int totalRows;
  final int chainedRows;
  final int legacyUnchainedRows;
  final String headHash;
  final String? firstBrokenId;
  final int firstBrokenSeq;
  final String? reason;
  final DateTime checkedAt;

  factory AuditChainVerification.fromJson(Map<String, dynamic> j) => AuditChainVerification(
        valid: j['valid'] == true,
        totalRows: (j['totalRows'] as num?)?.toInt() ?? 0,
        chainedRows: (j['chainedRows'] as num?)?.toInt() ?? 0,
        legacyUnchainedRows: (j['legacyUnchainedRows'] as num?)?.toInt() ?? 0,
        headHash: (j['headHash'] ?? '').toString(),
        firstBrokenId: j['firstBrokenId']?.toString(),
        firstBrokenSeq: (j['firstBrokenSeq'] as num?)?.toInt() ?? 0,
        reason: j['reason']?.toString(),
        checkedAt: DateTime.now(),
      );
}

/// Full Operator & System Admin Command Console engine over a single pinned EBSP/2.0 TLS socket (:9443),
/// with optional WAN TLS fallback and background Encrypted Remote Relay (`aegis-relay/1`) for off-LAN alerts.
class OperatorEngine extends ChangeNotifier {
  OperatorEngine({
    required this.caPemBytes,
    this.settingsStore,
    this.relayClientFactory,
    this.onRemoteEmergencyAlert,
    this.onRemoteInfoNotification,
  });

  final Uint8List caPemBytes;
  final AppSettingsStore? settingsStore;
  final RemoteRelayClient Function(RemoteRelayBootstrap bootstrap)? relayClientFactory;
  final Future<void> Function(RemoteAlertEvent event)? onRemoteEmergencyAlert;
  final Future<void> Function(String title, String body)? onRemoteInfoNotification;
  final Uuid _uuid = const Uuid();

  EbspTlsClient? _client;
  Future<EbspEnvelope> Function(String type, Map<String, dynamic> payload)? _testTransport;
  RemoteRelayBootstrap? _relayBootstrap;
  RemoteRelayClient? _relayClient;
  StreamSubscription<RemoteAlertEvent>? _relayEventSub;
  StreamSubscription<bool>? _relayConnSub;
  Timer? _heartbeatTimer;
  Timer? _pollTimer;

  bool _disposed = false;
  bool _connected = false;
  bool _connecting = false;
  bool _viaWanFallback = false;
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
  String _systemMode = 'DRILL';
  List<FloorStatusInfo> _floorStatuses = const [];
  List<DeviceTelemetryInfo> _deviceTelemetry = const [];
  List<LiveSystemEvent> _liveEvents = const [];
  SystemMetricsInfo _metrics = const SystemMetricsInfo();
  RollCallResult? _rollCall;
  String? _selectedAlertId;

  // Off-LAN Remote Relay & Admin Offsite Config state
  List<RemoteAlertEvent> _remoteAlerts = const [];
  bool _testRemoteRelayActive = false;
  OffsiteChannelConfig _offsiteConfig = const OffsiteChannelConfig();
  List<Map<String, dynamic>> _offsiteRecentDispatches = const [];
  bool _offsiteLoading = false;
  bool _offsiteTesting = false;
  OffsiteTestResult? _lastOffsiteTestResult;

  // SYSTEM_ADMIN state
  Map<String, dynamic> _overview = const {};
  List<Map<String, dynamic>> _users = const [];
  List<Map<String, dynamic>> _grants = const [];
  List<Map<String, dynamic>> _devices = const [];
  int _devicesTotal = 0;
  bool _devicesTruncated = false;
  List<Map<String, dynamic>> _audit = const [];
  int _auditTotal = 0;
  bool _auditHasMore = false;
  bool _auditLoading = false;
  String _auditHeadHash = '';
  AuditChainVerification? _auditVerification;
  bool _auditVerifying = false;
  String _lastAuditAction = 'ALL';
  String _lastAuditOutcome = 'ALL';
  String _lastAuditQuery = '';
  String? _lastAuditFromIso;
  String? _lastAuditToIso;
  String _lastAuditIncidentType = 'ALL';
  String _lastAuditSeverity = 'ALL';
  int? _lastAuditFloorNumber;
  bool _lastAuditExcludeDuplicates = true;
  int _lastAuditTargetCount = 1000;
  Map<String, int> _auditSeverityCounts = const {
    'CRITICAL': 0,
    'EMERGENCY': 0,
    'WARNING': 0,
    'INFO': 0,
  };

  bool get connected => _connected;
  bool get connecting => _connecting;
  bool get isViaWanFallback => _viaWanFallback;
  bool get remoteRelayActive =>
      _testRemoteRelayActive || (_relayClient != null && _relayClient!.isRunning);
  bool get remoteRelayConnected => _relayClient?.isConnected == true;
  RemoteRelayBootstrap? get relayBootstrap => _relayBootstrap;
  List<RemoteAlertEvent> get remoteAlerts => _remoteAlerts;
  OffsiteChannelConfig get offsiteConfig => _offsiteConfig;
  List<Map<String, dynamic>> get offsiteRecentDispatches => _offsiteRecentDispatches;
  bool get offsiteLoading => _offsiteLoading;
  bool get offsiteTesting => _offsiteTesting;
  OffsiteTestResult? get lastOffsiteTestResult => _lastOffsiteTestResult;
  bool get isAdmin => _role == 'SYSTEM_ADMIN';
  bool get canEditSensorPolicy => _role == 'SYSTEM_ADMIN' || _role == 'SECURITY_OPERATOR';
  String get username => _username;
  String get role => _role;
  String get buildingId => _buildingId;
  String get host => _host;
  int get port => _port;
  String get lastLog => _lastLog;

  bool get _hasTransport => _client != null || _testTransport != null;

  Future<EbspEnvelope> _sendRequest(
    String type,
    Map<String, dynamic> payload, {
    Duration timeout = const Duration(seconds: 8),
  }) {
    final mock = _testTransport;
    if (mock != null) return mock(type, payload);
    final cli = _client;
    if (cli == null) {
      throw const EbspTlsException('Chưa kết nối TLS tới server.', code: 'NOT_CONNECTED');
    }
    return cli.request(type, payload, timeout: timeout);
  }

  /// Test-only hook to attach a synthetic connected session & inspect outgoing EBSP frames.
  @visibleForTesting
  void attachTestSession({
    required String username,
    required String role,
    String buildingId = 'AEGIS-BLD-A',
    String host = '192.168.1.50',
    int port = 9443,
    Future<EbspEnvelope> Function(String type, Map<String, dynamic> payload)? onRequest,
    Map<String, dynamic> overview = const {},
    List<Map<String, dynamic>> users = const [],
    List<Map<String, dynamic>> grants = const [],
    List<Map<String, dynamic>> devices = const [],
    List<Map<String, dynamic>> audit = const [],
    Map<String, int>? auditSeverityCounts,
    OffsiteChannelConfig? offsiteConfig,
    List<Map<String, dynamic>> offsiteRecentDispatches = const [],
    List<RemoteAlertEvent> remoteAlerts = const [],
    bool remoteRelayActive = false,
    List<ActiveAlertSummary> activeAlerts = const [],
    List<FieldReport> sosReports = const [],
    List<FieldReport> facilityReports = const [],
    List<PendingSensorCountdown> pendingSensorCountdowns = const [],
    String systemMode = 'DRILL',
    List<FloorStatusInfo> floorStatuses = const [],
    List<DeviceTelemetryInfo> deviceTelemetry = const [],
    List<LiveSystemEvent> liveEvents = const [],
    SystemMetricsInfo metrics = const SystemMetricsInfo(),
  }) {
    _testTransport = onRequest;
    _connected = true;
    _connecting = false;
    _username = username;
    _role = role;
    _buildingId = buildingId;
    _host = host;
    _port = port;
    _overview = overview;
    _users = users;
    _grants = grants;
    _devices = devices;
    _devicesTotal = devices.length;
    _audit = audit;
    _auditTotal = audit.length;
    _auditHasMore = false;
    if (auditSeverityCounts != null) {
      _auditSeverityCounts = _normalizeSeverityCounts(auditSeverityCounts);
    }
    if (offsiteConfig != null) _offsiteConfig = offsiteConfig;
    _offsiteRecentDispatches = offsiteRecentDispatches;
    _remoteAlerts = remoteAlerts;
    _testRemoteRelayActive = remoteRelayActive;
    _activeAlerts = activeAlerts;
    _sosReports = sosReports;
    _facilityReports = facilityReports;
    _pendingSensorCountdowns = pendingSensorCountdowns;
    _systemMode = systemMode.toUpperCase() == 'LIVE' ? 'LIVE' : 'DRILL';
    _floorStatuses = floorStatuses;
    _deviceTelemetry = deviceTelemetry;
    _liveEvents = liveEvents;
    _metrics = metrics;
    notifyListeners();
  }

  // ---- Pure EBSP/2.0 Admin Lifecycle Payload Builders & Parsers ------------

  static Map<String, dynamic> buildCreateUserPayload({
    required String username,
    required String role,
    required String buildingId,
    String? password,
    bool autoGrant = false,
    int? floorNumber,
  }) {
    final p = <String, dynamic>{
      'username': username.trim(),
      'role': role.trim().toUpperCase(),
      'autoGrant': autoGrant,
      'buildingId': buildingId,
    };
    if (password != null && password.trim().isNotEmpty) {
      p['password'] = password;
    }
    if (floorNumber != null && floorNumber > 0) {
      p['floorNumber'] = floorNumber;
    }
    return p;
  }

  static Map<String, dynamic> buildUpdateUserRolePayload({
    required String username,
    required String role,
    required String buildingId,
    bool autoGrant = false,
    int? floorNumber,
  }) {
    final p = <String, dynamic>{
      'username': username.trim(),
      'role': role.trim().toUpperCase(),
      'autoGrant': autoGrant,
      'buildingId': buildingId,
    };
    if (floorNumber != null && floorNumber > 0) {
      p['floorNumber'] = floorNumber;
    }
    return p;
  }

  static Map<String, dynamic> buildResetUserPasswordPayload({
    required String username,
    String? password,
  }) {
    final p = <String, dynamic>{
      'username': username.trim(),
    };
    if (password != null && password.trim().isNotEmpty) {
      p['password'] = password;
    }
    return p;
  }

  static Map<String, dynamic> buildEnrollDevicePayload({
    required String deviceCode,
    required String buildingId,
    required int floorNumber,
    required String zoneCode,
    String? secret,
  }) {
    final p = <String, dynamic>{
      'deviceCode': deviceCode.trim(),
      'buildingId': buildingId,
      'floorNumber': floorNumber,
      'zoneCode': zoneCode.trim(),
    };
    if (secret != null && secret.trim().isNotEmpty) {
      p['secret'] = secret;
    }
    return p;
  }

  static Map<String, dynamic> buildRotateDeviceSecretPayload({
    required String deviceCode,
    String? secret,
  }) {
    final p = <String, dynamic>{
      'deviceCode': deviceCode.trim(),
    };
    if (secret != null && secret.trim().isNotEmpty) {
      p['secret'] = secret;
    }
    return p;
  }

  /// Extracts any generated one-time password/secret from an admin COMMAND_RESULT payload.
  static String? extractOneTimeCredential(Map<String, dynamic> payload) {
    final pwd = payload['oneTimePassword']?.toString().trim();
    if (pwd != null && pwd.isNotEmpty) return pwd;
    final sec = payload['oneTimeSecret']?.toString().trim();
    if (sec != null && sec.isNotEmpty) return sec;
    return null;
  }

  /// Builds the Web Client Magic Link URL so any phone/browser on LAN can scan & connect immediately.
  static String buildWebClientMagicLink({
    required String host,
    required String deviceCode,
    required String secret,
    int bridgePort = 9445,
  }) {
    final cleanHost = host.trim().isEmpty ? '127.0.0.1' : host.trim();
    final dev = Uri.encodeComponent(deviceCode.trim());
    final sec = Uri.encodeComponent(secret);
    return 'http://$cleanHost:$bridgePort/client#device=$dev&secret=$sec';
  }

  static const List<String> hwTestComponents = [
    'ALL',
    'LED_RED',
    'LED_YELLOW',
    'LED_GREEN',
    'LED_ALL',
    'RGB',
    'BUZZER',
    'TFT',
    'TOUCH',
    'BUTTONS',
    'SENSORS',
    'FLASH',
    'EXIT',
    'CLEAR_INBOX',
    'REBOOT',
  ];

  static Map<String, dynamic> buildResetDatabasePayload({
    String mode = 'FACTORY',
    String confirm = 'RESET',
  }) {
    final normalizedMode = mode.trim().toUpperCase() == 'HISTORY_ONLY' ? 'HISTORY_ONLY' : 'FACTORY';
    return <String, dynamic>{
      'mode': normalizedMode,
      'confirm': confirm.trim(),
    };
  }

  static Map<String, dynamic> buildDeviceHwTestPayload({
    required String deviceCode,
    required String component,
    int durationMs = 1500,
  }) {
    return <String, dynamic>{
      'deviceCode': deviceCode.trim(),
      'component': component.trim().toUpperCase(),
      'durationMs': durationMs.clamp(200, 10000),
    };
  }

  List<SopTemplate> get templates => _templates;
  List<FloorInfo> get floors => _floors;
  List<ZoneInfo> get zones => _zones;
  List<ActiveAlertSummary> get activeAlerts => _activeAlerts;
  List<FieldReport> get sosReports => _sosReports;
  List<FieldReport> get facilityReports => _facilityReports;
  SensorAutoPolicy get sensorPolicy => _sensorPolicy;
  List<PendingSensorCountdown> get pendingSensorCountdowns => _pendingSensorCountdowns;
  String get systemMode => _systemMode;
  bool get isLiveMode => _systemMode == 'LIVE';
  List<FloorStatusInfo> get floorStatuses => _floorStatuses;
  List<DeviceTelemetryInfo> get deviceTelemetry => _deviceTelemetry;
  List<LiveSystemEvent> get liveEvents => _liveEvents;
  SystemMetricsInfo get metrics => _metrics;
  int get healthAnomaliesCount => _deviceTelemetry.where((d) => d.hasWarning).length;
  RollCallResult? get rollCall => _rollCall;
  String? get selectedAlertId => _selectedAlertId;

  Map<String, dynamic> get overview => _overview;
  List<Map<String, dynamic>> get users => _users;
  List<Map<String, dynamic>> get grants => _grants;
  List<Map<String, dynamic>> get devices => _devices;
  int get devicesTotal => _devicesTotal;
  bool get devicesTruncated => _devicesTruncated;
  List<Map<String, dynamic>> get audit => _audit;
  int get auditTotal => _auditTotal;
  bool get auditHasMore => _auditHasMore;
  bool get auditLoading => _auditLoading;
  AuditChainVerification? get auditVerification => _auditVerification;
  bool get auditVerifying => _auditVerifying;
  bool get auditExcludeDuplicates => _lastAuditExcludeDuplicates;
  int get auditTargetCount => _lastAuditTargetCount;
  String get auditAction => _lastAuditAction;
  String get auditOutcome => _lastAuditOutcome;
  String get auditQuery => _lastAuditQuery;
  String? get auditFromIso => _lastAuditFromIso;
  String? get auditToIso => _lastAuditToIso;
  String get auditIncidentType => _lastAuditIncidentType;
  String get auditSeverity => _lastAuditSeverity;
  int? get auditFloorNumber => _lastAuditFloorNumber;
  Map<String, int> get auditSeverityCounts => _auditSeverityCounts;

  static Map<String, int> _normalizeSeverityCounts(Map<dynamic, dynamic> raw) {
    return <String, int>{
      'CRITICAL': (raw['CRITICAL'] as num?)?.toInt() ?? 0,
      'EMERGENCY': (raw['EMERGENCY'] as num?)?.toInt() ?? 0,
      'WARNING': (raw['WARNING'] as num?)?.toInt() ?? 0,
      'INFO': (raw['INFO'] as num?)?.toInt() ?? 0,
    };
  }

  /// Pure EBSP/2.0 `ADMIN_QUERY(AUDIT)` payload builder (tested directly in unit tests).
  static Map<String, dynamic> buildAuditQueryPayload({
    required int limit,
    required int offset,
    String action = 'ALL',
    String outcome = 'ALL',
    String query = '',
    bool excludeDuplicates = true,
    String? fromIso,
    String? toIso,
    String incidentType = 'ALL',
    String severity = 'ALL',
    int? floorNumber,
  }) {
    final req = <String, dynamic>{
      'kind': 'AUDIT',
      'limit': limit,
      'offset': offset,
      'excludeDuplicates': excludeDuplicates,
    };
    final act = action.trim().toUpperCase();
    if (act.isNotEmpty && act != 'ALL') req['action'] = act;
    final out = outcome.trim().toUpperCase();
    if (out.isNotEmpty && out != 'ALL') req['outcome'] = out;
    if (query.trim().isNotEmpty) req['query'] = query.trim();
    if (fromIso != null && fromIso.trim().isNotEmpty) req['from'] = fromIso.trim();
    if (toIso != null && toIso.trim().isNotEmpty) req['to'] = toIso.trim();
    final inc = incidentType.trim().toUpperCase();
    if (inc.isNotEmpty && inc != 'ALL') req['incidentType'] = inc;
    final sev = severity.trim().toUpperCase();
    if (sev.isNotEmpty && sev != 'ALL') req['severity'] = sev;
    if (floorNumber != null && floorNumber >= 1 && floorNumber <= 10) {
      req['floorNumber'] = floorNumber;
    }
    return req;
  }

  /// Best-effort SHA-256 audit chain head hash from verification, audit query, overview, or rows.
  String? get latestAuditHeadHash {
    final fromVerify = _auditVerification?.headHash.trim();
    if (fromVerify != null && fromVerify.isNotEmpty) return fromVerify;
    if (_auditHeadHash.trim().isNotEmpty) return _auditHeadHash.trim();
    final fromOverview = _overview['auditHeadHash']?.toString().trim();
    if (fromOverview != null && fromOverview.isNotEmpty) return fromOverview;
    for (final row in _audit) {
      final h = (row['entryHash'] ?? row['headHash'] ?? row['hash'])?.toString().trim();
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
    _viaWanFallback = false;
    _lastLog = 'Đang đăng nhập "$username" tới ${server.host}:${server.port}...';
    notifyListeners();
    try {
      EbspTlsClient? cli;
      EbspEnvelope? hello;
      var targetHost = server.host.trim();
      var targetPort = server.port;
      var usedWan = false;

      Future<void> tryConnectHost(
        String host,
        int port, {
        String? nonce,
        String? expectedServerId,
      }) async {
        final candidate = await EbspTlsClient.connect(
          host: host,
          port: port,
          caPemBytes: caPemBytes,
        );
        try {
          final h = await candidate.hello(
            clientType: 'OPERATOR',
            nonce: nonce,
            expectedServerId: expectedServerId,
          );
          cli = candidate;
          hello = h;
          targetHost = host;
          targetPort = port;
        } catch (_) {
          await candidate.close();
          rethrow;
        }
      }

      try {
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
        await tryConnectHost(
          targetHost,
          targetPort,
          nonce: nonce,
          expectedServerId: expectedServerId,
        );
      } catch (lanErr) {
        if (server.hasWanFallback && isValidNetworkHost(server.wanHost!)) {
          _lastLog = 'LAN không phản hồi — đang thử kết nối WAN TLS (${server.wanHost}:${server.wanPort})...';
          notifyListeners();
          await tryConnectHost(server.wanHost!.trim(), server.wanPort);
          usedWan = true;
        } else {
          rethrow;
        }
      }

      final activeCli = cli!;
      final activeHello = hello!;
      _buildingId = (activeHello.payload['serverId'] ?? 'AEGIS-BLD-A').toString();

      final auth = await activeCli.request('AUTH_OPERATOR', {
        'username': username.trim(),
        'password': password,
      });
      if (auth.payload['ok'] != true) {
        final code = (auth.payload['code'] ?? 'AUTH_FAILED').toString();
        await activeCli.close();
        _connecting = false;
        _lastLog = 'Đăng nhập thất bại: $code';
        notifyListeners();
        return _lastLog;
      }

      final role = (auth.payload['role'] ?? '').toString();
      if (role == 'EMPLOYEE' || role == 'DEVICE') {
        await activeCli.close(sendLogout: true);
        _connecting = false;
        _lastLog = 'Tài khoản "$username" ($role) không có quyền truy cập Command Console.';
        notifyListeners();
        return _lastLog;
      }

      // Sync Encrypted Remote Relay E2EE bootstrap received inside the authenticated TLS session
      await _persistRelayBootstrapFromAuth(auth.payload['offsiteRelay']);
      await _stopRemoteRelay();

      _client = activeCli;
      _connected = true;
      _connecting = false;
      _viaWanFallback = usedWan;
      _username = username.trim();
      _role = role;
      _host = targetHost;
      _port = targetPort;
      _lastLog = usedWan
          ? 'Đã đăng nhập $_username ($role) qua WAN TLS $targetHost:$targetPort.'
          : 'Đã đăng nhập $_username ($role) tại $targetHost:$targetPort.';

      activeCli.onClosed.listen((_) {
        if (_client == activeCli) {
          _connected = false;
          _viaWanFallback = false;
          _heartbeatTimer?.cancel();
          _pollTimer?.cancel();
          _lastLog = 'Phiên TLS điều hành đã đóng — kích hoạt Remote Relay ngoài LAN nếu có.';
          unawaited(startBackgroundRemoteRelayIfAvailable());
          notifyListeners();
        }
      });

      final hbMs = (activeHello.payload['heartbeatIntervalMs'] as num?)?.toInt() ?? 10000;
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
      _viaWanFallback = false;
      _lastLog = 'Lỗi kết nối Command Console: $e';
      unawaited(startBackgroundRemoteRelayIfAvailable());
      notifyListeners();
      return _lastLog;
    }
  }

  Future<void> _persistRelayBootstrapFromAuth(dynamic rawRelay) async {
    if (rawRelay is! Map) return;
    final bs = RemoteRelayBootstrap.fromJson(Map<String, dynamic>.from(rawRelay));
    _relayBootstrap = bs;
    try {
      await settingsStore?.saveRemoteRelayBootstrap(bs);
    } catch (_) {}
  }

  /// Starts background Encrypted Remote Relay (`aegis-relay/1`) when disconnected from LAN,
  /// so Admin/Operator at home (4G / home Wi-Fi) still receives live incident alerts & popups.
  Future<void> startBackgroundRemoteRelayIfAvailable() async {
    if (_connected) return;
    _relayBootstrap ??= await settingsStore?.loadRemoteRelayBootstrap();
    final bs = _relayBootstrap;
    if (bs == null || !bs.isUsable) return;
    if (_relayClient != null && _relayClient!.isRunning) return;

    await _stopRemoteRelay();
    final client = relayClientFactory?.call(bs) ?? RemoteRelayClient(bootstrap: bs);
    _relayClient = client;
    _relayEventSub = client.events.listen((ev) {
      if (_connected) return;
      unawaited(_handleRemoteEvent(ev));
    });
    _relayConnSub = client.connectionState.listen((_) => notifyListeners());
    await client.start();
    notifyListeners();
  }

  Future<void> _stopRemoteRelay() async {
    _testRemoteRelayActive = false;
    await _relayEventSub?.cancel();
    _relayEventSub = null;
    await _relayConnSub?.cancel();
    _relayConnSub = null;
    final old = _relayClient;
    _relayClient = null;
    if (old != null) {
      await old.dispose();
    }
  }

  Future<void> _handleRemoteEvent(RemoteAlertEvent event) async {
    final next = List<RemoteAlertEvent>.from(_remoteAlerts);
    next.removeWhere((e) => e.eventId == event.eventId);
    next.insert(0, event);
    if (next.length > 50) next.removeRange(50, next.length);
    _remoteAlerts = next;

    final loc = event.locationSummary;
    final prefix = event.isSos
        ? 'SOS Ngoài LAN'
        : (event.isFacility
            ? 'Sự cố Ngoài LAN'
            : (event.isAlertCancel ? 'Hủy cảnh báo' : event.priority.wire));
    _lastLog = '[$prefix · Remote Relay E2EE] ${event.title}${loc.isNotEmpty ? ' ($loc)' : ''}';
    notifyListeners();

    final urgent = !event.isAllClear &&
        !event.isAlertCancel &&
        !event.isOffsiteTest &&
        (event.isSos ||
            event.priority == AlertPriority.critical ||
            event.priority == AlertPriority.emergency);
    if (urgent) {
      await onRemoteEmergencyAlert?.call(event);
    } else {
      await onRemoteInfoNotification?.call(
        'AEGIS-EBS · $prefix (Ngoài LAN)',
        '${event.title}${event.body.isNotEmpty ? ' — ${event.body}' : ''}',
      );
    }
  }

  void dismissRemoteAlert(String eventId) {
    _remoteAlerts = _remoteAlerts.where((e) => e.eventId != eventId).toList();
    notifyListeners();
  }

  void clearRemoteAlerts() {
    _remoteAlerts = const [];
    notifyListeners();
  }

  @visibleForTesting
  Future<void> handleRemoteEventForTest(RemoteAlertEvent event) => _handleRemoteEvent(event);

  @visibleForTesting
  Future<void> activateRemoteRelayForTest(RemoteRelayBootstrap bootstrap) async {
    _relayBootstrap = bootstrap;
    await startBackgroundRemoteRelayIfAvailable();
  }

  void _safeNotify() {
    if (!_disposed) notifyListeners();
  }

  Future<void> logout({bool stopRemoteRelay = true}) async {
    _heartbeatTimer?.cancel();
    _heartbeatTimer = null;
    _pollTimer?.cancel();
    _pollTimer = null;
    if (stopRemoteRelay) {
      await _stopRemoteRelay();
    }
    final old = _client;
    _client = null;
    _connected = false;
    _connecting = false;
    _viaWanFallback = false;
    _role = '';
    _username = '';
    _rollCall = null;
    _pendingSensorCountdowns = const [];
    _systemMode = 'DRILL';
    _floorStatuses = const [];
    _deviceTelemetry = const [];
    _liveEvents = const [];
    _metrics = const SystemMetricsInfo();
    _overview = const {};
    _users = const [];
    _grants = const [];
    _devices = const [];
    _audit = const [];
    _auditTotal = 0;
    _auditHasMore = false;
    _auditLoading = false;
    _auditHeadHash = '';
    _auditVerification = null;
    _auditVerifying = false;
    _auditSeverityCounts = const {'CRITICAL': 0, 'EMERGENCY': 0, 'WARNING': 0, 'INFO': 0};
    _offsiteConfig = const OffsiteChannelConfig();
    _offsiteRecentDispatches = const [];
    _lastOffsiteTestResult = null;
    if (old != null) {
      await old.close(sendLogout: true);
    }
    _safeNotify();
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
        final sm = snap.payload['systemMode']?.toString().trim().toUpperCase();
        if (sm == 'LIVE' || sm == 'DRILL') {
          _systemMode = sm!;
        }
        final floorsRaw = snap.payload['floors'];
        if (floorsRaw is List) {
          _floorStatuses = floorsRaw
              .whereType<Map>()
              .map((m) => FloorStatusInfo.fromJson(Map<String, dynamic>.from(m)))
              .toList();
        }
        final telRaw = snap.payload['deviceTelemetry'];
        if (telRaw is List) {
          _deviceTelemetry = telRaw
              .whereType<Map>()
              .map((m) => DeviceTelemetryInfo.fromJson(Map<String, dynamic>.from(m)))
              .toList();
        }
        final evRaw = snap.payload['liveEvents'];
        if (evRaw is List) {
          _liveEvents = evRaw
              .whereType<Map>()
              .map((m) => LiveSystemEvent.fromJson(Map<String, dynamic>.from(m)))
              .toList();
        }
        final metRaw = snap.payload['metrics'];
        if (metRaw is Map) {
          _metrics = SystemMetricsInfo.fromJson(Map<String, dynamic>.from(metRaw));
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
    if (!_hasTransport || !_connected) return 'Chưa kết nối server.';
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
    final res = await _sendRequest('ALERT_PUBLISH', p);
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
    if (!_hasTransport || !_connected) return 'Chưa kết nối server.';
    final res = await _sendRequest('ALERT_UPDATE', {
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
    if (!_hasTransport || !_connected) return 'Chưa kết nối server.';
    final res = await _sendRequest('ALERT_CANCEL', {
      'requestId': _uuid.v4(),
      'alertId': alertId,
      'reason': reason,
    });
    if (res.payload['ok'] == true) {
      _lastLog = 'Đã hủy cảnh báo $alertId (tombstone).';
      if (_selectedAlertId == alertId) _selectedAlertId = null;
      await refreshLiveStatus();
      return _lastLog;
    }
    _lastLog = 'Hủy thất bại: ${res.payload['code']} — ${res.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  /// Compound All-Clear pattern (ADR-0002): cancels active emergency alert(s) + publishes
  /// 10-minute INFO ALL_CLEAR so every affected device (including ESP32-S3) turns GREEN.
  Future<String> sendAllClear({
    String? alertId,
    int? floorNumber,
    String? zoneCode,
  }) async {
    if (!_hasTransport || !_connected) return 'Chưa kết nối server.';
    var effectiveFloor = floorNumber;
    var effectiveZone = zoneCode;
    final toCancel = <ActiveAlertSummary>[];

    if (alertId != null && alertId.isNotEmpty) {
      final matched = _activeAlerts.where((a) => a.alertId == alertId).toList();
      if (matched.isNotEmpty) {
        toCancel.addAll(matched);
      } else {
        await cancelAlert(alertId, reason: 'ALL_CLEAR — Phòng Admin báo an toàn');
      }
    } else {
      // No specific alert selected: cancel all active non-All-Clear alerts so nothing stays RED
      for (final a in _activeAlerts) {
        if (!a.isAllClear) toCancel.add(a);
      }
    }

    for (final a in toCancel) {
      if (a.floor == 0) {
        // Building-wide alert -> All-Clear MUST also cover the entire building!
        effectiveFloor = null;
        effectiveZone = null;
      }
      await cancelAlert(a.alertId, reason: 'ALL_CLEAR — Phòng Admin báo an toàn');
    }

    final isBuildingWide = effectiveFloor == null || effectiveFloor <= 0;
    return publishAlert(
      priority: 'INFO',
      category: 'ALL_CLEAR',
      title: isBuildingWide
          ? 'BÁO AN TOÀN (ALL-CLEAR) — Toàn tòa nhà đã an toàn'
          : 'BÁO AN TOÀN (ALL-CLEAR) — Khu vực đã trở lại bình thường',
      instruction:
          'Phòng Quản trị (Admin) đã xác nhận tình huống kết thúc an toàn. Mọi người có thể quay lại làm việc bình thường.',
      floorNumber: effectiveFloor,
      zoneCode: effectiveZone,
      simulation: !isLiveMode,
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

  Future<String> setSystemMode(String mode) async {
    if (!_hasTransport || !_connected) return 'Chưa kết nối server.';
    final norm = mode.trim().toUpperCase() == 'LIVE' ? 'LIVE' : 'DRILL';
    final res = await _sendRequest('ADMIN_QUERY', {
      'kind': 'SENSOR_POLICY_SET',
      'systemMode': norm,
    });
    if (res.payload['ok'] == true) {
      final sm = res.payload['systemMode']?.toString().trim().toUpperCase();
      _systemMode = (sm == 'LIVE' || sm == 'DRILL') ? sm! : norm;
      _lastLog = _systemMode == 'LIVE'
          ? 'Đã chuyển sang chế độ Vận hành thật (LIVE).'
          : 'Đã chuyển sang chế độ Diễn tập (DRILL).';
      if (_client != null) await refreshLiveStatus();
      notifyListeners();
      return _lastLog;
    }
    _lastLog = 'Không thể đổi chế độ hệ thống: ${res.payload['code']} — ${res.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> updateSensorPolicy({
    required String mode,
    required int countdownSec,
    required String fireScope,
    required String gasScope,
  }) async {
    if (!_hasTransport || !_connected) return 'Chưa kết nối server.';
    final normMode = mode.trim().toUpperCase();
    final safeCountdown = countdownSec.clamp(1, 60);
    final res = await _sendRequest('ADMIN_QUERY', {
      'kind': 'SENSOR_POLICY_SET',
      'mode': normMode,
      'countdownSec': safeCountdown,
      'fireScope': fireScope,
      'gasScope': gasScope,
    });
    if (res.payload['ok'] == true) {
      final pol = res.payload['sensorPolicy'];
      if (pol is Map<String, dynamic>) {
        _sensorPolicy = SensorAutoPolicy.fromJson(pol);
      }
      final modeDesc = normMode == 'INSTANT'
          ? 'Phát ngay (0 giây sau xác minh 5s)'
          : (normMode == 'MANUAL' ? 'Thủ công (Chờ duyệt tay)' : 'Đếm ngược $safeCountdown giây');
      _lastLog = 'Đã cập nhật chính sách cảm biến: $modeDesc · Lửa=$fireScope · Gas=$gasScope.';
      if (_client != null) await refreshLiveStatus();
      notifyListeners();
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

  Future<void> refreshAdminAll({
    String deviceQuery = '',
    int? deviceFloor,
    bool onlyOnline = true,
  }) async {
    if (!isAdmin || !_hasTransport || !_connected) return;
    await Future.wait([
      refreshAdminOverview(),
      refreshAdminUsers(),
      refreshAdminGrants(),
      refreshAdminDevices(query: deviceQuery, floorNumber: deviceFloor, onlyOnline: onlyOnline),
      refreshAdminAudit(),
      verifyAdminAuditChain(),
      refreshOffsiteConfig(),
    ]);
  }

  // ---- Off-LAN Hybrid Notifications Admin Commands -------------------------

  Future<OffsiteChannelConfig?> refreshOffsiteConfig() async {
    if (!isAdmin || !_hasTransport) return null;
    _offsiteLoading = true;
    notifyListeners();
    try {
      final r = await _sendRequest('ADMIN_QUERY', const {'kind': 'OFFSITE_CONFIG_GET'});
      if (r.payload['ok'] == true) {
        final cfgRaw = r.payload['config'];
        if (cfgRaw is Map) {
          _offsiteConfig = OffsiteChannelConfig.fromJson(Map<String, dynamic>.from(cfgRaw));
        }
        final recentRaw = r.payload['recentDispatches'];
        if (recentRaw is List) {
          _offsiteRecentDispatches = recentRaw
              .whereType<Map>()
              .map((m) => Map<String, dynamic>.from(m))
              .toList();
        }
        return _offsiteConfig;
      }
      return null;
    } catch (_) {
      return null;
    } finally {
      _offsiteLoading = false;
      notifyListeners();
    }
  }

  Future<Map<String, dynamic>> updateOffsiteConfig(Map<String, dynamic> payload) async {
    if (!isAdmin || !_hasTransport) {
      return const {'ok': false, 'code': 'FORBIDDEN', 'message': 'Cần quyền SYSTEM_ADMIN'};
    }
    final req = <String, dynamic>{...payload, 'kind': 'OFFSITE_CONFIG_SET'};
    _offsiteLoading = true;
    notifyListeners();
    try {
      final r = await _sendRequest('ADMIN_QUERY', req, timeout: const Duration(seconds: 12));
      final data = Map<String, dynamic>.from(r.payload);
      if (data['ok'] == true) {
        if (data['config'] is Map) {
          _offsiteConfig = OffsiteChannelConfig.fromJson(
            Map<String, dynamic>.from(data['config'] as Map),
          );
        }
        _lastLog = 'Đã lưu cấu hình Thông báo ngoài LAN (${_offsiteConfig.activeChannelCount} kênh bật).';
        unawaited(syncOffsiteRelayBootstrap());
      } else {
        _lastLog = 'Lưu cấu hình ngoài LAN thất bại: ${data['message'] ?? data['code']}';
      }
      return data;
    } catch (e) {
      _lastLog = 'Lỗi lưu cấu hình ngoài LAN: $e';
      return {'ok': false, 'code': 'ERROR', 'message': e.toString()};
    } finally {
      _offsiteLoading = false;
      notifyListeners();
    }
  }

  Future<OffsiteTestResult> testOffsiteChannels({String channel = 'ALL'}) async {
    if (!isAdmin || !_hasTransport) {
      return const OffsiteTestResult(
        ok: false,
        overall: 'FAILED',
        results: [],
        errorMessage: 'Cần quyền SYSTEM_ADMIN',
      );
    }
    _offsiteTesting = true;
    notifyListeners();
    try {
      final r = await _sendRequest(
        'ADMIN_QUERY',
        {'kind': 'OFFSITE_TEST', 'channel': channel.trim().toUpperCase()},
        timeout: const Duration(seconds: 18),
      );
      final res = OffsiteTestResult.fromJson(r.payload);
      _lastOffsiteTestResult = res;
      _lastLog = res.ok
          ? 'Gửi thử ngoài LAN ($channel): ${res.overall} (${res.results.length} kênh).'
          : 'Gửi thử ngoài LAN lỗi: ${res.errorMessage ?? res.overall}';
      unawaited(refreshOffsiteConfig());
      return res;
    } catch (e) {
      final fail = OffsiteTestResult(
        ok: false,
        overall: 'FAILED',
        results: const [],
        errorMessage: e.toString(),
      );
      _lastOffsiteTestResult = fail;
      _lastLog = 'Lỗi gửi thử ngoài LAN: $e';
      return fail;
    } finally {
      _offsiteTesting = false;
      notifyListeners();
    }
  }

  Future<RemoteRelayBootstrap?> syncOffsiteRelayBootstrap() async {
    if (!_hasTransport || !_connected) return null;
    try {
      final r = await _sendRequest('ADMIN_QUERY', const {'kind': 'OFFSITE_RELAY_BOOTSTRAP'});
      if (r.payload['ok'] == true && r.payload['offsiteRelay'] is Map) {
        final bs = RemoteRelayBootstrap.fromJson(
          Map<String, dynamic>.from(r.payload['offsiteRelay'] as Map),
        );
        _relayBootstrap = bs;
        await settingsStore?.saveRemoteRelayBootstrap(bs);
        notifyListeners();
        return bs;
      }
    } catch (_) {}
    return null;
  }

  Future<void> refreshAdminOverview() async {
    if (!isAdmin || !_hasTransport) return;
    final r = await _sendRequest('ADMIN_QUERY', const {'kind': 'OVERVIEW'});
    if (r.payload['ok'] == true) {
      _overview = Map<String, dynamic>.from(r.payload);
      notifyListeners();
    }
  }

  Future<void> refreshAdminUsers() async {
    if (!isAdmin || !_hasTransport) return;
    final r = await _sendRequest('ADMIN_QUERY', const {'kind': 'USERS'});
    if (r.payload['ok'] == true) {
      _users = (r.payload['users'] as List? ?? const []).whereType<Map<String, dynamic>>().toList();
      notifyListeners();
    }
  }

  Future<void> refreshAdminGrants() async {
    if (!isAdmin || !_hasTransport) return;
    final r = await _sendRequest('ADMIN_QUERY', const {'kind': 'GRANTS'});
    if (r.payload['ok'] == true) {
      _grants =
          (r.payload['grants'] as List? ?? const []).whereType<Map<String, dynamic>>().toList();
      notifyListeners();
    }
  }

  bool _lastDevicesOnlyOnline = true;
  String _lastDevicesQuery = '';
  int? _lastDevicesFloor;

  Future<void> refreshAdminDevices({
    String? query,
    int? floorNumber,
    bool? onlyOnline,
  }) async {
    if (!isAdmin || !_hasTransport) return;
    final effectiveQuery = query ?? _lastDevicesQuery;
    final effectiveFloor = query != null || onlyOnline != null ? floorNumber : _lastDevicesFloor;
    final effectiveOnlyOnline = onlyOnline ?? _lastDevicesOnlyOnline;
    _lastDevicesQuery = effectiveQuery;
    _lastDevicesFloor = effectiveFloor;
    _lastDevicesOnlyOnline = effectiveOnlyOnline;

    final req = <String, dynamic>{
      'kind': 'DEVICES',
      'limit': 150,
      'onlyOnline': effectiveOnlyOnline,
    };
    if (effectiveQuery.trim().isNotEmpty) req['query'] = effectiveQuery.trim();
    if (effectiveFloor != null && effectiveFloor > 0) req['floorNumber'] = effectiveFloor;
    final r = await _sendRequest('ADMIN_QUERY', req);
    if (r.payload['ok'] == true) {
      _devices =
          (r.payload['devices'] as List? ?? const []).whereType<Map<String, dynamic>>().toList();
      _devicesTotal = (r.payload['totalCount'] as num?)?.toInt() ?? _devices.length;
      _devicesTruncated = r.payload['truncated'] == true;
      notifyListeners();
    }
  }

  Future<void> refreshAdminAudit({
    String? action,
    String? outcome,
    String? query,
    String? fromIso,
    bool clearFromIso = false,
    String? toIso,
    bool clearToIso = false,
    String? incidentType,
    String? severity,
    int? floorNumber,
    bool clearFloorNumber = false,
    bool? excludeDuplicates,
    int? targetCount,
    bool append = false,
  }) async {
    if (!isAdmin || !_hasTransport) return;
    final effectiveAction = action ?? _lastAuditAction;
    final effectiveOutcome = outcome ?? _lastAuditOutcome;
    final effectiveQuery = query ?? _lastAuditQuery;
    final effectiveFrom = clearFromIso
        ? null
        : (fromIso != null ? (fromIso.trim().isEmpty ? null : fromIso.trim()) : _lastAuditFromIso);
    final effectiveTo = clearToIso
        ? null
        : (toIso != null ? (toIso.trim().isEmpty ? null : toIso.trim()) : _lastAuditToIso);
    final effectiveIncidentType = incidentType ?? _lastAuditIncidentType;
    final effectiveSeverity = severity ?? _lastAuditSeverity;
    final effectiveFloor = clearFloorNumber
        ? null
        : (floorNumber != null ? (floorNumber <= 0 ? null : floorNumber) : _lastAuditFloorNumber);
    final effectiveExcludeDup = excludeDuplicates ?? _lastAuditExcludeDuplicates;
    final effectiveTarget = (targetCount ?? _lastAuditTargetCount).clamp(50, 2000);

    _lastAuditAction = effectiveAction;
    _lastAuditOutcome = effectiveOutcome;
    _lastAuditQuery = effectiveQuery;
    _lastAuditFromIso = effectiveFrom;
    _lastAuditToIso = effectiveTo;
    _lastAuditIncidentType = effectiveIncidentType;
    _lastAuditSeverity = effectiveSeverity;
    _lastAuditFloorNumber = effectiveFloor;
    _lastAuditExcludeDuplicates = effectiveExcludeDup;
    _lastAuditTargetCount = effectiveTarget;

    _auditLoading = true;
    notifyListeners();
    try {
      final accumulated = append ? List<Map<String, dynamic>>.from(_audit) : <Map<String, dynamic>>[];
      var offset = append ? accumulated.length : 0;
      final desiredTotal = append ? accumulated.length + effectiveTarget : effectiveTarget;
      var totalCount = _auditTotal;
      var hasMore = true;
      var pages = 0;

      while (hasMore && accumulated.length < desiredTotal && pages < 12) {
        final remaining = desiredTotal - accumulated.length;
        final pageLimit = remaining > 180 ? 180 : remaining;
        final req = buildAuditQueryPayload(
          limit: pageLimit,
          offset: offset,
          action: effectiveAction,
          outcome: effectiveOutcome,
          query: effectiveQuery,
          excludeDuplicates: effectiveExcludeDup,
          fromIso: effectiveFrom,
          toIso: effectiveTo,
          incidentType: effectiveIncidentType,
          severity: effectiveSeverity,
          floorNumber: effectiveFloor,
        );
        final r = await _sendRequest('ADMIN_QUERY', req);
        if (r.payload['ok'] != true) break;
        final rows = (r.payload['audit'] as List? ?? const [])
            .whereType<Map<String, dynamic>>()
            .toList();
        final head = r.payload['headHash']?.toString().trim();
        if (head != null && head.isNotEmpty) _auditHeadHash = head;
        final sevCountsRaw = r.payload['severityCounts'];
        if (sevCountsRaw is Map) {
          _auditSeverityCounts = _normalizeSeverityCounts(sevCountsRaw);
        }
        totalCount = ((r.payload['dbTotalCount'] ?? r.payload['totalCount']) as num?)?.toInt() ??
            (offset + rows.length);
        accumulated.addAll(rows);
        offset += rows.length;
        hasMore = r.payload['hasMore'] == true && rows.isNotEmpty;
        pages++;
      }

      _audit = accumulated;
      _auditTotal = totalCount < accumulated.length ? accumulated.length : totalCount;
      _auditHasMore = hasMore;
    } finally {
      _auditLoading = false;
      notifyListeners();
    }
  }

  Future<AuditChainVerification?> verifyAdminAuditChain() async {
    if (!isAdmin || !_hasTransport) return null;
    _auditVerifying = true;
    notifyListeners();
    try {
      final r = await _sendRequest('ADMIN_QUERY', const {'kind': 'AUDIT_VERIFY'});
      if (r.payload['ok'] == true) {
        final v = AuditChainVerification.fromJson(r.payload);
        _auditVerification = v;
        if (v.headHash.isNotEmpty) _auditHeadHash = v.headHash;
        _lastLog = v.valid
            ? 'Audit SHA-256 HỢP LỆ (${v.chainedRows}/${v.totalRows} bản ghi niêm phong).'
            : 'CẢNH BÁO: Chuỗi Audit SHA-256 BỊ LỖI tại seq #${v.firstBrokenSeq} (${v.reason ?? 'tampered'}).';
        return v;
      }
      return null;
    } finally {
      _auditVerifying = false;
      notifyListeners();
    }
  }

  Future<Map<String, dynamic>> createUser({
    required String username,
    required String role,
    String? password,
    bool autoGrant = false,
    int? floorNumber,
  }) async {
    if (!_hasTransport || !isAdmin) return {'ok': false, 'message': 'Cần quyền SYSTEM_ADMIN'};
    final payload = buildCreateUserPayload(
      username: username,
      role: role,
      buildingId: _buildingId,
      password: password,
      autoGrant: autoGrant,
      floorNumber: floorNumber,
    );
    final r = await _sendRequest('ADMIN_USER_CREATE', payload);
    if (r.payload['ok'] == true) {
      _lastLog = 'Đã tạo tài khoản ${username.trim()} (${role.trim().toUpperCase()}).';
      await refreshAdminUsers();
      if (autoGrant || r.payload['grant'] != null) {
        await refreshAdminGrants();
      }
      await refreshAdminOverview();
    } else {
      _lastLog = 'Tạo tài khoản thất bại: ${r.payload['message'] ?? r.payload['code']}';
      notifyListeners();
    }
    return Map<String, dynamic>.from(r.payload);
  }

  Future<Map<String, dynamic>> updateUserRole({
    required String username,
    required String role,
    bool autoGrant = false,
    int? floorNumber,
  }) async {
    if (!_hasTransport || !isAdmin) return {'ok': false, 'message': 'Cần quyền SYSTEM_ADMIN'};
    final payload = buildUpdateUserRolePayload(
      username: username,
      role: role,
      buildingId: _buildingId,
      autoGrant: autoGrant,
      floorNumber: floorNumber,
    );
    final r = await _sendRequest('ADMIN_USER_UPDATE_ROLE', payload);
    if (r.payload['ok'] == true) {
      _lastLog = 'Đã đổi quyền ${username.trim()} → ${role.trim().toUpperCase()}.';
      await refreshAdminUsers();
      await refreshAdminGrants();
      await refreshAdminOverview();
    } else {
      _lastLog = 'Đổi quyền thất bại: ${r.payload['message'] ?? r.payload['code']}';
      notifyListeners();
    }
    return Map<String, dynamic>.from(r.payload);
  }

  Future<Map<String, dynamic>> resetUserPassword({
    required String username,
    String? password,
  }) async {
    if (!_hasTransport || !isAdmin) return {'ok': false, 'message': 'Cần quyền SYSTEM_ADMIN'};
    final payload = buildResetUserPasswordPayload(
      username: username,
      password: password,
    );
    final r = await _sendRequest('ADMIN_USER_RESET_PASSWORD', payload);
    if (r.payload['ok'] == true) {
      _lastLog = 'Đã đặt lại mật khẩu cho ${username.trim()} (ngắt phiên cũ).';
      if (username.trim() != _username) {
        await refreshAdminUsers();
      } else {
        notifyListeners();
      }
    } else {
      _lastLog = 'Đặt lại mật khẩu thất bại: ${r.payload['message'] ?? r.payload['code']}';
      notifyListeners();
    }
    return Map<String, dynamic>.from(r.payload);
  }

  Future<Map<String, dynamic>> enrollDevice({
    required String deviceCode,
    required int floorNumber,
    required String zoneCode,
    String? secret,
  }) async {
    if (!_hasTransport || !isAdmin) return {'ok': false, 'message': 'Cần quyền SYSTEM_ADMIN'};
    final payload = buildEnrollDevicePayload(
      deviceCode: deviceCode,
      buildingId: _buildingId,
      floorNumber: floorNumber,
      zoneCode: zoneCode,
      secret: secret,
    );
    final r = await _sendRequest('ADMIN_DEVICE_ENROLL', payload);
    if (r.payload['ok'] == true) {
      _lastLog = 'Đã cấp phát thiết bị mới ${deviceCode.trim()} (${zoneCode.trim()}).';
      await refreshAdminDevices();
      await refreshAdminOverview();
    } else {
      _lastLog = 'Cấp phát thiết bị thất bại: ${r.payload['message'] ?? r.payload['code']}';
      notifyListeners();
    }
    return Map<String, dynamic>.from(r.payload);
  }

  Future<Map<String, dynamic>> rotateDeviceSecret({
    required String deviceCode,
    String? secret,
  }) async {
    if (!_hasTransport || !isAdmin) return {'ok': false, 'message': 'Cần quyền SYSTEM_ADMIN'};
    final payload = buildRotateDeviceSecretPayload(
      deviceCode: deviceCode,
      secret: secret,
    );
    final r = await _sendRequest('ADMIN_DEVICE_ROTATE_SECRET', payload);
    if (r.payload['ok'] == true) {
      _lastLog = 'Đã xoay mã bí mật cho ${deviceCode.trim()} (ngắt phiên cũ).';
      await refreshAdminDevices();
      await refreshAdminOverview();
    } else {
      _lastLog = 'Xoay secret thất bại: ${r.payload['message'] ?? r.payload['code']}';
      notifyListeners();
    }
    return Map<String, dynamic>.from(r.payload);
  }

  Future<String> toggleDevice(String deviceId, bool enabled) async {
    if (!_hasTransport || !isAdmin) return 'Cần quyền SYSTEM_ADMIN';
    final r = await _sendRequest('ADMIN_DEVICE_TOGGLE', {'deviceId': deviceId, 'enabled': enabled});
    await refreshAdminDevices();
    await refreshAdminOverview();
    _lastLog = r.payload['ok'] == true
        ? 'Đã ${enabled ? 'mở khóa' : 'khóa & ngắt socket'} thiết bị ${r.payload['deviceCode']}.'
        : 'Lỗi: ${r.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> toggleUser(String userId, bool enabled) async {
    if (!_hasTransport || !isAdmin) return 'Cần quyền SYSTEM_ADMIN';
    final r = await _sendRequest('ADMIN_USER_TOGGLE', {'userId': userId, 'enabled': enabled});
    await refreshAdminUsers();
    _lastLog = r.payload['ok'] == true
        ? 'Đã ${enabled ? 'mở khóa' : 'khóa tức thời'} tài khoản ${r.payload['username']}.'
        : 'Lỗi: ${r.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> approveGrant({required String username, int? floorNumber}) async {
    if (!_hasTransport || !isAdmin) return 'Cần quyền SYSTEM_ADMIN';
    final p = <String, dynamic>{
      'username': username.trim(),
      'buildingId': _buildingId,
      'scope': 'PUBLISH',
    };
    if (floorNumber != null && floorNumber > 0) p['floorNumber'] = floorNumber;
    final r = await _sendRequest('ADMIN_GRANT_APPROVE', p);
    await refreshAdminGrants();
    _lastLog = r.payload['ok'] == true
        ? 'Đã cấp quyền phát cho $username${floorNumber != null ? ' (Tầng $floorNumber)' : ' (Toàn tòa nhà)'}.'
        : 'Lỗi cấp quyền: ${r.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  Future<String> revokeGrant(String grantId) async {
    if (!_hasTransport || !isAdmin) return 'Cần quyền SYSTEM_ADMIN';
    final r = await _sendRequest('ADMIN_GRANT_REVOKE', {'grantId': grantId});
    await refreshAdminGrants();
    _lastLog = r.payload['ok'] == true
        ? 'Đã thu hồi quyền $grantId.'
        : 'Lỗi thu hồi: ${r.payload['message']}';
    notifyListeners();
    return _lastLog;
  }

  /// Sends EBSP `ADMIN_DB_RESET {mode, confirm}` over TLS `:9443` to perform a clean demo DB wipe.
  Future<Map<String, dynamic>> resetDatabase({
    String mode = 'FACTORY',
    String confirm = 'RESET',
  }) async {
    if (!_hasTransport || !isAdmin) {
      return const {'ok': false, 'code': 'FORBIDDEN', 'message': 'Cần quyền SYSTEM_ADMIN'};
    }
    final payload = buildResetDatabasePayload(mode: mode, confirm: confirm);
    try {
      final r = await _sendRequest(
        'ADMIN_DB_RESET',
        payload,
        timeout: const Duration(seconds: 15),
      );
      final data = Map<String, dynamic>.from(r.payload);
      final ok = data['ok'] == true;
      final resMode = (data['mode'] ?? payload['mode']).toString();
      final head = (data['auditHeadHash'] ?? '').toString();
      final usersCount = (data['usersCount'] as num?)?.toInt() ?? 0;
      final devicesCount = (data['devicesCount'] as num?)?.toInt() ?? 0;
      final message = (data['message'] ??
              (ok
                  ? 'Đã xóa sạch DB ($resMode) — $usersCount tài khoản, $devicesCount thiết bị.'
                  : 'Xóa sạch DB thất bại: ${data['code'] ?? 'ERROR'}'))
          .toString();

      if (ok) {
        _rollCall = null;
        _selectedAlertId = null;
        _activeAlerts = const [];
        _sosReports = const [];
        _facilityReports = const [];
        _pendingSensorCountdowns = const [];
        final shortHead = head.length > 12 ? '${head.substring(0, 12)}…' : head;
        _lastLog =
            'Đã reset DB ($resMode): $usersCount user, $devicesCount thiết bị${shortHead.isNotEmpty ? ' · audit=$shortHead' : ''}.';
        notifyListeners();
        // Best-effort live + admin refresh (safe if a custom admin session was closed by FACTORY).
        try {
          if (_connected) {
            await refreshLiveStatus();
            await refreshAdminAll();
          }
        } catch (_) {}
      } else {
        _lastLog = 'Reset DB thất bại: ${data['message'] ?? data['code']}';
        notifyListeners();
      }

      return <String, dynamic>{
        ...data,
        'ok': ok,
        'mode': resMode,
        'auditHeadHash': head,
        'usersCount': usersCount,
        'devicesCount': devicesCount,
        'message': message,
      };
    } catch (e) {
      _lastLog = 'Lỗi ADMIN_DB_RESET: $e';
      notifyListeners();
      return <String, dynamic>{
        'ok': false,
        'mode': payload['mode'],
        'auditHeadHash': '',
        'usersCount': 0,
        'devicesCount': 0,
        'code': e is EbspTlsException ? (e.code ?? 'TLS_ERROR') : 'ERROR',
        'message': e.toString(),
      };
    }
  }

  /// Sends EBSP `DEVICE_HW_TEST {deviceCode, component, durationMs}` over TLS `:9443`
  /// with a 16s timeout so the server's 12s ESP32-S3 wait completes cleanly.
  Future<Map<String, dynamic>> runDeviceHwTest({
    required String deviceCode,
    required String component,
    int durationMs = 1500,
  }) async {
    final comp = component.trim().toUpperCase();
    if (!_hasTransport || !isAdmin) {
      return <String, dynamic>{
        'ok': false,
        'passed': false,
        'code': 'FORBIDDEN',
        'component': comp,
        'summary': 'Cần quyền SYSTEM_ADMIN',
        'durationMs': 0,
        'details': const <String, dynamic>{},
      };
    }
    final payload = buildDeviceHwTestPayload(
      deviceCode: deviceCode,
      component: comp,
      durationMs: durationMs,
    );
    try {
      final r = await _sendRequest(
        'DEVICE_HW_TEST',
        payload,
        timeout: const Duration(seconds: 16),
      );
      final data = Map<String, dynamic>.from(r.payload);
      final ok = data['ok'] == true;
      final passed = data['passed'] == true;
      final code = (data['code'] ?? (ok ? 'OK' : 'FAILED')).toString();
      final resComponent = (data['component'] ?? comp).toString();
      final summary = (data['summary'] ?? data['message'] ?? (passed ? 'PASS' : code)).toString();
      final elapsed = (data['durationMs'] as num?)?.toInt() ?? 0;
      final details = data['details'] is Map<String, dynamic>
          ? Map<String, dynamic>.from(data['details'] as Map<String, dynamic>)
          : const <String, dynamic>{};

      _lastLog =
          'Test mạch ${deviceCode.trim()} [$resComponent]: ${ok && passed ? 'PASS' : code} — $summary';
      notifyListeners();

      return <String, dynamic>{
        ...data,
        'ok': ok,
        'passed': passed,
        'code': code,
        'component': resComponent,
        'summary': summary,
        'durationMs': elapsed,
        'details': details,
      };
    } on EbspTlsException catch (e) {
      final code = e.code == 'REQUEST_TIMEOUT' ? 'TIMEOUT' : (e.code ?? 'TLS_ERROR');
      _lastLog = 'Test mạch ${deviceCode.trim()} [$comp] lỗi ($code): ${e.message}';
      notifyListeners();
      return <String, dynamic>{
        'ok': false,
        'passed': false,
        'code': code,
        'component': comp,
        'summary': e.message,
        'durationMs': 0,
        'details': const <String, dynamic>{},
      };
    } catch (e) {
      _lastLog = 'Test mạch ${deviceCode.trim()} [$comp] lỗi: $e';
      notifyListeners();
      return <String, dynamic>{
        'ok': false,
        'passed': false,
        'code': 'ERROR',
        'component': comp,
        'summary': e.toString(),
        'durationMs': 0,
        'details': const <String, dynamic>{},
      };
    }
  }

  @override
  void dispose() {
    _disposed = true;
    unawaited(logout());
    super.dispose();
  }
}
