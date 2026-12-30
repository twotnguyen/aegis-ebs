import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:aegis_app/core/models/server_profile.dart';
import 'package:aegis_app/core/protocol/ebsp_envelope.dart';
import 'package:aegis_app/core/protocol/ebsp_tls_client.dart';
import 'package:aegis_app/core/services/esp32_control_service.dart';
import 'package:aegis_app/core/services/host_server_controller.dart';
import 'package:aegis_app/core/services/operator_engine.dart';
import 'package:aegis_app/core/storage/app_settings_store.dart';
import 'package:aegis_app/ui/screens/command_console_screen.dart';
import 'package:aegis_app/ui/screens/host_server_screen.dart';
import 'package:aegis_app/ui/theme/aegis_theme.dart';
import 'package:aegis_app/ui/widgets/admin_ops_dialogs.dart';

void main() {
  group('Theme system (Clean Light default + Refined Dark) & persistence', () {
    test('buildAegisTheme defaults to Clean Light with exact palette tokens', () {
      final light = buildAegisTheme();
      final p = light.extension<AegisPalette>();

      expect(light.brightness, Brightness.light);
      expect(p, isNotNull);
      expect(p!.isDark, isFalse);
      expect(p.bg, const Color(0xFFF6F8FB));
      expect(p.surface, const Color(0xFFFFFFFF));
      expect(p.surfaceHigh, const Color(0xFFEEF2F7));
      expect(p.border, const Color(0xFFE2E8F0));
      expect(p.borderStrong, const Color(0xFFCBD5E1));
      expect(p.text, const Color(0xFF0F172A));
      expect(p.textSecondary, const Color(0xFF475569));
      expect(p.muted, const Color(0xFF64748B));
      expect(p.brand, const Color(0xFF0284C7));
      expect(light.chipTheme.checkmarkColor, const Color(0xFF0284C7));
      expect(light.scaffoldBackgroundColor, const Color(0xFFF6F8FB));
      expect(AppSettingsStore.defaultActiveServerId(isMobile: true), 'auto-lan');
      expect(AppSettingsStore.defaultActiveServerId(isMobile: false), 'localhost');
    });

    test('buildAegisDarkTheme uses exact low-glare Dark palette & semantic accents', () {
      final dark = buildAegisDarkTheme();
      final p = dark.extension<AegisPalette>();

      expect(dark.brightness, Brightness.dark);
      expect(p, isNotNull);
      expect(p!.isDark, isTrue);
      expect(p.bg, const Color(0xFF0B1120));
      expect(p.surface, const Color(0xFF111827));
      expect(p.surfaceHigh, const Color(0xFF182235));
      expect(p.border, const Color(0xFF1F2D45));
      expect(p.borderStrong, const Color(0xFF2F4263));
      expect(p.text, const Color(0xFFF8FAFC));
      expect(p.textSecondary, const Color(0xFFCBD5E1));
      expect(p.muted, const Color(0xFF94A3B8));
      expect(p.brand, const Color(0xFF38BDF8));

      // Semantic accents reserved strictly for real alerts & live status
      expect(AegisColors.critical, const Color(0xFFDC2626));
      expect(AegisColors.emergency, const Color(0xFFEA580C));
      expect(AegisColors.warning, const Color(0xFFD97706));
      expect(AegisColors.info, const Color(0xFF0284C7));
      expect(AegisColors.ok, const Color(0xFF059669));
    });

    test('AppSettingsStore defaults ThemeMode to light and persists dark/light toggle', () async {
      SharedPreferences.setMockInitialValues({});
      final store = await AppSettingsStore.open();

      expect(store.loadThemeMode(), ThemeMode.light);

      await store.saveThemeMode(ThemeMode.dark);
      expect(store.loadThemeMode(), ThemeMode.dark);

      await store.saveThemeMode(ThemeMode.light);
      expect(store.loadThemeMode(), ThemeMode.light);
    });
  });

  group('HostServerController LAN defaults & Web Client URL helper', () {
    test('keeps lanStatus true by default and formats webClientUrl cleanly', () {
      final ctrl = HostServerController();
      addTearDown(ctrl.dispose);

      expect(ctrl.lanStatus, isTrue);
      expect(ctrl.webClientUrl, 'http://127.0.0.1:9445/client');
      expect(
        HostServerController.buildWebClientUrl('192.168.1.55'),
        'http://192.168.1.55:9445/client',
      );
      expect(
        HostServerController.buildWebClientUrl('  '),
        'http://127.0.0.1:9445/client',
      );
    });

    test('passes --lan-status when lanStatus is true and --loopback-only when false', () {
      final lanArgs = HostServerController.buildStartServerArgs(
        repoPath: '/repo/aegis-ebs',
        startDashboard: true,
        lanStatus: true,
        wsTls: false,
        requireMtls: false,
      );
      expect(lanArgs, ['/repo/aegis-ebs/run', '--lan-status']);

      final loopbackArgs = HostServerController.buildStartServerArgs(
        repoPath: '/repo/aegis-ebs',
        startDashboard: true,
        lanStatus: false,
        wsTls: true,
        requireMtls: true,
      );
      expect(loopbackArgs, ['/repo/aegis-ebs/run', '--loopback-only', '--ws-tls', '--require-mtls']);

      final headlessLoopbackArgs = HostServerController.buildStartServerArgs(
        repoPath: '/repo/aegis-ebs',
        startDashboard: false,
        lanStatus: false,
        wsTls: false,
        requireMtls: false,
      );
      expect(
        HostServerController.startServerExecutable(startDashboard: false, isWindows: false),
        'mvn',
      );
      expect(headlessLoopbackArgs, isNot(contains('-lc')));
      expect(headlessLoopbackArgs.join(' '), isNot(contains('--lan-status')));
    });

    test('buildWipeArgs builds exact ./run demo wipe args for FACTORY and HISTORY_ONLY', () {
      expect(
        HostServerController.buildWipeArgs(repoPath: '/repo/aegis-ebs'),
        ['/repo/aegis-ebs/run', 'demo', 'wipe'],
      );
      expect(
        HostServerController.buildWipeArgs(repoPath: '/repo/aegis-ebs', historyOnly: true),
        ['/repo/aegis-ebs/run', 'demo', 'wipe', '--history-only'],
      );
    });

    test('builds cross-platform server args for PostgreSQL, HA Primary/Standby & Windows run.cmd', () {
      expect(
        HostServerController.buildStartServerArgs(
          repoPath: '/repo/aegis-ebs',
          startDashboard: true,
          lanStatus: true,
          wsTls: false,
          requireMtls: false,
          mode: ServerRunMode.postgres,
          forceBuild: true,
        ),
        ['/repo/aegis-ebs/run', 'postgres', '--lan-status', '--build'],
      );
      expect(
        HostServerController.buildStartServerArgs(
          repoPath: '/repo/aegis-ebs',
          startDashboard: true,
          lanStatus: true,
          wsTls: true,
          requireMtls: false,
          mode: ServerRunMode.haPrimary,
        ),
        ['/repo/aegis-ebs/run', 'ha-primary', '--lan-status', '--ws-tls'],
      );
      expect(
        HostServerController.buildStartServerArgs(
          repoPath: '/repo/aegis-ebs',
          startDashboard: true,
          lanStatus: true,
          wsTls: false,
          requireMtls: true,
          mode: ServerRunMode.haStandby,
          haPrimaryHost: '192.168.1.45:9448',
        ),
        ['/repo/aegis-ebs/run', 'ha-standby', '192.168.1.45:9448', '--lan-status', '--require-mtls'],
      );
      expect(
        HostServerController.buildStartServerArgs(
          repoPath: r'C:\aegis-ebs',
          startDashboard: true,
          lanStatus: true,
          wsTls: false,
          requireMtls: false,
          isWindows: true,
        ),
        ['/c', r'C:\aegis-ebs/run.cmd', '--lan-status'],
      );
    });

    test('Esp32ControlService parses ADB devices, ESP32 [status] JSON & serial command mapping', () {
      expect(Esp32ControlService.serialCommandForComponent('REBOOT'), 'reboot');
      expect(Esp32ControlService.serialCommandForComponent('CLEAR_INBOX'), 'clear-inbox');
      expect(Esp32ControlService.serialCommandForComponent('ALL'), 'test all');
      expect(Esp32ControlService.serialCommandForComponent('CAL'), 'test cal');
      expect(OperatorEngine.hwTestComponents, containsAll(['CLEAR_INBOX', 'REBOOT']));

      final adb = Esp32ControlService.parseAdbDevicesOutput(
        'List of devices attached\n'
        'gin7eyif4lkram9p       device usb:1-2 product:klein model:2404ARN45A device:klein\n'
        'emulator-5554          offline\n',
      );
      expect(adb.length, 2);
      expect(adb.first.serial, 'gin7eyif4lkram9p');
      expect(adb.first.model, '2404ARN45A');
      expect(adb.first.isReady, isTrue);
      expect(adb[1].isReady, isFalse);

      final parsed = Esp32ControlService.parseEsp32StatusLines([
        '[net] ONLINE',
        '[status] {"deviceCode":"DEV-A-F05-A-02","wifiConnected":true,"ip":"192.168.1.52","rssiDbm":-49,"uptimeSec":42}',
      ]);
      expect(parsed, isNotNull);
      expect(parsed!['deviceCode'], 'DEV-A-F05-A-02');
      expect(parsed['rssiDbm'], -49);
    });
  });

  group('OperatorEngine EBSP/2.0 Admin Account Lifecycle contract', () {
    test('formats exact EBSP/2.0 payloads and omits blank optional passwords/secrets', () {
      final createAuto = OperatorEngine.buildCreateUserPayload(
        username: ' floor5.mgr ',
        role: 'floor_manager',
        buildingId: 'AEGIS-BLD-A',
        password: '   ',
        autoGrant: true,
        floorNumber: 5,
      );
      expect(createAuto, {
        'username': 'floor5.mgr',
        'role': 'FLOOR_MANAGER',
        'autoGrant': true,
        'buildingId': 'AEGIS-BLD-A',
        'floorNumber': 5,
      });
      expect(createAuto.containsKey('password'), isFalse);

      final createCustom = OperatorEngine.buildCreateUserPayload(
        username: 'secops2',
        role: 'SECURITY_OPERATOR',
        buildingId: 'AEGIS-BLD-A',
        password: 'StrongPassword123',
        autoGrant: true,
      );
      expect(createCustom['password'], 'StrongPassword123');
      expect(createCustom.containsKey('floorNumber'), isFalse);

      final updateRole = OperatorEngine.buildUpdateUserRolePayload(
        username: 'floor5.mgr',
        role: 'SECURITY_OPERATOR',
        buildingId: 'AEGIS-BLD-A',
        autoGrant: true,
      );
      expect(updateRole, {
        'username': 'floor5.mgr',
        'role': 'SECURITY_OPERATOR',
        'autoGrant': true,
        'buildingId': 'AEGIS-BLD-A',
      });

      final resetAuto = OperatorEngine.buildResetUserPasswordPayload(
        username: 'floor5.mgr',
        password: '',
      );
      expect(resetAuto, {'username': 'floor5.mgr'});
      expect(resetAuto.containsKey('password'), isFalse);

      final resetCustom = OperatorEngine.buildResetUserPasswordPayload(
        username: 'floor5.mgr',
        password: 'NewPassword99',
      );
      expect(resetCustom, {'username': 'floor5.mgr', 'password': 'NewPassword99'});

      final enrollAuto = OperatorEngine.buildEnrollDevicePayload(
        deviceCode: 'DEV-A-F05-B-77',
        buildingId: 'AEGIS-BLD-A',
        floorNumber: 5,
        zoneCode: 'F05-B',
      );
      expect(enrollAuto.containsKey('secret'), isFalse);

      final enrollCustom = OperatorEngine.buildEnrollDevicePayload(
        deviceCode: 'DEV-A-F05-B-77',
        buildingId: 'AEGIS-BLD-A',
        floorNumber: 5,
        zoneCode: 'F05-B',
        secret: 'MyDeviceSecret99',
      );
      expect(enrollCustom['secret'], 'MyDeviceSecret99');

      final rotateAuto = OperatorEngine.buildRotateDeviceSecretPayload(
        deviceCode: 'DEV-A-F05-B-77',
      );
      expect(rotateAuto, {'deviceCode': 'DEV-A-F05-B-77'});

      final rotateCustom = OperatorEngine.buildRotateDeviceSecretPayload(
        deviceCode: 'DEV-A-F05-B-77',
        secret: 'RotatedSecret123',
      );
      expect(rotateCustom, {'deviceCode': 'DEV-A-F05-B-77', 'secret': 'RotatedSecret123'});
    });

    test('parses one-time credentials & builds encoded Web Client Magic Link', () {
      expect(
        OperatorEngine.extractOneTimeCredential({'ok': true, 'oneTimePassword': 'otp-abc-123'}),
        'otp-abc-123',
      );
      expect(
        OperatorEngine.extractOneTimeCredential({'ok': true, 'oneTimeSecret': 'sec-xyz-789'}),
        'sec-xyz-789',
      );
      expect(OperatorEngine.extractOneTimeCredential({'ok': true, 'generated': false}), isNull);

      final link = OperatorEngine.buildWebClientMagicLink(
        host: '192.168.1.50',
        deviceCode: 'DEV-A-F05-B-99',
        secret: 'a+b/c=123',
      );
      expect(link, 'http://192.168.1.50:9445/client#device=DEV-A-F05-B-99&secret=a%2Bb%2Fc%3D123');
    });

    test('sends all 5 EBSP/2.0 admin commands and never leaks secrets into lastLog', () async {
      final sentFrames = <(String, Map<String, dynamic>)>[];
      final engine = OperatorEngine(caPemBytes: Uint8List(0));
      addTearDown(engine.dispose);

      EbspEnvelope reply(Map<String, dynamic> payload) => EbspEnvelope(
            version: 2,
            type: 'COMMAND_RESULT',
            messageId: 'reply-1',
            sentAt: '2026-12-28T10:00:00Z',
            payload: payload,
          );

      engine.attachTestSession(
        username: 'admin',
        role: 'SYSTEM_ADMIN',
        host: '192.168.1.50',
        onRequest: (type, payload) async {
          sentFrames.add((type, Map<String, dynamic>.from(payload)));
          switch (type) {
            case 'ADMIN_USER_CREATE':
              return reply({
                'ok': true,
                'user': {'userId': 'u-9', 'username': payload['username'], 'role': payload['role'], 'enabled': true},
                'generated': true,
                'oneTimePassword': 'SECRET-GEN-PASSWORD-24CH',
                'grant': {'grantId': 'g-9'},
              });
            case 'ADMIN_USER_UPDATE_ROLE':
              return reply({
                'ok': true,
                'user': {'userId': 'u-9', 'username': payload['username'], 'role': payload['role'], 'enabled': true},
                'oldRole': 'FLOOR_MANAGER',
                'clearedGrants': 1,
              });
            case 'ADMIN_USER_RESET_PASSWORD':
              return reply({
                'ok': true,
                'userId': 'u-9',
                'username': payload['username'],
                'generated': false,
              });
            case 'ADMIN_DEVICE_ENROLL':
              return reply({
                'ok': true,
                'device': {'deviceId': 'd-99', 'deviceCode': payload['deviceCode']},
                'generated': !payload.containsKey('secret'),
                if (!payload.containsKey('secret')) 'oneTimeSecret': 'SECRET-GEN-DEV-24CH',
              });
            case 'ADMIN_DEVICE_ROTATE_SECRET':
              return reply({
                'ok': true,
                'deviceId': 'd-99',
                'deviceCode': payload['deviceCode'],
                'generated': true,
                'oneTimeSecret': 'ROTATED-GEN-DEV-24CH',
              });
            default:
              return reply({'ok': true, 'users': const [], 'grants': const [], 'devices': const []});
          }
        },
      );

      final createRes = await engine.createUser(
        username: 'floor5.new',
        role: 'FLOOR_MANAGER',
        autoGrant: true,
        floorNumber: 5,
      );
      expect(createRes['ok'], isTrue);
      expect(createRes['oneTimePassword'], 'SECRET-GEN-PASSWORD-24CH');
      expect(engine.lastLog, isNot(contains('SECRET-GEN-PASSWORD-24CH')));

      final roleRes = await engine.updateUserRole(
        username: 'floor5.new',
        role: 'SECURITY_OPERATOR',
        autoGrant: true,
      );
      expect(roleRes['ok'], isTrue);
      expect(roleRes['clearedGrants'], 1);

      final resetRes = await engine.resetUserPassword(
        username: 'floor5.new',
        password: 'SuperSecretCustomPassword',
      );
      expect(resetRes['ok'], isTrue);
      expect(engine.lastLog, isNot(contains('SuperSecretCustomPassword')));

      final enrollRes = await engine.enrollDevice(
        deviceCode: 'DEV-A-F05-B-88',
        floorNumber: 5,
        zoneCode: 'F05-B',
        secret: 'CustomDevSecret88',
      );
      expect(enrollRes['ok'], isTrue);
      expect(engine.lastLog, isNot(contains('CustomDevSecret88')));

      final rotateRes = await engine.rotateDeviceSecret(deviceCode: 'DEV-A-F05-B-88');
      expect(rotateRes['ok'], isTrue);
      expect(rotateRes['oneTimeSecret'], 'ROTATED-GEN-DEV-24CH');
      expect(engine.lastLog, isNot(contains('ROTATED-GEN-DEV-24CH')));

      final cmdTypes = sentFrames.map((e) => e.$1).toList();
      expect(
        cmdTypes,
        containsAllInOrder([
          'ADMIN_USER_CREATE',
          'ADMIN_USER_UPDATE_ROLE',
          'ADMIN_USER_RESET_PASSWORD',
          'ADMIN_DEVICE_ENROLL',
          'ADMIN_DEVICE_ROTATE_SECRET',
        ]),
      );

      final enrollFrame = sentFrames.firstWhere((e) => e.$1 == 'ADMIN_DEVICE_ENROLL');
      expect(enrollFrame.$2['secret'], 'CustomDevSecret88');

      final rotateFrame = sentFrames.firstWhere((e) => e.$1 == 'ADMIN_DEVICE_ROTATE_SECRET');
      expect(rotateFrame.$2.containsKey('secret'), isFalse);
    });

    test('resetDatabase sends ADMIN_DB_RESET, clears stale alerts, and returns structured result', () async {
      final sent = <(String, Map<String, dynamic>)>[];
      final engine = OperatorEngine(caPemBytes: Uint8List(0));
      addTearDown(engine.dispose);

      engine.attachTestSession(
        username: 'admin',
        role: 'SYSTEM_ADMIN',
        activeAlerts: const [
          ActiveAlertSummary(
            alertId: 'al-stale',
            severity: 'CRITICAL',
            floor: 5,
            zone: 'F05-B',
            message: 'Stale',
            ts: '2026-12-28T09:00:00Z',
          ),
        ],
        onRequest: (type, payload) async {
          sent.add((type, Map<String, dynamic>.from(payload)));
          if (type == 'ADMIN_DB_RESET') {
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 'r-reset',
              sentAt: '2026-12-29T11:00:00Z',
              payload: {
                'ok': true,
                'mode': payload['mode'],
                'auditId': 'aud-1',
                'auditHeadHash': 'abcdef1234567890abcdef1234567890',
                'usersCount': 4,
                'devicesCount': 40,
                'activeAlerts': 0,
                'message': 'Database reset complete',
              },
            );
          }
          return EbspEnvelope(
            version: 2,
            type: type == 'STATUS_SUBSCRIBE' ? 'STATUS_SNAPSHOT' : 'COMMAND_RESULT',
            messageId: 'r-ok',
            sentAt: '2026-12-29T11:00:01Z',
            payload: const {
              'ok': true,
              'activeAlerts': [],
              'sosReports': [],
              'facilityReports': [],
              'users': [],
              'grants': [],
              'devices': [],
              'audit': [],
            },
          );
        },
      );

      final res = await engine.resetDatabase(mode: 'history_only', confirm: 'RESET');
      expect(res['ok'], isTrue);
      expect(res['mode'], 'HISTORY_ONLY');
      expect(res['auditHeadHash'], 'abcdef1234567890abcdef1234567890');
      expect(res['usersCount'], 4);
      expect(res['devicesCount'], 40);
      expect(engine.activeAlerts, isEmpty);

      final resetFrame = sent.firstWhere((e) => e.$1 == 'ADMIN_DB_RESET');
      expect(resetFrame.$2, {'mode': 'HISTORY_ONLY', 'confirm': 'RESET'});
    });

    test('runDeviceHwTest sends DEVICE_HW_TEST and handles PASS, OFFLINE, and TIMEOUT cleanly', () async {
      final sent = <(String, Map<String, dynamic>)>[];
      final engine = OperatorEngine(caPemBytes: Uint8List(0));
      addTearDown(engine.dispose);

      engine.attachTestSession(
        username: 'admin',
        role: 'SYSTEM_ADMIN',
        onRequest: (type, payload) async {
          sent.add((type, Map<String, dynamic>.from(payload)));
          final comp = payload['component'];
          if (comp == 'ALL') {
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 'hw-1',
              sentAt: '2026-12-29T11:01:00Z',
              payload: const {
                'ok': true,
                'passed': true,
                'component': 'ALL',
                'summary': 'All 7 self-test items passed',
                'durationMs': 3120,
                'details': {
                  'ky026Do': 1,
                  'ky026AoMv': 3120,
                  'mq2AoMv': 420,
                  'mq2BaselineMv': 410,
                  'mq2DeltaMv': 10,
                  'flashOk': true,
                  'flashUsedBytes': 16384,
                  'flashTotalBytes': 1310720,
                  'rssiDbm': -54,
                  'freeHeap': 245760,
                  'items': [
                    {'component': 'LED_ALL', 'passed': true, 'summary': 'R/Y/G OK'},
                    {'component': 'SENSORS', 'passed': true, 'summary': 'KY-026 + MQ-2 OK'},
                  ],
                },
              },
            );
          }
          if (comp == 'BUZZER') {
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 'hw-2',
              sentAt: '2026-12-29T11:01:05Z',
              payload: const {
                'ok': false,
                'passed': false,
                'code': 'DEVICE_OFFLINE',
                'message': 'device is not online',
              },
            );
          }
          throw const EbspTlsException('Quá thời gian phản hồi lệnh DEVICE_HW_TEST', code: 'REQUEST_TIMEOUT');
        },
      );

      final passRes = await engine.runDeviceHwTest(
        deviceCode: 'DEV-A-F05-A-02',
        component: 'all',
      );
      expect(passRes['ok'], isTrue);
      expect(passRes['passed'], isTrue);
      expect(passRes['component'], 'ALL');
      expect(passRes['durationMs'], 3120);
      expect((passRes['details'] as Map)['rssiDbm'], -54);
      expect(sent.first.$1, 'DEVICE_HW_TEST');
      expect(sent.first.$2, {
        'deviceCode': 'DEV-A-F05-A-02',
        'component': 'ALL',
        'durationMs': 1500,
      });

      final offRes = await engine.runDeviceHwTest(
        deviceCode: 'DEV-A-F05-A-02',
        component: 'BUZZER',
      );
      expect(offRes['ok'], isFalse);
      expect(offRes['code'], 'DEVICE_OFFLINE');

      final timeoutRes = await engine.runDeviceHwTest(
        deviceCode: 'DEV-A-F05-A-02',
        component: 'SENSORS',
      );
      expect(timeoutRes['ok'], isFalse);
      expect(timeoutRes['code'], 'TIMEOUT');
    });
  });

  group('Phase 2 Modal Widgets (ResetDatabaseDialog & DeviceHwTestDialog) Light & Dark', () {
    testWidgets('ResetDatabaseDialog enforces exact RESET confirmation in Light & Dark at 390px and 1280px',
        (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);

      for (final size in const [Size(390, 844), Size(1280, 860)]) {
        tester.view.physicalSize = size;
        tester.view.devicePixelRatio = 1.0;

        for (final theme in [buildAegisLightTheme(), buildAegisDarkTheme()]) {
          ResetDatabaseSelection? result;
          await tester.pumpWidget(MaterialApp(
            theme: theme,
            home: Builder(
              builder: (ctx) => Scaffold(
                body: Center(
                  child: ElevatedButton(
                    onPressed: () async {
                      result = await showDialog<ResetDatabaseSelection>(
                        context: ctx,
                        builder: (_) => const ResetDatabaseDialog(),
                      );
                    },
                    child: const Text('Open Reset'),
                  ),
                ),
              ),
            ),
          ));

          await tester.tap(find.text('Open Reset'));
          await tester.pumpAndSettle();
          expect(tester.takeException(), isNull, reason: 'ResetDialog open $size ${theme.brightness}');

          // Confirm button disabled before exact RESET
          await tester.enterText(find.byType(TextField), 'reset');
          await tester.pump();
          await tester.tap(find.text('Xác nhận xóa sạch DB'));
          await tester.pump();
          expect(result, isNull);

          // Select HISTORY_ONLY and enter exact RESET
          await tester.tap(find.text('Chỉ xóa lịch sử, giữ User & Device'));
          await tester.pump();
          await tester.enterText(find.byType(TextField), 'RESET');
          await tester.pump();
          await tester.tap(find.text('Xác nhận xóa sạch DB'));
          await tester.pumpAndSettle();

          expect(result, isNotNull);
          expect(result!.mode, 'HISTORY_ONLY');
          expect(result!.confirm, 'RESET');
          expect(tester.takeException(), isNull);
        }
      }
    });

    testWidgets('DeviceHwTestDialog renders Auto-Test All, components, checklist & telemetry in Light & Dark',
        (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);

      for (final size in const [Size(390, 844), Size(1280, 860)]) {
        tester.view.physicalSize = size;
        tester.view.devicePixelRatio = 1.0;

        for (final theme in [buildAegisLightTheme(), buildAegisDarkTheme()]) {
          final requested = <String>[];
          await tester.pumpWidget(MaterialApp(
            theme: theme,
            home: Scaffold(
              body: DeviceHwTestDialog(
                deviceCode: 'DEV-A-F05-A-02',
                locationLabel: 'Tầng 5 · F05-A',
                onRunTest: (component) async {
                  requested.add(component);
                  return const {
                    'ok': true,
                    'passed': true,
                    'component': 'ALL',
                    'summary': 'All hardware checks passed',
                    'durationMs': 2850,
                    'details': {
                      'ky026Do': 1,
                      'ky026AoMv': 3080,
                      'mq2AoMv': 415,
                      'mq2BaselineMv': 400,
                      'mq2DeltaMv': 15,
                      'flashUsedBytes': 24576,
                      'flashTotalBytes': 1310720,
                      'rssiDbm': -58,
                      'freeHeap': 240000,
                      'items': [
                        {'component': 'LED_ALL', 'passed': true, 'summary': '3 LED OK'},
                        {'component': 'BUZZER', 'passed': true, 'summary': '3 beeps OK'},
                      ],
                    },
                  };
                },
              ),
            ),
          ));
          expect(tester.takeException(), isNull, reason: 'HwTestDialog idle $size ${theme.brightness}');
          expect(find.text('Chạy Auto-Test tất cả'), findsOneWidget);
          expect(find.text('LED Đỏ (GPIO 4)'), findsOneWidget);
          expect(find.text('Cảm biến Lửa/Gas'), findsOneWidget);
          expect(find.text('Flash & Wi-Fi'), findsOneWidget);

          await tester.tap(find.text('Chạy Auto-Test tất cả'));
          await tester.pumpAndSettle();

          expect(requested, ['ALL']);
          expect(find.text('PASS'), findsOneWidget);
          expect(find.text('All hardware checks passed'), findsOneWidget);
          expect(find.textContaining('KY-026: DO=1 · AO=3080 mV'), findsOneWidget);
          expect(find.textContaining('Wi-Fi: -58 dBm'), findsOneWidget);
          expect(find.textContaining('LED_ALL: 3 LED OK'), findsOneWidget);
          expect(tester.takeException(), isNull, reason: 'HwTestDialog result $size ${theme.brightness}');
        }
      }
    });

    testWidgets('CommandConsole Admin tab & HostServerScreen wire DB Reset and Test mạch cleanly',
        (tester) async {
      tester.view.physicalSize = const Size(1280, 860);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);

      final sent = <String>[];
      final op = OperatorEngine(caPemBytes: Uint8List(0));
      addTearDown(op.dispose);

      op.attachTestSession(
        username: 'admin',
        role: 'SYSTEM_ADMIN',
        devices: const [
          {
            'deviceId': 'd-on',
            'deviceCode': 'DEV-A-F05-A-02',
            'floorNumber': 5,
            'zoneCode': 'F05-A',
            'zoneLabel': 'Hành lang T5',
            'enabled': true,
            'online': true,
          },
          {
            'deviceId': 'd-off',
            'deviceCode': 'DEV-A-F05-B-01',
            'floorNumber': 5,
            'zoneCode': 'F05-B',
            'zoneLabel': 'Kinh doanh 5B',
            'enabled': true,
            'online': false,
          },
        ],
        onRequest: (type, payload) async {
          sent.add(type);
          if (type == 'ADMIN_DB_RESET') {
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 'r1',
              sentAt: '2026-12-29T11:10:00Z',
              payload: const {
                'ok': true,
                'mode': 'FACTORY',
                'auditHeadHash': 'deadbeef12345678',
                'usersCount': 4,
                'devicesCount': 40,
              },
            );
          }
          if (type == 'DEVICE_HW_TEST') {
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 'r2',
              sentAt: '2026-12-29T11:10:02Z',
              payload: const {
                'ok': true,
                'passed': true,
                'component': 'LED_RED',
                'summary': 'GPIO 4 OK',
                'durationMs': 1200,
              },
            );
          }
          return EbspEnvelope(
            version: 2,
            type: type == 'STATUS_SUBSCRIBE' ? 'STATUS_SNAPSHOT' : 'COMMAND_RESULT',
            messageId: 'r3',
            sentAt: '2026-12-29T11:10:03Z',
            payload: const {
              'ok': true,
              'activeAlerts': [],
              'sosReports': [],
              'facilityReports': [],
              'users': [],
              'grants': [],
              'devices': [],
              'audit': [],
            },
          );
        },
      );

      await tester.pumpWidget(MaterialApp(
        theme: buildAegisLightTheme(),
        home: Scaffold(
          body: CommandConsoleScreen(
            engine: op,
            activeServer: ServerProfile.defaultPresets()[1],
            lastUsername: 'admin',
            onSaveUsername: (_) async {},
            onOpenServerSwitcher: () {},
          ),
        ),
      ));

      await tester.tap(find.text('Quản trị'));
      await tester.pumpAndSettle();

      // Online device Test mạch button opens dialog and sends DEVICE_HW_TEST
      await tester.tap(find.text('Test mạch').first);
      await tester.pumpAndSettle();
      await tester.tap(find.text('LED Đỏ (GPIO 4)'));
      await tester.pumpAndSettle();
      expect(sent, contains('DEVICE_HW_TEST'));
      expect(find.text('GPIO 4 OK'), findsOneWidget);
      await tester.tap(find.text('Đóng'));
      await tester.pumpAndSettle();

      // Reset Database button opens confirmation modal and sends ADMIN_DB_RESET
      await tester.tap(find.text('Xóa sạch DB'));
      await tester.pumpAndSettle();
      await tester.enterText(
        find.descendant(of: find.byType(AlertDialog), matching: find.byType(TextField)),
        'RESET',
      );
      await tester.pump();
      await tester.tap(find.text('Xác nhận xóa sạch DB'));
      await tester.pumpAndSettle();
      expect(sent, contains('ADMIN_DB_RESET'));

      // HostServerScreen shows Xóa sạch Database (Demo mới) cleanly in Dữ liệu & Demo sub-tab (Dark Theme)
      final hostCtrl = HostServerController();
      addTearDown(hostCtrl.dispose);
      await tester.pumpWidget(MaterialApp(
        theme: buildAegisDarkTheme(),
        home: Scaffold(
          body: HostServerScreen(
            controller: hostCtrl,
            onSaveRepoPath: (_) async {},
            onApplyLocalIpToClient: (_) async {},
          ),
        ),
      ));
      await tester.tap(find.text('Dữ liệu & Demo'));
      await tester.pumpAndSettle();
      expect(find.text('Xóa sạch Database (Demo mới)'), findsOneWidget);
      await tester.tap(find.text('Xóa sạch Database (Demo mới)'));
      await tester.pumpAndSettle();
      expect(
        find.text('Đồng thời xóa sạch bộ nhớ cảnh báo (Inbox) trên ESP32-S3'),
        findsOneWidget,
      );
      await tester.tap(find.text('Hủy'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
    });
  });
}
