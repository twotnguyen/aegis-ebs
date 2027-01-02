import 'dart:async';
import 'dart:collection';
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'package:cryptography/cryptography.dart';

import '../models/offsite_models.dart';
import '../protocol/net_validators.dart';

/// Encrypted Remote Relay (`aegis-relay/1`) SSE client over HTTPS + AES-256-GCM.
///
/// Protocol compatibility with Java `OffsiteCrypto`:
/// - Cipher: AES-256-GCM (`AesGcm.with256bits()`), 32-byte key (`keyB64`), 12-byte IV (`iv`),
///   16-byte authentication tag appended to ciphertext (`ct = base64(ciphertext || tag16)`).
/// - AAD: UTF-8 bytes of `"aegis-relay/1|<buildingId>|<topic>"`.
/// - Transport: HTTPS SSE `<relayBaseUrl>/<topic>/sse?since=<unixSeconds>`.
///   Handles both ntfy JSON envelopes (`{"event":"message","message":"<inner-json>"}`)
///   and direct encrypted JSON envelopes (`{"v":1,"iv":"...","ct":"..."}`).
class RemoteRelayClient {
  RemoteRelayClient({
    required this.bootstrap,
    this.allowLoopbackHttpForTests = false,
    this.maxEventAge = const Duration(minutes: 15),
    this.maxSeenCache = 500,
    this.isUnreadStaleAllowed,
    HttpClient Function()? httpClientFactory,
    DateTime Function()? clock,
  })  : _httpClientFactory = httpClientFactory ?? (() => HttpClient()),
        _clock = clock ?? (() => DateTime.now().toUtc());

  final RemoteRelayBootstrap bootstrap;
  final bool allowLoopbackHttpForTests;
  final Duration maxEventAge;
  final int maxSeenCache;
  final bool Function(RemoteAlertEvent event)? isUnreadStaleAllowed;
  final HttpClient Function() _httpClientFactory;
  final DateTime Function() _clock;

  static final AesGcm _aesGcm = AesGcm.with256bits();

  final StreamController<RemoteAlertEvent> _eventController =
      StreamController<RemoteAlertEvent>.broadcast();
  final StreamController<bool> _connController = StreamController<bool>.broadcast();
  final LinkedHashSet<String> _seenEventIds = LinkedHashSet<String>();

  bool _running = false;
  bool _connected = false;
  int _generation = 0;
  int _reconnectAttempt = 0;
  int? _lastEventUnixSec;
  HttpClient? _activeHttp;
  StreamSubscription<String>? _lineSub;
  Timer? _retryTimer;
  Completer<void>? _retryCompleter;
  String? _lastError;

  int _receivedPackets = 0;
  int _rejectedPackets = 0;
  int _duplicatePackets = 0;
  int _stalePackets = 0;

  Stream<RemoteAlertEvent> get events => _eventController.stream;
  Stream<bool> get connectionState => _connController.stream;

  bool get isRunning => _running;
  bool get isConnected => _connected;
  int get receivedPackets => _receivedPackets;
  int get rejectedPackets => _rejectedPackets;
  int get duplicatePackets => _duplicatePackets;
  int get stalePackets => _stalePackets;
  String? get lastError => _lastError;

  /// Validates and builds the SSE URI `<relayBaseUrl>/<topic>/sse?since=<unixSeconds>`.
  /// Enforces HTTPS and rejects link-local/SSRF addresses (except loopback when explicitly enabled in tests).
  static Uri? buildSseUri(
    RemoteRelayBootstrap bootstrap, {
    required int sinceUnixSec,
    bool allowLoopbackHttpForTests = false,
  }) {
    final base = bootstrap.normalizedBaseUrl;
    final topic = bootstrap.normalizedTopic;
    if (base.isEmpty || topic.isEmpty) return null;

    final parsedBase = parseSafeExternalHttpUri(base);
    if (parsedBase == null) return null;
    final hostLower = parsedBase.host.toLowerCase();
    final isLoopback = hostLower == '127.0.0.1' || hostLower == 'localhost' || hostLower == '::1';
    if (parsedBase.scheme == 'http' && !(allowLoopbackHttpForTests && isLoopback)) {
      return null;
    }
    if (hostLower.startsWith('169.254.') || hostLower.startsWith('fe80:')) {
      return null;
    }
    if (isLoopback && !allowLoopbackHttpForTests) {
      return null;
    }
    if (topic.contains('..') || topic.contains('/') || topic.contains('?') || topic.contains('#')) {
      return null;
    }

    final safeSince = sinceUnixSec < 0 ? 0 : sinceUnixSec;
    return Uri.tryParse('$base/${Uri.encodeComponent(topic)}/sse?since=$safeSince');
  }

  /// Decrypts an `aegis-relay/1` encrypted envelope (`{"v":1,"iv":"<12B-b64>","ct":"<ct||tag16-b64>"}`).
  /// Returns `null` on invalid version, key/IV/tag length, authentication failure, or malformed JSON.
  static Future<RemoteAlertEvent?> decryptEnvelope(
    Map<String, dynamic> envelope, {
    required String keyB64,
    required String buildingId,
    required String topic,
  }) async {
    try {
      final v = (envelope['v'] as num?)?.toInt();
      if (v != 1) return null;
      final ivB64 = envelope['iv']?.toString().trim() ?? '';
      final ctB64 = envelope['ct']?.toString().trim() ?? '';
      if (ivB64.isEmpty || ctB64.isEmpty) return null;

      final keyBytes = base64Decode(keyB64.trim());
      if (keyBytes.length != 32) return null;
      final ivBytes = base64Decode(ivB64);
      if (ivBytes.length != 12) return null;
      final ctAndTag = base64Decode(ctB64);
      if (ctAndTag.length < 16) return null;

      final cipherText = ctAndTag.sublist(0, ctAndTag.length - 16);
      final macBytes = ctAndTag.sublist(ctAndTag.length - 16);
      final cleanTopic = topic.trim().replaceAll(RegExp(r'^/+|/+$'), '');
      final aad = utf8.encode('aegis-relay/1|${buildingId.trim()}|$cleanTopic');

      final clearBytes = await _aesGcm.decrypt(
        SecretBox(cipherText, nonce: ivBytes, mac: Mac(macBytes)),
        secretKey: SecretKey(keyBytes),
        aad: aad,
      );
      final decoded = jsonDecode(utf8.decode(clearBytes));
      if (decoded is! Map<String, dynamic>) return null;
      final event = RemoteAlertEvent.fromJson(decoded);
      if (buildingId.trim().isNotEmpty &&
          event.buildingId.isNotEmpty &&
          event.buildingId != buildingId.trim()) {
        return null;
      }
      return event;
    } catch (_) {
      return null;
    }
  }

  /// Encrypts a plaintext payload using the exact `aegis-relay/1` format (for unit/interop tests).
  static Future<Map<String, dynamic>> encryptPayloadForTest({
    required Map<String, dynamic> plaintextJson,
    required String keyB64,
    required String buildingId,
    required String topic,
    List<int>? ivOverride,
  }) async {
    final keyBytes = base64Decode(keyB64.trim());
    if (keyBytes.length != 32) {
      throw ArgumentError('AES-256 key must be exactly 32 bytes');
    }
    final iv = ivOverride ?? _aesGcm.newNonce();
    if (iv.length != 12) {
      throw ArgumentError('GCM IV must be exactly 12 bytes');
    }
    final cleanTopic = topic.trim().replaceAll(RegExp(r'^/+|/+$'), '');
    final aad = utf8.encode('aegis-relay/1|${buildingId.trim()}|$cleanTopic');
    final box = await _aesGcm.encrypt(
      utf8.encode(jsonEncode(plaintextJson)),
      secretKey: SecretKey(keyBytes),
      nonce: iv,
      aad: aad,
    );
    final combined = <int>[...box.cipherText, ...box.mac.bytes];
    return <String, dynamic>{
      'v': 1,
      'iv': base64Encode(iv),
      'ct': base64Encode(combined),
    };
  }

  /// Parses & decrypts a single SSE line (or raw JSON data line), updating counters,
  /// deduplicating by `eventId`, and enforcing the 15-minute staleness guard.
  Future<RemoteAlertEvent?> processSseLine(String rawLine, {DateTime? nowUtc}) async {
    final trimmed = rawLine.trim();
    if (trimmed.isEmpty || trimmed.startsWith(':')) return null;

    String jsonStr;
    if (trimmed.startsWith('data:')) {
      jsonStr = trimmed.substring(5).trim();
    } else if (trimmed.startsWith('event:') ||
        trimmed.startsWith('id:') ||
        trimmed.startsWith('retry:')) {
      return null;
    } else if (trimmed.startsWith('{')) {
      jsonStr = trimmed;
    } else {
      return null;
    }

    if (jsonStr.isEmpty) return null;

    Map<String, dynamic>? outer;
    try {
      final decoded = jsonDecode(jsonStr);
      if (decoded is Map<String, dynamic>) {
        outer = decoded;
      }
    } catch (_) {
      _rejectedPackets++;
      return null;
    }
    if (outer == null) {
      _rejectedPackets++;
      return null;
    }

    Map<String, dynamic>? envelope;
    if (outer.containsKey('event')) {
      final evType = (outer['event'] ?? '').toString().trim().toLowerCase();
      if (evType == 'open' || evType == 'keepalive') {
        return null;
      }
      if (evType != 'message') {
        return null;
      }
      final msg = outer['message'];
      if (msg is String) {
        try {
          final inner = jsonDecode(msg);
          if (inner is Map<String, dynamic>) {
            envelope = inner;
          }
        } catch (_) {
          _rejectedPackets++;
          return null;
        }
      } else if (msg is Map) {
        envelope = Map<String, dynamic>.from(msg);
      } else {
        _rejectedPackets++;
        return null;
      }
    } else {
      envelope = outer;
    }

    if (envelope == null) {
      _rejectedPackets++;
      return null;
    }

    final event = await decryptEnvelope(
      envelope,
      keyB64: bootstrap.keyB64,
      buildingId: bootstrap.buildingId,
      topic: bootstrap.normalizedTopic,
    );
    if (event == null) {
      _rejectedPackets++;
      return null;
    }

    if (_seenEventIds.contains(event.eventId)) {
      _duplicatePackets++;
      return null;
    }

    final now = (nowUtc ?? _clock()).toUtc();
    final sentAt = event.sentAtDateTime;
    if (sentAt != null) {
      final age = now.difference(sentAt);
      if (age > maxEventAge) {
        final allowUnread = (isUnreadStaleAllowed?.call(event) == true) && !event.isExpiredAt(now);
        if (!allowUnread) {
          _stalePackets++;
          return null;
        }
      }
      final unixSec = sentAt.millisecondsSinceEpoch ~/ 1000;
      if (_lastEventUnixSec == null || unixSec > _lastEventUnixSec!) {
        _lastEventUnixSec = unixSec;
      }
    }

    _rememberEventId(event.eventId);
    _receivedPackets++;
    if (!_eventController.isClosed) {
      _eventController.add(event);
    }
    return event;
  }

  void _rememberEventId(String eventId) {
    _seenEventIds.add(eventId);
    while (_seenEventIds.length > maxSeenCache) {
      _seenEventIds.remove(_seenEventIds.first);
    }
  }

  Future<void> start() async {
    if (_running || !bootstrap.isUsable) return;
    _running = true;
    _generation++;
    _reconnectAttempt = 0;
    final gen = _generation;
    unawaited(_streamLoop(gen));
  }

  Future<void> stop() async {
    _running = false;
    _generation++;
    _retryTimer?.cancel();
    _retryTimer = null;
    final rc = _retryCompleter;
    _retryCompleter = null;
    if (rc != null && !rc.isCompleted) rc.complete();
    _setConnected(false);
    await _closeActiveConnection();
  }

  Future<void> dispose() async {
    await stop();
    await _eventController.close();
    await _connController.close();
  }

  void _setConnected(bool value) {
    if (_connected == value) return;
    _connected = value;
    if (!_connController.isClosed) {
      _connController.add(value);
    }
  }

  Future<void> _closeActiveConnection() async {
    final sub = _lineSub;
    _lineSub = null;
    if (sub != null) {
      try {
        await sub.cancel();
      } catch (_) {}
    }
    final client = _activeHttp;
    _activeHttp = null;
    if (client != null) {
      try {
        client.close(force: true);
      } catch (_) {}
    }
  }

  Future<void> _streamLoop(int gen) async {
    while (_running && gen == _generation) {
      final nowSec = _clock().toUtc().millisecondsSinceEpoch ~/ 1000;
      final sinceSec = _lastEventUnixSec ?? max(0, nowSec - maxEventAge.inSeconds);
      final uri = buildSseUri(
        bootstrap,
        sinceUnixSec: sinceSec,
        allowLoopbackHttpForTests: allowLoopbackHttpForTests,
      );
      if (uri == null) {
        _lastError = 'URL Relay không hợp lệ hoặc không an toàn (yêu cầu HTTPS).';
        _setConnected(false);
        _running = false;
        return;
      }

      HttpClient? http;
      try {
        http = _httpClientFactory();
        http.connectionTimeout = const Duration(seconds: 10);
        _activeHttp = http;

        final req = await http.getUrl(uri).timeout(const Duration(seconds: 10));
        req.followRedirects = false;
        req.headers.set(HttpHeaders.acceptHeader, 'text/event-stream');
        req.headers.set(HttpHeaders.cacheControlHeader, 'no-cache');

        final res = await req.close().timeout(const Duration(seconds: 10));
        if (!_running || gen != _generation) {
          http.close(force: true);
          return;
        }
        if (res.statusCode != HttpStatus.ok) {
          throw HttpException('Relay SSE HTTP ${res.statusCode}', uri: uri);
        }

        _lastError = null;
        _reconnectAttempt = 0;
        _setConnected(true);

        final done = Completer<void>();
        _lineSub = res
            .transform(utf8.decoder)
            .transform(const LineSplitter())
            .listen(
          (line) {
            if (_running && gen == _generation) {
              unawaited(processSseLine(line));
            }
          },
          onError: (Object err) {
            _lastError = err.toString();
            if (!done.isCompleted) done.complete();
          },
          onDone: () {
            if (!done.isCompleted) done.complete();
          },
          cancelOnError: true,
        );
        await done.future;
      } catch (e) {
        _lastError = e.toString();
      } finally {
        _setConnected(false);
        await _closeActiveConnection();
      }

      if (!_running || gen != _generation) return;
      _reconnectAttempt++;
      final backoffSec = min(30, 1 << min(_reconnectAttempt, 4)); // 2, 4, 8, 16, 30
      final wait = Completer<void>();
      _retryCompleter = wait;
      _retryTimer?.cancel();
      _retryTimer = Timer(Duration(seconds: backoffSec), () {
        if (!wait.isCompleted) wait.complete();
      });
      await wait.future;
      _retryTimer = null;
      _retryCompleter = null;
    }
  }
}
