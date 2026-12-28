import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

import 'package:aegis_app/core/models/field_report.dart';
import 'package:aegis_app/core/services/host_server_controller.dart';
import 'package:aegis_app/core/services/operator_engine.dart';
import 'package:aegis_app/core/services/post_incident_exporter.dart';

void main() {
  group('PostIncidentExporter (HTML escaping, Roll-Call summary & UTF-8 BOM CSV)', () {
    PostIncidentReportInput buildSampleInput({
      List<Map<String, dynamic>>? unconfirmed,
      String title = 'Cháy Tầng 5 <script>alert("xss")</script>',
      String? auditHash = '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08',
    }) {
      return PostIncidentReportInput(
        rollCall: RollCallResult(
          alertId: 'alert-fire-001',
          revision: 2,
          state: 'ACTIVE',
          targeted: 10,
          received: 9,
          userAcked: 8,
          failed: 1,
          unconfirmed: unconfirmed ??
              const [
                {
                  'deviceCode': 'DEV-A-F05-B-02<img src=x onerror=alert(1)>',
                  'floorNumber': 5,
                  'zoneCode': 'F05-B',
                  'zoneLabel': 'Phòng "Kỹ thuật" & Labs',
                  'state': 'FAILED',
                  'attempts': 4,
                },
              ],
        ),
        alert: ActiveAlertSummary(
          alertId: 'alert-fire-001',
          severity: 'CRITICAL',
          floor: 5,
          zone: 'F05-B',
          message: title,
          ts: '2026-12-28T09:00:00Z',
          targeted: 10,
          userAcknowledged: 8,
        ),
        sosReports: const [
          FieldReport(
            reportId: 'sos-fire-1',
            reportType: 'SOS',
            status: FieldReportStatus.escalated,
            deviceId: 'd-esp32',
            deviceCode: 'DEV-A-F05-A-02',
            floorNumber: 5,
            zoneCode: 'F05-A',
            zoneLabel: 'Hành lang T5',
            affectedFloor: 5,
            affectedZone: 'F05-A',
            affectedZoneLabel: 'Hành lang T5',
            affectedAsset: '',
            category: 'SENSOR_FIRE',
            note: 'KY-026 phát hiện lửa <b>nóng</b>, đã kích hoạt còi tại chỗ',
            at: '2026-12-28T08:59:30Z',
            updatedAt: '2026-12-28T09:00:00Z',
            updatedBy: 'secops',
            operatorNote: 'Đã Escalate sang CRITICAL <script>bad()</script>',
          ),
          FieldReport(
            reportId: 'sos-gas-2',
            reportType: 'SOS',
            status: FieldReportStatus.acknowledged,
            deviceId: 'd-esp32',
            deviceCode: 'DEV-A-F05-A-02',
            floorNumber: 5,
            zoneCode: 'F05-A',
            zoneLabel: 'Hành lang T5',
            affectedFloor: 5,
            affectedZone: 'F05-A',
            affectedZoneLabel: 'Hành lang T5',
            affectedAsset: '',
            category: 'SENSOR_GAS',
            note: 'MQ-2 đo vượt ngưỡng +420mV',
            at: '2026-12-28T08:59:45Z',
            updatedAt: '2026-12-28T09:00:10Z',
          ),
        ],
        facilityReports: const [
          FieldReport(
            reportId: 'fac-net-1',
            reportType: 'FACILITY',
            status: FieldReportStatus.resolved,
            deviceId: 'd-phone',
            deviceCode: 'DEV-A-F06-A-01',
            floorNumber: 6,
            zoneCode: 'F06-A',
            zoneLabel: 'Phòng 6A',
            affectedFloor: 6,
            affectedZone: 'F06-A',
            affectedZoneLabel: 'Phòng 6A',
            affectedAsset: 'PC-06-03, "Switch-A"',
            category: 'NET_OUTAGE',
            note: 'Mất mạng LAN phòng 6A, đã thử rút cắm lại',
            at: '2026-12-28T08:55:00Z',
            updatedAt: '2026-12-28T08:58:00Z',
            updatedBy: 'admin',
            operatorNote: 'Đã thay dây patch cord',
          ),
        ],
        auditHeadHash: auditHash,
        buildingId: 'AEGIS-BLD-A',
        operatorUsername: 'secops',
        serverHost: '192.168.1.50:9443',
        simulation: true,
        generatedAt: DateTime.utc(2026, 12, 28, 9, 15, 0),
      );
    }

    test('buildHtmlReport strictly escapes XSS payloads and renders Roll-Call, sensors, and SHA-256 seal', () {
      final html = PostIncidentExporter.buildHtmlReport(buildSampleInput());

      // Strict XSS defense
      expect(html, isNot(contains('<script>')));
      expect(html, isNot(contains('<img src=x')));
      expect(html, contains('&lt;script&gt;alert(&quot;xss&quot;)&lt;/script&gt;'));
      expect(html, contains('DEV-A-F05-B-02&lt;img src=x onerror=alert(1)&gt;'));
      expect(html, contains('Phòng &quot;Kỹ thuật&quot; &amp; Labs'));
      expect(html, contains('&lt;script&gt;bad()&lt;/script&gt;'));

      // Print button, SIMULATION banner, Roll-Call stats, sensors, Facility report & Audit seal
      expect(html, contains('window.print()'));
      expect(html, contains('SIMULATION / TRAINING ONLY'));
      expect(html, contains('alert-fire-001'));
      expect(html, contains('80.0%')); // 8/10 userAcked
      expect(html, contains('90.0%')); // 9/10 received
      expect(html, contains('🔥 CẢM BIẾN LỬA KY-026'));
      expect(html, contains('💨 CẢM BIẾN KHÍ MQ-2'));
      expect(html, contains('NET_OUTAGE'));
      expect(html, contains('9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08'));
    });

    test('buildHtmlReport renders 100% completion state when unconfirmed list is empty', () {
      final html = PostIncidentExporter.buildHtmlReport(buildSampleInput(unconfirmed: const []));
      expect(html, contains('100% thiết bị mục tiêu đã xác nhận'));
    });

    test('buildCsvReport starts with UTF-8 BOM and RFC 4180 escapes commas and quotes', () {
      final csv = PostIncidentExporter.buildCsvReport(buildSampleInput());

      expect(csv.startsWith('\uFEFF'), isTrue);
      expect(csv, contains('SUMMARY,AlertId,alert-fire-001'));
      expect(csv, contains('SUMMARY,Targeted,10'));
      expect(csv, contains('SUMMARY,AckReceived,9'));
      expect(csv, contains('SUMMARY,AckUser,8'));
      expect(csv, contains('SUMMARY,Failed,1'));
      expect(csv, contains('SUMMARY,AuditHeadHash,9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08'));
      expect(csv, contains('SOS,sos-fire-1,SENSOR_FIRE,🔥 CẢM BIẾN LỬA KY-026'));
      expect(csv, contains('SOS,sos-gas-2,SENSOR_GAS,💨 CẢM BIẾN KHÍ MQ-2'));
      // RFC 4180 double-quoted cell with comma + escaped internal quotes
      expect(csv, contains('"PC-06-03, ""Switch-A"""'));
      expect(csv, contains('"Mất mạng LAN phòng 6A, đã thử rút cắm lại"'));
    });

    test('saveHtmlReport and saveCsvReport write real UTF-8 files (with BOM bytes for CSV)', () async {
      final tmpDir = Directory.systemTemp.createTempSync('aegis_exporter_test_');
      addTearDown(() => tmpDir.deleteSync(recursive: true));

      final input = buildSampleInput();
      final htmlFile = await PostIncidentExporter.saveHtmlReport(input, targetDirectory: tmpDir);
      final csvFile = await PostIncidentExporter.saveCsvReport(input, targetDirectory: tmpDir);

      expect(htmlFile.existsSync(), isTrue);
      expect(csvFile.existsSync(), isTrue);
      expect(htmlFile.path.endsWith('.html'), isTrue);
      expect(csvFile.path.endsWith('.csv'), isTrue);

      final csvBytes = csvFile.readAsBytesSync();
      // UTF-8 BOM is 0xEF, 0xBB, 0xBF
      expect(csvBytes.sublist(0, 3), equals([0xEF, 0xBB, 0xBF]));
      expect(htmlFile.readAsStringSync(), contains('<!DOCTYPE html>'));
    });
  });

  group('HostServerController Pre-Flight 6-Green-Lights evaluator & parsers', () {
    test('evaluatePreFlightResults produces 6/6 green lights when all systems are healthy', () {
      final items = HostServerController.evaluatePreFlightResults(
        lanIps: const ['192.168.1.50'],
        certSans: const ['127.0.0.1', '192.168.1.50'],
        rootCaPresent: true,
        tcp9443Ok: true,
        bridgeOk: true,
        bridgeHaRole: 'PRIMARY',
        bridgeHaEpoch: 1,
        bridgeDbDialect: 'SQLITE',
        auditExecuted: true,
        auditValid: true,
        auditTotalRows: 120,
        auditChainedRows: 120,
        auditHeadHash: 'abcdef1234567890abcdef',
        web3dReachable: true,
        web3dStatusCode: 200,
        onlineDevices: 4,
        openSessions: 5,
        fleetCount: 0,
      );

      expect(items.length, 6);
      expect(items.every((e) => e.status == PreFlightStatus.pass), isTrue);
      expect(items[2].detail, contains('PRIMARY epoch=1'));
      expect(items[3].detail, contains('VALID (120/120'));
      expect(items[5].detail, contains('4 thiết bị đang ONLINE'));
    });

    test('evaluatePreFlightResults flags amber warnings and red failures accurately', () {
      final items = HostServerController.evaluatePreFlightResults(
        lanIps: const ['172.20.10.2'],
        certSans: const ['127.0.0.1', '192.168.1.50'],
        rootCaPresent: true,
        tcp9443Ok: true,
        bridgeOk: true,
        auditExecuted: true,
        auditValid: false,
        auditDetail: 'hash mismatch at seq=42',
        web3dReachable: false,
        onlineDevices: 0,
      );

      expect(items[0].status, PreFlightStatus.pass); // LAN IP found
      expect(items[1].status, PreFlightStatus.warn); // Hotspot IP missing from SAN
      expect(items[1].detail, contains('172.20.10.2'));
      expect(items[2].status, PreFlightStatus.pass); // TLS + Bridge up
      expect(items[3].status, PreFlightStatus.fail); // Audit broken
      expect(items[4].status, PreFlightStatus.fail); // Web 3D unreachable
      expect(items[5].status, PreFlightStatus.warn); // 0 online devices
    });

    test('extracts JSON from mixed stdout and parses Prometheus gauges', () {
      final parsed = HostServerController.tryExtractJsonObject(
        'WARNING: sqlite-jdbc native access\n{"valid":true,"totalRows":42,"chainedRows":42,"headHash":"deadbeef"}\n',
      );
      expect(parsed, isNotNull);
      expect(parsed!['valid'], isTrue);
      expect(parsed['totalRows'], 42);

      const prom = '''
# HELP aegis_devices_online Authenticated device sessions.
# TYPE aegis_devices_online gauge
aegis_devices_online 7
# TYPE aegis_sessions_open gauge
aegis_sessions_open 9
''';
      expect(HostServerController.parsePrometheusGauge(prom, 'aegis_devices_online'), 7);
      expect(HostServerController.parsePrometheusGauge(prom, 'aegis_sessions_open'), 9);
      expect(HostServerController.parsePrometheusGauge(prom, 'missing_metric'), isNull);
    });
  });
}
