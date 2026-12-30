import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'ebsp_envelope.dart';
import 'ebsp_tls_client.dart';
import 'net_validators.dart';

class DiscoveredServer {
  const DiscoveredServer({
    required this.serverHost,
    required this.tlsPort,
    required this.serverId,
    required this.nonce,
  });

  final String serverHost;
  final int tlsPort;
  final String serverId;
  final String nonce;
}

/// UDP Discovery (`DISCOVER_EBS` on port 9999) matching `aegis.networklab.DiscoveryClient`.
/// Stage 1 only returns an UNTRUSTED pointer; callers MUST verify `nonce` + `serverId` over
/// pinned TLS `SERVER_HELLO` before trusting the endpoint.
class UdpDiscoveryService {
  static const int discoveryPort = 9999;

  /// Parses a UDP discovery reply JSON frame from `aegis.networklab.DiscoveryServer`
  /// (`type == "DISCOVER_EBS_REPLY"`; also tolerates legacy `"DISCOVER_EBS_OK"`).
  static DiscoveredServer? parseReply(
    Map<String, dynamic> obj, {
    required String expectedNonce,
  }) {
    final type = (obj['type'] ?? '').toString().trim();
    if (type != 'DISCOVER_EBS_REPLY' && type != 'DISCOVER_EBS_OK') return null;
    if (obj['nonce'] != expectedNonce) return null; // nonce echo anti-replay check
    final host = (obj['serverHost'] ?? '').toString().trim();
    final tlsPort = (obj['tlsPort'] as num?)?.toInt() ?? 9443;
    final serverId = (obj['serverId'] ?? '').toString().trim();
    if (!isValidNetworkHost(host) || serverId.isEmpty || tlsPort < 1 || tlsPort > 65535) {
      return null;
    }
    return DiscoveredServer(
      serverHost: host,
      tlsPort: tlsPort,
      serverId: serverId,
      nonce: expectedNonce,
    );
  }

  static Future<List<DiscoveredServer>> scanLan({
    Duration timeout = const Duration(milliseconds: 2200),
    int port = discoveryPort,
  }) async {
    final nonce = EbspTlsClient.generateNonce();
    final reqBytes = utf8.encode(jsonEncode({
      'type': 'DISCOVER_EBS',
      'version': EbspProtocol.version,
      'nonce': nonce,
    }));

    final found = <String, DiscoveredServer>{};
    RawDatagramSocket? sock;
    Timer? resender;
    try {
      sock = await RawDatagramSocket.bind(InternetAddress.anyIPv4, 0);
      sock.broadcastEnabled = true;

      final targets = await _broadcastTargets();
      final completer = Completer<void>();
      final sub = sock.listen(
        (event) {
          if (event != RawSocketEvent.read) return;
          final dg = sock?.receive();
          if (dg == null || dg.data.length > 1024) return;
          try {
            final obj = jsonDecode(utf8.decode(dg.data, allowMalformed: false));
            if (obj is! Map<String, dynamic>) return;
            final parsed = parseReply(obj, expectedNonce: nonce);
            if (parsed == null) return;
            found['${parsed.serverHost}:${parsed.tlsPort}'] = parsed;
          } catch (_) {}
        },
        onError: (Object _) {
          // Android/VPN firewalls may raise EPERM on broadcast UDP sockets; ignore cleanly.
        },
        cancelOnError: false,
      );

      void sendProbe() {
        for (final target in targets) {
          try {
            sock?.send(reqBytes, target, port);
          } catch (_) {}
        }
      }

      sendProbe();
      resender = Timer.periodic(const Duration(milliseconds: 500), (_) => sendProbe());

      await Future<void>.delayed(timeout);
      await sub.cancel();
      if (!completer.isCompleted) completer.complete();
    } catch (_) {
      // LAN may block UDP broadcast; caller falls back to manual IP or saved presets
    } finally {
      resender?.cancel();
      sock?.close();
    }
    return found.values.toList();
  }

  static Future<List<InternetAddress>> _broadcastTargets() async {
    final targets = <String, InternetAddress>{};
    try {
      final ifaces = await NetworkInterface.list(
        type: InternetAddressType.IPv4,
        includeLoopback: false,
      );
      for (final iface in ifaces) {
        final name = iface.name.toLowerCase();
        if (name.startsWith('utun') ||
            name.startsWith('tun') ||
            name.startsWith('ppp') ||
            name.startsWith('rmnet') ||
            name.startsWith('ccmni') ||
            name.startsWith('awdl') ||
            name.startsWith('llw') ||
            name.startsWith('bridge') ||
            name.startsWith('docker') ||
            name.startsWith('vmnet') ||
            name.contains('tailscale') ||
            name.contains('radmin') ||
            name.contains('zerotier') ||
            name.contains('vmware') ||
            name.contains('virtualbox') ||
            name.contains('vethernet')) {
          continue;
        }
        for (final addr in iface.addresses) {
          final parts = addr.address.split('.');
          if (parts.length == 4) {
            final subnetBcast = '${parts[0]}.${parts[1]}.${parts[2]}.255';
            targets[subnetBcast] = InternetAddress(subnetBcast);
          }
        }
      }
    } catch (_) {}
    targets.putIfAbsent('255.255.255.255', () => InternetAddress('255.255.255.255'));
    targets.putIfAbsent('127.0.0.1', () => InternetAddress.loopbackIPv4);
    return targets.values.toList();
  }

  /// Detects local LAN IPv4 addresses of this machine (for Host Server Launcher & diagnostics).
  static Future<List<String>> detectLocalLanIps() async {
    final ips = <String>[];
    try {
      final ifaces = await NetworkInterface.list(
        type: InternetAddressType.IPv4,
        includeLoopback: false,
      );
      for (final iface in ifaces) {
        final name = iface.name.toLowerCase();
        if (name.startsWith('lo') ||
            name.startsWith('utun') ||
            name.startsWith('awdl') ||
            name.startsWith('llw') ||
            name.startsWith('bridge') ||
            name.startsWith('vmnet') ||
            name.startsWith('docker') ||
            name.startsWith('veth') ||
            name.startsWith('br-') ||
            name.startsWith('anpi') ||
            name.startsWith('ap') ||
            name.startsWith('feth')) {
          continue;
        }
        for (final addr in iface.addresses) {
          final ip = addr.address;
          if (_isPrivateIpv4(ip) && !ips.contains(ip)) {
            ips.add(ip);
          }
        }
      }
    } catch (_) {}
    return ips;
  }

  static bool _isPrivateIpv4(String ip) {
    if (ip.startsWith('10.') || ip.startsWith('192.168.')) return true;
    final m = RegExp(r'^172\.(\d+)\.').firstMatch(ip);
    if (m != null) {
      final second = int.tryParse(m.group(1)!) ?? 0;
      return second >= 16 && second <= 31;
    }
    return false;
  }
}
