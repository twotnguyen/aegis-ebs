import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'package:uuid/uuid.dart';

import 'ebsp_envelope.dart';

class EbspTlsException implements Exception {
  const EbspTlsException(this.message, {this.code, this.peerSubject});
  final String message;
  final String? code;
  final String? peerSubject;

  @override
  String toString() => 'EbspTlsException(${code ?? 'ERR'}): $message';
}

/// Low-level EBSP/2.0 TLS 1.3 client pinned strictly to the Internal Root CA (`aegis-ca.crt`).
/// Supports correlated request/reply (`request`) AND unsolicited server pushes (`onFrame`).
class EbspTlsClient {
  EbspTlsClient._({
    required SecureSocket socket,
    required this.host,
    required this.port,
  }) : _socket = socket {
    _sub = _socket.listen(
      _onData,
      onError: _onSocketError,
      onDone: _onSocketDone,
      cancelOnError: true,
    );
  }

  final SecureSocket _socket;
  final String host;
  final int port;
  final EbspStreamDecoder _decoder = EbspStreamDecoder();
  final Map<String, Completer<EbspEnvelope>> _pending = {};
  final StreamController<EbspEnvelope> _unsolicited = StreamController.broadcast();
  final StreamController<String?> _closedController = StreamController.broadcast();
  final Uuid _uuid = const Uuid();
  StreamSubscription<Uint8List>? _sub;
  bool _closed = false;

  bool get isClosed => _closed;
  X509Certificate? get peerCertificate => _socket.peerCertificate;
  Stream<EbspEnvelope> get unsolicitedFrames => _unsolicited.stream;
  Stream<String?> get onClosed => _closedController.stream;

  /// Connects via TLS 1.3 pinned ONLY to [caPemBytes] (`certs/aegis-ca.crt`).
  /// Rejects untrusted CAs and hostname/IP SAN mismatches strictly (never bypasses TLS).
  static Future<EbspTlsClient> connect({
    required String host,
    required int port,
    required Uint8List caPemBytes,
    Duration timeout = const Duration(seconds: 6),
  }) async {
    final context = SecurityContext(withTrustedRoots: false);
    context.setTrustedCertificatesBytes(caPemBytes);

    X509Certificate? rejectedCert;
    try {
      final socket = await SecureSocket.connect(
        host,
        port,
        context: context,
        timeout: timeout,
        onBadCertificate: (cert) {
          rejectedCert = cert;
          return false; // NEVER accept untrusted cert or SAN mismatch
        },
      );
      socket.setOption(SocketOption.tcpNoDelay, true);
      return EbspTlsClient._(socket: socket, host: host, port: port);
    } on HandshakeException catch (e) {
      if (rejectedCert != null) {
        throw EbspTlsException(
          'Chứng chỉ TLS của server ($host:$port) không hợp lệ hoặc IP $host chưa nằm trong SAN (subject: ${rejectedCert!.subject}).',
          code: 'TLS_CERT_REJECTED',
          peerSubject: rejectedCert!.subject,
        );
      }
      throw EbspTlsException(
        'Bắt tay TLS thất bại tới $host:$port: ${e.message}',
        code: 'TLS_HANDSHAKE_FAILED',
      );
    } on SocketException catch (e) {
      throw EbspTlsException(
        'Không thể kết nối TCP tới $host:$port (${e.message}).',
        code: 'TCP_UNREACHABLE',
      );
    } on TimeoutException {
      throw EbspTlsException(
        'Hết thời gian chờ kết nối tới $host:$port.',
        code: 'TIMEOUT',
      );
    }
  }

  static String generateNonce() {
    final rnd = Random.secure();
    final bytes = List<int>.generate(16, (_) => rnd.nextInt(256));
    return bytes.map((b) => b.toRadixString(16).padLeft(2, '0')).join();
  }

  static String utcNowIso() => DateTime.now().toUtc().toIso8601String();

  /// Sends HELLO with a cryptographic nonce and strictly validates SERVER_HELLO nonce & serverId.
  Future<EbspEnvelope> hello({
    required String clientType,
    String? deviceId,
    String? nonce,
    String? expectedServerId,
    Duration timeout = const Duration(seconds: 5),
  }) async {
    final effectiveNonce = (nonce == null || nonce.isEmpty) ? generateNonce() : nonce;
    final payload = <String, dynamic>{
      'clientType': clientType,
      'nonce': effectiveNonce,
    };
    if (deviceId != null && deviceId.isNotEmpty) {
      payload['deviceId'] = deviceId;
    }
    final reply = await request('HELLO', payload, timeout: timeout);
    if (reply.type != 'SERVER_HELLO') {
      throw EbspTlsException('Kỳ vọng SERVER_HELLO nhưng nhận ${reply.type}', code: 'BAD_HELLO');
    }
    final echoedNonce = reply.payload['nonce'];
    if (echoedNonce is! String || echoedNonce != effectiveNonce) {
      throw EbspTlsException(
        'SERVER_HELLO không khớp nonce (nghi ngờ giả mạo server).',
        code: 'NONCE_MISMATCH',
      );
    }
    final serverId = reply.payload['serverId'];
    if (serverId is! String || serverId.trim().isEmpty) {
      throw const EbspTlsException('SERVER_HELLO thiếu serverId.', code: 'MISSING_SERVER_ID');
    }
    if (expectedServerId != null &&
        expectedServerId.isNotEmpty &&
        serverId != expectedServerId) {
      throw EbspTlsException(
        'serverId không khớp: kỳ vọng $expectedServerId, nhận $serverId.',
        code: 'SERVER_ID_MISMATCH',
      );
    }
    return reply;
  }

  /// Sends a frame without awaiting a correlated response.
  String send(
    String type,
    Map<String, dynamic> payload, {
    String? correlationId,
    String? messageId,
  }) {
    if (_closed) {
      throw const EbspTlsException('Socket TLS đã đóng', code: 'CLOSED');
    }
    final id = messageId ?? _uuid.v4();
    final env = EbspEnvelope(
      version: EbspProtocol.version,
      type: type,
      messageId: id,
      correlationId: correlationId,
      sentAt: utcNowIso(),
      payload: payload,
    );
    final wire = EbspFrameCodec.encode(env);
    _socket.add(wire);
    return id;
  }

  /// Sends a command and awaits the correlated response frame (matched by `correlationId`).
  Future<EbspEnvelope> request(
    String type,
    Map<String, dynamic> payload, {
    Duration timeout = const Duration(seconds: 8),
  }) async {
    if (_closed) {
      throw const EbspTlsException('Socket TLS đã đóng', code: 'CLOSED');
    }
    final id = _uuid.v4();
    final completer = Completer<EbspEnvelope>();
    _pending[id] = completer;
    try {
      send(type, payload, messageId: id);
      return await completer.future.timeout(timeout, onTimeout: () {
        _pending.remove(id);
        throw EbspTlsException('Quá thời gian phản hồi lệnh $type', code: 'REQUEST_TIMEOUT');
      });
    } catch (_) {
      _pending.remove(id);
      rethrow;
    }
  }

  void _onData(Uint8List chunk) {
    try {
      final frames = _decoder.addChunk(chunk);
      for (final frame in frames) {
        final corr = frame.correlationId;
        if (corr != null && _pending.containsKey(corr)) {
          final c = _pending.remove(corr)!;
          if (!c.isCompleted) c.complete(frame);
        } else {
          if (!_unsolicited.isClosed) _unsolicited.add(frame);
        }
      }
    } catch (e) {
      _closeInternal('Frame decode error: $e');
    }
  }

  void _onSocketError(Object err) {
    _closeInternal(err.toString());
  }

  void _onSocketDone() {
    _closeInternal(null);
  }

  void _closeInternal(String? reason) {
    if (_closed) return;
    _closed = true;
    _sub?.cancel();
    try {
      _socket.destroy();
    } catch (_) {}
    final err = EbspTlsException(reason ?? 'Kết nối TLS đã đóng', code: 'DISCONNECTED');
    for (final c in _pending.values) {
      if (!c.isCompleted) c.completeError(err);
    }
    _pending.clear();
    if (!_closedController.isClosed) {
      _closedController.add(reason);
      _closedController.close();
    }
    if (!_unsolicited.isClosed) {
      _unsolicited.close();
    }
  }

  Future<void> close({bool sendLogout = false}) async {
    if (_closed) return;
    if (sendLogout) {
      try {
        send('LOGOUT', const {});
        await _socket.flush();
      } catch (_) {}
    }
    _closeInternal(null);
  }
}

/// Parses PEM bytes from a UTF-8 string helper.
Uint8List pemToBytes(String pem) => Uint8List.fromList(utf8.encode(pem));
