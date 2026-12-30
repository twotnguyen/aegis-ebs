import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:cryptography/cryptography.dart';
import 'package:flutter/services.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

import '../protocol/net_validators.dart';

/// Single source of truth for the running AEGIS-EBS Flutter app version
/// (keep aligned with `aegis-app/pubspec.yaml` `version: 2.3.0+4`).
abstract final class AppVersion {
  static const String current = '2.3.0';
  static const int buildNumber = 4;
  static const String githubRepo = 'twotnguyen/aegis-ebs';

  static String get display => 'v$current+$buildNumber';
}

enum UpdateSource { lanServer, githubReleases, none }

class UpdateIntegrityException implements Exception {
  const UpdateIntegrityException(this.message);
  final String message;

  @override
  String toString() => 'UpdateIntegrityException: $message';
}

class UpdateAssetInfo {
  const UpdateAssetInfo({
    required this.platform,
    required this.fileName,
    required this.downloadUrl,
    this.sha256,
    this.sizeBytes,
  });

  final String platform;
  final String fileName;
  final String downloadUrl;
  final String? sha256;
  final int? sizeBytes;
}

class UpdateCheckResult {
  const UpdateCheckResult({
    required this.hasUpdate,
    required this.currentVersion,
    required this.currentBuild,
    required this.latestVersion,
    required this.latestBuild,
    required this.notes,
    required this.source,
    required this.sourceLabel,
    this.asset,
    this.releasePageUrl,
    this.publishedAt,
    this.error,
  });

  final bool hasUpdate;
  final String currentVersion;
  final int currentBuild;
  final String latestVersion;
  final int latestBuild;
  final String notes;
  final UpdateSource source;
  final String sourceLabel;
  final UpdateAssetInfo? asset;
  final String? releasePageUrl;
  final String? publishedAt;
  final String? error;

  bool get canDirectInstall =>
      asset != null &&
      (asset!.platform == 'macos' ||
          asset!.platform == 'windows' ||
          asset!.platform == 'android');
}

class UpdateApplyResult {
  const UpdateApplyResult({
    required this.launched,
    required this.requiresRestart,
    required this.message,
    this.savedFilePath,
    this.verifiedSha256,
  });

  final bool launched;
  final bool requiresRestart;
  final String message;
  final String? savedFilePath;
  final String? verifiedSha256;
}

/// Hybrid Auto-Update service for AEGIS-EBS Desktop & Mobile apps:
/// 1. Tries local LAN `aegis-server` over Root-CA-pinned HTTPS (`https://<Server-IP>:9447/updates/latest.json`)
///    first so offline school/company deployments work securely without Internet access.
///    Refuses unsigned cleartext HTTP LAN updates unless explicitly opted in via
///    `--dart-define=AEGIS_ALLOW_INSECURE_LAN_HTTP_UPDATE=true`.
/// 2. Automatically falls back to GitHub Releases (`https://api.github.com/repos/twotnguyen/aegis-ebs/releases/latest`)
///    when LAN has no update manifest or is unreachable.
/// 3. Enforces strict download origin allowlist, optional Ed25519 manifest signature verification,
///    mandatory SHA-256 verification (fail-closed if missing or mismatched), and ZIP Zip-Slip /
///    symlink / `aegis-ca.crt` overwrite protection before OS-native installation.
class AppUpdateService {
  AppUpdateService({
    this.caPemBytes,
    this.manifestPublicKeyBase64 = defaultManifestPublicKeyBase64,
    bool? allowInsecureLanHttp,
  }) : allowInsecureLanHttp = allowInsecureLanHttp ?? defaultAllowInsecureLanHttp;

  static const bool defaultAllowInsecureLanHttp = bool.fromEnvironment(
    'AEGIS_ALLOW_INSECURE_LAN_HTTP_UPDATE',
    defaultValue: false,
  );
  static const String defaultManifestPublicKeyBase64 = String.fromEnvironment(
    'AEGIS_UPDATE_PUBKEY_B64',
    defaultValue: '',
  );

  final Uint8List? caPemBytes;
  final String manifestPublicKeyBase64;
  final bool allowInsecureLanHttp;

  String? _lastVerifiedLanOrigin;
  bool _lastCheckManifestSignatureVerified = false;

  static const MethodChannel _nativeUpdater =
      MethodChannel('vn.edu.hutech.aegis/updater');

  static final RegExp _safeFilenameRe = RegExp(r'^[A-Za-z0-9._-]{1,128}$');
  static final RegExp _sha256HexRe = RegExp(r'^[0-9a-fA-F]{64}$');
  static final RegExp _windowsDrivePrefixRe = RegExp(r'^[A-Za-z]:');

  /// Decodes a base64 Ed25519 public key (raw 32-byte key or 44-byte X.509 SPKI DER).
  static SimplePublicKey? decodeEd25519PublicKey(String rawBase64) {
    final trimmed = rawBase64.trim();
    if (trimmed.isEmpty) return null;
    try {
      final bytes = base64Decode(trimmed);
      if (bytes.length == 32) {
        return SimplePublicKey(bytes, type: KeyPairType.ed25519);
      }
      if (bytes.length == 44) {
        return SimplePublicKey(bytes.sublist(12), type: KeyPairType.ed25519);
      }
      return null;
    } catch (_) {
      return null;
    }
  }

  /// Deterministic canonical payload signed by an Ed25519 update-signing key.
  static String buildManifestSigningPayload({
    required String version,
    required int buildNumber,
    required Map<String, dynamic> platforms,
  }) {
    final normVersion = _normalizeVersion(version);
    final keys = platforms.keys.map((k) => k.toString()).toList()..sort();
    final parts = <String>['AEGIS_UPDATE_MANIFEST_V1', normVersion, '$buildNumber'];
    for (final key in keys) {
      final entry = platforms[key];
      if (entry is! Map) continue;
      final file = (entry['file'] ?? '').toString().trim();
      final sha = _normalizeSha256(entry['sha256']) ?? '';
      parts.add('$key:$file:$sha');
    }
    return parts.join('|');
  }

  /// Verifies the detached Ed25519 `signature` (or `sig`) base64 field in a manifest JSON.
  /// Accepts a raw base64 string (canonical `publish-lan-update.sh` contract) or an object
  /// containing `sigBase64` for backwards compatibility.
  static Future<bool> verifyManifestSignature(
    Map<String, dynamic> json, {
    required SimplePublicKey publicKey,
  }) async {
    final sigField = json['signature'] ?? json['sig'];
    final String sigRaw;
    if (sigField is Map) {
      sigRaw = (sigField['sigBase64'] ?? sigField['signature'] ?? '').toString().trim();
    } else {
      sigRaw = (sigField ?? '').toString().trim();
    }
    if (sigRaw.isEmpty) return false;
    final platforms = json['platforms'];
    if (platforms is! Map) return false;
    try {
      final sigBytes = base64Decode(sigRaw);
      if (sigBytes.length != 64) return false;
      final rawVersion = (json['version'] ?? '').toString().trim();
      final buildNum = (json['buildNumber'] as num?)?.toInt() ??
          parseBuildNumberSuffix(rawVersion);
      final canonical = buildManifestSigningPayload(
        version: rawVersion,
        buildNumber: buildNum,
        platforms: Map<String, dynamic>.from(platforms),
      );
      return await Ed25519().verify(
        utf8.encode(canonical),
        signature: Signature(sigBytes, publicKey: publicKey),
      );
    } catch (_) {
      return false;
    }
  }

  /// Restricts binary download URLs strictly to:
  /// 1. `https://github.com/twotnguyen/aegis-ebs/...`
  /// 2. `<allowedLanOrigin>/updates/<safeFilename>` (requiring `https:` unless [allowInsecureLanHttp]).
  static bool isAllowedDownloadUrl(
    String downloadUrl, {
    String? allowedLanOrigin,
    bool allowInsecureLanHttp = false,
  }) {
    final uri = parseSafeExternalHttpUri(downloadUrl);
    if (uri == null) return false;
    final decodedPath = Uri.decodeFull(uri.path);
    if (decodedPath.contains('..') || decodedPath.contains('\\')) return false;

    final hostLower = uri.host.toLowerCase();
    if (uri.scheme.toLowerCase() == 'https' &&
        hostLower == 'github.com' &&
        uri.path.startsWith('/${AppVersion.githubRepo}/')) {
      return true;
    }

    if (allowedLanOrigin != null && allowedLanOrigin.trim().isNotEmpty) {
      final lan = parseSafeExternalHttpUri(allowedLanOrigin.trim());
      if (lan != null) {
        final sameScheme = uri.scheme.toLowerCase() == lan.scheme.toLowerCase();
        final sameHost = hostLower == lan.host.toLowerCase();
        final samePort = uri.port == lan.port;
        final schemeAllowed =
            uri.scheme.toLowerCase() == 'https' || allowInsecureLanHttp;
        final fileName = p.posix.basename(uri.path);
        final pathAllowed = uri.path.startsWith('/updates/') &&
            fileName.isNotEmpty &&
            _safeFilenameRe.hasMatch(fileName);
        if (sameScheme && sameHost && samePort && schemeAllowed && pathAllowed) {
          return true;
        }
      }
    }
    return false;
  }

  static bool _isAllowedRedirectTarget(
    Uri target, {
    String? allowedLanOrigin,
    bool allowInsecureLanHttp = false,
  }) {
    if (parseSafeExternalHttpUri(target.toString()) == null) return false;
    final hostLower = target.host.toLowerCase();
    if (target.scheme.toLowerCase() == 'https' &&
        (hostLower == 'github.com' || hostLower.endsWith('.githubusercontent.com'))) {
      return true;
    }
    return isAllowedDownloadUrl(
      target.toString(),
      allowedLanOrigin: allowedLanOrigin,
      allowInsecureLanHttp: allowInsecureLanHttp,
    );
  }

  /// Validates every entry path inside a ZIP archive before extraction:
  /// rejects Zip-Slip (`..`), absolute paths, Windows drive letters, NUL bytes,
  /// and any attempt to plant/overwrite `aegis-ca.crt`.
  static void validateArchiveEntryPaths(Iterable<String> entries) {
    for (final raw in entries) {
      final entry = raw.trim();
      if (entry.isEmpty) continue;
      if (entry.contains('\x00')) {
        throw const UpdateIntegrityException('Gói cập nhật chứa ký tự NUL không hợp lệ.');
      }
      final normalized = entry.replaceAll('\\', '/');
      if (normalized.startsWith('/') || _windowsDrivePrefixRe.hasMatch(normalized)) {
        throw UpdateIntegrityException('Từ chối đường dẫn tuyệt đối trong gói ZIP: $entry');
      }
      final segments = normalized.split('/');
      for (final seg in segments) {
        if (seg == '..') {
          throw UpdateIntegrityException('Phát hiện Zip-Slip path traversal trong gói ZIP: $entry');
        }
        if (seg.toLowerCase() == 'aegis-ca.crt') {
          throw UpdateIntegrityException('Từ chối gói ZIP cố ghi đè chứng chỉ Root CA ($entry).');
        }
      }
    }
  }

  /// Verifies an extracted directory contains no escaping symlinks (including chained symlinks
  /// and macOS `/var/folders` -> `/private/var/folders` symlinked roots) and no `aegis-ca.crt` files.
  static Future<void> verifyExtractedDirectorySafe(Directory extractDir) async {
    final canonicalRoot = await extractDir.resolveSymbolicLinks();
    await for (final entity in extractDir.list(recursive: true, followLinks: false)) {
      final name = p.basename(entity.path).toLowerCase();
      if (name == 'aegis-ca.crt') {
        throw UpdateIntegrityException(
          'Phát hiện tệp aegis-ca.crt không hợp lệ trong gói cập nhật: ${entity.path}',
        );
      }
      if (entity is Link) {
        final canonicalParent = await entity.parent.resolveSymbolicLinks();
        if (canonicalParent != canonicalRoot && !p.isWithin(canonicalRoot, canonicalParent)) {
          throw UpdateIntegrityException(
            'Phát hiện symlink nằm ngoài thư mục giải nén: ${entity.path}',
          );
        }
        final rawTarget = await entity.target();
        final lexicalTarget = p.normalize(
          p.isAbsolute(rawTarget) ? rawTarget : p.join(canonicalParent, rawTarget),
        );
        if (lexicalTarget != canonicalRoot && !p.isWithin(canonicalRoot, lexicalTarget)) {
          throw UpdateIntegrityException(
            'Phát hiện symlink thoát khỏi thư mục giải nén: ${entity.path} -> $rawTarget',
          );
        }
        if (p.basename(lexicalTarget).toLowerCase() == 'aegis-ca.crt') {
          throw UpdateIntegrityException(
            'Phát hiện symlink trỏ tới aegis-ca.crt: ${entity.path}',
          );
        }
        // Resolve the full symlink chain via OS realpath when target exists (catches a -> b -> /etc/passwd)
        final targetType = FileSystemEntity.typeSync(entity.path, followLinks: true);
        if (targetType != FileSystemEntityType.notFound) {
          final String canonicalTarget;
          try {
            canonicalTarget = await entity.resolveSymbolicLinks();
          } on FileSystemException catch (e) {
            throw UpdateIntegrityException(
              'Phát hiện chuỗi symlink không hợp lệ trong gói cập nhật (${entity.path}): $e',
            );
          }
          if (canonicalTarget != canonicalRoot && !p.isWithin(canonicalRoot, canonicalTarget)) {
            throw UpdateIntegrityException(
              'Phát hiện chuỗi symlink thoát khỏi thư mục giải nén: ${entity.path} -> $canonicalTarget',
            );
          }
          if (p.basename(canonicalTarget).toLowerCase() == 'aegis-ca.crt') {
            throw UpdateIntegrityException(
              'Phát hiện chuỗi symlink trỏ tới aegis-ca.crt: ${entity.path}',
            );
          }
        }
      } else {
        final resolved = await entity.resolveSymbolicLinks();
        if (resolved != canonicalRoot && !p.isWithin(canonicalRoot, resolved)) {
          throw UpdateIntegrityException(
            'Phát hiện tệp nằm ngoài thư mục giải nén: ${entity.path}',
          );
        }
      }
    }
  }

  static String currentPlatformKey() {
    if (Platform.isMacOS) return 'macos';
    if (Platform.isWindows) return 'windows';
    if (Platform.isAndroid) return 'android';
    if (Platform.isIOS) return 'ios';
    return 'linux';
  }

  /// Parses `v2.1.0+1` or `2.1.0-rc1` into `[major, minor, patch]`.
  static List<int> parseSemver(String raw) {
    var s = raw.trim();
    if (s.startsWith('v') || s.startsWith('V')) {
      s = s.substring(1);
    }
    final plusIdx = s.indexOf('+');
    if (plusIdx >= 0) s = s.substring(0, plusIdx);
    final dashIdx = s.indexOf('-');
    if (dashIdx >= 0) s = s.substring(0, dashIdx);
    final parts = s.split('.');
    int part(int i) => i < parts.length ? (int.tryParse(parts[i].trim()) ?? 0) : 0;
    return [part(0), part(1), part(2)];
  }

  /// Extracts optional `+buildNumber` suffix from a tag/version string (e.g. `v2.1.0+2` -> `2`).
  static int parseBuildNumberSuffix(String raw) {
    final plusIdx = raw.indexOf('+');
    if (plusIdx < 0) return 0;
    return int.tryParse(raw.substring(plusIdx + 1).trim()) ?? 0;
  }

  /// Returns true strictly when remote version (or build number on equal semver) is newer.
  static bool isNewerVersion({
    required String currentVersion,
    required int currentBuild,
    required String remoteVersion,
    int remoteBuild = 0,
  }) {
    final cur = parseSemver(currentVersion);
    final rem = parseSemver(remoteVersion);
    for (var i = 0; i < 3; i++) {
      if (rem[i] != cur[i]) return rem[i] > cur[i];
    }
    final effectiveRemoteBuild =
        remoteBuild > 0 ? remoteBuild : parseBuildNumberSuffix(remoteVersion);
    if (effectiveRemoteBuild > 0) {
      return effectiveRemoteBuild > currentBuild;
    }
    return false;
  }

  static String _normalizeVersion(String raw) {
    var s = raw.trim();
    if (s.startsWith('v') || s.startsWith('V')) {
      s = s.substring(1);
    }
    final plusIdx = s.indexOf('+');
    if (plusIdx >= 0) s = s.substring(0, plusIdx);
    return s;
  }

  static String? _normalizeSha256(Object? raw) {
    if (raw == null) return null;
    var s = raw.toString().trim();
    if (s.toLowerCase().startsWith('sha256:')) {
      s = s.substring(7).trim();
    }
    return _sha256HexRe.hasMatch(s) ? s.toLowerCase() : null;
  }

  /// Parses `shasum -a 256` / `sha256sum` formatted text into `{filename: lowercaseSha256}`.
  static Map<String, String> parseChecksumsText(String text) {
    final map = <String, String>{};
    for (final rawLine in text.split('\n')) {
      final line = rawLine.trim();
      if (line.isEmpty || line.startsWith('#')) continue;
      final match = RegExp(r'^([0-9a-fA-F]{64})\s+\*?(.+)$').firstMatch(line);
      if (match == null) continue;
      final hash = match.group(1)!.toLowerCase();
      final name = p.basename(match.group(2)!.trim());
      if (name.isNotEmpty) {
        map[name] = hash;
      }
    }
    return map;
  }

  /// Parses `http://<host>:9447/updates/latest.json` served by `aegis-server`.
  static UpdateCheckResult parseLanManifest(
    Map<String, dynamic> json, {
    required String baseUrl,
    required String platformKey,
    String currentVersion = AppVersion.current,
    int currentBuild = AppVersion.buildNumber,
  }) {
    final rawVersion = (json['version'] ?? '').toString().trim();
    final latestVersion = _normalizeVersion(rawVersion);
    final latestBuild = (json['buildNumber'] as num?)?.toInt() ??
        parseBuildNumberSuffix(rawVersion);
    final notes = (json['notes'] ?? '').toString().trim();
    final publishedAt = json['publishedAt']?.toString();
    final rawReleaseUrl = json['releaseUrl']?.toString();
    final baseUri = parseSafeExternalHttpUri(baseUrl);
    final parsedReleaseUri =
        rawReleaseUrl != null ? parseSafeExternalHttpUri(rawReleaseUrl) : null;
    final releaseUrl = (parsedReleaseUri != null &&
            ((parsedReleaseUri.scheme.toLowerCase() == 'https' &&
                    parsedReleaseUri.host.toLowerCase() == 'github.com' &&
                    parsedReleaseUri.path.startsWith('/${AppVersion.githubRepo}')) ||
                (baseUri != null &&
                    parsedReleaseUri.scheme.toLowerCase() == baseUri.scheme.toLowerCase() &&
                    parsedReleaseUri.host.toLowerCase() == baseUri.host.toLowerCase())))
        ? rawReleaseUrl
        : null;

    UpdateAssetInfo? asset;
    final platforms = json['platforms'];
    if (platforms is Map) {
      final entry = platforms[platformKey];
      if (entry is Map) {
        final file = (entry['file'] ?? '').toString().trim();
        final explicitUrl = (entry['url'] ?? '').toString().trim();
        final sha = _normalizeSha256(entry['sha256']);
        final size = (entry['sizeBytes'] as num?)?.toInt();

        if (file.isNotEmpty && _safeFilenameRe.hasMatch(file) && !file.contains('..')) {
          final cleanBase = baseUrl.endsWith('/')
              ? baseUrl.substring(0, baseUrl.length - 1)
              : baseUrl;
          final allowHttpForBase = cleanBase.toLowerCase().startsWith('http://');
          String? resolvedUrl;
          if (explicitUrl.isEmpty) {
            resolvedUrl = '$cleanBase/updates/$file';
          } else if (isAllowedDownloadUrl(
            explicitUrl,
            allowedLanOrigin: cleanBase,
            allowInsecureLanHttp: allowHttpForBase,
          )) {
            resolvedUrl = explicitUrl;
          }
          if (resolvedUrl != null) {
            asset = UpdateAssetInfo(
              platform: platformKey,
              fileName: file,
              downloadUrl: resolvedUrl,
              sha256: sha,
              sizeBytes: size,
            );
          }
        } else if (explicitUrl.isNotEmpty) {
          final cleanBase = baseUrl.endsWith('/')
              ? baseUrl.substring(0, baseUrl.length - 1)
              : baseUrl;
          final allowHttpForBase = cleanBase.toLowerCase().startsWith('http://');
          if (isAllowedDownloadUrl(
            explicitUrl,
            allowedLanOrigin: cleanBase,
            allowInsecureLanHttp: allowHttpForBase,
          )) {
            final fileName = p.basename(Uri.tryParse(explicitUrl)?.path ?? '');
            if (platformKey != 'ios' &&
                fileName.isNotEmpty &&
                _safeFilenameRe.hasMatch(fileName) &&
                !fileName.contains('..')) {
              asset = UpdateAssetInfo(
                platform: platformKey,
                fileName: fileName,
                downloadUrl: explicitUrl,
                sha256: sha,
                sizeBytes: size,
              );
            }
          }
        }
      }
    }

    final hasUpdate = latestVersion.isNotEmpty &&
        isNewerVersion(
          currentVersion: currentVersion,
          currentBuild: currentBuild,
          remoteVersion: latestVersion,
          remoteBuild: latestBuild,
        );

    return UpdateCheckResult(
      hasUpdate: hasUpdate,
      currentVersion: currentVersion,
      currentBuild: currentBuild,
      latestVersion: latestVersion.isEmpty ? currentVersion : latestVersion,
      latestBuild: latestBuild,
      notes: notes,
      source: UpdateSource.lanServer,
      sourceLabel: 'LAN Server ($baseUrl)',
      asset: asset,
      releasePageUrl: releaseUrl,
      publishedAt: publishedAt,
    );
  }

  /// Parses GitHub Releases API `/releases/latest` JSON payload.
  static UpdateCheckResult parseGitHubRelease(
    Map<String, dynamic> json, {
    required String platformKey,
    Map<String, String> checksumsByFile = const {},
    String currentVersion = AppVersion.current,
    int currentBuild = AppVersion.buildNumber,
    String? allowedTestOrigin,
    bool allowInsecureLanHttp = false,
  }) {
    final tag = (json['tag_name'] ?? '').toString().trim();
    final latestVersion = _normalizeVersion(tag);
    final latestBuild = parseBuildNumberSuffix(tag);
    final notes = (json['body'] ?? '').toString().trim();
    final rawHtmlUrl = json['html_url']?.toString();
    final safeHtmlUrl = (rawHtmlUrl != null &&
            parseSafeExternalHttpUri(rawHtmlUrl)?.host.toLowerCase() == 'github.com')
        ? rawHtmlUrl
        : null;
    final publishedAt = json['published_at']?.toString();

    UpdateAssetInfo? asset;
    final assetsRaw = json['assets'];
    if (assetsRaw is List && platformKey != 'ios') {
      for (final item in assetsRaw) {
        if (item is! Map) continue;
        final name = (item['name'] ?? '').toString().trim();
        final url = (item['browser_download_url'] ?? '').toString().trim();
        if (name.isEmpty || url.isEmpty) continue;
        if (!_matchesGitHubAsset(name, platformKey)) continue;
        if (!isAllowedDownloadUrl(
          url,
          allowedLanOrigin: allowedTestOrigin,
          allowInsecureLanHttp: allowInsecureLanHttp,
        )) {
          continue;
        }

        final digestSha = _normalizeSha256(item['digest']);
        final mapSha = _normalizeSha256(checksumsByFile[name]);
        asset = UpdateAssetInfo(
          platform: platformKey,
          fileName: name,
          downloadUrl: url,
          sha256: mapSha ?? digestSha,
          sizeBytes: (item['size'] as num?)?.toInt(),
        );
        break;
      }
    }

    final hasUpdate = latestVersion.isNotEmpty &&
        isNewerVersion(
          currentVersion: currentVersion,
          currentBuild: currentBuild,
          remoteVersion: latestVersion,
          remoteBuild: latestBuild,
        );

    return UpdateCheckResult(
      hasUpdate: hasUpdate,
      currentVersion: currentVersion,
      currentBuild: currentBuild,
      latestVersion: latestVersion.isEmpty ? currentVersion : latestVersion,
      latestBuild: latestBuild,
      notes: notes,
      source: UpdateSource.githubReleases,
      sourceLabel: 'GitHub Releases (${AppVersion.githubRepo})',
      asset: asset,
      releasePageUrl: safeHtmlUrl ?? 'https://github.com/${AppVersion.githubRepo}/releases/latest',
      publishedAt: publishedAt,
    );
  }

  static bool _matchesGitHubAsset(String fileName, String platformKey) {
    final lower = fileName.toLowerCase();
    switch (platformKey) {
      case 'macos':
        return (lower.contains('macos') || lower.contains('darwin')) &&
            (lower.endsWith('.zip') || lower.endsWith('.dmg'));
      case 'windows':
        return (lower.contains('windows') || lower.contains('win')) &&
            (lower.endsWith('.zip') || lower.endsWith('.exe'));
      case 'android':
        return lower.endsWith('.apk');
      default:
        return false;
    }
  }

  static Future<String> computeBytesSha256Hex(List<int> bytes) async {
    final digest = await Sha256().hash(bytes);
    return _toHex(digest.bytes);
  }

  static Future<String> computeFileSha256Hex(File file) async {
    final sink = Sha256().newHashSink();
    await for (final chunk in file.openRead()) {
      sink.add(chunk);
    }
    sink.close();
    final digest = await sink.hash();
    return _toHex(digest.bytes);
  }

  static String _toHex(List<int> bytes) {
    final sb = StringBuffer();
    for (final b in bytes) {
      sb.write(b.toRadixString(16).padLeft(2, '0'));
    }
    return sb.toString();
  }

  /// Checks for updates using the Hybrid channel:
  /// 1. LAN `aegis-server` over Root-CA-pinned HTTPS (`https://<lanServerHost>:<lanHttpPort>/updates/latest.json`).
  ///    Refuses unsigned cleartext `http://` LAN updates unless [allowInsecureLanHttp] is opted in.
  /// 2. Falls back to GitHub Releases API over HTTPS if LAN has no manifest or is unreachable.
  Future<UpdateCheckResult> checkForUpdates({
    String? lanServerHost,
    int lanHttpPort = 9447,
    bool allowGitHubFallback = true,
    String? platformOverride,
    String? githubApiBaseUrl,
  }) async {
    final platform = platformOverride ?? currentPlatformKey();
    final errors = <String>[];
    _lastCheckManifestSignatureVerified = false;

    final manifestPubKey = decodeEd25519PublicKey(manifestPublicKeyBase64);
    if (manifestPublicKeyBase64.trim().isNotEmpty && manifestPubKey == null) {
      errors.add('Khóa công khai Ed25519 xác thực manifest không hợp lệ.');
    }

    // 1. Try LAN Self-Hosted Server first (pinned HTTPS by default; cleartext HTTP requires opt-in)
    final host = lanServerHost?.trim() ?? '';
    if (host.isNotEmpty && host.toLowerCase() != 'auto') {
      if (!isValidNetworkHost(host)) {
        errors.add('LAN host không hợp lệ: $host');
      } else {
        final formattedHost =
            host.contains(':') && !host.startsWith('[') ? '[$host]' : host;
        final candidates = <({String baseUrl, bool usePinnedCa})>[
          if (caPemBytes != null && caPemBytes!.isNotEmpty)
            (baseUrl: 'https://$formattedHost:$lanHttpPort', usePinnedCa: true),
          if (allowInsecureLanHttp)
            (baseUrl: 'http://$formattedHost:$lanHttpPort', usePinnedCa: false),
        ];
        if (candidates.isEmpty) {
          errors.add(
            'LAN ($host:$lanHttpPort): Từ chối cập nhật HTTP không mã hóa (chưa cấu hình HTTPS CA pin hoặc opt-in).',
          );
        }
        for (final cand in candidates) {
          final lanManifestUrl = '${cand.baseUrl}/updates/latest.json';
          try {
            final body = await _httpGetText(
              lanManifestUrl,
              timeout: const Duration(seconds: 3),
              usePinnedCa: cand.usePinnedCa,
            );
            if (body != null) {
              final decoded = jsonDecode(body);
              if (decoded is Map<String, dynamic> &&
                  (decoded['version'] ?? '').toString().trim().isNotEmpty) {
                if (manifestPubKey != null) {
                  final sigOk = await verifyManifestSignature(
                    decoded,
                    publicKey: manifestPubKey,
                  );
                  if (!sigOk) {
                    throw const UpdateIntegrityException(
                      'Chữ ký Ed25519 của manifest cập nhật LAN không hợp lệ hoặc bị thiếu.',
                    );
                  }
                  _lastCheckManifestSignatureVerified = true;
                }
                _lastVerifiedLanOrigin = cand.baseUrl;
                return parseLanManifest(
                  decoded,
                  baseUrl: cand.baseUrl,
                  platformKey: platform,
                );
              }
            }
          } catch (e) {
            errors.add('LAN (${cand.baseUrl}): $e');
          }
        }
      }
    }

    // 2. Fall back to GitHub Releases API
    if (allowGitHubFallback) {
      final apiRoot = (githubApiBaseUrl ?? 'https://api.github.com')
          .replaceAll(RegExp(r'/+$'), '');
      final apiUri = parseSafeExternalHttpUri(apiRoot);
      final isCustomTestApi = githubApiBaseUrl != null;
      if (apiUri == null ||
          (apiUri.scheme.toLowerCase() != 'https' && !allowInsecureLanHttp)) {
        errors.add('GitHub API URL không hợp lệ hoặc không dùng HTTPS: $apiRoot');
      } else {
        final url = '$apiRoot/repos/${AppVersion.githubRepo}/releases/latest';
        try {
          final body = await _httpGetText(
            url,
            timeout: const Duration(seconds: 6),
            headers: const {
              'Accept': 'application/vnd.github+json',
              'User-Agent': 'AEGIS-EBS/${AppVersion.current}',
            },
          );
          if (body != null) {
            final decoded = jsonDecode(body);
            if (decoded is Map<String, dynamic> &&
                (decoded['tag_name'] ?? '').toString().trim().isNotEmpty) {
              // Fetch checksums-sha256.txt asset from the same release for SHA-256 verification
              var checksums = const <String, String>{};
              final assets = decoded['assets'];
              if (assets is List) {
                for (final item in assets) {
                  if (item is Map &&
                      (item['name'] ?? '').toString().toLowerCase() ==
                          'checksums-sha256.txt') {
                    final sumUrl = (item['browser_download_url'] ?? '').toString();
                    final sumUri = parseSafeExternalHttpUri(sumUrl);
                    final sumAllowed = sumUri != null &&
                        ((sumUri.scheme == 'https' &&
                                sumUri.host.toLowerCase() == 'github.com' &&
                                sumUri.path.startsWith('/${AppVersion.githubRepo}/')) ||
                            (isCustomTestApi &&
                                allowInsecureLanHttp &&
                                sumUri.host.toLowerCase() == apiUri.host.toLowerCase() &&
                                sumUri.port == apiUri.port));
                    if (sumAllowed) {
                      try {
                        final sumText = await _httpGetText(
                          sumUrl,
                          timeout: const Duration(seconds: 4),
                          headers: const {'User-Agent': 'AEGIS-EBS/${AppVersion.current}'},
                        );
                        if (sumText != null) {
                          checksums = parseChecksumsText(sumText);
                        }
                      } catch (_) {}
                    }
                    break;
                  }
                }
              }
              return parseGitHubRelease(
                decoded,
                platformKey: platform,
                checksumsByFile: checksums,
                allowedTestOrigin: isCustomTestApi ? _lastVerifiedLanOrigin ?? apiRoot : null,
                allowInsecureLanHttp: isCustomTestApi && allowInsecureLanHttp,
              );
            }
          }
          errors.add('GitHub Releases chưa có bản phát hành (tag v*).');
        } catch (e) {
          errors.add('GitHub Releases: $e');
        }
      }
    }

    return UpdateCheckResult(
      hasUpdate: false,
      currentVersion: AppVersion.current,
      currentBuild: AppVersion.buildNumber,
      latestVersion: AppVersion.current,
      latestBuild: AppVersion.buildNumber,
      notes: '',
      source: UpdateSource.none,
      sourceLabel: 'Không tìm thấy nguồn cập nhật',
      releasePageUrl: 'https://github.com/${AppVersion.githubRepo}/releases',
      error: errors.isEmpty
          ? 'Chưa có tệp updates/latest.json trên LAN Server và chưa có bản phát hành trên GitHub.'
          : errors.join(' · '),
    );
  }

  /// Downloads [asset] with live progress and enforces:
  /// - Safe filename & strict origin allowlist (`github.com/twotnguyen/aegis-ebs` or verified LAN `/updates/`).
  /// - Mandatory SHA-256 checksum (fails closed BEFORE downloading if missing/invalid).
  /// - Pinned Root CA TLS when downloading over HTTPS from LAN (never bypasses cert checks).
  /// - Safe redirect target validation (max 5 hops).
  /// Deletes any tampered/corrupted file immediately and throws [UpdateIntegrityException].
  Future<File> downloadAndVerifyAsset(
    UpdateAssetInfo asset, {
    Directory? targetDir,
    String? allowedLanOrigin,
    void Function(double progress, String stage)? onProgress,
  }) async {
    final safeName = p.basename(asset.fileName);
    if (!_safeFilenameRe.hasMatch(safeName) || safeName.contains('..')) {
      throw UpdateIntegrityException('Tên tệp cập nhật không hợp lệ: ${asset.fileName}');
    }

    final expected = _normalizeSha256(asset.sha256);
    if (expected == null) {
      throw const UpdateIntegrityException(
        'Thiếu hoặc sai định dạng SHA-256 — từ chối tải bản cập nhật chưa có mã kiểm tra toàn vẹn.',
      );
    }

    final effectiveLanOrigin = allowedLanOrigin ?? _lastVerifiedLanOrigin;
    if (!isAllowedDownloadUrl(
      asset.downloadUrl,
      allowedLanOrigin: effectiveLanOrigin,
      allowInsecureLanHttp: allowInsecureLanHttp,
    )) {
      throw UpdateIntegrityException(
        'URL tải bản cập nhật nằm ngoài nguồn tin cậy (GitHub repo hoặc LAN đã xác thực): ${asset.downloadUrl}',
      );
    }

    final dir = targetDir ?? await _resolveUpdateCacheDir();
    if (!await dir.exists()) {
      await dir.create(recursive: true);
    }

    final outFile = File(p.join(dir.path, safeName));
    final partFile = File('${outFile.path}.part');
    if (await partFile.exists()) {
      await partFile.delete();
    }

    final initialUri = Uri.parse(asset.downloadUrl);
    final isPinnedLanHttps = effectiveLanOrigin != null &&
        effectiveLanOrigin.toLowerCase().startsWith('https://') &&
        initialUri.scheme.toLowerCase() == 'https' &&
        caPemBytes != null &&
        caPemBytes!.isNotEmpty &&
        initialUri.host.toLowerCase() == Uri.parse(effectiveLanOrigin).host.toLowerCase();

    final client = _createHttpClient(
      timeout: const Duration(seconds: 10),
      usePinnedCa: isPinnedLanHttps,
    );
    final hashSink = Sha256().newHashSink();
    IOSink? fileSink;
    try {
      onProgress?.call(0.02, 'Đang kết nối tới nguồn tải (${asset.fileName})...');
      var currentUri = initialUri;
      late HttpClientResponse resp;
      for (var hop = 0; hop < 5; hop++) {
        final req = await client.getUrl(currentUri);
        req.followRedirects = false;
        req.headers.set('User-Agent', 'AEGIS-EBS/${AppVersion.current}');
        resp = await req.close().timeout(const Duration(seconds: 30));
        if (resp.isRedirect) {
          final loc = resp.headers.value(HttpHeaders.locationHeader);
          await resp.drain<void>();
          if (loc == null || loc.trim().isEmpty) {
            throw const UpdateIntegrityException('Phản hồi chuyển hướng thiếu header Location.');
          }
          final nextUri = currentUri.resolve(loc.trim());
          if (!_isAllowedRedirectTarget(
            nextUri,
            allowedLanOrigin: effectiveLanOrigin,
            allowInsecureLanHttp: allowInsecureLanHttp,
          )) {
            throw UpdateIntegrityException(
              'Từ chối chuyển hướng tải bản cập nhật sang đích không tin cậy: $nextUri',
            );
          }
          currentUri = nextUri;
          continue;
        }
        break;
      }

      if (resp.statusCode != HttpStatus.ok) {
        throw HttpException(
          'HTTP ${resp.statusCode} khi tải ${asset.fileName}',
          uri: currentUri,
        );
      }

      final totalBytes = resp.contentLength > 0 ? resp.contentLength : (asset.sizeBytes ?? -1);
      var received = 0;
      fileSink = partFile.openWrite();

      await for (final chunk in resp) {
        fileSink.add(chunk);
        hashSink.add(chunk);
        received += chunk.length;
        if (totalBytes > 0) {
          final frac = (received / totalBytes).clamp(0.02, 0.95);
          final mbDone = (received / (1024 * 1024)).toStringAsFixed(1);
          final mbTotal = (totalBytes / (1024 * 1024)).toStringAsFixed(1);
          onProgress?.call(frac, 'Đang tải $safeName ($mbDone / $mbTotal MB)...');
        } else {
          final mbDone = (received / (1024 * 1024)).toStringAsFixed(1);
          onProgress?.call(0.5, 'Đang tải $safeName ($mbDone MB)...');
        }
      }

      await fileSink.flush();
      await fileSink.close();
      fileSink = null;

      if (received == 0) {
        if (await partFile.exists()) await partFile.delete();
        throw const UpdateIntegrityException('Tệp tải về rỗng (0 byte).');
      }

      onProgress?.call(0.97, 'Đang kiểm tra toàn vẹn SHA-256...');
      hashSink.close();
      final actualHash = _toHex((await hashSink.hash()).bytes);

      if (actualHash != expected) {
        if (await partFile.exists()) await partFile.delete();
        if (await outFile.exists()) await outFile.delete();
        throw UpdateIntegrityException(
          'SAI LỆCH SHA-256! Tệp cập nhật có thể bị hỏng hoặc giả mạo.\n'
          'Kỳ vọng: $expected\nThực tế: $actualHash',
        );
      }

      if (await outFile.exists()) {
        await outFile.delete();
      }
      await partFile.rename(outFile.path);
      onProgress?.call(1.0, 'Xác thực SHA-256 hợp lệ (${actualHash.substring(0, 12)}…).');
      return outFile;
    } catch (_) {
      try {
        await fileSink?.close();
      } catch (_) {}
      if (await partFile.exists()) {
        try {
          await partFile.delete();
        } catch (_) {}
      }
      rethrow;
    } finally {
      client.close(force: true);
    }
  }

  /// Downloads, verifies SHA-256, and triggers the OS-appropriate installer.
  Future<UpdateApplyResult> applyUpdate(
    UpdateCheckResult check, {
    void Function(double progress, String stage)? onProgress,
    Future<void> Function()? onBeforeExit,
  }) async {
    final platform = currentPlatformKey();

    // iOS cannot sideload direct .ipa binaries outside App Store / TestFlight.
    if (platform == 'ios' || check.asset == null) {
      final url = check.releasePageUrl ?? 'https://github.com/${AppVersion.githubRepo}/releases/latest';
      await openExternalUrl(url);
      return UpdateApplyResult(
        launched: true,
        requiresRestart: false,
        message: platform == 'ios'
            ? 'iOS không cho phép cài tệp .ipa trực tiếp. Đã mở trang phát hành ($url) để cập nhật qua TestFlight / Xcode.'
            : 'Bản phát hành v${check.latestVersion} chưa có gói cài đặt riêng cho nền tảng $platform. Đã mở trang phát hành ($url).',
      );
    }

    final file = await downloadAndVerifyAsset(check.asset!, onProgress: onProgress);
    final sha = await computeFileSha256Hex(file);

    if (Platform.isMacOS) {
      return _applyMacOsUpdate(file, sha, onProgress: onProgress, onBeforeExit: onBeforeExit);
    }
    if (Platform.isWindows) {
      return _applyWindowsUpdate(file, sha, onProgress: onProgress, onBeforeExit: onBeforeExit);
    }
    if (Platform.isAndroid) {
      return _applyAndroidUpdate(file, sha, onProgress: onProgress);
    }

    return UpdateApplyResult(
      launched: false,
      requiresRestart: false,
      savedFilePath: file.path,
      verifiedSha256: sha,
      message: 'Đã tải và xác thực SHA-256 tại: ${file.path}',
    );
  }

  Future<UpdateApplyResult> _applyMacOsUpdate(
    File zipFile,
    String sha256, {
    void Function(double progress, String stage)? onProgress,
    Future<void> Function()? onBeforeExit,
  }) async {
    onProgress?.call(0.98, 'Đang kiểm tra cấu trúc gói ZIP & giải nén AEGIS-EBS.app...');
    final listRes = await Process.run('zipinfo', ['-1', zipFile.path]);
    if (listRes.exitCode != 0) {
      throw UpdateIntegrityException(
        'Không đọc được danh sách tệp trong gói ZIP macOS: ${listRes.stderr}',
      );
    }
    validateArchiveEntryPaths('${listRes.stdout}'.split('\n'));

    final extractDir = Directory(
      p.join(zipFile.parent.path, 'extract_${DateTime.now().millisecondsSinceEpoch}'),
    );
    await extractDir.create(recursive: true);

    final unzipRes = await Process.run('ditto', ['-xk', zipFile.path, extractDir.path]);
    if (unzipRes.exitCode != 0) {
      throw ProcessException(
        'ditto',
        ['-xk', zipFile.path, extractDir.path],
        '${unzipRes.stderr}',
        unzipRes.exitCode,
      );
    }

    await verifyExtractedDirectorySafe(extractDir);

    Directory? newAppBundle;
    await for (final entity in extractDir.list(recursive: true, followLinks: false)) {
      if (entity is Directory && entity.path.endsWith('.app')) {
        newAppBundle = entity;
        break;
      }
    }
    if (newAppBundle == null) {
      throw const UpdateIntegrityException('Gói cập nhật macOS không chứa thư mục .app hợp lệ.');
    }

    final codesignRes = await Process.run(
      'codesign',
      ['--verify', '--deep', '--strict', newAppBundle.path],
    );
    final allowUnquarantine =
        codesignRes.exitCode == 0 || _lastCheckManifestSignatureVerified;

    final currentAppPath = _resolveRunningMacAppBundlePath();
    if (currentAppPath == null) {
      await Process.run('open', [extractDir.path]);
      return UpdateApplyResult(
        launched: true,
        requiresRestart: false,
        savedFilePath: newAppBundle.path,
        verifiedSha256: sha256,
        message: 'Đang chạy ở chế độ phát triển. Đã giải nén bản mới và mở thư mục trong Finder: ${newAppBundle.path}',
      );
    }

    // Write detached updater script that swaps .app after current PID exits, then relaunches.
    // Only strips com.apple.quarantine when codesign or Ed25519 manifest signature verified.
    final scriptFile = File(p.join(Directory.systemTemp.path, 'aegis_apply_update_$pid.sh'));
    final escapedNew = _shQuote(newAppBundle.path);
    final escapedTarget = _shQuote(currentAppPath);
    final escapedExtract = _shQuote(extractDir.path);
    final escapedSelf = _shQuote(scriptFile.path);
    final quarantineLine = allowUnquarantine
        ? '  xattr -dr com.apple.quarantine "\$TARGET" 2>/dev/null || true\n'
        : '';
    final script = '''#!/bin/sh
set -eu
PID=$pid
TARGET=$escapedTarget
NEW_APP=$escapedNew
EXTRACT_DIR=$escapedExtract
BACKUP="\${TARGET}.bak.\$\$"

i=0
while kill -0 "\$PID" 2>/dev/null && [ "\$i" -lt 40 ]; do
  sleep 0.5
  i=\$((i + 1))
done

rm -rf "\$BACKUP"
if [ -d "\$TARGET" ]; then
  mv "\$TARGET" "\$BACKUP"
fi
if mv "\$NEW_APP" "\$TARGET"; then
$quarantineLine  rm -rf "\$BACKUP" "\$EXTRACT_DIR"
  open -n "\$TARGET"
else
  if [ -d "\$BACKUP" ]; then
    mv "\$BACKUP" "\$TARGET"
  fi
fi
rm -f $escapedSelf
''';
    await scriptFile.writeAsString(script);
    await Process.run('chmod', ['+x', scriptFile.path]);

    onProgress?.call(1.0, 'Đang khởi động lại để áp dụng bản cập nhật mới...');
    await Process.start(
      '/bin/sh',
      [scriptFile.path],
      mode: ProcessStartMode.detached,
    );

    if (onBeforeExit != null) {
      await onBeforeExit();
    }
    // Give the detached script a brief moment to start before exiting cleanly.
    Timer(const Duration(milliseconds: 250), () => exit(0));

    return UpdateApplyResult(
      launched: true,
      requiresRestart: true,
      savedFilePath: currentAppPath,
      verifiedSha256: sha256,
      message: 'Đang thay thế AEGIS-EBS.app và tự khởi động lại phiên bản mới...',
    );
  }

  Future<UpdateApplyResult> _applyWindowsUpdate(
    File zipFile,
    String sha256, {
    void Function(double progress, String stage)? onProgress,
    Future<void> Function()? onBeforeExit,
  }) async {
    onProgress?.call(0.98, 'Đang kiểm tra gói ZIP & giải nén bản cập nhật Windows...');
    final escZip = zipFile.path.replaceAll("'", "''");
    final psList = await Process.run('powershell', [
      '-NoProfile',
      '-ExecutionPolicy',
      'Bypass',
      '-Command',
      "Add-Type -AssemblyName System.IO.Compression.FileSystem; "
          "\$z = [System.IO.Compression.ZipFile]::OpenRead('$escZip'); "
          "try { \$z.Entries | ForEach-Object { \$_.FullName } } finally { \$z.Dispose() }",
    ]);
    if (psList.exitCode != 0) {
      throw UpdateIntegrityException(
        'Không đọc được danh sách tệp trong gói ZIP Windows: ${psList.stderr}',
      );
    }
    validateArchiveEntryPaths('${psList.stdout}'.split('\n'));

    final extractDir = Directory(
      p.join(zipFile.parent.path, 'extract_${DateTime.now().millisecondsSinceEpoch}'),
    );
    await extractDir.create(recursive: true);

    final psExpand = await Process.run('powershell', [
      '-NoProfile',
      '-ExecutionPolicy',
      'Bypass',
      '-Command',
      "Expand-Archive -LiteralPath '$escZip' "
          "-DestinationPath '${extractDir.path.replaceAll("'", "''")}' -Force",
    ]);
    if (psExpand.exitCode != 0) {
      throw ProcessException('powershell', ['Expand-Archive'], '${psExpand.stderr}', psExpand.exitCode);
    }

    await verifyExtractedDirectorySafe(extractDir);

    final installDir = File(Platform.resolvedExecutable).parent.path;
    final exePath = Platform.resolvedExecutable;
    final scriptFile = File(p.join(Directory.systemTemp.path, 'aegis_apply_update_$pid.ps1'));

    final escInstall = installDir.replaceAll("'", "''");
    final escExtract = extractDir.path.replaceAll("'", "''");
    final escExe = exePath.replaceAll("'", "''");
    final escSelf = scriptFile.path.replaceAll("'", "''");

    // Preserve any existing `aegis-ca.crt` and never allow extracted ZIP contents to overwrite it.
    final psScript = '''
\$ErrorActionPreference = 'Stop'
\$pidToWait = $pid
for (\$i = 0; \$i -lt 40; \$i++) {
  if (-not (Get-Process -Id \$pidToWait -ErrorAction SilentlyContinue)) { break }
  Start-Sleep -Milliseconds 500
}
\$installDir = '$escInstall'
\$extractDir = '$escExtract'
Get-ChildItem -LiteralPath \$extractDir -Recurse -Filter 'aegis-ca.crt' -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue
\$customCa = Join-Path \$installDir 'aegis-ca.crt'
\$caBackup = Join-Path \$env:TEMP 'aegis-ca-preserve.crt'
if (Test-Path \$customCa) {
  Copy-Item -LiteralPath \$customCa -Destination \$caBackup -Force
}
Copy-Item -Path (Join-Path \$extractDir '*') -Destination \$installDir -Recurse -Force
if (Test-Path \$caBackup) {
  Copy-Item -LiteralPath \$caBackup -Destination \$customCa -Force
  Remove-Item -LiteralPath \$caBackup -Force -ErrorAction SilentlyContinue
}
Remove-Item -LiteralPath \$extractDir -Recurse -Force -ErrorAction SilentlyContinue
Start-Process -FilePath '$escExe'
Remove-Item -LiteralPath '$escSelf' -Force -ErrorAction SilentlyContinue
''';
    await scriptFile.writeAsString(psScript);

    onProgress?.call(1.0, 'Đang khởi động lại AEGIS-EBS để hoàn tất cập nhật...');
    await Process.start(
      'powershell',
      ['-NoProfile', '-WindowStyle', 'Hidden', '-ExecutionPolicy', 'Bypass', '-File', scriptFile.path],
      mode: ProcessStartMode.detached,
    );

    if (onBeforeExit != null) {
      await onBeforeExit();
    }
    Timer(const Duration(milliseconds: 250), () => exit(0));

    return UpdateApplyResult(
      launched: true,
      requiresRestart: true,
      savedFilePath: installDir,
      verifiedSha256: sha256,
      message: 'Đang cập nhật tệp thực thi Windows (giữ nguyên aegis-ca.crt) và tự khởi động lại...',
    );
  }

  Future<UpdateApplyResult> _applyAndroidUpdate(
    File apkFile,
    String sha256, {
    void Function(double progress, String stage)? onProgress,
  }) async {
    onProgress?.call(1.0, 'Đang mở trình cài đặt gói APK của Android...');
    await _nativeUpdater.invokeMethod<bool>('installApk', {'path': apkFile.path});
    return UpdateApplyResult(
      launched: true,
      requiresRestart: false,
      savedFilePath: apkFile.path,
      verifiedSha256: sha256,
      message:
          'Đã xác thực SHA-256 và mở trình cài đặt APK. Nếu Android hỏi quyền "Cài ứng dụng không xác định", hãy bật cho AEGIS-EBS rồi bấm Cập nhật.',
    );
  }

  /// Opens an external HTTP(S) URL cleanly on Desktop or Mobile without shell interpolation.
  /// Rejects non-http(s) schemes, invalid hosts, and shell metacharacters (mitigates APP-02).
  static Future<void> openExternalUrl(String url) async {
    final safeUri = parseSafeExternalHttpUri(url);
    if (safeUri == null) return;
    final clean = safeUri.toString();
    try {
      if (Platform.isMacOS) {
        await Process.run('open', [clean]);
      } else if (Platform.isWindows) {
        await Process.run('rundll32.exe', ['url.dll,FileProtocolHandler', clean]);
      } else if (Platform.isLinux) {
        await Process.run('xdg-open', [clean]);
      } else if (Platform.isAndroid || Platform.isIOS) {
        await _nativeUpdater.invokeMethod<bool>('openUrl', {'url': clean});
      }
    } catch (_) {}
  }

  static String? _resolveRunningMacAppBundlePath() {
    final exe = Platform.resolvedExecutable;
    final marker = '.app/Contents/MacOS/';
    final idx = exe.indexOf(marker);
    if (idx < 0) return null;
    final bundlePath = exe.substring(0, idx + 4);
    // Avoid overwriting if launched from inside Xcode/Flutter ephemeral build during debug.
    if (!Directory(bundlePath).existsSync()) return null;
    return bundlePath;
  }

  static String _shQuote(String value) => "'${value.replaceAll("'", "'\\''")}'";

  static Future<Directory> _resolveUpdateCacheDir() async {
    final base = await getTemporaryDirectory();
    return Directory(p.join(base.path, 'aegis_updates'));
  }

  HttpClient _createHttpClient({
    required Duration timeout,
    bool usePinnedCa = false,
  }) {
    if (usePinnedCa && caPemBytes != null && caPemBytes!.isNotEmpty) {
      final ctx = SecurityContext(withTrustedRoots: false);
      ctx.setTrustedCertificatesBytes(caPemBytes!);
      return HttpClient(context: ctx)
        ..connectionTimeout = timeout
        ..badCertificateCallback = (_, _, _) => false;
    }
    return HttpClient()..connectionTimeout = timeout;
  }

  static bool _isAllowedTextRedirectTarget(
    Uri target,
    Uri initialUri, {
    required bool usePinnedCa,
  }) {
    if (parseSafeExternalHttpUri(target.toString()) == null) return false;
    final targetScheme = target.scheme.toLowerCase();
    final targetHost = target.host.toLowerCase();
    final initialScheme = initialUri.scheme.toLowerCase();
    final initialHost = initialUri.host.toLowerCase();

    if (usePinnedCa) {
      return targetScheme == 'https' &&
          targetHost == initialHost &&
          target.port == initialUri.port;
    }

    if (initialScheme == 'https' &&
        (initialHost == 'api.github.com' || initialHost == 'github.com')) {
      return targetScheme == 'https' &&
          (targetHost == 'api.github.com' ||
              targetHost == 'github.com' ||
              targetHost.endsWith('.githubusercontent.com'));
    }

    return targetScheme == initialScheme &&
        targetHost == initialHost &&
        target.port == initialUri.port;
  }

  Future<String?> _httpGetText(
    String url, {
    required Duration timeout,
    Map<String, String> headers = const {},
    bool usePinnedCa = false,
  }) async {
    final client = _createHttpClient(timeout: timeout, usePinnedCa: usePinnedCa);
    try {
      final initialUri = Uri.parse(url);
      var currentUri = initialUri;
      late HttpClientResponse resp;
      for (var hop = 0; hop < 5; hop++) {
        final req = await client.getUrl(currentUri).timeout(timeout);
        req.followRedirects = false;
        headers.forEach(req.headers.set);
        resp = await req.close().timeout(timeout);
        if (resp.isRedirect) {
          final loc = resp.headers.value(HttpHeaders.locationHeader);
          await resp.drain<void>();
          if (loc == null || loc.trim().isEmpty) return null;
          final nextUri = currentUri.resolve(loc.trim());
          if (!_isAllowedTextRedirectTarget(nextUri, initialUri, usePinnedCa: usePinnedCa)) {
            throw UpdateIntegrityException(
              'Từ chối chuyển hướng metadata cập nhật sang đích không tin cậy: $nextUri',
            );
          }
          currentUri = nextUri;
          continue;
        }
        break;
      }
      if (resp.statusCode != HttpStatus.ok) {
        await resp.drain<void>();
        return null;
      }
      return await resp.transform(utf8.decoder).join().timeout(timeout);
    } finally {
      client.close(force: true);
    }
  }
}
