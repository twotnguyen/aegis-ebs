import 'dart:convert';

import '../protocol/net_validators.dart';

/// Saved server endpoint preset (e.g. Home Wi-Fi, School Phone Hotspot, Localhost).
/// Supports an optional WAN fallback endpoint (`wanHost`:`wanPort`) such as Tailscale,
/// Cloudflare Tunnel, or a public IP for direct 2-way TLS `:9443` when outside LAN.
class ServerProfile {
  const ServerProfile({
    required this.id,
    required this.name,
    required this.host,
    this.port = 9443,
    this.autoDiscover = false,
    this.wanHost,
    this.wanPort = 9443,
  });

  final String id;
  final String name;
  final String host;
  final int port;
  final bool autoDiscover;
  final String? wanHost;
  final int wanPort;

  bool get hasWanFallback => wanHost != null && wanHost!.trim().isNotEmpty;

  ServerProfile copyWith({
    String? name,
    String? host,
    int? port,
    bool? autoDiscover,
    String? wanHost,
    bool clearWanHost = false,
    int? wanPort,
  }) {
    final nextWanHost = clearWanHost
        ? null
        : (wanHost != null ? (wanHost.trim().isEmpty ? null : wanHost.trim()) : this.wanHost);
    return ServerProfile(
      id: id,
      name: name ?? this.name,
      host: host ?? this.host,
      port: port ?? this.port,
      autoDiscover: autoDiscover ?? this.autoDiscover,
      wanHost: nextWanHost,
      wanPort: wanPort ?? this.wanPort,
    );
  }

  Map<String, dynamic> toJson() => {
        'id': id,
        'name': name,
        'host': host,
        'port': port,
        'autoDiscover': autoDiscover,
        if (wanHost != null && wanHost!.trim().isNotEmpty) 'wanHost': wanHost!.trim(),
        if ((wanHost != null && wanHost!.trim().isNotEmpty) || wanPort != 9443)
          'wanPort': wanPort,
      };

  factory ServerProfile.fromJson(Map<String, dynamic> j) {
    final rawWan = j['wanHost']?.toString().trim();
    return ServerProfile(
      id: (j['id'] ?? '').toString(),
      name: (j['name'] ?? 'Server').toString(),
      host: (j['host'] ?? '127.0.0.1').toString(),
      port: (j['port'] as num?)?.toInt() ?? 9443,
      autoDiscover: j['autoDiscover'] == true,
      wanHost: (rawWan != null && rawWan.isNotEmpty) ? rawWan : null,
      wanPort: ((j['wanPort'] as num?)?.toInt() ?? 9443).clamp(1, 65535),
    );
  }

  static List<ServerProfile> defaultPresets() => const [
        ServerProfile(
          id: 'auto-lan',
          name: 'Tự tìm trên LAN (UDP :9999)',
          host: 'auto',
          port: 9443,
          autoDiscover: true,
        ),
        ServerProfile(
          id: 'localhost',
          name: 'Máy cục bộ (Localhost Mac)',
          host: '127.0.0.1',
          port: 9443,
        ),
        ServerProfile(
          id: 'home-wifi',
          name: 'Mạng ở nhà (Wi-Fi)',
          host: '192.168.1.100',
          port: 9443,
        ),
        ServerProfile(
          id: 'school-hotspot',
          name: 'Lên trường (Hotspot điện thoại)',
          host: '172.20.10.2',
          port: 9443,
        ),
      ];
}

/// Saved Workstation / Mobile Device identity (supports Multi-Profile switching during demo).
class DeviceProfile {
  const DeviceProfile({
    required this.deviceCode,
    required this.secret,
    this.label = '',
  });

  final String deviceCode;
  final String secret;
  final String label;

  Map<String, dynamic> toJson() => {
        'deviceCode': deviceCode,
        'secret': secret,
        'label': label,
      };

  factory DeviceProfile.fromJson(Map<String, dynamic> j) => DeviceProfile(
        deviceCode: (j['deviceCode'] ?? '').toString(),
        secret: (j['secret'] ?? '').toString(),
        label: (j['label'] ?? '').toString(),
      );
}

/// QR onboarding payload shared between Mac Host Server / Admin Enroll and Desktop/Mobile clients.
class OnboardingQrPayload {
  const OnboardingQrPayload({
    required this.host,
    this.port = 9443,
    this.serverId = 'AEGIS-BLD-A',
    this.deviceCode,
    this.secret,
    this.profileName,
  });

  final String host;
  final int port;
  final String serverId;
  final String? deviceCode;
  final String? secret;
  final String? profileName;

  String encode() {
    final map = <String, dynamic>{
      'v': 1,
      'app': 'aegis-ebs',
      'host': host,
      'port': port,
      'serverId': serverId,
    };
    if (deviceCode != null && deviceCode!.isNotEmpty) map['deviceCode'] = deviceCode;
    if (secret != null && secret!.isNotEmpty) map['secret'] = secret;
    if (profileName != null && profileName!.isNotEmpty) map['name'] = profileName;
    return jsonEncode(map);
  }

  static OnboardingQrPayload? tryParse(String raw) {
    final trimmed = raw.trim();
    if (trimmed.isEmpty) return null;
    try {
      final decoded = jsonDecode(trimmed);
      if (decoded is! Map<String, dynamic>) return null;
      final host = (decoded['host'] ?? '').toString().trim();
      if (!isValidNetworkHost(host)) return null;
      final rawPort = (decoded['port'] as num?)?.toInt() ?? 9443;
      if (rawPort < 1 || rawPort > 65535) return null;
      return OnboardingQrPayload(
        host: host,
        port: rawPort,
        serverId: (decoded['serverId'] ?? 'AEGIS-BLD-A').toString(),
        deviceCode: decoded['deviceCode']?.toString(),
        secret: decoded['secret']?.toString(),
        profileName: decoded['name']?.toString(),
      );
    } catch (_) {
      // Support Web Client Magic Link URLs: http(s)://host[:bridgePort]/client#device=...&secret=...
      final uri = Uri.tryParse(trimmed);
      if (uri != null &&
          (uri.scheme == 'http' || uri.scheme == 'https') &&
          isValidNetworkHost(uri.host)) {
        final fragParams = uri.fragment.isNotEmpty
            ? Uri.splitQueryString(uri.fragment)
            : <String, String>{};
        final qParams = uri.queryParameters;
        final dev = (fragParams['device'] ?? qParams['device'] ?? '').trim();
        final sec = (fragParams['secret'] ?? qParams['secret'] ?? '').trim();
        final tlsPort = int.tryParse(fragParams['tlsPort'] ?? qParams['tlsPort'] ?? '') ?? 9443;
        return OnboardingQrPayload(
          host: uri.host,
          port: tlsPort.clamp(1, 65535),
          deviceCode: dev.isEmpty ? null : dev,
          secret: sec.isEmpty ? null : sec,
          profileName: 'QR Server (${uri.host})',
        );
      }
      // Also allow plain host:port or plain IP/domain pasted directly
      final parts = trimmed.split(':');
      if (parts.length == 2) {
        final hostPart = parts[0].trim();
        final p = int.tryParse(parts[1]);
        if (isValidNetworkHost(hostPart) && p != null && p > 0 && p <= 65535) {
          return OnboardingQrPayload(host: hostPart, port: p);
        }
      }
      if (isValidNetworkHost(trimmed)) {
        return OnboardingQrPayload(host: trimmed);
      }
      return null;
    }
  }
}
