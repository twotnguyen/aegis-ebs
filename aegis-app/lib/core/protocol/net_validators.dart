import 'dart:io';

/// Strict host and external HTTP(S) URI validators shared across QR onboarding,
/// UDP discovery, server switcher, and OS URL launchers (mitigates APP-02).
final RegExp _rfc1123HostRe = RegExp(
  r'^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?'
  r'(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$',
);

final RegExp _dottedNumericRe = RegExp(r'^[0-9.]+$');
final RegExp _unsafeUriCharsRe = RegExp(r'[\x00-\x1f\x7f\s<>"`\\|^\x27;]');

/// Returns true strictly for a valid IPv4 address, IPv6 address (optionally bracketed),
/// or RFC-1123 hostname (max 253 chars) with zero whitespace or shell metacharacters.
bool isValidNetworkHost(String raw) {
  final host = raw.trim();
  if (host.isEmpty || host.length > 253) return false;
  if (_unsafeUriCharsRe.hasMatch(host)) return false;

  // Bracketed IPv6 literal, e.g. [::1] or [fe80::1]
  if (host.startsWith('[') && host.endsWith(']')) {
    final inner = host.substring(1, host.length - 1);
    final parsed = InternetAddress.tryParse(inner);
    return parsed != null && parsed.type == InternetAddressType.IPv6;
  }

  // Raw IPv4 or IPv6 literal
  final parsedIp = InternetAddress.tryParse(host);
  if (parsedIp != null) {
    return parsedIp.type == InternetAddressType.IPv4 ||
        parsedIp.type == InternetAddressType.IPv6;
  }

  // Reject malformed all-numeric dotted strings like "999.999.1.1"
  if (_dottedNumericRe.hasMatch(host)) return false;

  return _rfc1123HostRe.hasMatch(host);
}

/// Parses and validates an external HTTP(S) URI safe for passing to an OS launcher.
/// Rejects non-http(s) schemes (file:, intent:, javascript:, ms-msdt:, etc.),
/// invalid hosts, embedded userinfo, control chars, whitespace, and shell metacharacters.
Uri? parseSafeExternalHttpUri(String raw) {
  final trimmed = raw.trim();
  if (trimmed.isEmpty || trimmed.length > 2048) return null;
  if (_unsafeUriCharsRe.hasMatch(trimmed)) return null;

  final uri = Uri.tryParse(trimmed);
  if (uri == null) return null;
  final scheme = uri.scheme.toLowerCase();
  if (scheme != 'http' && scheme != 'https') return null;
  if (uri.userInfo.isNotEmpty) return null;
  if (!isValidNetworkHost(uri.host)) return null;
  if (uri.hasPort && (uri.port < 1 || uri.port > 65535)) return null;
  return uri;
}
