import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:cryptography/cryptography.dart';
import 'package:flutter/services.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

/// Single source of truth for the running AEGIS-EBS Flutter app version
/// (keep aligned with `aegis-app/pubspec.yaml` `version: 2.2.1+3`).
abstract final class AppVersion {
  static const String current = '2.2.1';
  static const int buildNumber = 3;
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
/// 1. Tries local LAN `aegis-server` (`http://<Server-IP>:9447/updates/latest.json`) first
///    so offline school/company deployments work without Internet access.
/// 2. Automatically falls back to GitHub Releases (`twotnguyen/aegis-ebs/releases/latest`)
///    when LAN has no update manifest or is unreachable.
/// 3. Streams binary download + computes SHA-256 on the fly; aborts & deletes on mismatch.
/// 4. Applies updates using OS-native installers (macOS `.app` swap script, Windows PowerShell
///    swap script preserving custom `aegis-ca.crt`, Android `FileProvider` PackageInstaller,
///    iOS release link notification).
class AppUpdateService {
  static const MethodChannel _nativeUpdater =
      MethodChannel('vn.edu.hutech.aegis/updater');

  static final RegExp _safeFilenameRe = RegExp(r'^[A-Za-z0-9._-]{1,128}$');
  static final RegExp _sha256HexRe = RegExp(r'^[0-9a-fA-F]{64}$');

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
    final releaseUrl = json['releaseUrl']?.toString();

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
          asset = UpdateAssetInfo(
            platform: platformKey,
            fileName: file,
            downloadUrl: explicitUrl.startsWith('http://') || explicitUrl.startsWith('https://')
                ? explicitUrl
                : '$cleanBase/updates/$file',
            sha256: sha,
            sizeBytes: size,
          );
        } else if (explicitUrl.startsWith('http://') || explicitUrl.startsWith('https://')) {
          final fileName = p.basename(Uri.tryParse(explicitUrl)?.path ?? '');
          if (platformKey != 'ios' && fileName.isNotEmpty && _safeFilenameRe.hasMatch(fileName)) {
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
  }) {
    final tag = (json['tag_name'] ?? '').toString().trim();
    final latestVersion = _normalizeVersion(tag);
    final latestBuild = parseBuildNumberSuffix(tag);
    final notes = (json['body'] ?? '').toString().trim();
    final htmlUrl = json['html_url']?.toString();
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
      releasePageUrl: htmlUrl ?? 'https://github.com/${AppVersion.githubRepo}/releases/latest',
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
  /// 1. LAN `aegis-server` (`http://<lanServerHost>:<lanHttpPort>/updates/latest.json`) first.
  /// 2. Falls back to GitHub Releases API if LAN has no manifest or is unreachable.
  Future<UpdateCheckResult> checkForUpdates({
    String? lanServerHost,
    int lanHttpPort = 9447,
    bool allowGitHubFallback = true,
    String? platformOverride,
    String? githubApiBaseUrl,
  }) async {
    final platform = platformOverride ?? currentPlatformKey();
    final errors = <String>[];

    // 1. Try LAN Self-Hosted Server first (100% offline capable!)
    final host = lanServerHost?.trim() ?? '';
    if (host.isNotEmpty && host.toLowerCase() != 'auto') {
      final baseUrl = 'http://$host:$lanHttpPort';
      final lanManifestUrl = '$baseUrl/updates/latest.json';
      try {
        final body = await _httpGetText(
          lanManifestUrl,
          timeout: const Duration(seconds: 3),
        );
        if (body != null) {
          final decoded = jsonDecode(body);
          if (decoded is Map<String, dynamic> &&
              (decoded['version'] ?? '').toString().trim().isNotEmpty) {
            return parseLanManifest(
              decoded,
              baseUrl: baseUrl,
              platformKey: platform,
            );
          }
        }
      } catch (e) {
        errors.add('LAN ($host:$lanHttpPort): $e');
      }
    }

    // 2. Fall back to GitHub Releases API
    if (allowGitHubFallback) {
      final apiRoot = (githubApiBaseUrl ?? 'https://api.github.com').replaceAll(RegExp(r'/+$'), '');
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
            // Optional: fetch checksums-sha256.txt asset from the same release for SHA-256 verification
            var checksums = const <String, String>{};
            final assets = decoded['assets'];
            if (assets is List) {
              for (final item in assets) {
                if (item is Map &&
                    (item['name'] ?? '').toString().toLowerCase() == 'checksums-sha256.txt') {
                  final sumUrl = (item['browser_download_url'] ?? '').toString();
                  if (sumUrl.isNotEmpty) {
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
            );
          }
        }
        errors.add('GitHub Releases chưa có bản phát hành (tag v*).');
      } catch (e) {
        errors.add('GitHub Releases: $e');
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

  /// Downloads [asset] with live progress and verifies SHA-256 integrity on the fly.
  /// Deletes any tampered/corrupted file immediately and throws [UpdateIntegrityException].
  Future<File> downloadAndVerifyAsset(
    UpdateAssetInfo asset, {
    Directory? targetDir,
    void Function(double progress, String stage)? onProgress,
  }) async {
    final safeName = p.basename(asset.fileName);
    if (!_safeFilenameRe.hasMatch(safeName) || safeName.contains('..')) {
      throw UpdateIntegrityException('Tên tệp cập nhật không hợp lệ: ${asset.fileName}');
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

    final client = HttpClient()..connectionTimeout = const Duration(seconds: 10);
    final hashSink = Sha256().newHashSink();
    IOSink? fileSink;
    try {
      onProgress?.call(0.02, 'Đang kết nối tới nguồn tải (${asset.fileName})...');
      final req = await client.getUrl(Uri.parse(asset.downloadUrl));
      req.headers.set('User-Agent', 'AEGIS-EBS/${AppVersion.current}');
      final resp = await req.close().timeout(const Duration(seconds: 30));
      if (resp.statusCode != HttpStatus.ok) {
        throw HttpException(
          'HTTP ${resp.statusCode} khi tải ${asset.fileName}',
          uri: Uri.parse(asset.downloadUrl),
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

      final expected = _normalizeSha256(asset.sha256);
      if (expected != null && actualHash != expected) {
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
    onProgress?.call(0.98, 'Đang giải nén AEGIS-EBS.app...');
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
    final scriptFile = File(p.join(Directory.systemTemp.path, 'aegis_apply_update_$pid.sh'));
    final escapedNew = _shQuote(newAppBundle.path);
    final escapedTarget = _shQuote(currentAppPath);
    final escapedExtract = _shQuote(extractDir.path);
    final escapedSelf = _shQuote(scriptFile.path);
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
  xattr -dr com.apple.quarantine "\$TARGET" 2>/dev/null || true
  rm -rf "\$BACKUP" "\$EXTRACT_DIR"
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
    onProgress?.call(0.98, 'Đang giải nén bản cập nhật Windows...');
    final extractDir = Directory(
      p.join(zipFile.parent.path, 'extract_${DateTime.now().millisecondsSinceEpoch}'),
    );
    await extractDir.create(recursive: true);

    final psExpand = await Process.run('powershell', [
      '-NoProfile',
      '-ExecutionPolicy',
      'Bypass',
      '-Command',
      "Expand-Archive -LiteralPath '${zipFile.path.replaceAll("'", "''")}' "
          "-DestinationPath '${extractDir.path.replaceAll("'", "''")}' -Force",
    ]);
    if (psExpand.exitCode != 0) {
      throw ProcessException('powershell', ['Expand-Archive'], '${psExpand.stderr}', psExpand.exitCode);
    }

    final installDir = File(Platform.resolvedExecutable).parent.path;
    final exePath = Platform.resolvedExecutable;
    final scriptFile = File(p.join(Directory.systemTemp.path, 'aegis_apply_update_$pid.ps1'));

    final escInstall = installDir.replaceAll("'", "''");
    final escExtract = extractDir.path.replaceAll("'", "''");
    final escExe = exePath.replaceAll("'", "''");
    final escSelf = scriptFile.path.replaceAll("'", "''");

    // Preserve any user-dropped sidecar `aegis-ca.crt` so LAN Root CA pinning never breaks across updates.
    final psScript = '''
\$ErrorActionPreference = 'Stop'
\$pidToWait = $pid
for (\$i = 0; \$i -lt 40; \$i++) {
  if (-not (Get-Process -Id \$pidToWait -ErrorAction SilentlyContinue)) { break }
  Start-Sleep -Milliseconds 500
}
\$installDir = '$escInstall'
\$extractDir = '$escExtract'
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

  /// Opens an external HTTP(S) URL cleanly on Desktop or Mobile without third-party plugins.
  static Future<void> openExternalUrl(String url) async {
    try {
      if (Platform.isMacOS) {
        await Process.run('open', [url]);
      } else if (Platform.isWindows) {
        await Process.run('cmd', ['/c', 'start', '', url]);
      } else if (Platform.isLinux) {
        await Process.run('xdg-open', [url]);
      } else if (Platform.isAndroid || Platform.isIOS) {
        await _nativeUpdater.invokeMethod<bool>('openUrl', {'url': url});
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

  Future<String?> _httpGetText(
    String url, {
    required Duration timeout,
    Map<String, String> headers = const {},
  }) async {
    final client = HttpClient()..connectionTimeout = timeout;
    try {
      final req = await client.getUrl(Uri.parse(url)).timeout(timeout);
      headers.forEach(req.headers.set);
      final resp = await req.close().timeout(timeout);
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
