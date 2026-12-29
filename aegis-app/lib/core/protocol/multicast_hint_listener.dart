import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:cryptography/cryptography.dart';

class MulticastHint {
  const MulticastHint({
    required this.alertId,
    required this.revision,
    required this.serverId,
    required this.issuedAtMillis,
    required this.signatureBase64,
    this.floorNumber,
    this.zoneCode,
  });

  final String alertId;
  final int revision;
  final String serverId;
  final int issuedAtMillis;
  final String signatureBase64;
  final int? floorNumber;
  final String? zoneCode;
}

/// Pure-Dart Ed25519 verifier matching `aegis.networklab.HintSigner` and ESP32 `hint_listener.cpp`
/// byte-for-byte.
class HintSignatureVerifier {
  static const int maxSkewMillis = 30000;
  static const List<int> _x509Ed25519Prefix = [
    0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00,
  ];

  static final Ed25519 _ed25519 = Ed25519();

  /// Decodes Base64 X.509 SubjectPublicKeyInfo (44 bytes) from `AUTH_RESULT.hintPublicKey`.
  static SimplePublicKey? decodeX509PublicKey(String? base64Key) {
    if (base64Key == null || base64Key.trim().isEmpty) return null;
    try {
      final der = base64Decode(base64Key.trim());
      if (der.length == 32) {
        return SimplePublicKey(der, type: KeyPairType.ed25519);
      }
      if (der.length != 44) return null;
      for (var i = 0; i < _x509Ed25519Prefix.length; i++) {
        if (der[i] != _x509Ed25519Prefix[i]) return null;
      }
      return SimplePublicKey(der.sublist(12), type: KeyPairType.ed25519);
    } catch (_) {
      return null;
    }
  }

  /// Canonical string identical to `HintSigner.canonical(...)` in Java & C++.
  static Uint8List canonicalBytes({
    required String alertId,
    required int revision,
    required String serverId,
    required int issuedAtMillis,
    int? floorNumber,
    String? zoneCode,
  }) {
    final base = 'ALERT_HINT|$alertId|$revision|$serverId|$issuedAtMillis';
    final hasFloor = floorNumber != null && floorNumber > 0;
    final hasZone = zoneCode != null && zoneCode.isNotEmpty;
    final full = (!hasFloor && !hasZone)
        ? base
        : '$base|${floorNumber ?? 0}|${zoneCode ?? ''}';
    return Uint8List.fromList(utf8.encode(full));
  }

  static Future<bool> verify({
    required MulticastHint hint,
    required SimplePublicKey publicKey,
    int? nowMillis,
  }) async {
    final now = nowMillis ?? DateTime.now().millisecondsSinceEpoch;
    if ((now - hint.issuedAtMillis).abs() > maxSkewMillis) return false;
    try {
      final sigBytes = base64Decode(hint.signatureBase64);
      if (sigBytes.length != 64) return false;
      final message = canonicalBytes(
        alertId: hint.alertId,
        revision: hint.revision,
        serverId: hint.serverId,
        issuedAtMillis: hint.issuedAtMillis,
        floorNumber: hint.floorNumber,
        zoneCode: hint.zoneCode,
      );
      return await _ed25519.verify(
        message,
        signature: Signature(sigBytes, publicKey: publicKey),
      );
    } catch (_) {
      return false;
    }
  }

  /// Scope filter matching `MulticastWakeup` & ESP32 `hint_listener.cpp`:
  /// drops out-of-scope hints BEFORE triggering `SYNC_REQUEST`.
  static bool matchesScope({
    required MulticastHint hint,
    required int myFloorNumber,
    required String myZoneCode,
  }) {
    final hf = hint.floorNumber;
    final hz = hint.zoneCode;
    if (hf != null && hf > 0 && myFloorNumber > 0 && hf != myFloorNumber) {
      return false;
    }
    if (hz != null && hz.isNotEmpty && myZoneCode.isNotEmpty && hz != myZoneCode) {
      return false;
    }
    return true;
  }
}

/// Joins UDP multicast group `239.10.10.10:9998`, verifies Ed25519 signatures and scope,
/// and invokes [onValidHint] so `WorkstationEngine` triggers a TLS `SYNC_REQUEST`.
class MulticastHintListener {
  static const String groupAddress = '239.10.10.10';
  static const int multicastPort = 9998;

  RawDatagramSocket? _socket;
  SimplePublicKey? _publicKey;
  int _floorNumber = 0;
  String _zoneCode = '';
  int receivedValid = 0;
  int droppedOutOfScope = 0;
  int droppedInvalidSig = 0;

  void updateSessionContext({
    SimplePublicKey? publicKey,
    required int floorNumber,
    required String zoneCode,
  }) {
    _publicKey = publicKey;
    _floorNumber = floorNumber;
    _zoneCode = zoneCode;
  }

  Future<void> start({required void Function(MulticastHint hint) onValidHint}) async {
    await stop();
    try {
      final sock = await RawDatagramSocket.bind(
        InternetAddress.anyIPv4,
        multicastPort,
        reuseAddress: true,
        reusePort: Platform.isMacOS || Platform.isLinux || Platform.isIOS,
      );
      final group = InternetAddress(groupAddress);
      var joined = false;
      try {
        final ifaces = await NetworkInterface.list(type: InternetAddressType.IPv4);
        for (final iface in ifaces) {
          try {
            sock.joinMulticast(group, iface);
            joined = true;
          } catch (_) {}
        }
      } catch (_) {}
      if (!joined) {
        try {
          sock.joinMulticast(group);
        } catch (_) {}
      }
      _socket = sock;
      sock.listen((event) async {
        if (event != RawSocketEvent.read) return;
        final dg = sock.receive();
        if (dg == null || dg.data.length > 1024) return;
        final key = _publicKey;
        if (key == null) return;
        try {
          final obj = jsonDecode(utf8.decode(dg.data, allowMalformed: false));
          if (obj is! Map<String, dynamic> || obj['type'] != 'ALERT_HINT') return;
          final alertId = (obj['alertId'] ?? '').toString();
          final rev = (obj['revision'] as num?)?.toInt() ?? 0;
          final serverId = (obj['serverId'] ?? '').toString();
          final issuedAt = (obj['issuedAt'] as num?)?.toInt() ?? 0;
          final sig = (obj['sig'] ?? '').toString();
          final floor = (obj['floorNumber'] as num?)?.toInt();
          final zone = obj['zoneCode']?.toString();
          if (alertId.isEmpty || rev < 1 || serverId.isEmpty || sig.isEmpty) {
            droppedInvalidSig++;
            return;
          }
          final hint = MulticastHint(
            alertId: alertId,
            revision: rev,
            serverId: serverId,
            issuedAtMillis: issuedAt,
            signatureBase64: sig,
            floorNumber: floor,
            zoneCode: zone,
          );
          if (!HintSignatureVerifier.matchesScope(
            hint: hint,
            myFloorNumber: _floorNumber,
            myZoneCode: _zoneCode,
          )) {
            droppedOutOfScope++;
            return;
          }
          final ok = await HintSignatureVerifier.verify(hint: hint, publicKey: key);
          if (!ok) {
            droppedInvalidSig++;
            return;
          }
          receivedValid++;
          onValidHint(hint);
        } catch (_) {
          droppedInvalidSig++;
        }
      }, onError: (Object _) {
        // Ignore transient OS/VPN datagram socket errors cleanly.
      }, cancelOnError: false);
    } catch (_) {
      // Advisory channel only: TLS push remains authoritative if multicast unavailable
    }
  }

  Future<void> stop() async {
    try {
      _socket?.close();
    } catch (_) {}
    _socket = null;
  }
}
