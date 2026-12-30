import 'package:aegis_app/core/models/alert_item.dart';
import 'package:aegis_app/core/models/noc_models.dart';
import 'package:aegis_app/core/models/server_profile.dart';
import 'package:aegis_app/core/protocol/ebsp_envelope.dart';
import 'package:aegis_app/core/services/mobile_background_service.dart';
import 'package:aegis_app/core/services/operator_engine.dart';
import 'package:aegis_app/core/storage/app_settings_store.dart';
import 'package:aegis_app/ui/screens/command_console_screen.dart';
import 'package:aegis_app/ui/screens/role_welcome_screen.dart';
import 'package:aegis_app/ui/theme/aegis_theme.dart';
import 'package:aegis_app/ui/widgets/admin_noc_dashboard.dart';
import 'package:aegis_app/ui/widgets/qr_scanner_dialog.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('OnboardingQrPayload Magic Link & Domain parsing', () {
    test('parses Web Client Magic Link URL with hash fragment', () {
      final parsed = OnboardingQrPayload.tryParse(
        'http://192.168.1.50:9445/client#device=DEV-A-F05-B-01&secret=my-otp-secret',
      );
      expect(parsed, isNotNull);
      expect(parsed!.host, '192.168.1.50');
      expect(parsed.port, 9443);
      expect(parsed.deviceCode, 'DEV-A-F05-B-01');
      expect(parsed.secret, 'my-otp-secret');
    });

    test('parses HTTPS domain Magic Link with custom tlsPort', () {
      final parsed = OnboardingQrPayload.tryParse(
        'https://aegis.company.vn/client#device=DEV-A-F01-A-01&secret=sec999&tlsPort=9444',
      );
      expect(parsed, isNotNull);
      expect(parsed!.host, 'aegis.company.vn');
      expect(parsed.port, 9444);
      expect(parsed.deviceCode, 'DEV-A-F01-A-01');
      expect(parsed.secret, 'sec999');
    });

    test('parses plain domain name directly', () {
      final parsed = OnboardingQrPayload.tryParse('aegis.example.com');
      expect(parsed, isNotNull);
      expect(parsed!.host, 'aegis.example.com');
      expect(parsed.port, 9443);
    });
  });

  test('AppSettingsStore persists AppPersona cleanly', () async {
    SharedPreferences.setMockInitialValues({});
    final prefs = await SharedPreferences.getInstance();
    final store = AppSettingsStore.fromPreferences(prefs);

    expect(store.loadAppPersona(), AppPersona.unselected);
    await store.saveAppPersona(AppPersona.admin);
    expect(store.loadAppPersona(), AppPersona.admin);
    await store.saveAppPersona(AppPersona.workstation);
    expect(store.loadAppPersona(), AppPersona.workstation);
    await store.saveAppPersona(AppPersona.hostServer);
    expect(store.loadAppPersona(), AppPersona.hostServer);
  });

  test('MobileBackgroundService invokes Android MethodChannel methods and no-ops off-Android', () async {
    const channel = MethodChannel('vn.edu.hutech.aegis/alerts_test');
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return true;
    });
    addTearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    final desktopSvc = MobileBackgroundService(channel: channel, isAndroidOverride: false);
    await desktopSvc.startOrUpdateService(title: 'T', body: 'B');
    expect(calls, isEmpty);

    final androidSvc = MobileBackgroundService(channel: channel, isAndroidOverride: true);
    await androidSvc.requestNotificationPermission();
    expect(await androidSvc.startOrUpdateService(title: 'AEGIS', body: 'Online'), isTrue);
    expect(await androidSvc.startOrUpdateService(title: 'AEGIS', body: 'Updated'), isTrue);

    final alert = AlertItem(
      alertId: 'al-1',
      revision: 1,
      deliveryId: 'del-1',
      messageId: 'm-1',
      priority: AlertPriority.critical,
      category: 'FIRE_EVAC',
      title: 'CHÁY TẦNG 5',
      instruction: 'Sơ tán ngay!',
      simulation: false,
      receivedAt: '2026-12-29T10:00:00Z',
    );
    await androidSvc.triggerUrgentAlert(alert);
    await androidSvc.cancelUrgentAlert();
    await androidSvc.stopService();

    expect(
      calls.map((c) => c.method).toList(),
      [
        'requestNotificationPermission',
        'startForegroundService',
        'updateServiceStatus',
        'triggerUrgentNotification',
        'cancelUrgentNotification',
        'stopForegroundService',
      ],
    );
    expect(calls[3].arguments, containsPair('priority', 'CRITICAL'));
  });

  test('OperatorEngine.setSystemMode sends SENSOR_POLICY_SET and toggles LIVE/DRILL', () async {
    final sent = <Map<String, dynamic>>[];
    final eng = OperatorEngine(caPemBytes: Uint8List(0))
      ..attachTestSession(
        username: 'admin',
        role: 'SYSTEM_ADMIN',
        onRequest: (type, payload) async {
          sent.add({'type': type, ...payload});
          return EbspEnvelope(
            version: 2,
            type: 'COMMAND_RESULT',
            messageId: 'r-1',
            sentAt: '2026-12-29T10:00:00Z',
            payload: {'ok': true, 'systemMode': payload['systemMode']},
          );
        },
      );

    expect(eng.systemMode, 'DRILL');
    final msg = await eng.setSystemMode('LIVE');
    expect(msg, contains('LIVE'));
    expect(eng.isLiveMode, isTrue);
    expect(sent.single['type'], 'ADMIN_QUERY');
    expect(sent.single['kind'], 'SENSOR_POLICY_SET');
    expect(sent.single['systemMode'], 'LIVE');
  });

  testWidgets(
    'AdminNocDashboard renders KPI, Heatmap, ESP32 Telemetry & Live Timeline with 0 overflow in Light & Dark',
    (tester) async {
      final eng = OperatorEngine(caPemBytes: Uint8List(0))
        ..attachTestSession(
          username: 'admin',
          role: 'SYSTEM_ADMIN',
          systemMode: 'LIVE',
          metrics: const SystemMetricsInfo(connected: 6, p50: 14, p95: 38, retryCount: 0),
          floorStatuses: const [
            FloorStatusInfo(
              floorNumber: 5,
              zones: [
                ZoneStatusInfo(
                  floorNumber: 5,
                  zoneCode: 'F05-A',
                  zoneLabel: 'Hành lang 5A',
                  devicesTotal: 2,
                  online: 2,
                  received: 2,
                  acknowledged: 2,
                  userAcknowledged: 1,
                  failed: 0,
                ),
                ZoneStatusInfo(
                  floorNumber: 5,
                  zoneCode: 'F05-B',
                  zoneLabel: 'Kinh doanh 5B',
                  devicesTotal: 2,
                  online: 1,
                  received: 1,
                  acknowledged: 1,
                  userAcknowledged: 0,
                  failed: 0,
                ),
              ],
            ),
          ],
          deviceTelemetry: const [
            DeviceTelemetryInfo(
              deviceId: 'dev-1',
              deviceCode: 'DEV-A-F05-A-02',
              floorNumber: 5,
              zoneCode: 'F05-A',
              zoneLabel: 'Hành lang 5A',
              online: true,
              lastSeenAt: '2026-12-29T10:00:00Z',
              sensorStage: 'VERIFYING',
              ky026Do: 'LOW',
              ky026AoMv: 410,
              mq2AoMv: 820,
              mq2BaselineMv: 500,
              mq2Available: true,
              mq2Calibrated: true,
              rssiDbm: -56,
              uptimeSec: 120,
              inboxCount: 0,
              firmwareVersion: '2.3.0',
              healthFlags: ['SENSOR_VERIFYING'],
            ),
          ],
          liveEvents: const [
            LiveSystemEvent(
              ts: '2026-12-29T10:00:01Z',
              level: 'CRITICAL',
              kind: 'SENSOR_ESCALATED',
              source: 'DEV-A-F05-A-02',
              message: 'Tự động phát cảnh báo CRITICAL từ cảm biến lửa KY-026',
            ),
            LiveSystemEvent(
              ts: '2026-12-29T10:00:00Z',
              level: 'INFO',
              kind: 'DEVICE_ONLINE',
              source: 'DEV-A-F05-A-02',
              message: 'Thiết bị kết nối TLS',
            ),
          ],
        );

      int? jumpedFloor;
      String? jumpedZone;

      for (final size in const [Size(390, 844), Size(1280, 800)]) {
        for (final theme in [buildAegisLightTheme(), buildAegisDarkTheme()]) {
          await tester.binding.setSurfaceSize(size);
          await tester.pumpWidget(MaterialApp(
            theme: theme,
            home: Scaffold(
              body: AdminNocDashboard(
                engine: eng,
                onJumpToBroadcastForZone: (f, z) {
                  jumpedFloor = f;
                  jumpedZone = z;
                },
              ),
            ),
          ));
          await tester.pumpAndSettle();
          expect(find.text('DEV-A-F05-A-02'), findsOneWidget);
          expect(find.text('F05-A'), findsOneWidget);
          expect(find.textContaining('CHẾ ĐỘ VẬN HÀNH THẬT (LIVE)'), findsOneWidget);
          expect(tester.takeException(), isNull);
        }
      }

      // Tap zone tile -> open inspect dialog -> click broadcast jump
      await tester.ensureVisible(find.text('F05-A'));
      await tester.tap(find.text('F05-A'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Phát cảnh báo khu vực này'));
      await tester.pumpAndSettle();
      expect(jumpedFloor, 5);
      expect(jumpedZone, 'F05-A');

      await tester.binding.setSurfaceSize(null);
    },
  );

  testWidgets('RoleWelcomeScreen & QrScannerDialog paste fallback work cleanly', (tester) async {
    AppPersona? picked;
    await tester.binding.setSurfaceSize(const Size(390, 844));
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisLightTheme(),
      home: Scaffold(
        body: RoleWelcomeScreen(
          canHostServer: true,
          onSelectPersona: (p) => picked = p,
        ),
      ),
    ));
    await tester.pumpAndSettle();
    expect(find.text('Chào mừng đến AEGIS-EBS'), findsOneWidget);
    expect(tester.takeException(), isNull);

    await tester.ensureVisible(find.text('Đăng nhập Trung tâm Giám sát (NOC)'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Đăng nhập Trung tâm Giám sát (NOC)'));
    await tester.pumpAndSettle();
    expect(picked, AppPersona.admin);

    // QrScannerDialog paste fallback decodes Web Client Magic Link
    OnboardingQrPayload? result;
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisLightTheme(),
      home: Builder(
        builder: (ctx) => Scaffold(
          body: FilledButton(
            onPressed: () async {
              result = await showDialog<OnboardingQrPayload>(
                context: ctx,
                builder: (_) => const QrScannerDialog(enableCameraOverride: false),
              );
            },
            child: const Text('Open QR'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('Open QR'));
    await tester.pumpAndSettle();

    await tester.enterText(
      find.byType(TextField),
      'http://192.168.1.88:9445/client#device=DEV-A-F05-C-01&secret=qr-sec-88',
    );
    await tester.tap(find.text('Áp dụng chuỗi'));
    await tester.pumpAndSettle();

    expect(result, isNotNull);
    expect(result!.host, '192.168.1.88');
    expect(result!.deviceCode, 'DEV-A-F05-C-01');
    expect(result!.secret, 'qr-sec-88');
    expect(tester.takeException(), isNull);

    await tester.binding.setSurfaceSize(null);
  });

  testWidgets('Sensor policy countdown dropdown offers 0s instant broadcast and syncs INSTANT mode', (tester) async {
    final sent = <Map<String, dynamic>>[];
    final eng = OperatorEngine(caPemBytes: Uint8List(0))
      ..attachTestSession(
        username: 'admin',
        role: 'SYSTEM_ADMIN',
        onRequest: (type, payload) async {
          sent.add({'type': type, ...payload});
          return EbspEnvelope(
            version: 2,
            type: 'COMMAND_RESULT',
            messageId: 'r-pol-${sent.length}',
            sentAt: '2026-12-30T07:35:00Z',
            payload: {
              'ok': true,
              'sensorPolicy': {
                'mode': payload['mode'],
                'countdownSec': payload['countdownSec'],
                'cooldownSec': 60,
                'fireScope': payload['fireScope'],
                'gasScope': payload['gasScope'],
              },
            },
          );
        },
      );

    await tester.binding.setSurfaceSize(const Size(1280, 960));
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisLightTheme(),
      home: Scaffold(
        body: CommandConsoleScreen(
          engine: eng,
          activeServer: ServerProfile.defaultPresets().first,
          lastUsername: 'admin',
          onSaveUsername: (_) async {},
          onOpenServerSwitcher: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();

    // Switch to Điều hành tab and expand Sensor Policy section
    await tester.tap(find.text('Điều hành (0)'));
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('Chính sách cảm biến KY-026 & MQ-2'));
    await tester.tap(find.text('Chính sách cảm biến KY-026 & MQ-2'));
    await tester.pumpAndSettle();

    // Open the Đếm ngược dropdown and select 0 giây (Phát ngay)
    final cdDropdown = find.ancestor(
      of: find.text('Đếm ngược'),
      matching: find.byType(DropdownButtonFormField<int>),
    );
    expect(cdDropdown, findsOneWidget);
    await tester.ensureVisible(cdDropdown);
    await tester.tap(cdDropdown);
    await tester.pumpAndSettle();

    expect(find.text('0 giây (Phát ngay)'), findsWidgets);
    await tester.tap(find.text('0 giây (Phát ngay)').last);
    await tester.pumpAndSettle();

    // Mode dropdown must automatically reflect INSTANT (0s)
    expect(find.text('Tự phát ngay lập tức (0 giây)'), findsWidgets);

    // Apply policy -> sends mode=INSTANT with valid countdownSec in 1..60
    await tester.ensureVisible(find.text('Áp dụng chế độ'));
    await tester.tap(find.text('Áp dụng chế độ'));
    await tester.pumpAndSettle();

    expect(sent, hasLength(1));
    expect(sent.single['kind'], 'SENSOR_POLICY_SET');
    expect(sent.single['mode'], 'INSTANT');
    expect(sent.single['countdownSec'], greaterThanOrEqualTo(1));
    expect(sent.single['countdownSec'], lessThanOrEqualTo(60));
    expect(find.text('Phát ngay (0s)'), findsOneWidget);

    // Clear the first SnackBar so it does not cover the button, then switch back to 5 giây
    ScaffoldMessenger.of(tester.element(find.text('Áp dụng chế độ'))).clearSnackBars();
    await tester.pumpAndSettle();
    await tester.tap(cdDropdown);
    await tester.pumpAndSettle();
    await tester.tap(find.text('5 giây').last);
    await tester.pumpAndSettle();
    expect(find.text('Đếm ngược tự phát (Positive Alarm)'), findsWidgets);

    await tester.ensureVisible(find.text('Áp dụng chế độ'));
    await tester.tap(find.text('Áp dụng chế độ'));
    await tester.pumpAndSettle();
    expect(sent, hasLength(2));
    expect(sent.last['mode'], 'COUNTDOWN');
    expect(sent.last['countdownSec'], 5);
    expect(tester.takeException(), isNull);

    await tester.binding.setSurfaceSize(null);
  });

  testWidgets('Admin tab shows ONLY online devices by default and switches cleanly to All registered', (tester) async {
    final queries = <Map<String, dynamic>>[];
    final eng = OperatorEngine(caPemBytes: Uint8List(0))
      ..attachTestSession(
        username: 'admin',
        role: 'SYSTEM_ADMIN',
        overview: const {'devicesOnline': 1, 'devicesTotal': 41, 'activeAlerts': 0, 'users': 4, 'grants': 2, 'audit': 5},
        devices: const [
          {
            'deviceId': 'd-on',
            'deviceCode': 'DEV-A-F05-B-01',
            'floorNumber': 5,
            'zoneCode': 'F05-B',
            'zoneLabel': 'Văn phòng Kinh doanh',
            'enabled': true,
            'online': true,
          },
          {
            'deviceId': 'd-off',
            'deviceCode': 'DEV-A-F05-D-01',
            'floorNumber': 5,
            'zoneCode': 'F05-D',
            'zoneLabel': 'Khu Pantry',
            'enabled': true,
            'online': false,
          },
        ],
        onRequest: (type, payload) async {
          queries.add({'type': type, ...payload});
          return EbspEnvelope(
            version: 2,
            type: 'COMMAND_RESULT',
            messageId: 'r-adm-${queries.length}',
            sentAt: '2026-12-30T08:45:00Z',
            payload: {
              'ok': true,
              'devices': const [
                {
                  'deviceId': 'd-on',
                  'deviceCode': 'DEV-A-F05-B-01',
                  'floorNumber': 5,
                  'zoneCode': 'F05-B',
                  'zoneLabel': 'Văn phòng Kinh doanh',
                  'enabled': true,
                  'online': true,
                },
                {
                  'deviceId': 'd-off',
                  'deviceCode': 'DEV-A-F05-D-01',
                  'floorNumber': 5,
                  'zoneCode': 'F05-D',
                  'zoneLabel': 'Khu Pantry',
                  'enabled': true,
                  'online': false,
                },
              ],
              'totalCount': 2,
            },
          );
        },
      );

    await tester.binding.setSurfaceSize(const Size(1280, 960));
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisLightTheme(),
      home: Scaffold(
        body: CommandConsoleScreen(
          engine: eng,
          activeServer: ServerProfile.defaultPresets().first,
          lastUsername: 'admin',
          onSaveUsername: (_) async {},
          onOpenServerSwitcher: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();

    await tester.tap(find.text('Quản trị'));
    await tester.pumpAndSettle();

    // Default view shows ONLY the online device (hides offline DEV-A-F05-D-01)
    expect(find.textContaining('DEV-A-F05-B-01'), findsOneWidget);
    expect(find.textContaining('DEV-A-F05-D-01'), findsNothing);
    expect(find.text('Đang online (1)'), findsOneWidget);

    // Switching to "Tất cả (41)" shows offline device too and queries onlyOnline=false
    await tester.tap(find.text('Tất cả (41)'));
    await tester.pumpAndSettle();
    expect(find.textContaining('DEV-A-F05-D-01'), findsOneWidget);
    expect(queries.any((q) => q['kind'] == 'DEVICES' && q['onlyOnline'] == false), isTrue);
    expect(tester.takeException(), isNull);

    await tester.binding.setSurfaceSize(null);
  });

  testWidgets('Broadcast composer shows 3 quick title/body presets per priority and auto-fills on tap', (tester) async {
    final eng = OperatorEngine(caPemBytes: Uint8List(0))
      ..attachTestSession(username: 'admin', role: 'SYSTEM_ADMIN');

    expect(
      ActiveAlertSummary.fromJson(const {
        'alertId': 'a1',
        'priority': 'EMERGENCY',
        'severity': 'critical',
        'title': 'Med',
      }).priority,
      'EMERGENCY',
    );
    expect(
      ActiveAlertSummary.fromJson(const {
        'alertId': 'a2',
        'priority': 'INFO',
        'severity': 'warning',
        'title': 'Maint',
      }).priority,
      'INFO',
    );

    await tester.binding.setSurfaceSize(const Size(1280, 960));
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisLightTheme(),
      home: Scaffold(
        body: CommandConsoleScreen(
          engine: eng,
          activeServer: ServerProfile.defaultPresets().first,
          lastUsername: 'admin',
          onSaveUsername: (_) async {},
          onOpenServerSwitcher: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();

    await tester.tap(find.text('Điều hành (0)'));
    await tester.pumpAndSettle();

    // CRITICAL shows its 3 presets; tapping "Rò rỉ khí gas" fills title & body
    expect(find.text('Cháy / Khói sơ tán'), findsOneWidget);
    expect(find.text('Rò rỉ khí gas'), findsOneWidget);
    expect(find.text('Phong tỏa an ninh'), findsOneWidget);
    await tester.tap(find.text('Rò rỉ khí gas'));
    await tester.pumpAndSettle();
    expect(find.text('Báo động khẩn cấp — Rò rỉ khí gas nguy hiểm'), findsOneWidget);

    // Switching to EMERGENCY auto-fills medical emergency preset & shows 3 EMERGENCY presets
    await tester.tap(find.text('EMERGENCY'));
    await tester.pumpAndSettle();
    expect(find.text('Cấp cứu y tế'), findsOneWidget);
    expect(find.text('Tràn hóa chất'), findsOneWidget);
    expect(find.text('Hỗ trợ y tế khẩn cấp — Nhường lối hành lang'), findsOneWidget);

    // Switching to WARNING auto-fills weather preset & allows picking water leak
    await tester.tap(find.text('WARNING'));
    await tester.pumpAndSettle();
    expect(find.text('Mưa bão / Thời tiết'), findsOneWidget);
    await tester.tap(find.text('Rò rỉ / Mất nước'));
    await tester.pumpAndSettle();
    expect(find.text('Cảnh báo sự cố hệ thống cấp nước'), findsOneWidget);

    // Switching to INFO auto-fills maintenance preset & shows 3 INFO presets
    await tester.tap(find.text('INFO'));
    await tester.pumpAndSettle();
    expect(find.text('Bảo trì định kỳ'), findsOneWidget);
    expect(find.text('Kiểm tra hệ thống'), findsOneWidget);
    expect(find.text('Thông báo bảo trì kỹ thuật định kỳ'), findsOneWidget);
    expect(tester.takeException(), isNull);

    await tester.binding.setSurfaceSize(null);
  });
}
