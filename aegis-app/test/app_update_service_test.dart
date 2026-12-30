import 'dart:convert';
import 'dart:io';

import 'package:aegis_app/core/services/app_update_service.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('AppUpdateService semver & manifest parsing', () {
    test('compares semver and buildNumber accurately', () {
      expect(
        AppUpdateService.isNewerVersion(
          currentVersion: '2.1.0',
          currentBuild: 1,
          remoteVersion: '2.2.0',
        ),
        isTrue,
      );
      expect(
        AppUpdateService.isNewerVersion(
          currentVersion: '2.1.0',
          currentBuild: 1,
          remoteVersion: 'v2.1.1',
        ),
        isTrue,
      );
      expect(
        AppUpdateService.isNewerVersion(
          currentVersion: '2.1.0',
          currentBuild: 1,
          remoteVersion: '2.10.0',
        ),
        isTrue,
      );
      expect(
        AppUpdateService.isNewerVersion(
          currentVersion: '2.1.0',
          currentBuild: 1,
          remoteVersion: '2.1.0',
          remoteBuild: 2,
        ),
        isTrue,
      );
      expect(
        AppUpdateService.isNewerVersion(
          currentVersion: '2.1.0',
          currentBuild: 1,
          remoteVersion: '2.1.0',
          remoteBuild: 1,
        ),
        isFalse,
      );
      expect(
        AppUpdateService.isNewerVersion(
          currentVersion: '2.2.0',
          currentBuild: 1,
          remoteVersion: '2.1.9',
        ),
        isFalse,
      );
    });

    test('parses LAN latest.json manifest and resolves relative asset URL', () {
      final manifest = <String, dynamic>{
        'version': '2.2.0',
        'buildNumber': 2,
        'notes': 'Bổ sung Auto-Update LAN + cảnh báo cảm biến cháy/gas.',
        'platforms': {
          'macos': {
            'file': 'AEGIS-EBS-macOS.zip',
            'sha256': 'a' * 64,
            'sizeBytes': 12345678,
          },
          'android': {
            'file': 'AEGIS-EBS-Android.apk',
            'sha256': 'b' * 64,
            'sizeBytes': 22334455,
          },
        },
      };

      final res = AppUpdateService.parseLanManifest(
        manifest,
        baseUrl: 'http://192.168.1.50:9447',
        platformKey: 'android',
        currentVersion: '2.1.0',
        currentBuild: 1,
      );

      expect(res.hasUpdate, isTrue);
      expect(res.source, UpdateSource.lanServer);
      expect(res.latestVersion, '2.2.0');
      expect(res.latestBuild, 2);
      expect(res.asset, isNotNull);
      expect(res.asset!.fileName, 'AEGIS-EBS-Android.apk');
      expect(res.asset!.downloadUrl, 'http://192.168.1.50:9447/updates/AEGIS-EBS-Android.apk');
      expect(res.asset!.sha256, 'b' * 64);
      expect(res.asset!.sizeBytes, 22334455);
    });

    test('rejects unsafe path traversal filenames inside LAN manifest', () {
      final manifest = <String, dynamic>{
        'version': '2.3.0',
        'platforms': {
          'macos': {'file': '../aegis.db', 'sha256': 'c' * 64},
        },
      };

      final res = AppUpdateService.parseLanManifest(
        manifest,
        baseUrl: 'http://192.168.1.50:9447',
        platformKey: 'macos',
        currentVersion: '2.1.0',
        currentBuild: 1,
      );

      expect(res.hasUpdate, isTrue);
      expect(res.asset, isNull);
    });

    test('parses GitHub Releases JSON + checksums-sha256.txt map', () {
      final checksums = AppUpdateService.parseChecksumsText('''
1111111111111111111111111111111111111111111111111111111111111111  AEGIS-EBS-macOS.zip
2222222222222222222222222222222222222222222222222222222222222222 *AEGIS-EBS-Windows-x64.zip
3333333333333333333333333333333333333333333333333333333333333333  AEGIS-EBS-Android.apk
''');

      expect(checksums['AEGIS-EBS-Windows-x64.zip'], '2' * 64);

      final releaseJson = <String, dynamic>{
        'tag_name': 'v2.3.0',
        'html_url': 'https://github.com/twotnguyen/aegis-ebs/releases/tag/v2.3.0',
        'body': '## Bản phát hành v2.3.0\n- Tự động cập nhật đa nền tảng',
        'assets': [
          {
            'name': 'AEGIS-EBS-Windows-x64.zip',
            'size': 45000000,
            'browser_download_url':
                'https://github.com/twotnguyen/aegis-ebs/releases/download/v2.3.0/AEGIS-EBS-Windows-x64.zip',
          },
          {
            'name': 'AEGIS-EBS-Android.apk',
            'size': 28000000,
            'digest': 'sha256:${'4' * 64}',
            'browser_download_url':
                'https://github.com/twotnguyen/aegis-ebs/releases/download/v2.3.0/AEGIS-EBS-Android.apk',
          },
        ],
      };

      final winRes = AppUpdateService.parseGitHubRelease(
        releaseJson,
        platformKey: 'windows',
        checksumsByFile: checksums,
        currentVersion: '2.1.0',
        currentBuild: 1,
      );
      expect(winRes.hasUpdate, isTrue);
      expect(winRes.source, UpdateSource.githubReleases);
      expect(winRes.latestVersion, '2.3.0');
      expect(winRes.asset!.fileName, 'AEGIS-EBS-Windows-x64.zip');
      expect(winRes.asset!.sha256, '2' * 64);

      final apkRes = AppUpdateService.parseGitHubRelease(
        releaseJson,
        platformKey: 'android',
        checksumsByFile: const {},
        currentVersion: '2.1.0',
        currentBuild: 1,
      );
      expect(apkRes.asset!.sha256, '4' * 64);
    });
  });

  group('AppUpdateService live HTTP LAN check & SHA-256 verification', () {
    late HttpServer server;
    late Directory tempDir;
    late List<int> payloadBytes;
    late String payloadSha256;

    setUp(() async {
      tempDir = await Directory.systemTemp.createTemp('aegis_update_test_');
      payloadBytes = utf8.encode('AEGIS-EBS-TEST-BINARY-PAYLOAD-v2.2.0-' * 200);
      payloadSha256 = await AppUpdateService.computeBytesSha256Hex(payloadBytes);

      server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      server.listen((req) async {
        if (req.uri.path == '/updates/latest.json') {
          req.response
            ..statusCode = HttpStatus.ok
            ..headers.contentType = ContentType.json
            ..write(jsonEncode({
              'version': '9.9.0',
              'buildNumber': 99,
              'notes': 'LAN OTA Test Release',
              'platforms': {
                'macos': {
                  'file': 'AEGIS-EBS-macOS.zip',
                  'sha256': payloadSha256,
                  'sizeBytes': payloadBytes.length,
                },
                'android': {
                  'file': 'AEGIS-EBS-Android.apk',
                  'sha256': '0' * 64, // intentionally mismatched for tamper test
                  'sizeBytes': payloadBytes.length,
                },
              },
            }));
          await req.response.close();
          return;
        }
        if (req.uri.path == '/updates/AEGIS-EBS-macOS.zip' ||
            req.uri.path == '/updates/AEGIS-EBS-Android.apk') {
          req.response
            ..statusCode = HttpStatus.ok
            ..headers.contentLength = payloadBytes.length
            ..add(payloadBytes);
          await req.response.close();
          return;
        }
        req.response.statusCode = HttpStatus.notFound;
        await req.response.close();
      });
    });

    tearDown(() async {
      await server.close(force: true);
      if (await tempDir.exists()) {
        await tempDir.delete(recursive: true);
      }
    });

    test('prioritizes LAN server, downloads asset, and verifies SHA-256', () async {
      final svc = AppUpdateService(allowInsecureLanHttp: true);
      final check = await svc.checkForUpdates(
        lanServerHost: '127.0.0.1',
        lanHttpPort: server.port,
        allowGitHubFallback: false,
        platformOverride: 'macos',
      );

      expect(check.hasUpdate, isTrue);
      expect(check.source, UpdateSource.lanServer);
      expect(check.asset, isNotNull);

      final progressEvents = <double>[];
      final downloaded = await svc.downloadAndVerifyAsset(
        check.asset!,
        targetDir: tempDir,
        onProgress: (p, _) => progressEvents.add(p),
      );

      expect(await downloaded.exists(), isTrue);
      expect(await downloaded.length(), payloadBytes.length);
      expect(await AppUpdateService.computeFileSha256Hex(downloaded), payloadSha256);
      expect(progressEvents.isNotEmpty, isTrue);
      expect(progressEvents.last, 1.0);
    });

    test('aborts and deletes file immediately on SHA-256 mismatch (tamper defense)', () async {
      final svc = AppUpdateService(allowInsecureLanHttp: true);
      final check = await svc.checkForUpdates(
        lanServerHost: '127.0.0.1',
        lanHttpPort: server.port,
        allowGitHubFallback: false,
        platformOverride: 'android',
      );

      expect(check.hasUpdate, isTrue);
      expect(check.asset, isNotNull);

      await expectLater(
        () => svc.downloadAndVerifyAsset(check.asset!, targetDir: tempDir),
        throwsA(isA<UpdateIntegrityException>()),
      );

      final strayFile = File('${tempDir.path}/AEGIS-EBS-Android.apk');
      expect(await strayFile.exists(), isFalse);
    });

    test('falls back to GitHub Releases API when LAN server returns 404', () async {
      final mockGh = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      addTearDown(() => mockGh.close(force: true));

      mockGh.listen((req) async {
        if (req.uri.path == '/repos/${AppVersion.githubRepo}/releases/latest') {
          req.response
            ..statusCode = HttpStatus.ok
            ..headers.contentType = ContentType.json
            ..write(jsonEncode({
              'tag_name': 'v2.4.0',
              'html_url': 'https://github.com/${AppVersion.githubRepo}/releases/tag/v2.4.0',
              'body': 'Fallback GitHub release notes',
              'assets': [
                {
                  'name': 'checksums-sha256.txt',
                  'browser_download_url':
                      'http://127.0.0.1:${mockGh.port}/downloads/checksums-sha256.txt',
                },
                {
                  'name': 'AEGIS-EBS-Android.apk',
                  'size': payloadBytes.length,
                  'browser_download_url':
                      'https://github.com/${AppVersion.githubRepo}/releases/download/v2.4.0/AEGIS-EBS-Android.apk',
                },
              ],
            }));
          await req.response.close();
          return;
        }
        if (req.uri.path == '/downloads/checksums-sha256.txt') {
          req.response
            ..statusCode = HttpStatus.ok
            ..write('$payloadSha256  AEGIS-EBS-Android.apk\n');
          await req.response.close();
          return;
        }
        req.response.statusCode = HttpStatus.notFound;
        await req.response.close();
      });

      final emptyLan = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      addTearDown(() => emptyLan.close(force: true));
      emptyLan.listen((req) async {
        req.response.statusCode = HttpStatus.notFound;
        await req.response.close();
      });

      final svc = AppUpdateService(allowInsecureLanHttp: true);
      final res = await svc.checkForUpdates(
        lanServerHost: '127.0.0.1',
        lanHttpPort: emptyLan.port,
        allowGitHubFallback: true,
        platformOverride: 'android',
        githubApiBaseUrl: 'http://127.0.0.1:${mockGh.port}',
      );

      expect(res.hasUpdate, isTrue);
      expect(res.source, UpdateSource.githubReleases);
      expect(res.latestVersion, '2.4.0');
      expect(res.asset, isNotNull);
      expect(res.asset!.sha256, payloadSha256);
    });
  });
}
