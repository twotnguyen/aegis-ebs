import 'dart:async';
import 'dart:math';

import 'package:flutter/foundation.dart';
import 'package:uuid/uuid.dart';

import '../audio/alarm_sound_service.dart';
import '../models/alert_item.dart';
import '../models/building_topology.dart';
import '../models/field_report.dart';
import '../models/offsite_models.dart';
import '../models/server_profile.dart';
import '../protocol/ebsp_envelope.dart';
import '../protocol/ebsp_tls_client.dart';
import '../protocol/multicast_hint_listener.dart';
import '../protocol/net_validators.dart';
import '../protocol/udp_discovery.dart';
import '../storage/app_settings_store.dart';
import '../storage/local_inbox_db.dart';
import 'remote_relay_client.dart';

enum WorkstationLinkState {
  unconfigured,
  connecting,
  online,
  remoteRelay,
  reconnecting,
  authRejected,
  stopped,
}

class IncomingToast {
  const IncomingToast({
    required this.id,
    required this.title,
    required this.body,
    required this.isAllClear,
    required this.isSuccess,
    this.alertId,
  });

  final String id;
  final String title;
  final String body;
  final bool isAllClear;
  final bool isSuccess;
  final String? alertId;
}

/// Core Workstation & Mobile Client engine over native EBSP/2.0 TLS (:9443) + UDP Discovery (:9999)
/// + Ed25519 Scoped Multicast (:9998) + durable SQLite inbox & offline report outbox.
class WorkstationEngine extends ChangeNotifier {
  WorkstationEngine({
    required this.caPemBytes,
    required this.alarmSound,
    this.settingsStore,
    this.relayClientFactory,
    this.onEmergencyWindowTrigger,
    this.onNativeInfoNotification,
    this.onTrayStateChanged,
  });

  final Uint8List caPemBytes;
  final AlarmSoundService alarmSound;
  final AppSettingsStore? settingsStore;
  final RemoteRelayClient Function(RemoteRelayBootstrap bootstrap)? relayClientFactory;
  final Future<void> Function(AlertItem alert)? onEmergencyWindowTrigger;
  final Future<void> Function(String title, String body)? onNativeInfoNotification;
  final Future<void> Function(WorkstationLinkState state, bool hasActiveCritical)? onTrayStateChanged;

  final Uuid _uuid = const Uuid();
  final MulticastHintListener _multicast = MulticastHintListener();

  ServerProfile? _serverProfile;
  DeviceProfile? _deviceProfile;
  LocalInboxDb? _db;
  EbspTlsClient? _client;
  StreamSubscription<EbspEnvelope>? _frameSub;
  StreamSubscription<String?>? _closeSub;
  RemoteRelayBootstrap? _relayBootstrap;
  RemoteRelayClient? _relayClient;
  StreamSubscription<RemoteAlertEvent>? _relayEventSub;
  StreamSubscription<bool>? _relayConnSub;
  Timer? _heartbeatTimer;
  Timer? _reconnectTimer;
  int _generation = 0;
  int _reconnectAttempt = 0;
  bool _viaWanFallback = false;

  bool _disposed = false;
  WorkstationLinkState _state = WorkstationLinkState.unconfigured;
  String _statusMessage = 'Chưa cấu hình máy trạm';
  String _resolvedHost = '';
  String _verifiedTlsHost = '';
  int _resolvedPort = 9443;
  String _serverId = '';
  String _authenticatedDeviceId = '';
  int _floorNumber = 0;
  String _zoneCode = '';
  String _zoneLabel = '';
  int _heartbeatIntervalMs = 10000;
  DateTime? _lastSyncAt;

  List<AlertItem> _alerts = const [];
  List<FieldReport> _serverReports = const [];
  List<QueuedFieldReport> _queuedReports = const [];
  List<FloorInfo> _floors = const [];
  List<ZoneInfo> _zones = const [];

  AlertItem? _activeOverlayAlert;
  IncomingToast? _cornerToast;
  Timer? _toastTimer;

  WorkstationLinkState get state => _state;
  bool get isOnline => _state == WorkstationLinkState.online;
  bool get isRemoteRelay => _state == WorkstationLinkState.remoteRelay;
  bool get isViaWanFallback => _viaWanFallback;
  RemoteRelayBootstrap? get relayBootstrap => _relayBootstrap;
  bool get hasUsableRemoteRelay => _relayBootstrap?.isUsable == true;
  bool get isRelayStreamConnected => _relayClient?.isConnected == true;
  int get relayReceivedCount => _relayClient?.receivedPackets ?? 0;
  int get relayRejectedCount => _relayClient?.rejectedPackets ?? 0;
  String get statusMessage => _statusMessage;
  ServerProfile? get serverProfile => _serverProfile;
  DeviceProfile? get deviceProfile => _deviceProfile;
  String get resolvedHost => _resolvedHost;
  /// Hostname/IP that has passed pinned CA TLS handshake AND `SERVER_HELLO` verification.
  /// Security-sensitive consumers (such as LAN OTA updates) MUST read this instead of [resolvedHost].
  String get verifiedTlsHost => _verifiedTlsHost;
  int get resolvedPort => _resolvedPort;
  String get serverId => _serverId;
  String get authenticatedDeviceId => _authenticatedDeviceId;
  int get floorNumber => _floorNumber;
  String get zoneCode => _zoneCode;
  String get zoneLabel => _zoneLabel;
  DateTime? get lastSyncAt => _lastSyncAt;
  int get multicastValidCount => _multicast.receivedValid;
  int get multicastDroppedScope => _multicast.droppedOutOfScope;

  List<AlertItem> get alerts => _alerts;
  List<AlertItem> get activeAlerts => _alerts.where((a) => a.isActive).toList();
  List<FloorInfo> get floors => _floors;
  List<ZoneInfo> get zones => _zones;
  AlertItem? get activeOverlayAlert => _activeOverlayAlert;
  IncomingToast? get cornerToast => _cornerToast;
  int get offlineReportQueueCount => _queuedReports.length;

  /// Combined view of locally queued offline reports + server-tracked SOS/Facility reports.
  List<FieldReport> get myReports {
    final code = _deviceProfile?.deviceCode ?? '';
    final queued = _queuedReports
        .map((q) => q.toDisplayReport(
              deviceId: _authenticatedDeviceId,
              deviceCode: code,
              senderFloor: _floorNumber,
              senderZone: _zoneCode,
              senderZoneLabel: _zoneLabel,
            ))
        .toList();
    return [...queued, ..._serverReports];
  }

  bool get hasUnackedEmergency => _alerts.any((a) =>
      a.isActive &&
      !a.isUserAcked &&
      !a.isAllClear &&
      (a.priority == AlertPriority.critical || a.priority == AlertPriority.emergency));

  String get locationDisplay {
    if (_floorNumber > 0) {
      final z = _zoneLabel.isNotEmpty && _zoneLabel != _zoneCode
          ? '$_zoneCode · $_zoneLabel'
          : _zoneCode;
      return 'Tầng $_floorNumber · $z';
    }
    return _deviceProfile?.deviceCode ?? 'Chưa định vị';
  }

  /// Starts or hot-switches the active Server Profile & Device Profile (e.g. Home -> School Hotspot).
  Future<void> configureAndConnect({
    required ServerProfile server,
    required DeviceProfile device,
  }) async {
    final prevDeviceCode = _deviceProfile?.deviceCode;
    _serverProfile = server;
    _deviceProfile = device;
    _generation++;
    final myGen = _generation;
    _reconnectAttempt = 0;
    _verifiedTlsHost = '';
    _viaWanFallback = false;
    await _disconnectTransport();
    await _stopRemoteRelay();

    _relayBootstrap ??= await settingsStore?.loadRemoteRelayBootstrap();

    if (_db == null || prevDeviceCode != device.deviceCode) {
      await _db?.close();
      _db = await LocalInboxDb.openForDevice(device.deviceCode);
    }
    await _reloadLocalState();
    await _multicast.start(onValidHint: (_) {
      if (isOnline && myGen == _generation) {
        unawaited(syncNow());
      }
    });

    _setState(WorkstationLinkState.connecting, 'Đang kết nối tới ${server.name} (${server.host}:${server.port})...');
    unawaited(_connectLoop(myGen));
  }

  Future<void> reconnectNow() async {
    if (_serverProfile == null || _deviceProfile == null) return;
    await configureAndConnect(server: _serverProfile!, device: _deviceProfile!);
  }

  Future<void> stop() async {
    _generation++;
    _verifiedTlsHost = '';
    _viaWanFallback = false;
    await _disconnectTransport();
    await _stopRemoteRelay();
    await _multicast.stop();
    alarmSound.stopLoop();
    _setState(WorkstationLinkState.stopped, 'Đã ngắt kết nối máy trạm');
  }

  Future<void> _connectAndAuthenticate({
    required int gen,
    required String host,
    required int port,
    required DeviceProfile device,
    required bool isWan,
    String? discoveryNonce,
    String? expectedServerId,
  }) async {
    _resolvedHost = host;
    _resolvedPort = port;
    if (_state != WorkstationLinkState.remoteRelay) {
      _setState(
        WorkstationLinkState.connecting,
        isWan
            ? 'Đang thử kết nối WAN TLS dự phòng tới $host:$port...'
            : 'Đang bắt tay TLS tới $host:$port...',
      );
    }

    final tls = await EbspTlsClient.connect(
      host: host,
      port: port,
      caPemBytes: caPemBytes,
    );
    if (gen != _generation) {
      await tls.close();
      return;
    }

    final hello = await tls.hello(
      clientType: 'DEVICE',
      deviceId: device.deviceCode,
      nonce: discoveryNonce,
      expectedServerId: expectedServerId,
    );
    _verifiedTlsHost = host;
    _viaWanFallback = isWan;
    _serverId = (hello.payload['serverId'] ?? 'AEGIS-BLD-A').toString();
    final hb = hello.payload['heartbeatIntervalMs'];
    if (hb is num && hb.toInt() >= 1000) _heartbeatIntervalMs = hb.toInt();

    final auth = await tls.request('AUTH_DEVICE', {
      'deviceCode': device.deviceCode,
      'credential': device.secret,
      'deviceId': device.deviceCode,
      'secret': device.secret,
    });
    if (gen != _generation) {
      await tls.close();
      return;
    }
    if (auth.payload['ok'] != true) {
      final code = (auth.payload['code'] ?? 'AUTH_FAILED').toString();
      await tls.close();
      if (code == 'RATE_LIMITED') {
        throw EbspTlsException('Bị giới hạn tốc độ đăng nhập ($code)', code: code);
      }
      _setState(
        WorkstationLinkState.authRejected,
        'Xác thực thiết bị ${device.deviceCode} bị từ chối ($code). Kiểm tra lại mã thiết bị hoặc mật khẩu.',
      );
      return;
    }

    _authenticatedDeviceId = (auth.payload['deviceId'] ?? device.deviceCode).toString();
    _floorNumber = (auth.payload['floorNumber'] as num?)?.toInt() ?? 0;
    _zoneCode = (auth.payload['zoneCode'] ?? '').toString();
    _zoneLabel = (auth.payload['zoneLabel'] ?? _zoneCode).toString();
    final hintKey = HintSignatureVerifier.decodeX509PublicKey(auth.payload['hintPublicKey']?.toString());
    _multicast.updateSessionContext(
      publicKey: hintKey,
      floorNumber: _floorNumber,
      zoneCode: _zoneCode,
    );

    // Sync Encrypted Remote Relay E2EE bootstrap received inside the authenticated TLS session
    await _persistRelayBootstrapFromAuth(auth.payload['offsiteRelay']);

    // Returning to LAN/WAN TLS -> immediately stop Remote Relay stream
    await _stopRemoteRelay();

    _client = tls;
    _reconnectAttempt = 0;
    _frameSub = tls.unsolicitedFrames.listen((env) => _onUnsolicitedFrame(gen, env));
    _closeSub = tls.onClosed.listen((reason) {
      if (gen != _generation) return;
      _onDisconnected(gen, reason);
    });
    _startHeartbeat(gen);

    _setState(
      WorkstationLinkState.online,
      isWan
          ? 'Trực tuyến WAN · $_serverId ($host:$port) · $locationDisplay'
          : 'Trực tuyến · $_serverId ($host:$port) · $locationDisplay',
    );

    await _postConnectSync(gen);
  }

  Future<void> _persistRelayBootstrapFromAuth(dynamic rawRelay) async {
    if (rawRelay is! Map) return;
    final bs = RemoteRelayBootstrap.fromJson(Map<String, dynamic>.from(rawRelay));
    _relayBootstrap = bs;
    try {
      await settingsStore?.saveRemoteRelayBootstrap(bs);
    } catch (_) {}
  }

  Future<void> _connectLoop(int gen) async {
    while (gen == _generation) {
      final server = _serverProfile;
      final device = _deviceProfile;
      if (server == null || device == null) return;

      Object? lastError;
      try {
        var host = server.host.trim();
        var port = server.port;
        String? discoveryNonce;
        String? expectedServerId;

        if (server.autoDiscover || host.toLowerCase() == 'auto' || host.isEmpty) {
          if (_state != WorkstationLinkState.remoteRelay) {
            _setState(
              WorkstationLinkState.connecting,
              'Đang quét tìm AEGIS-EBS Server trên LAN (UDP :9999)...',
            );
          }
          final found = await UdpDiscoveryService.scanLan();
          if (gen != _generation) return;
          if (found.isEmpty) {
            throw const EbspTlsException(
              'Không tìm thấy Server qua UDP :9999 (thử chọn IP thủ công hoặc kiểm tra mạng LAN)',
              code: 'DISCOVERY_EMPTY',
            );
          }
          host = found.first.serverHost;
          port = found.first.tlsPort;
          discoveryNonce = found.first.nonce;
          expectedServerId = found.first.serverId;
        }

        await _connectAndAuthenticate(
          gen: gen,
          host: host,
          port: port,
          device: device,
          isWan: false,
          discoveryNonce: discoveryNonce,
          expectedServerId: expectedServerId,
        );
        if (_state == WorkstationLinkState.online || _state == WorkstationLinkState.authRejected) {
          return;
        }
      } catch (e) {
        lastError = e;
      }

      if (gen != _generation) return;

      // Fallback Step 1: Optional WAN TLS :9443 direct endpoint (Tailscale / Cloudflare Tunnel / Static IP)
      if (server.hasWanFallback && isValidNetworkHost(server.wanHost!)) {
        try {
          await _connectAndAuthenticate(
            gen: gen,
            host: server.wanHost!.trim(),
            port: server.wanPort,
            device: device,
            isWan: true,
          );
          if (_state == WorkstationLinkState.online || _state == WorkstationLinkState.authRejected) {
            return;
          }
        } catch (wanErr) {
          lastError = wanErr;
        }
      }

      if (gen != _generation) return;

      _reconnectAttempt++;
      _relayBootstrap ??= await settingsStore?.loadRemoteRelayBootstrap();
      final relayReady = _relayBootstrap?.isUsable == true;

      // Fallback Step 2: Encrypted Remote Relay (`aegis-relay/1`) while probing LAN every 15s
      if (relayReady) {
        await _ensureRemoteRelayActive(gen, _relayBootstrap!);
        if (gen != _generation) return;
        _setState(
          WorkstationLinkState.remoteRelay,
          'NGOÀI LAN · REMOTE RELAY (E2EE) — ${_relayBootstrap!.normalizedBaseUrl} · tự dò LAN sau 15s',
        );
        if (_reconnectAttempt >= 2 && _serverProfile != null && !_serverProfile!.autoDiscover) {
          final failover = await UdpDiscoveryService.scanLan(timeout: const Duration(milliseconds: 1200));
          if (failover.isNotEmpty && gen == _generation) {
            final ep = failover.first;
            if (ep.serverHost != _resolvedHost || ep.tlsPort != _resolvedPort) {
              _serverProfile = _serverProfile!.copyWith(host: ep.serverHost, port: ep.tlsPort);
            }
          }
        }
        await Future<void>.delayed(const Duration(seconds: 15));
      } else {
        final delaySec = min(15, 2 * _reconnectAttempt);
        _setState(
          WorkstationLinkState.reconnecting,
          'Mất kết nối ($lastError) — tự thử lại sau ${delaySec}s (lần $_reconnectAttempt)...',
        );
        if (_reconnectAttempt >= 2 && _serverProfile != null && !_serverProfile!.autoDiscover) {
          final failover = await UdpDiscoveryService.scanLan(timeout: const Duration(milliseconds: 1200));
          if (failover.isNotEmpty && gen == _generation) {
            final ep = failover.first;
            if (ep.serverHost != _resolvedHost || ep.tlsPort != _resolvedPort) {
              _serverProfile = _serverProfile!.copyWith(host: ep.serverHost, port: ep.tlsPort);
            }
          }
        }
        await Future<void>.delayed(Duration(seconds: delaySec));
      }
    }
  }

  Future<void> _ensureRemoteRelayActive(int gen, RemoteRelayBootstrap bootstrap) async {
    if (_relayClient != null && _relayClient!.isRunning) return;
    await _stopRemoteRelay();
    final client = relayClientFactory?.call(bootstrap) ??
        RemoteRelayClient(
          bootstrap: bootstrap,
          isUnreadStaleAllowed: (ev) {
            final id = ev.alertId ?? ev.eventId;
            return ev.isAlertPublishOrUpdate && !_alerts.any((a) => a.alertId == id);
          },
        );
    _relayClient = client;
    _relayEventSub = client.events.listen((ev) {
      if (gen != _generation || isOnline) return;
      unawaited(_handleRemoteAlertEvent(ev));
    });
    _relayConnSub = client.connectionState.listen((_) {
      if (gen == _generation) notifyListeners();
    });
    await client.start();
  }

  Future<void> _stopRemoteRelay() async {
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

  Future<void> _handleRemoteAlertEvent(RemoteAlertEvent event) async {
    if (event.isAlertPublishOrUpdate) {
      final item = event.toAlertItem(receivedAtIso: EbspTlsClient.utcNowIso());
      await _handleIncomingAlert(item);
      return;
    }

    if (event.isAlertCancel) {
      await _handleCancelPayload(
        {
          'alertId': (event.alertId != null && event.alertId!.isNotEmpty)
              ? event.alertId!
              : event.eventId,
          'revision': event.revision ?? 1,
          'reason': event.body.isNotEmpty ? event.body : 'Đã hủy (Remote Relay E2EE)',
        },
        event.eventId,
      );
      return;
    }

    final loc = event.locationSummary;
    final bodyText = loc.isNotEmpty ? '$loc — ${event.body}' : event.body;
    if (event.isSos) {
      final title = event.title.isNotEmpty ? event.title : 'SOS Khẩn cấp Ngoài LAN (${event.category})';
      _showCornerToast(IncomingToast(
        id: _uuid.v4(),
        title: '[NGOÀI LAN · SOS] $title',
        body: bodyText,
        isAllClear: false,
        isSuccess: false,
      ));
      if (event.priority == AlertPriority.critical || event.priority == AlertPriority.emergency) {
        final pseudoAlert = event.toAlertItem(receivedAtIso: EbspTlsClient.utcNowIso());
        unawaited(alarmSound.playForAlert(pseudoAlert));
        unawaited(onEmergencyWindowTrigger?.call(pseudoAlert));
      } else {
        unawaited(onNativeInfoNotification?.call('AEGIS-EBS · SOS Ngoài LAN', '$title — $bodyText'));
      }
      notifyListeners();
      return;
    }

    if (event.isFacility) {
      final title = event.title.isNotEmpty ? event.title : 'Sự cố vận hành (${event.category})';
      _showCornerToast(IncomingToast(
        id: _uuid.v4(),
        title: '[NGOÀI LAN · SỰ CỐ] $title',
        body: bodyText,
        isAllClear: false,
        isSuccess: false,
      ));
      unawaited(onNativeInfoNotification?.call('AEGIS-EBS · Sự cố Ngoài LAN', '$title — $bodyText'));
      notifyListeners();
      return;
    }

    // OFFSITE_TEST or other informational remote event
    final title = event.title.isNotEmpty ? event.title : 'Kiểm thử Remote Relay (E2EE)';
    _showCornerToast(IncomingToast(
      id: _uuid.v4(),
      title: '[REMOTE RELAY E2EE] $title',
      body: bodyText.isNotEmpty ? bodyText : 'Kênh mã hóa AES-256-GCM ngoài LAN hoạt động tốt.',
      isAllClear: false,
      isSuccess: true,
    ));
    unawaited(onNativeInfoNotification?.call(
      'AEGIS-EBS · Remote Relay (E2EE)',
      '$title${bodyText.isNotEmpty ? ' — $bodyText' : ''}',
    ));
    notifyListeners();
  }

  @visibleForTesting
  Future<void> handleRemoteAlertEventForTest(RemoteAlertEvent event) =>
      _handleRemoteAlertEvent(event);

  @visibleForTesting
  Future<void> activateRemoteRelayForTest(
    RemoteRelayBootstrap bootstrap, {
    bool startNetwork = true,
  }) async {
    _relayBootstrap = bootstrap;
    if (startNetwork) {
      await _ensureRemoteRelayActive(_generation, bootstrap);
    }
    _setState(
      WorkstationLinkState.remoteRelay,
      'NGOÀI LAN · REMOTE RELAY (E2EE) — ${bootstrap.normalizedBaseUrl}',
    );
  }

  @visibleForTesting
  Future<void> applyAuthOffsiteRelayForTest(Map<String, dynamic> rawRelay) =>
      _persistRelayBootstrapFromAuth(rawRelay);

  void _onDisconnected(int gen, String? reason) {
    if (gen != _generation) return;
    _heartbeatTimer?.cancel();
    _heartbeatTimer = null;
    _client = null;
    _setState(
      WorkstationLinkState.reconnecting,
      'Đứt kết nối tới $_resolvedHost:$_resolvedPort — đang tự kết nối lại...',
    );
    _reconnectTimer?.cancel();
    _reconnectTimer = Timer(const Duration(seconds: 2), () {
      if (gen == _generation) unawaited(_connectLoop(gen));
    });
  }

  void _startHeartbeat(int gen) {
    _heartbeatTimer?.cancel();
    _heartbeatTimer = Timer.periodic(Duration(milliseconds: _heartbeatIntervalMs), (_) {
      if (gen != _generation || !isOnline || _client == null) return;
      try {
        _client!.send('HEARTBEAT', {
          'deviceId': _authenticatedDeviceId,
          'sentAt': EbspTlsClient.utcNowIso(),
        });
      } catch (_) {}
    });
  }

  Future<void> _postConnectSync(int gen) async {
    if (gen != _generation || _client == null) return;
    await syncNow();
    await _flushPendingUserAcks();
    await _flushOfflineReports();
    await refreshMyReports(includeZones: true);
  }

  Future<void> syncNow() async {
    final cli = _client;
    final db = _db;
    if (cli == null || db == null || !isOnline) return;
    try {
      final known = await db.knownRevisions();
      final res = await cli.request('SYNC_REQUEST', {
        'deviceId': _authenticatedDeviceId,
        'knownRevisions': known,
      });
      await _handleSyncPayload(res);
      _lastSyncAt = DateTime.now();
      notifyListeners();
    } catch (_) {}
  }

  Future<void> _onUnsolicitedFrame(int gen, EbspEnvelope env) async {
    if (gen != _generation) return;
    switch (env.type) {
      case 'HEARTBEAT':
        try {
          _client?.send(
            'HEARTBEAT_ACK',
            {'deviceId': _authenticatedDeviceId, 'receivedAt': EbspTlsClient.utcNowIso()},
            correlationId: env.messageId,
          );
        } catch (_) {}
        break;
      case 'ALERT_PUSH':
        final item = AlertItem.fromPushPayload(
          env.payload,
          messageId: env.messageId,
          sentAt: env.sentAt,
          receivedAt: EbspTlsClient.utcNowIso(),
        );
        await _handleIncomingAlert(item);
        break;
      case 'CANCEL_PUSH':
        await _handleCancelPayload(env.payload, env.messageId);
        break;
      case 'SYNC_RESULT':
        await _handleSyncPayload(env);
        break;
      case 'REPORT_UPDATE':
        final raw = env.payload['report'];
        if (raw is Map<String, dynamic>) {
          final updated = FieldReport.fromJson(raw);
          _upsertServerReport(updated);
          _showCornerToast(IncomingToast(
            id: _uuid.v4(),
            title: 'Cập nhật báo cáo: ${updated.status.labelVi}',
            body: updated.operatorNote?.isNotEmpty == true
                ? '${updated.category} · ${updated.operatorNote}'
                : '${updated.category} (${updated.affectedZone}) đã chuyển sang ${updated.status.labelVi}',
            isAllClear: updated.status == FieldReportStatus.resolved,
            isSuccess: true,
          ));
          unawaited(onNativeInfoNotification?.call(
            'AEGIS-EBS · ${updated.status.labelVi}',
            updated.operatorNote ?? updated.note,
          ));
          notifyListeners();
        }
        break;
      default:
        break;
    }
  }

  Future<void> _handleSyncPayload(EbspEnvelope env) async {
    final db = _db;
    final fullReset = env.payload['fullReset'] == true;
    if (fullReset && db != null) {
      await db.clearAllAlerts();
      await db.clearAllOfflineReports();
      _serverReports = const [];
      _queuedReports = const [];
      _activeOverlayAlert = null;
      _cornerToast = null;
      _toastTimer?.cancel();
      alarmSound.stopLoop();
      await _reloadLocalState();
      _notifyTray();
      notifyListeners();
    }

    final alertsRaw = env.payload['alerts'];
    if (alertsRaw is List) {
      for (final raw in alertsRaw) {
        if (raw is Map<String, dynamic>) {
          final item = AlertItem.fromPushPayload(
            raw,
            messageId: env.messageId,
            sentAt: env.sentAt,
            receivedAt: EbspTlsClient.utcNowIso(),
          );
          await _handleIncomingAlert(item);
        }
      }
    }
    for (final key in const ['tombstones', 'cancels']) {
      final list = env.payload[key];
      if (list is List) {
        for (final raw in list) {
          if (raw is Map<String, dynamic>) {
            final stateStr = (raw['state'] ?? '').toString().trim().toUpperCase();
            final reasonStr = (raw['reason'] ?? '').toString().trim().toLowerCase();
            if (stateStr == 'PURGED' || reasonStr == 'server_reset') {
              await _handlePurgedAlert((raw['alertId'] ?? '').toString());
            } else {
              await _handleCancelPayload(raw, env.messageId);
            }
          }
        }
      }
    }
    if (fullReset && isOnline) {
      unawaited(refreshMyReports(includeZones: false));
    }
  }

  /// Removes a locally cached alert that no longer exists on the server (e.g. after DB reset).
  Future<void> _handlePurgedAlert(String alertId) async {
    final db = _db;
    if (db == null || alertId.isEmpty) return;
    await db.deleteAlert(alertId);
    await _reloadLocalState();
    if (_activeOverlayAlert?.alertId == alertId) {
      _activeOverlayAlert = null;
    }
    if (!hasUnackedEmergency) {
      alarmSound.stopLoop();
    }
    _notifyTray();
    notifyListeners();
  }

  @visibleForTesting
  Future<void> attachTestDb(LocalInboxDb db) async {
    _db = db;
    await _reloadLocalState();
  }

  @visibleForTesting
  Future<void> applySyncEnvelopeForTest(EbspEnvelope env) => _handleSyncPayload(env);

  /// Durable-first alert intake: store in SQLite BEFORE sending ACK_RECEIVED!
  Future<void> _handleIncomingAlert(AlertItem item) async {
    final db = _db;
    if (db == null) return;
    final outcome = await db.storeAlert(item);
    await _reloadLocalState();

    // Always acknowledge receipt once durably stored (idempotent ACK_RECEIVED)
    if (outcome == StoreAlertOutcome.stored || outcome == StoreAlertOutcome.duplicate) {
      try {
        _client?.send(
          'ACK_RECEIVED',
          {
            'alertId': item.alertId,
            'revision': item.revision,
            'deliveryId': item.deliveryId,
            'deviceId': _authenticatedDeviceId,
            'ackAt': EbspTlsClient.utcNowIso(),
          },
          correlationId: item.messageId,
        );
        await db.markAckReceivedSent(item.alertId, item.revision, EbspTlsClient.utcNowIso());
      } catch (_) {}
    }

    if (outcome != StoreAlertOutcome.stored) {
      return;
    }

    if (item.isAllClear) {
      // ALL_CLEAR stops sirens, closes any critical/emergency overlay, shows green banner
      alarmSound.stopLoop();
      _activeOverlayAlert = null;
      _showCornerToast(IncomingToast(
        id: _uuid.v4(),
        title: 'AN TOÀN (ALL-CLEAR) — ${item.title}',
        body: item.instruction,
        isAllClear: true,
        isSuccess: true,
        alertId: item.alertId,
      ));
      unawaited(alarmSound.playForAlert(item));
      unawaited(onNativeInfoNotification?.call('AEGIS-EBS · ALL-CLEAR', item.title));
      _notifyTray();
      notifyListeners();
      return;
    }

    // Tiered presentation according to Priority Tier
    final mode = item.presentationMode;
    if (mode == AlertPresentationMode.cornerInfo) {
      _showCornerToast(IncomingToast(
        id: _uuid.v4(),
        title: '[INFO] ${item.title}',
        body: item.instruction,
        isAllClear: false,
        isSuccess: false,
        alertId: item.alertId,
      ));
      unawaited(alarmSound.playForAlert(item));
      unawaited(onNativeInfoNotification?.call('AEGIS-EBS [INFO]', '${item.title} — ${item.instruction}'));
    } else {
      // Never let a lower-priority alert overwrite an active higher-priority overlay
      final current = _activeOverlayAlert;
      if (current == null ||
          current.alertId == item.alertId ||
          item.priority.rank >= current.priority.rank) {
        _activeOverlayAlert = item;
        unawaited(alarmSound.playForAlert(item));
        if (mode == AlertPresentationMode.fullscreenCritical ||
            mode == AlertPresentationMode.centerEmergency) {
          unawaited(onEmergencyWindowTrigger?.call(item));
        } else {
          unawaited(onNativeInfoNotification?.call(
            'AEGIS-EBS [${item.priority.wire}]',
            '${item.title} — ${item.instruction}',
          ));
        }
      }
    }
    _notifyTray();
    notifyListeners();
  }

  Future<void> _handleCancelPayload(Map<String, dynamic> p, String pushMsgId) async {
    final db = _db;
    if (db == null) return;
    final alertId = (p['alertId'] ?? '').toString();
    final revRaw = p['revision'];
    final revision = revRaw is num ? revRaw.toInt() : int.tryParse('$revRaw') ?? 0;
    if (alertId.isEmpty || revision < 1) return;

    final existing = await db.findAlert(alertId);
    await db.applyCancel(
      alertId: alertId,
      revision: revision,
      reason: p['reason']?.toString(),
      nowIso: EbspTlsClient.utcNowIso(),
    );
    await _reloadLocalState();

    if (_activeOverlayAlert?.alertId == alertId) {
      _activeOverlayAlert = null;
      if (!hasUnackedEmergency) {
        alarmSound.stopLoop();
      }
    }

    final deliveryId = p['deliveryId']?.toString() ?? existing?.deliveryId;
    if (deliveryId != null && deliveryId.isNotEmpty) {
      try {
        final ack = <String, dynamic>{
          'alertId': alertId,
          'revision': revision,
          'deliveryId': deliveryId,
          'deviceId': _authenticatedDeviceId,
          'ackAt': EbspTlsClient.utcNowIso(),
        };
        if (p['operationId'] != null) ack['operationId'] = p['operationId'];
        _client?.send('ACK_CANCEL', ack, correlationId: pushMsgId);
      } catch (_) {}
    }
    _notifyTray();
    notifyListeners();
  }

  /// Human Acknowledgement (`ACK_USER`) — durable mark first, then TLS send & stop siren.
  Future<bool> acknowledgeAlert(AlertItem alert) async {
    final db = _db;
    if (db == null) return false;
    final now = EbspTlsClient.utcNowIso();
    final by = _deviceProfile?.deviceCode ?? 'workstation';
    final marked = await db.markUserAck(alert.alertId, alert.revision, by, now);
    if (_activeOverlayAlert?.alertId == alert.alertId) {
      _activeOverlayAlert = null;
    }
    await _reloadLocalState();
    if (!hasUnackedEmergency) {
      alarmSound.stopLoop();
    }
    _notifyTray();
    notifyListeners();

    if (!marked && alert.ackUserSentAt != null) return true;
    await _sendUserAckOverTls(alert);
    return true;
  }

  /// Dismisses non-CRITICAL overlays temporarily (CRITICAL remains locked until ACK_USER).
  void deferNonCriticalOverlay() {
    if (_activeOverlayAlert == null) return;
    if (_activeOverlayAlert!.presentationMode == AlertPresentationMode.fullscreenCritical) {
      return; // CRITICAL cannot be dismissed without ACK_USER or ALL_CLEAR/CANCEL
    }
    _activeOverlayAlert = null;
    alarmSound.stopLoop();
    notifyListeners();
  }

  void dismissToast() {
    _toastTimer?.cancel();
    _cornerToast = null;
    notifyListeners();
  }

  Future<void> _sendUserAckOverTls(AlertItem alert) async {
    final cli = _client;
    final db = _db;
    if (cli == null || db == null || !isOnline) return;
    try {
      final res = await cli.request('ACK_USER', {
        'alertId': alert.alertId,
        'revision': alert.revision,
        'deliveryId': alert.deliveryId,
        'deviceId': _authenticatedDeviceId,
        'ackAt': EbspTlsClient.utcNowIso(),
      });
      if (res.type == 'COMMAND_RESULT' && res.payload['ok'] == true) {
        await db.markUserAckSent(alert.alertId, alert.revision, EbspTlsClient.utcNowIso());
        await _reloadLocalState();
        notifyListeners();
      }
    } catch (_) {
      // Durable mark remains pending in SQLite and flushes on reconnect
    }
  }

  Future<void> _flushPendingUserAcks() async {
    final db = _db;
    if (db == null || !isOnline) return;
    final pending = await db.pendingUserAcks();
    for (final a in pending) {
      await _sendUserAckOverTls(a);
    }
  }

  // ---- Two-way SOS Report & Facility Report (+ Offline Queue) --------------

  Future<String> submitFieldReport({
    required String reportType, // 'SOS' | 'FACILITY'
    required String category,
    required String note,
    int? affectedFloor,
    String? affectedZone,
    String? affectedAsset,
  }) async {
    final effFloor = affectedFloor ?? _floorNumber;
    final effZone = (affectedZone != null && affectedZone.isNotEmpty) ? affectedZone : _zoneCode;
    final effAsset = (affectedAsset ?? '').trim();

    if (isOnline && _client != null && _authenticatedDeviceId.isNotEmpty) {
      try {
        final res = await _client!.request('DEVICE_SOS', {
          'deviceId': _authenticatedDeviceId,
          'reportType': reportType,
          'category': category,
          'kind': category,
          'affectedFloor': effFloor,
          'affectedZone': effZone,
          if (effAsset.isNotEmpty) 'affectedAsset': effAsset,
          'note': note.trim(),
        });
        if (res.type == 'COMMAND_RESULT' && res.payload['ok'] == true) {
          final raw = res.payload['report'];
          if (raw is Map<String, dynamic>) {
            _upsertServerReport(FieldReport.fromJson(raw));
          }
          notifyListeners();
          final dup = res.payload['duplicate'] == true;
          return dup
              ? 'Báo cáo trùng đã được ghi nhận trước đó (${res.payload['reportId']}).'
              : 'Đã gửi thành công tới trung tâm chỉ huy (mã: ${res.payload['reportId']}).';
        }
        return 'Server từ chối: ${res.payload['message'] ?? res.payload['code'] ?? 'ERROR'}';
      } catch (_) {
        // Fall through to offline durable queue
      }
    }

    // Offline durable outbox queue (solves "máy X mất mạng")
    final db = _db;
    if (db == null) return 'Chưa khởi tạo kho dữ liệu cục bộ.';
    final queued = QueuedFieldReport(
      localId: 'local-${_uuid.v4().substring(0, 8)}',
      reportType: reportType,
      category: category,
      affectedFloor: effFloor,
      affectedZone: effZone,
      affectedAsset: effAsset,
      note: note.trim(),
      createdAt: EbspTlsClient.utcNowIso(),
    );
    await db.enqueueOfflineReport(queued);
    await _reloadLocalState();
    notifyListeners();
    return 'Đang ngoại tuyến — đã lưu vào hàng đợi cục bộ và sẽ tự động gửi ngay khi có LAN lại.';
  }

  Future<void> _flushOfflineReports() async {
    final db = _db;
    final cli = _client;
    if (db == null || cli == null || !isOnline || _authenticatedDeviceId.isEmpty) return;
    final queued = await db.listOfflineReports();
    var sentCount = 0;
    for (final q in queued) {
      try {
        final res = await cli.request('DEVICE_SOS', {
          'deviceId': _authenticatedDeviceId,
          'reportType': q.reportType,
          'category': q.category,
          'kind': q.category,
          'affectedFloor': q.affectedFloor > 0 ? q.affectedFloor : _floorNumber,
          'affectedZone': q.affectedZone.isNotEmpty ? q.affectedZone : _zoneCode,
          if (q.affectedAsset.isNotEmpty) 'affectedAsset': q.affectedAsset,
          'note': q.note,
        });
        if (res.type == 'COMMAND_RESULT' && res.payload['ok'] == true) {
          await db.removeOfflineReport(q.localId);
          sentCount++;
        }
      } catch (_) {
        break;
      }
    }
    if (sentCount > 0) {
      await _reloadLocalState();
      _showCornerToast(IncomingToast(
        id: _uuid.v4(),
        title: 'Đã tự gửi $sentCount báo cáo ngoại tuyến',
        body: 'Hàng đợi sự cố đã đồng bộ lên máy chủ ngay khi có mạng LAN.',
        isAllClear: false,
        isSuccess: true,
      ));
      notifyListeners();
    }
  }

  Future<void> refreshMyReports({bool includeZones = false}) async {
    final cli = _client;
    if (cli == null || !isOnline) return;
    try {
      final res = await cli.request('REPORT_LIST', {
        'includeZones': includeZones,
        'limit': 50,
      });
      if (res.type != 'COMMAND_RESULT' || res.payload['ok'] != true) return;
      final list = res.payload['reports'];
      if (list is List) {
        _serverReports = list
            .whereType<Map<String, dynamic>>()
            .map(FieldReport.fromJson)
            .toList();
      }
      final fl = res.payload['floors'];
      if (fl is List && fl.isNotEmpty) {
        _floors = fl.whereType<Map<String, dynamic>>().map(FloorInfo.fromJson).toList();
      }
      final zn = res.payload['zones'];
      if (zn is List && zn.isNotEmpty) {
        _zones = zn.whereType<Map<String, dynamic>>().map(ZoneInfo.fromJson).toList();
      }
      notifyListeners();
    } catch (_) {}
  }

  void _upsertServerReport(FieldReport r) {
    final next = List<FieldReport>.from(_serverReports);
    final idx = next.indexWhere((e) => e.reportId == r.reportId);
    if (idx >= 0) {
      next[idx] = r;
    } else {
      next.insert(0, r);
    }
    _serverReports = next;
  }

  void _showCornerToast(IncomingToast toast) {
    _toastTimer?.cancel();
    _cornerToast = toast;
    _toastTimer = Timer(const Duration(seconds: 9), () {
      _cornerToast = null;
      notifyListeners();
    });
  }

  Future<void> _reloadLocalState() async {
    final db = _db;
    if (db == null) return;
    _alerts = await db.listAlerts();
    _queuedReports = await db.listOfflineReports();
    notifyListeners();
  }

  void _setState(WorkstationLinkState next, String msg) {
    _state = next;
    _statusMessage = msg;
    _notifyTray();
    if (!_disposed) notifyListeners();
  }

  void _notifyTray() {
    unawaited(onTrayStateChanged?.call(_state, hasUnackedEmergency));
  }

  Future<void> _disconnectTransport() async {
    _heartbeatTimer?.cancel();
    _heartbeatTimer = null;
    _reconnectTimer?.cancel();
    _reconnectTimer = null;
    await _frameSub?.cancel();
    _frameSub = null;
    await _closeSub?.cancel();
    _closeSub = null;
    final old = _client;
    _client = null;
    if (old != null) {
      await old.close();
    }
  }

  @override
  void dispose() {
    _disposed = true;
    _generation++;
    _toastTimer?.cancel();
    unawaited(_disconnectTransport());
    unawaited(_stopRemoteRelay());
    unawaited(_multicast.stop());
    unawaited(_db?.close());
    super.dispose();
  }
}
