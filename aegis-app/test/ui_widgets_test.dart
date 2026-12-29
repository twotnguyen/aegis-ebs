import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:aegis_app/core/audio/alarm_sound_service.dart';
import 'package:aegis_app/core/models/alert_item.dart';
import 'package:aegis_app/core/models/building_topology.dart';
import 'package:aegis_app/core/models/field_report.dart';
import 'package:aegis_app/core/models/server_profile.dart';
import 'package:aegis_app/core/protocol/ebsp_envelope.dart';
import 'package:aegis_app/core/services/app_update_service.dart';
import 'package:aegis_app/core/services/host_server_controller.dart';
import 'package:aegis_app/core/services/operator_engine.dart';
import 'package:aegis_app/core/services/workstation_engine.dart';
import 'package:aegis_app/core/storage/app_settings_store.dart';
import 'package:aegis_app/main.dart';
import 'package:aegis_app/ui/screens/command_console_screen.dart';
import 'package:aegis_app/ui/screens/host_server_screen.dart';
import 'package:aegis_app/ui/screens/onboarding_screen.dart';
import 'package:aegis_app/ui/screens/workstation_screen.dart';
import 'package:aegis_app/ui/theme/aegis_theme.dart';
import 'package:aegis_app/ui/widgets/alert_overlay_manager.dart';
import 'package:aegis_app/ui/widgets/facility_report_dialog.dart';
import 'package:aegis_app/ui/widgets/qr_dialog.dart';
import 'package:aegis_app/ui/widgets/server_switcher_sheet.dart';
import 'package:aegis_app/ui/widgets/update_dialog.dart';

void main() {
  testWidgets('ServerSwitcherDialog shows Home/Hotspot presets and 4-step test button', (tester) async {
    final presets = ServerProfile.defaultPresets();
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: Scaffold(
        body: ServerSwitcherDialog(
          profiles: presets,
          activeProfile: presets[1],
          caPemBytes: Uint8List(0),
        ),
      ),
    ));

    expect(find.text('Đổi IP Server & Kiểm tra kết nối đa mạng'), findsOneWidget);
    expect(find.textContaining('Mạng ở nhà'), findsOneWidget);
    expect(find.textContaining('Hotspot điện thoại'), findsOneWidget);
    expect(find.text('Kiểm tra kết nối (4 bước)'), findsOneWidget);
    expect(find.text('Quét tìm LAN ngay'), findsOneWidget);
  });

  testWidgets('FacilityReportDialog shows offline queue warning and affected floor/room selectors', (tester) async {
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: const Scaffold(
        body: FacilityReportDialog(
          senderLocation: 'DEV-A-F05-B-01 (Tầng 5 · F05-B)',
          senderFloor: 5,
          senderZone: 'F05-B',
          floors: [
            FloorInfo(floorId: 'f5', floorNumber: 5, label: 'Tầng 5'),
            FloorInfo(floorId: 'f6', floorNumber: 6, label: 'Tầng 6'),
          ],
          zones: [
            ZoneInfo(floorNumber: 5, floorId: 'f5', zoneCode: 'F05-B', label: 'Văn phòng Kinh doanh'),
            ZoneInfo(floorNumber: 6, floorId: 'f6', zoneCode: 'F06-A', label: 'Phòng Kỹ thuật 6A'),
          ],
          isOnline: false,
        ),
      ),
    ));

    expect(find.text('Báo cáo sự cố vận hành (Facility Report)'), findsOneWidget);
    expect(find.textContaining('ngoại tuyến'), findsOneWidget);
    expect(find.text('Mất mạng LAN / Wi-Fi'), findsOneWidget);
    expect(find.text('Cúp nước / Rò rỉ nước'), findsOneWidget);
    expect(find.text('Lưu hàng đợi gửi tự động'), findsOneWidget);
  });

  testWidgets('SosSensorBadge renders prominent KY-026 flame and MQ-2 gas chips, hides for manual SOS', (tester) async {
    FieldReport mkSos(String category) => FieldReport(
          reportId: 'r-$category',
          reportType: 'SOS',
          status: FieldReportStatus.open,
          deviceId: 'dev-1',
          deviceCode: 'DEV-A-F05-A-02',
          floorNumber: 5,
          zoneCode: 'F05-A',
          zoneLabel: 'Hành lang T5',
          affectedFloor: 5,
          affectedZone: 'F05-A',
          affectedZoneLabel: 'Hành lang T5',
          affectedAsset: '',
          category: category,
          note: 'Sensor test',
          at: '2026-12-28T09:00:00Z',
          updatedAt: '2026-12-28T09:00:00Z',
        );

    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: Scaffold(
        body: Column(
          children: [
            SosSensorBadge(report: mkSos('SENSOR_FIRE')),
            SosSensorBadge(report: mkSos('SENSOR_GAS')),
            SosSensorBadge(report: mkSos('SOS')),
          ],
        ),
      ),
    ));

    expect(find.text('🔥 CẢM BIẾN LỬA KY-026'), findsOneWidget);
    expect(find.text('💨 CẢM BIẾN KHÍ MQ-2'), findsOneWidget);
    expect(find.byType(SosSensorBadge), findsNWidgets(3));
    expect(find.byType(Container), findsNWidgets(2));
  });

  testWidgets('HostServerScreen renders 4-tab Desktop Control Center with Server, Data/Demo, ESP32 & System', (tester) async {
    tester.view.physicalSize = const Size(1280, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final ctrl = HostServerController();
    addTearDown(ctrl.dispose);

    await tester.pumpWidget(MaterialApp(
      theme: buildAegisLightTheme(),
      home: Scaffold(
        body: HostServerScreen(
          controller: ctrl,
          onSaveRepoPath: (_) async {},
          onApplyLocalIpToClient: (_) async {},
        ),
      ),
    ));

    // Tab 1: Tổng quan & Server (Hero + modes + Quick Launchers + Pre-Flight 6-Green-Lights)
    expect(find.text('Khởi động Server'), findsOneWidget);
    expect(find.text('http://127.0.0.1:9445/client'), findsOneWidget);
    expect(find.text('Hiện QR Web Client (Trình duyệt)'), findsOneWidget);
    expect(find.text('SQLite WAL (Edge)'), findsOneWidget);
    expect(find.text('PostgreSQL 18.3'), findsOneWidget);
    expect(find.text('HA Primary (:9448)'), findsOneWidget);
    expect(find.text('HA Standby'), findsOneWidget);
    expect(find.text('Kiểm tra sẵn sàng (Pre-Flight 6 đèn xanh)'), findsOneWidget);
    expect(find.text('1. IP LAN máy Mac'), findsOneWidget);
    expect(find.text('6. Thiết bị đang ONLINE'), findsOneWidget);

    // Tab 2: Dữ liệu & Demo (DB Wipe + Fleet + Tamper Sandbox + RMI/Archive)
    await tester.tap(find.text('Dữ liệu & Demo'));
    await tester.pumpAndSettle();
    expect(find.text('Xóa sạch Database (Demo mới)'), findsOneWidget);
    expect(find.text('Đội máy ảo mô phỏng (Fleet Simulator)'), findsOneWidget);
    expect(find.text('Demo sửa 1 byte Audit (Sandbox)'), findsOneWidget);
    expect(find.text('Thống kê RMI TLS (:9446)'), findsOneWidget);

    // Tab 3: ESP32-S3 & Thiết bị (USB + Remote TLS + Reboot + Clear Inbox + Serial + Flash + ADB)
    await tester.tap(find.text('ESP32-S3 & Thiết bị'));
    await tester.pumpAndSettle();
    expect(find.text('Điều khiển mạch ESP32-S3 Zone Beacon'), findsOneWidget);
    expect(find.text('Khởi động lại ESP32 (USB Reset)'), findsOneWidget);
    expect(find.text('Xóa sạch Inbox mạch'), findsOneWidget);
    expect(find.text('Auto-Test tất cả 9 linh kiện'), findsOneWidget);
    expect(find.text('USB Serial Monitor (115200 baud)'), findsOneWidget);

    // Switch to Remote Wi-Fi/TLS transport
    await tester.tap(find.text('Từ xa Wi-Fi / TLS'));
    await tester.pumpAndSettle();
    expect(find.text('Khởi động lại ESP32 (Wi-Fi/TLS)'), findsOneWidget);

    // Tab 4: Hệ thống & Log (Toolchain Doctor + TLS SAN + LAN OTA + Logs)
    await tester.tap(find.text('Hệ thống & Log'));
    await tester.pumpAndSettle();
    expect(find.text('Kiểm tra môi trường máy (Toolchain Doctor)'), findsOneWidget);
    expect(find.text('Phát hành cập nhật LAN (:9447)'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('RollCallPanel renders Post-Incident HTML/PDF and CSV export buttons and invokes callbacks', (tester) async {
    var htmlClicks = 0;
    var csvClicks = 0;

    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: Scaffold(
        body: RollCallPanel(
          rollCall: const RollCallResult(
            alertId: 'alert-demo-1234',
            revision: 1,
            state: 'ACTIVE',
            targeted: 5,
            received: 5,
            userAcked: 4,
            failed: 0,
            unconfirmed: [
              {
                'deviceCode': 'DEV-A-F05-B-01',
                'floorNumber': 5,
                'zoneCode': 'F05-B',
                'zoneLabel': 'Văn phòng 5B',
                'state': 'RECEIVED',
                'attempts': 1,
              },
            ],
          ),
          onExportHtml: () => htmlClicks++,
          onExportCsv: () => csvClicks++,
        ),
      ),
    ));

    expect(find.text('Xuất Biên bản HTML/PDF'), findsOneWidget);
    expect(find.text('Xuất CSV'), findsOneWidget);
    expect(find.textContaining('DEV-A-F05-B-01'), findsOneWidget);

    await tester.tap(find.text('Xuất Biên bản HTML/PDF'));
    await tester.tap(find.text('Xuất CSV'));
    expect(htmlClicks, 1);
    expect(csvClicks, 1);
  });

  testWidgets('UpdateDialog renders available LAN update badge, SHA-256 preview and install button', (tester) async {
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: Scaffold(
        body: UpdateDialog(
          updateService: AppUpdateService(),
          lanServerHost: '192.168.1.50',
          initialResult: UpdateCheckResult(
            hasUpdate: true,
            currentVersion: '2.2.0',
            currentBuild: 2,
            latestVersion: '9.9.0',
            latestBuild: 99,
            notes: 'Cải tiến Auto-Update LAN + sửa lỗi kết nối.',
            source: UpdateSource.lanServer,
            sourceLabel: 'LAN Server (http://192.168.1.50:9447)',
            asset: UpdateAssetInfo(
              platform: 'macos',
              fileName: 'AEGIS-EBS-macOS.zip',
              downloadUrl: 'http://192.168.1.50:9447/updates/AEGIS-EBS-macOS.zip',
              sha256: 'a' * 64,
              sizeBytes: 24 * 1024 * 1024,
            ),
          ),
        ),
      ),
    ));

    expect(find.text('Cập nhật ứng dụng AEGIS-EBS'), findsOneWidget);
    expect(find.text('LAN Offline :9447'), findsOneWidget);
    expect(find.textContaining('v9.9.0+99'), findsOneWidget);
    expect(find.textContaining('AEGIS-EBS-macOS.zip'), findsOneWidget);
    expect(find.textContaining('SHA-256:'), findsOneWidget);
    expect(find.text('Tải & Cập nhật ngay (v9.9.0)'), findsOneWidget);
  });

  testWidgets('SensorCountdownBanner renders KY-026 countdown and invokes fire/dismiss callbacks', (tester) async {
    String? firedId;
    String? dismissedId;

    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: Scaffold(
        body: SensorCountdownBanner(
          countdowns: [
            PendingSensorCountdown(
              reportId: 'rep-fire-1',
              deviceCode: 'DEV-A-F05-A-02',
              category: 'SENSOR_FIRE',
              floorNumber: 5,
              zoneCode: 'F05-A',
              zoneLabel: 'Hành lang Tầng 5A',
              note: 'KY-026 flame detected',
              triggerAt: DateTime.now().toUtc().add(const Duration(seconds: 9)),
              remainingSeconds: 9,
              totalSeconds: 10,
              targetPriority: 'CRITICAL',
              targetScope: 'BUILDING',
            ),
          ],
          onFireNow: (id) => firedId = id,
          onDismiss: (id) => dismissedId = id,
        ),
      ),
    ));

    expect(find.textContaining('CẢM BIẾN LỬA KY-026'), findsOneWidget);
    expect(find.textContaining('DEV-A-F05-A-02'), findsOneWidget);
    expect(find.text('Phát ngay'), findsOneWidget);
    expect(find.text('Hủy (Báo giả)'), findsOneWidget);

    await tester.tap(find.text('Phát ngay'));
    await tester.tap(find.text('Hủy (Báo giả)'));
    expect(firedId, 'rep-fire-1');
    expect(dismissedId, 'rep-fire-1');
  });

  testWidgets('QrShareDialog switches smoothly between Web Client Magic Link QR and Native JSON QR', (tester) async {
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisLightTheme(),
      home: const Scaffold(
        body: QrShareDialog(
          title: 'Đã đăng ký DEV-A-F05-B-99',
          primaryTabLabel: 'Web Client (Trình duyệt)',
          subtitle: 'Quét bằng điện thoại để mở Web Client',
          payload: 'http://192.168.1.50:9445/client#device=DEV-A-F05-B-99&secret=demo-sec',
          copyLabel: 'Sao chép Magic Link',
          secondaryTabLabel: 'App Native (JSON)',
          secondarySubtitle: 'Quét vào app Native',
          secondaryPayload: '{"v":1,"host":"192.168.1.50","port":9443}',
          secondaryCopyLabel: 'Sao chép JSON',
        ),
      ),
    ));

    expect(find.text('Sao chép Magic Link'), findsOneWidget);
    expect(find.text('Quét bằng điện thoại để mở Web Client'), findsOneWidget);

    await tester.tap(find.text('App Native (JSON)'));
    await tester.pumpAndSettle();

    expect(find.text('Sao chép JSON'), findsOneWidget);
    expect(find.text('Quét vào app Native'), findsOneWidget);
  });

  testWidgets('AegisEbsApp toggles Clean Light <-> Refined Dark in 1 click and persists preference', (tester) async {
    tester.view.physicalSize = const Size(1280, 860);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    SharedPreferences.setMockInitialValues({});
    final prefs = await tester.runAsync(SharedPreferences.getInstance);
    final store = AppSettingsStore.fromPreferences(prefs!);

    await tester.pumpWidget(AegisEbsApp(
      settings: store,
      caPemBytes: Uint8List(0),
      enablePlatformBootstrap: false,
    ));
    await tester.pumpAndSettle();

    expect(store.loadThemeMode(), ThemeMode.light);
    expect(find.byKey(const ValueKey('theme_toggle_btn')), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey('theme_toggle_btn')));
    await tester.pumpAndSettle();

    expect(store.loadThemeMode(), ThemeMode.dark);
    final matApp = tester.widget<MaterialApp>(find.byType(MaterialApp));
    expect(matApp.themeMode, ThemeMode.dark);
    expect(tester.takeException(), isNull);
  });

  testWidgets('Admin Tab exercises all 5 Admin Account Lifecycle modals (One-Time Password & Dual QR)', (tester) async {
    tester.view.physicalSize = const Size(1280, 860);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final presets = ServerProfile.defaultPresets();
    final sent = <String>[];
    final opAdmin = OperatorEngine(caPemBytes: Uint8List(0));
    addTearDown(opAdmin.dispose);

    opAdmin.attachTestSession(
      username: 'admin',
      role: 'SYSTEM_ADMIN',
      host: '192.168.1.50',
      users: const [
        {'userId': 'u-1', 'username': 'admin', 'role': 'SYSTEM_ADMIN', 'enabled': true},
        {'userId': 'u-2', 'username': 'floor7', 'role': 'FLOOR_MANAGER', 'enabled': true},
      ],
      devices: const [
        {
          'deviceId': 'd-1',
          'deviceCode': 'DEV-A-F05-B-01',
          'floorNumber': 5,
          'zoneCode': 'F05-B',
          'zoneLabel': 'Kinh doanh 5B',
          'enabled': true,
          'online': true,
        },
      ],
      onRequest: (type, payload) async {
        sent.add(type);
        if (type == 'ADMIN_USER_CREATE') {
          return EbspEnvelope(
            version: 2,
            type: 'COMMAND_RESULT',
            messageId: 'm1',
            sentAt: '2026-12-28T10:00:00Z',
            payload: {
              'ok': true,
              'generated': true,
              'oneTimePassword': 'OTP-GEN-9876543210',
              'user': {'userId': 'u-9', 'username': payload['username'], 'role': payload['role'], 'enabled': true},
            },
          );
        }
        if (type == 'ADMIN_USER_UPDATE_ROLE') {
          return EbspEnvelope(
            version: 2,
            type: 'COMMAND_RESULT',
            messageId: 'm1b',
            sentAt: '2026-12-28T10:00:00Z',
            payload: {
              'ok': true,
              'clearedGrants': 1,
              'user': {'userId': 'u-2', 'username': payload['username'], 'role': payload['role'], 'enabled': true},
            },
          );
        }
        if (type == 'ADMIN_USER_RESET_PASSWORD') {
          return EbspEnvelope(
            version: 2,
            type: 'COMMAND_RESULT',
            messageId: 'm1c',
            sentAt: '2026-12-28T10:00:00Z',
            payload: const {
              'ok': true,
              'generated': true,
              'oneTimePassword': 'OTP-RESET-55555555',
              'username': 'floor7',
            },
          );
        }
        if (type == 'ADMIN_DEVICE_ENROLL') {
          return EbspEnvelope(
            version: 2,
            type: 'COMMAND_RESULT',
            messageId: 'm2',
            sentAt: '2026-12-28T10:00:00Z',
            payload: {
              'ok': true,
              'generated': true,
              'oneTimeSecret': 'DEV-OTP-SECRET-1234',
              'device': {'deviceId': 'd-99', 'deviceCode': payload['deviceCode']},
            },
          );
        }
        if (type == 'ADMIN_DEVICE_ROTATE_SECRET') {
          return EbspEnvelope(
            version: 2,
            type: 'COMMAND_RESULT',
            messageId: 'm2b',
            sentAt: '2026-12-28T10:00:00Z',
            payload: const {
              'ok': true,
              'generated': true,
              'oneTimeSecret': 'DEV-ROTATED-SEC-9999',
              'deviceCode': 'DEV-A-F05-B-01',
            },
          );
        }
        return EbspEnvelope(
          version: 2,
          type: 'COMMAND_RESULT',
          messageId: 'm3',
          sentAt: '2026-12-28T10:00:00Z',
          payload: const {
            'ok': true,
            'users': [
              {'userId': 'u-1', 'username': 'admin', 'role': 'SYSTEM_ADMIN', 'enabled': true},
              {'userId': 'u-2', 'username': 'floor7', 'role': 'FLOOR_MANAGER', 'enabled': true},
            ],
            'grants': [],
            'devices': [
              {
                'deviceId': 'd-1',
                'deviceCode': 'DEV-A-F05-B-01',
                'floorNumber': 5,
                'zoneCode': 'F05-B',
                'zoneLabel': 'Kinh doanh 5B',
                'enabled': true,
                'online': true,
              },
            ],
          },
        );
      },
    );

    await tester.pumpWidget(MaterialApp(
      theme: buildAegisLightTheme(),
      home: Scaffold(
        body: CommandConsoleScreen(
          engine: opAdmin,
          activeServer: presets[1],
          lastUsername: 'admin',
          onSaveUsername: (_) async {},
          onOpenServerSwitcher: () {},
        ),
      ),
    ));

    await tester.tap(find.text('Quản trị'));
    await tester.pumpAndSettle();

    // 1. Create User modal -> shows one-time password dialog
    await tester.tap(find.text('+ Tạo tài khoản'));
    await tester.pumpAndSettle();
    final userDialogField = find.descendant(
      of: find.byType(AlertDialog),
      matching: find.byType(TextField),
    );
    await tester.enterText(userDialogField.first, 'floor5.demo');
    await tester.tap(find.text('Tạo tài khoản'));
    await tester.pumpAndSettle();

    expect(sent, contains('ADMIN_USER_CREATE'));
    expect(find.text('OTP-GEN-9876543210'), findsOneWidget);
    await tester.tap(find.text('Đã lưu lại'));
    await tester.pumpAndSettle();

    // 2. Update User Role modal on floor7
    final menuButtons = find.byTooltip('Thao tác tài khoản');
    await tester.tap(menuButtons.last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Đổi quyền'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Lưu quyền mới'));
    await tester.pumpAndSettle();
    expect(sent, contains('ADMIN_USER_UPDATE_ROLE'));

    // 3. Reset User Password modal on floor7 -> shows one-time password dialog
    await tester.tap(menuButtons.last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Đặt lại mật khẩu'));
    await tester.pumpAndSettle();
    await tester.tap(find.descendant(of: find.byType(AlertDialog), matching: find.text('Đặt lại mật khẩu')));
    await tester.pumpAndSettle();
    expect(sent, contains('ADMIN_USER_RESET_PASSWORD'));
    expect(find.text('OTP-RESET-55555555'), findsOneWidget);
    await tester.tap(find.text('Đã lưu lại'));
    await tester.pumpAndSettle();

    // 4. Enroll Device modal -> shows Dual QR dialog with Web Client Magic Link + Native JSON tabs
    await tester.tap(find.text('+ Đăng ký thiết bị'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Đăng ký & Hiện QR'));
    await tester.pumpAndSettle();

    expect(sent, contains('ADMIN_DEVICE_ENROLL'));
    expect(find.text('Web Client (Trình duyệt)'), findsOneWidget);
    expect(find.text('App Native (JSON)'), findsOneWidget);
    expect(find.textContaining('DEV-OTP-SECRET-1234'), findsOneWidget);
    await tester.tap(find.text('Đóng'));
    await tester.pumpAndSettle();

    // 5. Rotate Device Secret modal -> shows Dual QR dialog
    await tester.tap(find.byTooltip('Xoay secret thiết bị').first);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Xoay secret & Hiện QR'));
    await tester.pumpAndSettle();

    expect(sent, contains('ADMIN_DEVICE_ROTATE_SECRET'));
    expect(find.textContaining('DEV-ROTATED-SEC-9999'), findsOneWidget);
    expect(find.text('Web Client (Trình duyệt)'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'Smoke matrix: all 4 screens render with zero RenderFlex overflow in Light & Dark at 390px mobile and 1280px desktop',
    (tester) async {
      final presets = ServerProfile.defaultPresets();
      final alarm = AlarmSoundService()..enabled = false;
      final ws = WorkstationEngine(caPemBytes: Uint8List(0), alarmSound: alarm);
      final opLogin = OperatorEngine(caPemBytes: Uint8List(0));
      final opAdmin = OperatorEngine(caPemBytes: Uint8List(0))
        ..attachTestSession(
          username: 'admin',
          role: 'SYSTEM_ADMIN',
          host: '192.168.1.50',
          overview: const {
            'devicesOnline': 4,
            'devicesTotal': 40,
            'activeAlerts': 1,
            'users': 3,
            'grants': 2,
            'audit': 18,
            'auditHeadHash': '9f86d081884c7d659a2feaa0c55ad015',
          },
          users: const [
            {'userId': 'u-1', 'username': 'admin', 'role': 'SYSTEM_ADMIN', 'enabled': true},
            {'userId': 'u-2', 'username': 'secops', 'role': 'SECURITY_OPERATOR', 'enabled': true},
            {'userId': 'u-3', 'username': 'floor7', 'role': 'FLOOR_MANAGER', 'enabled': true},
          ],
          grants: const [
            {'grantId': 'g-1', 'username': 'floor7', 'scope': 'PUBLISH', 'floorNumber': 7},
          ],
          devices: const [
            {
              'deviceId': 'd-1',
              'deviceCode': 'DEV-A-F05-B-01',
              'floorNumber': 5,
              'zoneCode': 'F05-B',
              'zoneLabel': 'Kinh doanh 5B',
              'enabled': true,
              'online': true,
            },
          ],
          audit: const [
            {
              'occurredAt': '2026-12-28T09:00:00Z',
              'outcome': 'ALLOW',
              'action': 'USER_CREATED',
              'scope': 'AEGIS-BLD-A',
              'actor': 'admin',
            },
          ],
        );
      final hostCtrl = HostServerController();
      addTearDown(() {
        ws.dispose();
        opLogin.dispose();
        opAdmin.dispose();
        hostCtrl.dispose();
        alarm.dispose();
      });

      final viewports = <Size>[
        const Size(390, 844), // Mobile
        const Size(1280, 860), // Desktop
      ];
      final themes = <ThemeData>[
        buildAegisLightTheme(),
        buildAegisDarkTheme(),
      ];

      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);

      for (final size in viewports) {
        tester.view.physicalSize = size;
        tester.view.devicePixelRatio = 1.0;

        for (final theme in themes) {
          // 1. OnboardingScreen
          await tester.pumpWidget(MaterialApp(
            theme: theme,
            home: Scaffold(
              body: OnboardingScreen(
                serverProfiles: presets,
                activeServer: presets[1],
                caPemBytes: Uint8List(0),
                onServerUpdated: (_, _) async {},
                onDeviceConfigured: (_) async {},
                onJumpToCommandConsole: () {},
              ),
            ),
          ));
          expect(tester.takeException(), isNull, reason: 'Onboarding $size ${theme.brightness}');

          // 2. WorkstationScreen + AlertOverlayLayer
          await tester.pumpWidget(MaterialApp(
            theme: theme,
            home: Scaffold(
              body: Stack(
                children: [
                  WorkstationScreen(
                    engine: ws,
                    alarmSound: alarm,
                    savedDevices: const [DeviceProfile(deviceCode: 'DEV-A-F05-B-01', secret: 's')],
                    launchAtLogin: false,
                    onToggleLaunchAtLogin: (_) async {},
                    onOpenServerSwitcher: () {},
                    onOpenQuickSos: () {},
                    onOpenFacilityReport: () {},
                    onSwitchDevice: (_) async {},
                    onAddNewDevice: () {},
                    onAcknowledge: (_) async {},
                  ),
                  AlertOverlayLayer(
                    engine: ws,
                    alarmSound: alarm,
                    onAcknowledge: (_) async {},
                  ),
                ],
              ),
            ),
          ));
          expect(tester.takeException(), isNull, reason: 'Workstation $size ${theme.brightness}');
          expect(find.text('BÁO KHẨN SOS'), findsOneWidget);
          expect(find.text('Báo sự cố'), findsOneWidget);
          expect(find.text('Chi tiết kỹ thuật & Cài đặt'), findsOneWidget);

          // 3a. CommandConsoleScreen (Login)
          await tester.pumpWidget(MaterialApp(
            theme: theme,
            home: Scaffold(
              body: CommandConsoleScreen(
                engine: opLogin,
                activeServer: presets[0],
                lastUsername: 'admin',
                onSaveUsername: (_) async {},
                onOpenServerSwitcher: () {},
              ),
            ),
          ));
          expect(tester.takeException(), isNull, reason: 'CommandLogin $size ${theme.brightness}');

          // 3b. CommandConsoleScreen (Logged-in SYSTEM_ADMIN + Admin tab + Create User modal)
          await tester.pumpWidget(MaterialApp(
            theme: theme,
            home: Scaffold(
              body: CommandConsoleScreen(
                engine: opAdmin,
                activeServer: presets[1],
                lastUsername: 'admin',
                onSaveUsername: (_) async {},
                onOpenServerSwitcher: () {},
              ),
            ),
          ));
          expect(tester.takeException(), isNull, reason: 'CommandAdminTab1 $size ${theme.brightness}');

          // Switch to Admin tab and verify Admin lifecycle buttons render cleanly
          await tester.tap(find.text('Quản trị'));
          await tester.pumpAndSettle();
          expect(tester.takeException(), isNull, reason: 'CommandAdminTab3 $size ${theme.brightness}');
          expect(find.text('+ Tạo tài khoản'), findsOneWidget);
          expect(find.text('+ Đăng ký thiết bị'), findsOneWidget);

          // 4. HostServerScreen
          await tester.pumpWidget(MaterialApp(
            theme: theme,
            home: Scaffold(
              body: HostServerScreen(
                controller: hostCtrl,
                onSaveRepoPath: (_) async {},
                onApplyLocalIpToClient: (_) async {},
              ),
            ),
          ));
          expect(tester.takeException(), isNull, reason: 'HostServer $size ${theme.brightness}');
          expect(find.text('Hiện QR Web Client (Trình duyệt)'), findsOneWidget);
        }
      }

      // Reference AlertPriority so import stays exercised cleanly
      expect(AlertPriority.critical.wire, 'CRITICAL');
    },
  );
}
