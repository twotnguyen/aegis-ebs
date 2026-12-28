import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:aegis_app/core/audio/alarm_sound_service.dart';
import 'package:aegis_app/core/models/alert_item.dart';
import 'package:aegis_app/core/models/building_topology.dart';
import 'package:aegis_app/core/models/field_report.dart';
import 'package:aegis_app/core/models/server_profile.dart';
import 'package:aegis_app/core/services/app_update_service.dart';
import 'package:aegis_app/core/services/host_server_controller.dart';
import 'package:aegis_app/core/services/operator_engine.dart';
import 'package:aegis_app/core/services/workstation_engine.dart';
import 'package:aegis_app/ui/screens/command_console_screen.dart';
import 'package:aegis_app/ui/screens/host_server_screen.dart';
import 'package:aegis_app/ui/screens/onboarding_screen.dart';
import 'package:aegis_app/ui/screens/workstation_screen.dart';
import 'package:aegis_app/ui/theme/aegis_theme.dart';
import 'package:aegis_app/ui/widgets/alert_overlay_manager.dart';
import 'package:aegis_app/ui/widgets/facility_report_dialog.dart';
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
          floors: [FloorInfo(floorId: 'f5', floorNumber: 5, label: 'Tầng 5'), FloorInfo(floorId: 'f6', floorNumber: 6, label: 'Tầng 6')],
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

  testWidgets('HostServerScreen renders 6-item Pre-Flight checklist and Audit Tamper Sandbox button cleanly', (tester) async {
    tester.view.physicalSize = const Size(1280, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final ctrl = HostServerController();
    addTearDown(ctrl.dispose);

    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: Scaffold(
        body: HostServerScreen(
          controller: ctrl,
          onSaveRepoPath: (_) async {},
          onApplyLocalIpToClient: (_) async {},
        ),
      ),
    ));

    expect(find.text('Kiểm tra sẵn sàng (Pre-Flight 6 đèn xanh)'), findsOneWidget);
    expect(find.text('Demo sửa 1 byte Audit (Sandbox)'), findsOneWidget);
    expect(find.text('0 / 6 đèn xanh'), findsOneWidget);
    expect(find.text('1. IP LAN máy Mac'), findsOneWidget);
    expect(find.text('2. TLS SAN & Root CA'), findsOneWidget);
    expect(find.text('3. Server :9443 & Bridge :9445'), findsOneWidget);
    expect(find.text('4. Chuỗi Audit SHA-256'), findsOneWidget);
    expect(find.text('5. Web 3D Digital Twin (:5173)'), findsOneWidget);
    expect(find.text('6. Thiết bị đang ONLINE'), findsOneWidget);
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

  testWidgets('Mobile 360x780 renders Workstation, Onboarding, Command login, and Dialogs with zero overflow',
      (tester) async {
    tester.view.physicalSize = const Size(360, 780);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final presets = ServerProfile.defaultPresets();
    final alarm = AlarmSoundService()..enabled = false;
    final ws = WorkstationEngine(caPemBytes: Uint8List(0), alarmSound: alarm);
    final op = OperatorEngine(caPemBytes: Uint8List(0));
    addTearDown(() {
      ws.dispose();
      op.dispose();
      alarm.dispose();
    });

    // 1. Workstation mobile layout
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: Scaffold(
        body: WorkstationScreen(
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
      ),
    ));
    expect(tester.takeException(), isNull);
    expect(find.text('BÁO KHẨN SOS'), findsOneWidget);
    expect(find.text('Báo sự cố'), findsOneWidget);

    // 2. Onboarding mobile layout
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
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
    expect(tester.takeException(), isNull);

    // 3. Command Console login mobile layout
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: Scaffold(
        body: CommandConsoleScreen(
          engine: op,
          activeServer: presets[0],
          lastUsername: 'admin',
          onSaveUsername: (_) async {},
          onOpenServerSwitcher: () {},
        ),
      ),
    ));
    expect(tester.takeException(), isNull);

    // 4. ServerSwitcherDialog mobile layout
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
    expect(tester.takeException(), isNull);

    // 5. SensorCountdownBanner mobile layout
    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: Scaffold(
        body: SensorCountdownBanner(
          countdowns: [
            PendingSensorCountdown(
              reportId: 'rep-m1',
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
          onFireNow: (_) {},
          onDismiss: (_) {},
        ),
      ),
    ));
    expect(tester.takeException(), isNull);
  });

  testWidgets('Desktop 1440x900 renders split Workstation cockpit cleanly with zero overflow', (tester) async {
    tester.view.physicalSize = const Size(1440, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final alarm = AlarmSoundService()..enabled = false;
    final ws = WorkstationEngine(caPemBytes: Uint8List(0), alarmSound: alarm);
    addTearDown(() {
      ws.dispose();
      alarm.dispose();
    });

    await tester.pumpWidget(MaterialApp(
      theme: buildAegisTheme(),
      home: Scaffold(
        body: Stack(
          children: [
            WorkstationScreen(
              engine: ws,
              alarmSound: alarm,
              savedDevices: const [DeviceProfile(deviceCode: 'DEV-A-F05-C-01', secret: 's')],
              launchAtLogin: true,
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
    expect(tester.takeException(), isNull);
    expect(find.text('Báo cáo về Trung tâm chỉ huy'), findsOneWidget);
    expect(find.text('BÁO KHẨN SOS'), findsOneWidget);
    expect(find.text('Báo sự cố (Mất mạng / Điện / Nước...)'), findsOneWidget);
    // Reference AlertPriority so import stays exercised cleanly
    expect(AlertPriority.critical.wire, 'CRITICAL');
  });
}
