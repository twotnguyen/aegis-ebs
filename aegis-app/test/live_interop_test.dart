import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

import 'package:aegis_app/core/models/server_profile.dart';
import 'package:aegis_app/core/protocol/connection_tester.dart';
import 'package:aegis_app/core/protocol/ebsp_tls_client.dart';

void main() {
  final livePortStr = Platform.environment['AEGIS_LIVE_TLS_PORT'];
  final livePort = int.tryParse(livePortStr ?? '');

  test(
    'Live Dart <-> Java 24 TLS 1.3 interop: 4-step tester, ALERT_PUBLISH, ACK_USER, Facility Report & REPORT_UPDATE',
    () async {
      final caBytes = await File('assets/certs/aegis-ca.crt').readAsBytes();
      final port = livePort!;

      // 1. Verify 4-step ConnectionTester against real Java aegis-server (pinned Internal Root CA)
      final testRes = await ConnectionTester.run(
        host: '127.0.0.1',
        port: port,
        caPemBytes: caBytes,
        deviceCode: 'DEV-A-F05-B-01',
        deviceSecret: 'device-demo-secret',
      );
      expect(testRes.ok, isTrue, reason: testRes.steps.map((s) => '${s.title}: ${s.detail}').join('\n'));
      expect(testRes.serverId, 'AEGIS-BLD-A');
      expect(testRes.steps.every((s) => s.status == StepStatus.passed), isTrue);

      // 2. Open real TLS device session & operator session
      final dev = await EbspTlsClient.connect(host: '127.0.0.1', port: port, caPemBytes: caBytes);
      final op = await EbspTlsClient.connect(host: '127.0.0.1', port: port, caPemBytes: caBytes);
      addTearDown(() async {
        await dev.close(sendLogout: true);
        await op.close(sendLogout: true);
      });

      await dev.hello(clientType: 'DEVICE', deviceId: 'DEV-A-F05-B-01');
      final devAuth = await dev.request('AUTH_DEVICE', const {
        'deviceCode': 'DEV-A-F05-B-01',
        'credential': 'device-demo-secret',
      });
      expect(devAuth.payload['ok'], isTrue);
      final deviceId = devAuth.payload['deviceId'].toString();
      expect(devAuth.payload['floorNumber'], 5);
      expect(devAuth.payload['zoneCode'], 'F05-B');

      await op.hello(clientType: 'OPERATOR');
      final opAuth = await op.request('AUTH_OPERATOR', const {
        'username': 'secops',
        'password': 'secops-demo-secret',
      });
      expect(opAuth.payload['ok'], isTrue);

      // 3. Operator publishes CRITICAL alert -> Device receives ALERT_PUSH -> sends ACK_RECEIVED & ACK_USER
      final alertPushFut = dev.unsolicitedFrames
          .firstWhere((e) => e.type == 'ALERT_PUSH')
          .timeout(const Duration(seconds: 6));
      final pub = await op.request('ALERT_PUBLISH', {
        'requestId': 'flutter-live-pub-1',
        'buildingId': 'AEGIS-BLD-A',
        'floorNumber': 5,
        'zoneCode': 'F05-B',
        'priority': 'CRITICAL',
        'category': 'FIRE_EVAC',
        'title': 'Live Interop CRITICAL Test',
        'instruction': 'Sơ tán thử nghiệm Dart <-> Java TLS',
        'simulation': true,
      });
      expect(pub.payload['ok'], isTrue);
      final alertId = pub.payload['alertId'].toString();

      final push = await alertPushFut;
      expect(push.payload['alertId'], alertId);
      expect(push.payload['priority'], 'CRITICAL');
      final deliveryId = push.payload['deliveryId'].toString();

      dev.send('ACK_RECEIVED', {
        'alertId': alertId,
        'revision': 1,
        'deliveryId': deliveryId,
        'deviceId': deviceId,
        'ackAt': EbspTlsClient.utcNowIso(),
      });
      final ackUserRes = await dev.request('ACK_USER', {
        'alertId': alertId,
        'revision': 1,
        'deliveryId': deliveryId,
        'deviceId': deviceId,
        'ackAt': EbspTlsClient.utcNowIso(),
      });
      expect(ackUserRes.payload['ok'], isTrue);

      // Verify Roll-Call shows userAcked >= 1
      final statusRes = await op.request('ALERT_STATUS', {'alertId': alertId});
      expect(statusRes.payload['ok'], isTrue);
      expect((statusRes.payload['userAcked'] as num).toInt(), greaterThanOrEqualTo(1));

      // 4. Device submits Facility Report for another room -> Operator updates RESOLVED -> Device receives live REPORT_UPDATE
      final reportPushFut = dev.unsolicitedFrames
          .firstWhere((e) => e.type == 'REPORT_UPDATE')
          .timeout(const Duration(seconds: 6));
      final repRes = await dev.request('DEVICE_SOS', {
        'deviceId': deviceId,
        'reportType': 'FACILITY',
        'category': 'NET_OUTAGE',
        'affectedFloor': 6,
        'affectedZone': 'F06-A',
        'affectedAsset': 'PC-06-03',
        'note': 'Live interop: máy PC-06-03 mất mạng LAN',
      });
      expect(repRes.payload['ok'], isTrue);
      expect(repRes.payload['reportType'], 'FACILITY');
      final reportId = repRes.payload['reportId'].toString();

      final updRes = await op.request('REPORT_STATUS_UPDATE', {
        'reportId': reportId,
        'status': 'RESOLVED',
        'operatorNote': 'Đã cắm lại dây switch phòng 6A',
      });
      expect(updRes.payload['ok'], isTrue);

      final reportPush = await reportPushFut;
      expect(reportPush.payload['report']['reportId'], reportId);
      expect(reportPush.payload['report']['status'], 'RESOLVED');
      expect(reportPush.payload['report']['operatorNote'], 'Đã cắm lại dây switch phòng 6A');

      // 5. Verify QR payload roundtrip matches live host
      final qr = OnboardingQrPayload(host: '127.0.0.1', port: port, deviceCode: 'DEV-A-F05-B-01');
      expect(OnboardingQrPayload.tryParse(qr.encode())!.port, port);
    },
    skip: livePort == null ? 'Set AEGIS_LIVE_TLS_PORT to run live Java interop test' : false,
  );
}
