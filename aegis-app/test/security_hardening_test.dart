import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:aegis_app/core/models/server_profile.dart';
import 'package:aegis_app/core/protocol/net_validators.dart';
import 'package:aegis_app/core/protocol/udp_discovery.dart';
import 'package:aegis_app/core/services/app_update_service.dart';
import 'package:aegis_app/core/services/esp32_control_service.dart';
import 'package:aegis_app/core/services/host_server_controller.dart';
import 'package:aegis_app/core/services/post_incident_exporter.dart';
import 'package:aegis_app/core/storage/app_settings_store.dart';
import 'package:aegis_app/main.dart';
import 'package:cryptography/cryptography.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  group('APP-02: Strict host & external URI validation (no cmd injection / scheme abuse)', () {
    test('isValidNetworkHost accepts valid IPv4/IPv6/hostnames and rejects shell payloads', () {
      expect(isValidNetworkHost('127.0.0.1'), isTrue);
      expect(isValidNetworkHost('192.168.1.50'), isTrue);
      expect(isValidNetworkHost('::1'), isTrue);
      expect(isValidNetworkHost('[fe80::1]'), isTrue);
      expect(isValidNetworkHost('aegis.hutech.edu.vn'), isTrue);
      expect(isValidNetworkHost('localhost'), isTrue);

      expect(isValidNetworkHost(''), isFalse);
      expect(isValidNetworkHost('999.999.1.1'), isFalse);
      expect(isValidNetworkHost('127.0.0.1&calc.exe'), isFalse);
      expect(isValidNetworkHost('127.0.0.1 & calc.exe'), isFalse);
      expect(isValidNetworkHost('evil.com|whoami'), isFalse);
      expect(isValidNetworkHost('evil.com\$(id)'), isFalse);
      expect(isValidNetworkHost('evil.com\ncalc'), isFalse);
    });

    test('parseSafeExternalHttpUri permits http/https and rejects file/intent/javascript/shell metachars', () {
      expect(parseSafeExternalHttpUri('https://github.com/twotnguyen/aegis-ebs/releases/latest'), isNotNull);
      expect(parseSafeExternalHttpUri('http://192.168.1.50:9445/client'), isNotNull);

      expect(parseSafeExternalHttpUri('file:///etc/passwd'), isNull);
      expect(parseSafeExternalHttpUri('intent://scan/#Intent;end'), isNull);
      expect(parseSafeExternalHttpUri('javascript:alert(1)'), isNull);
      expect(parseSafeExternalHttpUri('ms-msdt:/id PCWDiagnostic'), isNull);
      expect(parseSafeExternalHttpUri('http://127.0.0.1:9445/" & calc.exe'), isNull);
      expect(parseSafeExternalHttpUri('http://user:pass@127.0.0.1:9445/'), isNull);
    });

    test('OnboardingQrPayload.tryParse & UdpDiscoveryService.parseReply reject malicious host strings', () {
      expect(
        OnboardingQrPayload.tryParse('{"host":"127.0.0.1&calc.exe","port":9443}'),
        isNull,
      );
      expect(
        OnboardingQrPayload.tryParse('{"host":"192.168.1.10;id","port":9443}'),
        isNull,
      );
      expect(
        OnboardingQrPayload.tryParse('{"host":"192.168.1.10","port":9443}')?.host,
        '192.168.1.10',
      );

      expect(
        UdpDiscoveryService.parseReply(
          {
            'type': 'DISCOVER_EBS_REPLY',
            'nonce': 'abc123',
            'serverHost': '10.0.0.1&calc.exe',
            'tlsPort': 9443,
            'serverId': 'AEGIS-BLD-A',
          },
          expectedNonce: 'abc123',
        ),
        isNull,
      );
      expect(
        UdpDiscoveryService.parseReply(
          {
            'type': 'DISCOVER_EBS_REPLY',
            'nonce': 'abc123',
            'serverHost': '192.168.1.50',
            'tlsPort': 9443,
            'serverId': 'AEGIS-BLD-A',
          },
          expectedNonce: 'abc123',
        )?.serverHost,
        '192.168.1.50',
      );
    });

    test('source files no longer invoke cmd /c start and native openUrl enforces http/https', () {
      for (final rel in [
        'lib/core/services/app_update_service.dart',
        'lib/ui/screens/app_shell.dart',
        'lib/core/services/host_server_controller.dart',
        'lib/core/services/post_incident_exporter.dart',
      ]) {
        final src = File(rel).readAsStringSync();
        expect(src.contains("'/c', 'start'"), isFalse, reason: '$rel must not spawn cmd /c start');
      }

      final mainKt = File(
        'android/app/src/main/kotlin/vn/edu/hutech/aegis/aegis_app/MainActivity.kt',
      ).readAsStringSync();
      expect(mainKt, contains('equals("http", ignoreCase = true)'));
      expect(mainKt, contains('equals("https", ignoreCase = true)'));

      final appDelegate = File('ios/Runner/AppDelegate.swift').readAsStringSync();
      expect(appDelegate, contains('"http"'));
      expect(appDelegate, contains('"https"'));
    });
  });

  group('APP-01: OTA Updater fail-closed integrity, origin allowlist, Ed25519 manifest & ZIP safety', () {
    test('rejects cleartext LAN HTTP updates by default (fail closed without opt-in)', () async {
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      addTearDown(() => server.close(force: true));
      server.listen((req) async {
        req.response
          ..statusCode = HttpStatus.ok
          ..headers.contentType = ContentType.json
          ..write(jsonEncode({
            'version': '9.9.9',
            'platforms': {
              'macos': {'file': 'AEGIS-EBS-macOS.zip', 'sha256': 'a' * 64},
            },
          }));
        await req.response.close();
      });

      final svc = AppUpdateService(); // default allowInsecureLanHttp == false
      final res = await svc.checkForUpdates(
        lanServerHost: '127.0.0.1',
        lanHttpPort: server.port,
        allowGitHubFallback: false,
        platformOverride: 'macos',
      );
      expect(res.hasUpdate, isFalse);
      expect(res.source, UpdateSource.none);
    });

    test('downloadAndVerifyAsset fails closed when sha256 is missing or downloadUrl is off-origin', () async {
      final svc = AppUpdateService(allowInsecureLanHttp: true);
      final tempDir = await Directory.systemTemp.createTemp('aegis_ota_sec_');
      addTearDown(() => tempDir.delete(recursive: true));

      await expectLater(
        () => svc.downloadAndVerifyAsset(
          const UpdateAssetInfo(
            platform: 'macos',
            fileName: 'AEGIS-EBS-macOS.zip',
            downloadUrl: 'https://github.com/twotnguyen/aegis-ebs/releases/download/v9.0.0/AEGIS-EBS-macOS.zip',
            sha256: null,
          ),
          targetDir: tempDir,
        ),
        throwsA(isA<UpdateIntegrityException>()),
      );

      await expectLater(
        () => svc.downloadAndVerifyAsset(
          UpdateAssetInfo(
            platform: 'macos',
            fileName: 'AEGIS-EBS-macOS.zip',
            downloadUrl: 'https://evil.example/AEGIS-EBS-macOS.zip',
            sha256: 'a' * 64,
          ),
          targetDir: tempDir,
        ),
        throwsA(isA<UpdateIntegrityException>()),
      );
    });

    test('isAllowedDownloadUrl restricts strictly to GitHub repo or verified LAN /updates/', () {
      expect(
        AppUpdateService.isAllowedDownloadUrl(
          'https://github.com/twotnguyen/aegis-ebs/releases/download/v2.4.0/AEGIS-EBS-macOS.zip',
        ),
        isTrue,
      );
      expect(
        AppUpdateService.isAllowedDownloadUrl(
          'https://github.com/otheruser/evil/releases/download/v1.0.0/x.zip',
        ),
        isFalse,
      );
      expect(
        AppUpdateService.isAllowedDownloadUrl(
          'https://192.168.1.50:9447/updates/AEGIS-EBS-macOS.zip',
          allowedLanOrigin: 'https://192.168.1.50:9447',
        ),
        isTrue,
      );
      expect(
        AppUpdateService.isAllowedDownloadUrl(
          'http://192.168.1.50:9447/updates/AEGIS-EBS-macOS.zip',
          allowedLanOrigin: 'http://192.168.1.50:9447',
          allowInsecureLanHttp: false,
        ),
        isFalse,
      );
      expect(
        AppUpdateService.isAllowedDownloadUrl(
          'https://192.168.1.50:9447/api/other.zip',
          allowedLanOrigin: 'https://192.168.1.50:9447',
        ),
        isFalse,
      );
    });

    test('verifies Ed25519 manifest signature and rejects tampered/missing signatures', () async {
      final algo = Ed25519();
      final kp = await algo.newKeyPair();
      final pub = await kp.extractPublicKey();
      final pubB64 = base64Encode(pub.bytes);

      final platforms = <String, dynamic>{
        'macos': {
          'file': 'AEGIS-EBS-macOS.zip',
          'sha256': 'a' * 64,
        },
      };
      final canonical = AppUpdateService.buildManifestSigningPayload(
        version: '2.5.0',
        buildNumber: 5,
        platforms: platforms,
      );
      final sig = await algo.sign(utf8.encode(canonical), keyPair: kp);

      final validManifest = <String, dynamic>{
        'version': '2.5.0',
        'buildNumber': 5,
        'platforms': platforms,
        'signature': base64Encode(sig.bytes),
      };
      expect(
        await AppUpdateService.verifyManifestSignature(validManifest, publicKey: pub),
        isTrue,
      );

      // Tampering sha256 invalidates signature
      final tampered = <String, dynamic>{
        'version': '2.5.0',
        'buildNumber': 5,
        'platforms': {
          'macos': {'file': 'AEGIS-EBS-macOS.zip', 'sha256': 'b' * 64},
        },
        'signature': base64Encode(sig.bytes),
      };
      expect(
        await AppUpdateService.verifyManifestSignature(tampered, publicKey: pub),
        isFalse,
      );

      // Missing signature fails when manifestPublicKeyBase64 is configured
      final decoded = AppUpdateService.decodeEd25519PublicKey(pubB64);
      expect(decoded, isNotNull);
      expect(
        await AppUpdateService.verifyManifestSignature(
          {'version': '2.5.0', 'buildNumber': 5, 'platforms': platforms},
          publicKey: decoded!,
        ),
        isFalse,
      );
    });

    test('validateArchiveEntryPaths rejects Zip-Slip traversal, absolute paths, and aegis-ca.crt', () {
      expect(
        () => AppUpdateService.validateArchiveEntryPaths([
          'AEGIS-EBS.app/Contents/MacOS/aegis_app',
          'AEGIS-EBS.app/Contents/Info.plist',
        ]),
        returnsNormally,
      );
      for (final bad in [
        '../evil.dll',
        'foo/../../bar',
        '/etc/passwd',
        r'C:\Windows\System32\evil.dll',
        'aegis-ca.crt',
        'subdir/AEGIS-CA.CRT',
      ]) {
        expect(
          () => AppUpdateService.validateArchiveEntryPaths([bad]),
          throwsA(isA<UpdateIntegrityException>()),
          reason: 'Entry "$bad" must be rejected',
        );
      }
    });

    test('verifyExtractedDirectorySafe blocks escaping symlinks and planted aegis-ca.crt on disk', () async {
      final root = await Directory.systemTemp.createTemp('aegis_zip_safe_');
      addTearDown(() => root.delete(recursive: true));

      final safeDir = Directory('${root.path}/safe')..createSync();
      File('${safeDir.path}/app.bin').writeAsStringSync('ok');
      await AppUpdateService.verifyExtractedDirectorySafe(safeDir);

      // Planted aegis-ca.crt inside extracted archive -> rejected
      final caDir = Directory('${root.path}/with_ca')..createSync();
      File('${caDir.path}/aegis-ca.crt').writeAsStringSync('fake ca');
      await expectLater(
        () => AppUpdateService.verifyExtractedDirectorySafe(caDir),
        throwsA(isA<UpdateIntegrityException>()),
      );

      // Escaping symlink pointing outside extraction root -> rejected
      if (!Platform.isWindows) {
        final linkDir = Directory('${root.path}/with_escape_link')..createSync();
        await Link('${linkDir.path}/escape').create('/etc/hosts');
        await expectLater(
          () => AppUpdateService.verifyExtractedDirectorySafe(linkDir),
          throwsA(isA<UpdateIntegrityException>()),
        );

        // Pass 2 (#26 Item #3): Legitimate relative framework symlink under macOS /var -> /private/var temp root
        final macAppDir = Directory('${root.path}/macos_bundle')..createSync();
        final fwVerA = Directory('${macAppDir.path}/AEGIS-EBS.app/Contents/Frameworks/FlutterMacOS.framework/Versions/A')
          ..createSync(recursive: true);
        File('${fwVerA.path}/FlutterMacOS').writeAsStringSync('mach-o');
        await Link('${macAppDir.path}/AEGIS-EBS.app/Contents/Frameworks/FlutterMacOS.framework/Versions/Current')
            .create('A');
        await Link('${macAppDir.path}/AEGIS-EBS.app/Contents/Frameworks/FlutterMacOS.framework/FlutterMacOS')
            .create('Versions/Current/FlutterMacOS');
        await AppUpdateService.verifyExtractedDirectorySafe(macAppDir);

        // Pass 2 (#26 Item #3): Chained symlink escape (a -> b -> /etc/hosts) must be rejected!
        final chainDir = Directory('${root.path}/chained_escape')..createSync();
        await Link('${chainDir.path}/b').create('/etc/hosts');
        await Link('${chainDir.path}/a').create('b');
        await expectLater(
          () => AppUpdateService.verifyExtractedDirectorySafe(chainDir),
          throwsA(isA<UpdateIntegrityException>()),
        );
      }
    });

    test('Pass 2 (#26 Item #2): verifyManifestSignature accepts sigBase64 object fallback, parseLanManifest restricts releaseUrl, and _httpGetText rejects off-origin redirects', () async {
      final algo = Ed25519();
      final kp = await algo.newKeyPair();
      final pub = await kp.extractPublicKey();
      final platforms = <String, dynamic>{
        'macos': {'file': 'AEGIS-EBS-macOS.zip', 'sha256': 'a' * 64},
      };
      final canonical = AppUpdateService.buildManifestSigningPayload(
        version: '2.6.0',
        buildNumber: 6,
        platforms: platforms,
      );
      final sig = await algo.sign(utf8.encode(canonical), keyPair: kp);
      final objManifest = <String, dynamic>{
        'version': '2.6.0',
        'buildNumber': 6,
        'platforms': platforms,
        'signature': {'alg': 'Ed25519', 'sigBase64': base64Encode(sig.bytes)},
      };
      expect(
        await AppUpdateService.verifyManifestSignature(objManifest, publicKey: pub),
        isTrue,
      );

      // parseLanManifest strips untrusted off-origin releaseUrl while allowing github.com / verified LAN host
      final badRelease = AppUpdateService.parseLanManifest(
        {
          'version': '9.0.0',
          'releaseUrl': 'https://evil.example/phish',
          'platforms': platforms,
        },
        baseUrl: 'https://192.168.1.50:9447',
        platformKey: 'macos',
      );
      expect(badRelease.releasePageUrl, isNull);

      final goodRelease = AppUpdateService.parseLanManifest(
        {
          'version': '9.0.0',
          'releaseUrl': 'https://github.com/twotnguyen/aegis-ebs/releases/latest',
          'platforms': platforms,
        },
        baseUrl: 'https://192.168.1.50:9447',
        platformKey: 'macos',
      );
      expect(goodRelease.releasePageUrl, 'https://github.com/twotnguyen/aegis-ebs/releases/latest');

      // _httpGetText blocks redirect from LAN manifest endpoint to an external host
      final redirectServer = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      addTearDown(() => redirectServer.close(force: true));
      redirectServer.listen((req) async {
        req.response
          ..statusCode = HttpStatus.movedTemporarily
          ..headers.set(HttpHeaders.locationHeader, 'https://evil.example/latest.json');
        await req.response.close();
      });
      final svc = AppUpdateService(allowInsecureLanHttp: true);
      final res = await svc.checkForUpdates(
        lanServerHost: '127.0.0.1',
        lanHttpPort: redirectServer.port,
        allowGitHubFallback: false,
        platformOverride: 'macos',
      );
      expect(res.hasUpdate, isFalse);
      expect(res.source, UpdateSource.none);
    });

    test('Pass 2 (#26 Items #1, #4, #5): Gradle fails unsigned release, HostServer omits unauth /api/fleet/stats & supports HTTPS bridge URL', () {
      final gradle = File('android/app/build.gradle.kts').readAsStringSync();
      expect(gradle, contains('GradleException'));
      expect(gradle, contains('gradle.taskGraph.whenReady'));

      final hostSrc = File('lib/core/services/host_server_controller.dart').readAsStringSync();
      expect(hostSrc.contains("_httpGet('http://127.0.0.1:9445/api/fleet/stats')"), isFalse);
      expect(hostSrc, contains('caPemBytes'));
      expect(hostSrc, contains('liveBridgeHttps'));

      expect(
        HostServerController.buildWebClientUrl('192.168.1.55', useHttps: true),
        'https://192.168.1.55:9445/client',
      );
      expect(
        HostServerController.buildLoopbackBridgeUri('/api/health', useHttps: true).toString(),
        'https://127.0.0.1:9445/api/health',
      );

      final espSrc = File('lib/core/services/esp32_control_service.dart').readAsStringSync();
      expect(espSrc, contains('caPemBytes'));
      expect(espSrc, contains('https://127.0.0.1:9445'));

      final shellSrc = File('lib/ui/screens/app_shell.dart').readAsStringSync();
      expect(shellSrc, contains('HostServerController(caPemBytes: widget.caPemBytes)'));
      expect(shellSrc, contains('_hostServer.liveBridgeHttps'));
    });

    test('checkForUpdates enforces Ed25519 manifest signature end-to-end when pubkey is configured', () async {
      final algo = Ed25519();
      final kp = await algo.newKeyPair();
      final pub = await kp.extractPublicKey();
      final pubB64 = base64Encode(pub.bytes);

      final platforms = <String, dynamic>{
        'macos': {'file': 'AEGIS-EBS-macOS.zip', 'sha256': 'a' * 64},
      };
      final canonical = AppUpdateService.buildManifestSigningPayload(
        version: '9.1.0',
        buildNumber: 91,
        platforms: platforms,
      );
      final sig = await algo.sign(utf8.encode(canonical), keyPair: kp);

      var tamper = false;
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      addTearDown(() => server.close(force: true));
      server.listen((req) async {
        req.response
          ..statusCode = HttpStatus.ok
          ..headers.contentType = ContentType.json
          ..write(jsonEncode({
            'version': '9.1.0',
            'buildNumber': 91,
            'platforms': tamper
                ? {
                    'macos': {'file': 'AEGIS-EBS-macOS.zip', 'sha256': 'f' * 64},
                  }
                : platforms,
            'signature': base64Encode(sig.bytes),
          }));
        await req.response.close();
      });

      final svc = AppUpdateService(
        manifestPublicKeyBase64: pubB64,
        allowInsecureLanHttp: true,
      );
      final validRes = await svc.checkForUpdates(
        lanServerHost: '127.0.0.1',
        lanHttpPort: server.port,
        allowGitHubFallback: false,
        platformOverride: 'macos',
      );
      expect(validRes.hasUpdate, isTrue);
      expect(validRes.source, UpdateSource.lanServer);

      tamper = true;
      final tamperedRes = await svc.checkForUpdates(
        lanServerHost: '127.0.0.1',
        lanHttpPort: server.port,
        allowGitHubFallback: false,
        platformOverride: 'macos',
      );
      expect(tamperedRes.hasUpdate, isFalse);
      expect(tamperedRes.source, UpdateSource.none);
    });

    test('AppShell only feeds verifiedTlsHost (not unverified UDP resolvedHost) into OTA updater', () {
      final shellSrc = File('lib/ui/screens/app_shell.dart').readAsStringSync();
      expect(shellSrc, contains('_workstation.verifiedTlsHost'));
      expect(shellSrc, contains('AppUpdateService(caPemBytes: widget.caPemBytes)'));
    });
  });

  group('APP-04 & APP-13: No hardcoded demo passwords in release UI or service fallbacks', () {
    test('Esp32ControlService & HostServerController do not embed admin-demo-secret fallbacks', () {
      final espSrc = File('lib/core/services/esp32_control_service.dart').readAsStringSync();
      final hostSrc = File('lib/core/services/host_server_controller.dart').readAsStringSync();
      expect(espSrc.contains('admin-demo-secret'), isFalse);
      expect(hostSrc.contains('admin-demo-secret'), isFalse);
    });

    test('Esp32ControlService.runRemoteHwCommand fails closed with AUTH_REQUIRED without admin session or password', () async {
      final svc = Esp32ControlService(repoPathProvider: () => '');
      addTearDown(svc.dispose);
      final res = await svc.runRemoteHwCommand('BUZZER', deviceCode: 'DEV-A-F05-A-02');
      expect(res['ok'], isFalse);
      expect(res['code'], 'AUTH_REQUIRED');
    });

    test('CommandConsole & Onboarding gate demo presets behind kDebugMode / AEGIS_DEMO_MODE', () {
      final cmdSrc = File('lib/ui/screens/command_console_screen.dart').readAsStringSync();
      final onbSrc = File('lib/ui/screens/onboarding_screen.dart').readAsStringSync();
      expect(cmdSrc, contains('kDebugMode'));
      expect(cmdSrc, contains('AEGIS_DEMO_MODE'));
      expect(onbSrc, contains('kDebugMode'));
      expect(onbSrc, contains('AEGIS_DEMO_MODE'));
    });
  });

  group('APP-05, APP-06, APP-08: Android hardening & atomic 0600 credential storage', () {
    test('AppSettingsStore writes credentials atomically with 0600 perms and never leaks to SharedPreferences', () async {
      SharedPreferences.setMockInitialValues({});
      final prefs = await SharedPreferences.getInstance();
      final dir = await Directory.systemTemp.createTemp('aegis_creds_sec_');
      addTearDown(() => dir.delete(recursive: true));
      final credFile = File('${dir.path}/secrets/device_profiles.json');

      final store = AppSettingsStore.forTestingFile(prefs, credFile);
      await store.saveDeviceProfiles(const [
        DeviceProfile(deviceCode: 'DEV-A-F01-A-01', secret: 'top-secret-xyz', label: 'Lobby'),
      ]);

      expect(await credFile.exists(), isTrue);
      expect(prefs.getString('aegis_device_profiles_v1'), isNull);
      if (Platform.isMacOS || Platform.isLinux) {
        final mode = (await credFile.stat()).mode & 0x1FF;
        expect(mode, 0x180, reason: 'Credential file must be chmod 0600 (octal 600 = 0x180)');
      }
      final loaded = await store.loadDeviceProfiles();
      expect(loaded.single.secret, 'top-secret-xyz');
    });

    test('AndroidManifest disables allowBackup and static showWhenLocked; FileProvider restricts to aegis_updates/', () {
      final manifest = File('android/app/src/main/AndroidManifest.xml').readAsStringSync();
      expect(manifest, contains('android:allowBackup="false"'));
      expect(manifest.contains('android:showWhenLocked="true"'), isFalse);
      expect(manifest.contains('android:turnScreenOn="true"'), isFalse);

      final filePaths = File('android/app/src/main/res/xml/file_paths.xml').readAsStringSync();
      expect(filePaths, contains('path="aegis_updates/"'));
      expect(filePaths.contains('files-path'), isFalse);
      expect(filePaths.contains('path="."'), isFalse);

      final mainKt = File(
        'android/app/src/main/kotlin/vn/edu/hutech/aegis/aegis_app/MainActivity.kt',
      ).readAsStringSync();
      expect(mainKt, contains('canonicalFile'));
      expect(mainKt, contains('activeUrgentAlertId'));
      expect(mainKt.contains('requestDismissKeyguard'), isFalse);
    });

    test('Android build.gradle.kts does not unconditionally sign release with debug key', () {
      final gradle = File('android/app/build.gradle.kts').readAsStringSync();
      expect(gradle, contains('AEGIS_ANDROID_KEYSTORE_PATH'));
      expect(gradle, contains('AEGIS_ALLOW_DEBUG_RELEASE_SIGNING'));
    });
  });

  group('APP-09: External CA override requires explicit opt-in path', () {
    test('loads bundled CA by default and only loads external CA when explicit env path is provided', () async {
      final bundled = Uint8List.fromList(utf8.encode('-----BEGIN CERTIFICATE-----\nBUNDLED\n-----END CERTIFICATE-----'));
      final resDefault = await loadPinnedCaPemBytes(
        externalCaPath: null,
        loadBundled: () async => bundled,
      );
      expect(utf8.decode(resDefault), contains('BUNDLED'));

      final dir = await Directory.systemTemp.createTemp('aegis_ca_sec_');
      addTearDown(() => dir.delete(recursive: true));
      final extFile = File('${dir.path}/custom-ca.crt');
      await extFile.writeAsString('-----BEGIN CERTIFICATE-----\nCUSTOM\n-----END CERTIFICATE-----');

      final resCustom = await loadPinnedCaPemBytes(
        externalCaPath: extFile.path,
        loadBundled: () async => bundled,
      );
      expect(utf8.decode(resCustom), contains('CUSTOM'));

      // Invalid non-PEM external file falls back to bundled CA safely
      final badFile = File('${dir.path}/bad.crt');
      await badFile.writeAsString('not a certificate');
      final resBad = await loadPinnedCaPemBytes(
        externalCaPath: badFile.path,
        loadBundled: () async => bundled,
      );
      expect(utf8.decode(resBad), contains('BUNDLED'));
    });
  });

  group('APP-10: HostServerController avoids bash -lc string interpolation of repoPath', () {
    test('headless SQLite server uses direct mvn executable without shell interpolation', () {
      final exe = HostServerController.startServerExecutable(
        startDashboard: false,
        mode: ServerRunMode.sqliteEdge,
        isWindows: false,
      );
      final args = HostServerController.buildStartServerArgs(
        repoPath: '/tmp/evil\$(id)`whoami`"repo',
        startDashboard: false,
        lanStatus: false,
        wsTls: true,
        requireMtls: false,
        isWindows: false,
      );

      expect(exe, 'mvn');
      expect(args, isNot(contains('-lc')));
      expect(args.join(' '), isNot(contains('cd ')));
      expect(args.join(' '), isNot(contains('whoami')));
      expect(args, contains('exec:java'));
      expect(args.last, contains('--ws-tls'));
      expect(args.last, isNot(contains('--lan-status')));
    });
  });

  group('APP-12: CSV formula injection neutralization in PostIncidentExporter & AuditLogTab', () {
    test('escapeCsvCell neutralizes =, +, -, @, tab, CR on strings while preserving numeric values', () {
      expect(PostIncidentExporter.escapeCsvCell("=CMD|' /C calc'!A0"), "'=CMD|' /C calc'!A0");
      expect(PostIncidentExporter.escapeCsvCell('+1+1'), "'+1+1");
      expect(PostIncidentExporter.escapeCsvCell('-2+3'), "'-2+3");
      expect(PostIncidentExporter.escapeCsvCell('@SUM(1,2)'), '"\'@SUM(1,2)"');
      expect(PostIncidentExporter.escapeCsvCell('\t=1+1'), "'\t=1+1");
      expect(PostIncidentExporter.escapeCsvCell('\r=1+1'), '"\'\r=1+1"');
      expect(PostIncidentExporter.escapeCsvCell(-47), '-47');
      expect(PostIncidentExporter.escapeCsvCell('Normal text'), 'Normal text');
    });

    test('AuditLogTab CSV export delegates to PostIncidentExporter.escapeCsvCell', () {
      final src = File('lib/ui/widgets/audit_log_tab.dart').readAsStringSync();
      expect(src, contains('PostIncidentExporter.escapeCsvCell'));
    });
  });
}
