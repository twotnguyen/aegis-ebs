import 'dart:typed_data';

import 'package:aegis_app/core/models/building_directory.dart';
import 'package:aegis_app/core/models/server_profile.dart';
import 'package:aegis_app/ui/screens/onboarding_screen.dart';
import 'package:aegis_app/ui/theme/aegis_theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('Building 40-workstation directory', () {
    test('contains exactly 40 unique company workstations across 10 floors x 4 zones A..D', () {
      expect(kBuildingDemoWorkstations, hasLength(40));
      final codes = kBuildingDemoWorkstations.map((w) => w.deviceCode).toSet();
      expect(codes, hasLength(40));

      for (int f = 1; f <= 10; f++) {
        final onFloor = workstationsForFloor(f);
        expect(onFloor, hasLength(4), reason: 'Floor $f must have 4 zones');
        final ff = f.toString().padLeft(2, '0');
        expect(
          onFloor.map((w) => w.deviceCode).toList(),
          ['DEV-A-F$ff-A-01', 'DEV-A-F$ff-B-01', 'DEV-A-F$ff-C-01', 'DEV-A-F$ff-D-01'],
        );
      }
      // Wall-mounted ESP32-S3 hardware beacon is NOT an office workstation
      expect(codes.contains(kHardwareBeaconDeviceCode), isFalse);
      expect(isHardwareBeaconCode(kHardwareBeaconDeviceCode), isTrue);
      expect(isHardwareBeaconCode('DEV-A-F05-A-01'), isFalse);
    });
  });

  group('OnboardingScreen 40-workstation preset picker', () {
    testWidgets('shows all 40 workstations, filters by floor, and fills fields on tap', (tester) async {
      tester.view.physicalSize = const Size(1000, 1000);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);

      DeviceProfile? configured;
      const srv = ServerProfile(
        id: 'lan',
        name: 'Mac LAN',
        host: '192.168.1.45',
        port: 9443,
      );

      await tester.pumpWidget(
        MaterialApp(
          theme: buildAegisLightTheme(),
          home: Scaffold(
            body: OnboardingScreen(
              serverProfiles: const [srv],
              activeServer: srv,
              caPemBytes: Uint8List(0),
              onServerUpdated: (_, _) async {},
              onDeviceConfigured: (d) async => configured = d,
              onJumpToCommandConsole: () {},
            ),
          ),
        ),
      );

      // Expand the 40-workstation preset disclosure
      final titleFinder = find.text('Dùng thiết bị mẫu — 40 máy trạm (10 tầng × 4 khu)');
      expect(titleFinder, findsOneWidget);
      await tester.tap(titleFinder);
      await tester.pumpAndSettle();

      expect(find.text('Tất cả (40)'), findsOneWidget);
      expect(find.text('T1'), findsOneWidget);
      expect(find.text('T10'), findsOneWidget);
      expect(find.text('DEV-A-F01-A-01'), findsOneWidget);

      // Filter to Floor 5 and verify all 4 office rooms (A..D) appear without ESP32 beacon
      await tester.tap(find.text('T5'));
      await tester.pumpAndSettle();

      expect(find.text('DEV-A-F05-A-01'), findsOneWidget);
      expect(find.text('DEV-A-F05-B-01'), findsOneWidget);
      expect(find.text('DEV-A-F05-C-01'), findsOneWidget);
      expect(find.text('DEV-A-F05-D-01'), findsOneWidget);
      expect(find.text('DEV-A-F05-A-02'), findsNothing);

      // Tap Floor 5 Zone C and submit
      await tester.tap(find.text('DEV-A-F05-C-01'));
      await tester.pumpAndSettle();

      final connectBtn = find.text('Kết nối & Chạy nền ngay');
      await tester.ensureVisible(connectBtn);
      await tester.tap(connectBtn);
      await tester.pumpAndSettle();

      expect(configured, isNotNull);
      expect(configured!.deviceCode, 'DEV-A-F05-C-01');
      expect(configured!.secret, kDemoDeviceSecret);
      expect(configured!.label, 'Tầng 5 · Phòng họp 5C');
    });
  });
}
