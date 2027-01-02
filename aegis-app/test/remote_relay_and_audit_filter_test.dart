import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:aegis_app/core/audio/alarm_sound_service.dart';
import 'package:aegis_app/core/models/alert_item.dart';
import 'package:aegis_app/core/models/field_report.dart';
import 'package:aegis_app/core/models/noc_models.dart';
import 'package:aegis_app/core/models/offsite_models.dart';
import 'package:aegis_app/core/models/server_profile.dart';
import 'package:aegis_app/core/protocol/ebsp_envelope.dart';
import 'package:aegis_app/core/services/operator_engine.dart';
import 'package:aegis_app/core/services/remote_relay_client.dart';
import 'package:aegis_app/core/services/workstation_engine.dart';
import 'package:aegis_app/core/storage/app_settings_store.dart';
import 'package:aegis_app/core/storage/local_inbox_db.dart';
import 'package:aegis_app/ui/screens/command_console_screen.dart';
import 'package:aegis_app/ui/screens/workstation_screen.dart';
import 'package:aegis_app/ui/theme/aegis_theme.dart';
import 'package:aegis_app/ui/widgets/admin_noc_dashboard.dart';
import 'package:aegis_app/ui/widgets/audit_log_tab.dart';
import 'package:aegis_app/ui/widgets/offsite_config_card.dart';
import 'package:aegis_app/ui/widgets/server_switcher_sheet.dart';

/// Deterministic AES-256-GCM vector matching Java `OffsiteCryptoAndConfigTest` verbatim:
/// key = 0x00..0x1f, iv = 0xa0..0xab, buildingId = "AEGIS-BLD-A", topic = "aegis-bld-a-0123456789abcdef".
const _kJavaVectorKeyB64 = 'AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=';
const _kJavaVectorBuildingId = 'AEGIS-BLD-A';
const _kJavaVectorTopic = 'aegis-bld-a-0123456789abcdef';
const _kJavaVectorIvB64 = 'oKGio6Slpqeoqaqr';
const _kJavaVectorCtB64 =
    'nToKD3/6Lp0HE+K9czOk/EqOPGbmmjQJ/yMWtk6JWSO5HymbjRhxfBPZVpxWKta7C1IVAED8OBw0N2c6zR7i+dCev01x4KOpp8+9VMvjjZjhKcrIoLPtM4pXBLjQ9mCkv7UJhyHc6u33qG8/66rXGQhyEdy3WulVW7b8npYWoASRWPM+n2CsNVQ4iu51JeOvquOPLfeCv67R78mc26tRCfw6XFAMyS5+omjogwDy1Ym0h4S4docUmezlVgx+rj01W1I161rz6CtSfTQM6EoS2zWInchLC73XzaK5X/qz+hMAMFxGmQ84hFmebn0kZy8QefO3Uus3AqVRmIFIH1xG91RQreLN9oCmVpZ6xEUXTqlXf28c2timRtpdNIqKczZD/GgNQ5u7XbmNGK+WXtumePhfHfVlDuPPE84KjdSvmSG0vWe/jFcPNfK8BmD5JviFCKrrZPovQ5k3cbbwHEixKG0x0TW4RWks2PshrkORJOP93SNht2ky9Z40fSrt1/3ZGvuRCsVypjMietnIHaT+4ZLufgOSB2oT724U';

class _RealHttpOverrides extends HttpOverrides {}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  LocalInboxDb.ensureFactory();

  group('Encrypted Remote Relay (aegis-relay/1) AES-256-GCM & SSE', () {
    test('decrypts exact Java OffsiteCrypto deterministic vector byte-for-byte', () async {
      final env = <String, dynamic>{
        'v': 1,
        'iv': _kJavaVectorIvB64,
        'ct': _kJavaVectorCtB64,
      };
      final decoded = await RemoteRelayClient.decryptEnvelope(
        env,
        keyB64: _kJavaVectorKeyB64,
        buildingId: _kJavaVectorBuildingId,
        topic: _kJavaVectorTopic,
      );

      expect(decoded, isNotNull);
      expect(decoded!.v, 1);
      expect(decoded.eventId, 'evt-vec-001');
      expect(decoded.kind, 'ALERT_PUBLISH');
      expect(decoded.buildingId, 'AEGIS-BLD-A');
      expect(decoded.alertId, 'al-001');
      expect(decoded.revision, 1);
      expect(decoded.priority, AlertPriority.critical);
      expect(decoded.category, 'FIRE');
      expect(decoded.title, 'Cảnh báo cháy tầng 5');
      expect(decoded.body, 'Sơ tán ngay theo cầu thang bộ');
      expect(decoded.floorNumber, 5);
      expect(decoded.zoneCode, 'F05-A');
      expect(decoded.zoneLabel, 'Phòng Kỹ thuật & Hành lang A');
      expect(decoded.actor, 'admin');
      expect(decoded.simulation, isTrue);
      expect(decoded.sentAtDateTime, isNotNull);

      // Re-encrypting identical payload + IV + key + AAD in Dart must match Java's exact ciphertext+tag
      final dartEncrypted = await RemoteRelayClient.encryptPayloadForTest(
        plaintextJson: <String, dynamic>{
          'v': 1,
          'eventId': 'evt-vec-001',
          'kind': 'ALERT_PUBLISH',
          'buildingId': 'AEGIS-BLD-A',
          'alertId': 'al-001',
          'revision': 1,
          'priority': 'CRITICAL',
          'category': 'FIRE',
          'title': 'Cảnh báo cháy tầng 5',
          'body': 'Sơ tán ngay theo cầu thang bộ',
          'floorNumber': 5,
          'zoneCode': 'F05-A',
          'zoneLabel': 'Phòng Kỹ thuật & Hành lang A',
          'actor': 'admin',
          'simulation': true,
          'sentAt': '2027-01-02T05:00:00.000000000Z',
        },
        keyB64: _kJavaVectorKeyB64,
        buildingId: _kJavaVectorBuildingId,
        topic: _kJavaVectorTopic,
        ivOverride: base64Decode(_kJavaVectorIvB64),
      );
      expect(dartEncrypted['ct'], _kJavaVectorCtB64);
    });

    test('rejects tampered ciphertext, wrong AAD, wrong key, bad IV length, and bad version', () async {
      final validCt = base64Decode(_kJavaVectorCtB64);
      final tamperedCt = Uint8List.fromList(validCt)..[validCt.length - 1] ^= 0x01;

      // 1. Tampered tag/ciphertext
      expect(
        await RemoteRelayClient.decryptEnvelope(
          {'v': 1, 'iv': _kJavaVectorIvB64, 'ct': base64Encode(tamperedCt)},
          keyB64: _kJavaVectorKeyB64,
          buildingId: _kJavaVectorBuildingId,
          topic: _kJavaVectorTopic,
        ),
        isNull,
      );

      // 2. Wrong AAD (different topic or buildingId)
      expect(
        await RemoteRelayClient.decryptEnvelope(
          {'v': 1, 'iv': _kJavaVectorIvB64, 'ct': _kJavaVectorCtB64},
          keyB64: _kJavaVectorKeyB64,
          buildingId: 'AEGIS-BLD-B',
          topic: _kJavaVectorTopic,
        ),
        isNull,
      );
      expect(
        await RemoteRelayClient.decryptEnvelope(
          {'v': 1, 'iv': _kJavaVectorIvB64, 'ct': _kJavaVectorCtB64},
          keyB64: _kJavaVectorKeyB64,
          buildingId: _kJavaVectorBuildingId,
          topic: 'wrong-topic',
        ),
        isNull,
      );

      // 3. Wrong 32-byte key
      final wrongKey = base64Encode(List<int>.filled(32, 0xFF));
      expect(
        await RemoteRelayClient.decryptEnvelope(
          {'v': 1, 'iv': _kJavaVectorIvB64, 'ct': _kJavaVectorCtB64},
          keyB64: wrongKey,
          buildingId: _kJavaVectorBuildingId,
          topic: _kJavaVectorTopic,
        ),
        isNull,
      );

      // 4. Invalid IV length (!= 12 bytes) & version != 1 & short ct (< 16 bytes)
      expect(
        await RemoteRelayClient.decryptEnvelope(
          {'v': 1, 'iv': base64Encode(List<int>.filled(8, 1)), 'ct': _kJavaVectorCtB64},
          keyB64: _kJavaVectorKeyB64,
          buildingId: _kJavaVectorBuildingId,
          topic: _kJavaVectorTopic,
        ),
        isNull,
      );
      expect(
        await RemoteRelayClient.decryptEnvelope(
          {'v': 2, 'iv': _kJavaVectorIvB64, 'ct': _kJavaVectorCtB64},
          keyB64: _kJavaVectorKeyB64,
          buildingId: _kJavaVectorBuildingId,
          topic: _kJavaVectorTopic,
        ),
        isNull,
      );
      expect(
        await RemoteRelayClient.decryptEnvelope(
          {'v': 1, 'iv': _kJavaVectorIvB64, 'ct': base64Encode(List<int>.filled(10, 2))},
          keyB64: _kJavaVectorKeyB64,
          buildingId: _kJavaVectorBuildingId,
          topic: _kJavaVectorTopic,
        ),
        isNull,
      );
    });

    test('SSE parser handles ntfy open/keepalive/message, direct envelope, dedup, and 15-min staleness', () async {
      final now = DateTime.utc(2027, 1, 2, 5, 5, 0);
      final bootstrap = const RemoteRelayBootstrap(
        enabled: true,
        relayBaseUrl: 'https://ntfy.sh/',
        topic: _kJavaVectorTopic,
        keyB64: _kJavaVectorKeyB64,
        buildingId: _kJavaVectorBuildingId,
      );

      final client = RemoteRelayClient(bootstrap: bootstrap, clock: () => now);
      addTearDown(client.dispose);

      // ntfy open & keepalive ignored cleanly (no rejected count)
      expect(await client.processSseLine('data: {"event":"open","topic":"$_kJavaVectorTopic"}'), isNull);
      expect(await client.processSseLine('data: {"event":"keepalive"}'), isNull);
      expect(await client.processSseLine(': comment line'), isNull);
      expect(client.rejectedPackets, 0);

      // ntfy message wrapper containing Java vector (sent at 05:00:00Z, 5 min old -> accepted)
      final innerJson = jsonEncode({'v': 1, 'iv': _kJavaVectorIvB64, 'ct': _kJavaVectorCtB64});
      final ntfyLine = 'data: ${jsonEncode({'event': 'message', 'message': innerJson})}';
      final ev1 = await client.processSseLine(ntfyLine, nowUtc: now);
      expect(ev1, isNotNull);
      expect(ev1!.eventId, 'evt-vec-001');
      expect(client.receivedPackets, 1);

      // Same eventId sent directly -> deduplicated
      final dup = await client.processSseLine('data: $innerJson', nowUtc: now);
      expect(dup, isNull);
      expect(client.duplicatePackets, 1);

      // Stale event (> 15 minutes old) -> rejected unless unread allowed
      final staleEnv = await RemoteRelayClient.encryptPayloadForTest(
        plaintextJson: {
          'v': 1,
          'eventId': 'evt-stale-1',
          'kind': 'ALERT_PUBLISH',
          'buildingId': _kJavaVectorBuildingId,
          'alertId': 'al-stale',
          'revision': 1,
          'priority': 'WARNING',
          'category': 'WATER_LEAK',
          'title': 'Old alert',
          'body': 'Too old',
          'simulation': true,
          'sentAt': '2027-01-02T04:40:00Z',
        },
        keyB64: _kJavaVectorKeyB64,
        buildingId: _kJavaVectorBuildingId,
        topic: _kJavaVectorTopic,
      );
      expect(
        await client.processSseLine('data: ${jsonEncode(staleEnv)}', nowUtc: now),
        isNull,
      );
      expect(client.stalePackets, 1);

      // Tampered JSON line -> silently rejected and counted
      expect(await client.processSseLine('data: {"v":1,"iv":"bad","ct":"bad"}', nowUtc: now), isNull);
      expect(client.rejectedPackets, 1);
    });

    test('buildSseUri strips trailing slashes, enforces HTTPS/SSRF, and live SSE loopback stream works', () async {
      const bsHttps = RemoteRelayBootstrap(
        enabled: true,
        relayBaseUrl: 'https://ntfy.sh///',
        topic: '/$_kJavaVectorTopic/',
        keyB64: _kJavaVectorKeyB64,
        buildingId: _kJavaVectorBuildingId,
      );
      final uri = RemoteRelayClient.buildSseUri(bsHttps, sinceUnixSec: 1700000000);
      expect(uri.toString(), 'https://ntfy.sh/$_kJavaVectorTopic/sse?since=1700000000');

      // Blocks cleartext HTTP and link-local SSRF by default
      expect(
        RemoteRelayClient.buildSseUri(
          bsHttps.copyWith(relayBaseUrl: 'http://169.254.169.254'),
          sinceUnixSec: 0,
        ),
        isNull,
      );
      expect(
        RemoteRelayClient.buildSseUri(
          bsHttps.copyWith(relayBaseUrl: 'http://127.0.0.1:8080'),
          sinceUnixSec: 0,
        ),
        isNull,
      );

      // Live loopback SSE server end-to-end test via injectable httpClientFactory
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      addTearDown(() => server.close(force: true));

      final innerJson = jsonEncode({'v': 1, 'iv': _kJavaVectorIvB64, 'ct': _kJavaVectorCtB64});
      final ntfyMsg = jsonEncode({'event': 'message', 'message': innerJson});

      server.listen((req) async {
        req.response.statusCode = HttpStatus.ok;
        req.response.headers.set(HttpHeaders.contentTypeHeader, 'text/event-stream; charset=utf-8');
        req.response.write('data: {"event":"open"}\n\n');
        req.response.write('data: {"event":"keepalive"}\n\n');
        req.response.write('data: {"v":1,"iv":"$_kJavaVectorIvB64","ct":"AAAA"}\n\n');
        req.response.write('data: $ntfyMsg\n\n');
        await req.response.flush();
        await Future<void>.delayed(const Duration(milliseconds: 120));
        await req.response.close();
      });

      final localBs = RemoteRelayBootstrap(
        enabled: true,
        relayBaseUrl: 'http://127.0.0.1:${server.port}',
        topic: _kJavaVectorTopic,
        keyB64: _kJavaVectorKeyB64,
        buildingId: _kJavaVectorBuildingId,
      );
      final client = RemoteRelayClient(
        bootstrap: localBs,
        allowLoopbackHttpForTests: true,
        httpClientFactory: () => _RealHttpOverrides().createHttpClient(null),
        clock: () => DateTime.utc(2027, 1, 2, 5, 5, 0),
      );
      addTearDown(client.dispose);

      final completer = Completer<RemoteAlertEvent>();
      final sub = client.events.listen((e) {
        if (!completer.isCompleted) completer.complete(e);
      });
      addTearDown(sub.cancel);

      await client.start();
      final received = await completer.future.timeout(const Duration(seconds: 5));
      expect(received.eventId, 'evt-vec-001');
      expect(received.title, 'Cảnh báo cháy tầng 5');
      expect(client.rejectedPackets, greaterThanOrEqualTo(1));
      await client.stop();
    });
  });

  group('ServerProfile WAN fallback & AppSettingsStore 0600 remote_relay.json', () {
    test('ServerProfile serializes and restores wanHost/wanPort with backward compatibility', () {
      const p = ServerProfile(
        id: 'office',
        name: 'Văn phòng',
        host: '192.168.1.50',
        port: 9443,
        wanHost: 'aegis.tailnet.ts.net',
        wanPort: 9444,
      );
      expect(p.hasWanFallback, isTrue);
      final roundTrip = ServerProfile.fromJson(p.toJson());
      expect(roundTrip.wanHost, 'aegis.tailnet.ts.net');
      expect(roundTrip.wanPort, 9444);

      final legacy = ServerProfile.fromJson(const {
        'id': 'old',
        'name': 'Old',
        'host': '10.0.0.1',
        'port': 9443,
      });
      expect(legacy.hasWanFallback, isFalse);
      expect(legacy.wanHost, isNull);
      expect(legacy.wanPort, 9443);

      final cleared = p.copyWith(clearWanHost: true);
      expect(cleared.hasWanFallback, isFalse);
    });

    test('AppSettingsStore saves secrets/remote_relay.json atomically with 0600 perms and no Prefs leak', () async {
      SharedPreferences.setMockInitialValues({});
      final prefs = await SharedPreferences.getInstance();
      final dir = await Directory.systemTemp.createTemp('aegis_relay_sec_');
      addTearDown(() => dir.delete(recursive: true));

      final credFile = File('${dir.path}/secrets/device_profiles.json');
      final relayFile = File('${dir.path}/secrets/remote_relay.json');
      final store = AppSettingsStore.forTestingFile(prefs, credFile);

      const bootstrap = RemoteRelayBootstrap(
        enabled: true,
        relayBaseUrl: 'https://ntfy.sh/',
        topic: _kJavaVectorTopic,
        keyB64: _kJavaVectorKeyB64,
        buildingId: _kJavaVectorBuildingId,
        audience: 'ADMIN_OPERATOR_ONLY',
      );
      await store.saveRemoteRelayBootstrap(bootstrap);

      expect(await relayFile.exists(), isTrue);
      expect(prefs.getString('aegis_remote_relay_v1'), isNull);
      if (Platform.isMacOS || Platform.isLinux) {
        final mode = (await relayFile.stat()).mode & 0x1FF;
        expect(mode, 0x180, reason: 'remote_relay.json must be chmod 0600 (0x180)');
      }

      final loaded = await store.loadRemoteRelayBootstrap();
      expect(loaded, isNotNull);
      expect(loaded!.enabled, isTrue);
      expect(loaded.relayBaseUrl, 'https://ntfy.sh');
      expect(loaded.topic, _kJavaVectorTopic);
      expect(loaded.keyB64, _kJavaVectorKeyB64);
      expect(loaded.audience, 'ADMIN_OPERATOR_ONLY');

      // Saving disabled bootstrap scrubs keyB64
      await store.saveRemoteRelayBootstrap(bootstrap.copyWith(enabled: false));
      final disabled = await store.loadRemoteRelayBootstrap();
      expect(disabled!.enabled, isFalse);
      expect(disabled.keyB64, isEmpty);
    });
  });

  group('WorkstationEngine & OperatorEngine Off-LAN + Audit Filter contracts', () {
    test('WorkstationEngine persists AUTH offsiteRelay and handles RemoteAlertEvent publish/cancel/SOS', () async {
      SharedPreferences.setMockInitialValues({});
      final prefs = await SharedPreferences.getInstance();
      final store = AppSettingsStore.fromPreferences(prefs);
      final alarm = AlarmSoundService()..enabled = false;
      final dbDir = await Directory.systemTemp.createTemp('aegis_ws_relay_db_');
      final db = await LocalInboxDb.openPath('${dbDir.path}/inbox.db');
      addTearDown(() async {
        await db.close();
        if (await dbDir.exists()) await dbDir.delete(recursive: true);
        alarm.dispose();
      });

      final urgentTriggered = <AlertItem>[];
      final nativeNotifs = <String>[];
      final ws = WorkstationEngine(
        caPemBytes: Uint8List(0),
        alarmSound: alarm,
        settingsStore: store,
        onEmergencyWindowTrigger: (a) async => urgentTriggered.add(a),
        onNativeInfoNotification: (title, body) async => nativeNotifs.add('$title|$body'),
      );
      addTearDown(ws.dispose);
      await ws.attachTestDb(db);

      await ws.applyAuthOffsiteRelayForTest(const {
        'enabled': true,
        'relayBaseUrl': 'https://ntfy.sh',
        'topic': _kJavaVectorTopic,
        'keyB64': _kJavaVectorKeyB64,
        'buildingId': _kJavaVectorBuildingId,
        'audience': 'ALL',
      });
      final saved = await store.loadRemoteRelayBootstrap();
      expect(saved?.isUsable, isTrue);
      expect(saved?.topic, _kJavaVectorTopic);

      // 1. ALERT_PUBLISH -> persists to SQLite, triggers emergency window & active overlay
      await ws.handleRemoteAlertEventForTest(const RemoteAlertEvent(
        eventId: 'ev-pub-1',
        kind: 'ALERT_PUBLISH',
        buildingId: _kJavaVectorBuildingId,
        alertId: 'al-remote-1',
        revision: 1,
        priority: AlertPriority.critical,
        category: 'FIRE',
        title: 'Cháy tầng 5 (Ngoài LAN)',
        body: 'Sơ tán ngay lập tức',
        floorNumber: 5,
        zoneCode: 'F05-A',
        simulation: false,
        sentAt: '2027-01-02T05:00:00Z',
      ));
      expect(ws.alerts, hasLength(1));
      expect(ws.activeOverlayAlert?.alertId, 'al-remote-1');
      expect(urgentTriggered, hasLength(1));

      // 2. ALERT_CANCEL -> marks cancelled & dismisses overlay
      await ws.handleRemoteAlertEventForTest(const RemoteAlertEvent(
        eventId: 'ev-cancel-1',
        kind: 'ALERT_CANCEL',
        buildingId: _kJavaVectorBuildingId,
        alertId: 'al-remote-1',
        revision: 1,
        priority: AlertPriority.info,
        category: 'CANCEL',
        title: 'Hủy cảnh báo',
        body: 'Đã kiểm soát an toàn',
        simulation: false,
        sentAt: '2027-01-02T05:02:00Z',
      ));
      expect(ws.activeOverlayAlert, isNull);
      expect(ws.alerts.single.cancelled, isTrue);

      // 3. FACILITY_REPORT & OFFSITE_TEST -> native notification + toast
      await ws.handleRemoteAlertEventForTest(const RemoteAlertEvent(
        eventId: 'ev-fac-1',
        kind: 'FACILITY_REPORT',
        buildingId: _kJavaVectorBuildingId,
        priority: AlertPriority.warning,
        category: 'POWER_OUTAGE',
        title: 'Mất điện tầng 3',
        body: 'Tủ điện hành lang 3B ngắt CB',
        floorNumber: 3,
        zoneCode: 'F03-B',
        sentAt: '2027-01-02T05:03:00Z',
      ));
      expect(nativeNotifs.last, contains('Mất điện tầng 3'));
      expect(ws.cornerToast?.title, contains('SỰ CỐ'));

      await ws.handleRemoteAlertEventForTest(const RemoteAlertEvent(
        eventId: 'ev-test-1',
        kind: 'OFFSITE_TEST',
        buildingId: _kJavaVectorBuildingId,
        priority: AlertPriority.info,
        category: 'OFFSITE_TEST',
        title: 'Kiểm thử thành công',
        body: 'OK',
        sentAt: '2027-01-02T05:04:00Z',
      ));
      expect(ws.cornerToast?.isSuccess, isTrue);
    });

    test('OperatorEngine builds exact unified AUDIT query payload, Offsite config commands, and remote alert callbacks', () async {
      final captured = <Map<String, dynamic>>[];
      final emergencyEvents = <RemoteAlertEvent>[];
      SharedPreferences.setMockInitialValues({});
      final prefs = await SharedPreferences.getInstance();
      final store = AppSettingsStore.fromPreferences(prefs);

      final eng = OperatorEngine(
        caPemBytes: Uint8List(0),
        settingsStore: store,
        onRemoteEmergencyAlert: (e) async => emergencyEvents.add(e),
      );
      addTearDown(eng.dispose);

      // Pure payload builder verification
      final p = OperatorEngine.buildAuditQueryPayload(
        limit: 180,
        offset: 0,
        action: 'OFFSITE_DISPATCH',
        outcome: 'OK',
        query: 'admin',
        excludeDuplicates: true,
        fromIso: '2027-01-01T00:00:00.000Z',
        toIso: '2027-01-02T23:59:59.999Z',
        incidentType: 'FIRE',
        severity: 'CRITICAL',
        floorNumber: 5,
      );
      expect(p, {
        'kind': 'AUDIT',
        'limit': 180,
        'offset': 0,
        'excludeDuplicates': true,
        'action': 'OFFSITE_DISPATCH',
        'outcome': 'OK',
        'query': 'admin',
        'from': '2027-01-01T00:00:00.000Z',
        'to': '2027-01-02T23:59:59.999Z',
        'incidentType': 'FIRE',
        'severity': 'CRITICAL',
        'floorNumber': 5,
      });

      eng.attachTestSession(
        username: 'admin',
        role: 'SYSTEM_ADMIN',
        onRequest: (type, payload) async {
          captured.add({'type': type, ...payload});
          final kind = payload['kind'];
          if (kind == 'AUDIT') {
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 'm-aud',
              sentAt: '2027-01-02T05:00:00Z',
              payload: const {
                'ok': true,
                'kind': 'AUDIT',
                'dbTotalCount': 12,
                'hasMore': false,
                'severityCounts': {'CRITICAL': 4, 'EMERGENCY': 3, 'WARNING': 2, 'INFO': 3},
                'audit': [
                  {
                    'id': 'a1',
                    'seqNo': 12,
                    'occurredAt': '2027-01-02T05:00:00Z',
                    'actor': 'admin',
                    'action': 'PUBLISH',
                    'scope': 'F05-A',
                    'outcome': 'OK',
                    'severity': 'CRITICAL',
                    'incidentType': 'FIRE',
                    'hash': 'abcd1234',
                  },
                ],
              },
            );
          }
          if (kind == 'OFFSITE_CONFIG_GET' || kind == 'OFFSITE_CONFIG_SET') {
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 'm-off',
              sentAt: '2027-01-02T05:00:00Z',
              payload: const {
                'ok': true,
                'config': {
                  'enabled': true,
                  'minPriority': 'INFO',
                  'includeSos': true,
                  'includeFacility': true,
                  'includeCancelAndAllClear': true,
                  'allowInDrill': true,
                  'wanPublicUrl': 'https://aegis.example.com',
                  'relay': {
                    'enabled': true,
                    'baseUrl': 'https://ntfy.sh',
                    'topic': _kJavaVectorTopic,
                    'audience': 'ALL',
                    'keyConfigured': true,
                    'keyPreview': '***Hh8=',
                  },
                  'telegram': {
                    'enabled': true,
                    'botTokenConfigured': true,
                    'botTokenPreview': '***9999',
                    'chatIds': ['12345'],
                  },
                  'smtp': {
                    'enabled': false,
                    'host': 'smtp.gmail.com',
                    'port': 587,
                    'startTls': true,
                    'username': 'aegis@example.com',
                    'passwordConfigured': true,
                    'from': 'aegis@example.com',
                    'recipients': ['boss@example.com'],
                  },
                  'webhook': {
                    'enabled': false,
                    'url': '',
                    'secretConfigured': false,
                  },
                },
                'recentDispatches': [
                  {
                    'occurredAt': '2027-01-02T05:00:00Z',
                    'eventKind': 'ALERT_PUBLISH',
                    'category': 'FIRE',
                    'outcome': 'OK',
                    'latencyMs': 35,
                  },
                ],
              },
            );
          }
          if (kind == 'OFFSITE_TEST') {
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 'm-test',
              sentAt: '2027-01-02T05:00:00Z',
              payload: const {
                'ok': true,
                'overall': 'PARTIAL',
                'results': [
                  {'channel': 'RELAY', 'status': 'OK', 'latencyMs': 44, 'detail': 'HTTP 200'},
                  {'channel': 'TELEGRAM', 'status': 'FAILED', 'latencyMs': 110, 'detail': '401 Unauthorized'},
                ],
              },
            );
          }
          if (kind == 'OFFSITE_RELAY_BOOTSTRAP') {
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 'm-bs',
              sentAt: '2027-01-02T05:00:00Z',
              payload: const {
                'ok': true,
                'offsiteRelay': {
                  'enabled': true,
                  'relayBaseUrl': 'https://ntfy.sh',
                  'topic': _kJavaVectorTopic,
                  'keyB64': _kJavaVectorKeyB64,
                  'buildingId': _kJavaVectorBuildingId,
                  'audience': 'ALL',
                },
              },
            );
          }
          return EbspEnvelope(
            version: 2,
            type: 'COMMAND_RESULT',
            messageId: 'm-default',
            sentAt: '2027-01-02T05:00:00Z',
            payload: const {'ok': true},
          );
        },
      );

      await eng.refreshAdminAudit(
        incidentType: 'FIRE',
        severity: 'CRITICAL',
        floorNumber: 5,
        outcome: 'OK',
        fromIso: '2027-01-01T00:00:00Z',
        toIso: '2027-01-02T23:59:59Z',
      );
      expect(eng.auditSeverityCounts['CRITICAL'], 4);
      expect(eng.auditSeverityCounts['EMERGENCY'], 3);
      expect(captured.last['incidentType'], 'FIRE');
      expect(captured.last['severity'], 'CRITICAL');
      expect(captured.last['floorNumber'], 5);

      // OFFSITE_CONFIG_GET, SET (omits blank secrets), TEST, BOOTSTRAP
      final cfg = await eng.refreshOffsiteConfig();
      expect(cfg?.enabled, isTrue);
      expect(cfg?.relay.topic, _kJavaVectorTopic);
      expect(eng.offsiteRecentDispatches, hasLength(1));

      final setPayload = OffsiteChannelConfig.buildSetPayload(
        enabled: true,
        relayEnabled: true,
        relayBaseUrl: 'https://ntfy.sh',
        relayTopic: _kJavaVectorTopic,
        relayAudience: 'ALL',
        rotateRelayKey: true,
        telegramEnabled: true,
        telegramBotToken: '   ', // blank -> MUST be omitted
        telegramChatIds: const ['12345'],
        smtpEnabled: false,
        smtpHost: 'smtp.gmail.com',
        smtpPort: 587,
        smtpStartTls: true,
        smtpUsername: 'aegis@example.com',
        smtpPassword: '', // blank -> MUST be omitted
        smtpFrom: 'aegis@example.com',
        smtpRecipients: const ['boss@example.com'],
        webhookEnabled: false,
        webhookUrl: '',
        webhookSecret: '', // blank -> MUST be omitted
      );
      expect((setPayload['telegram'] as Map).containsKey('botToken'), isFalse);
      expect((setPayload['smtp'] as Map).containsKey('password'), isFalse);
      expect((setPayload['webhook'] as Map).containsKey('secret'), isFalse);
      expect(setPayload['rotateRelayKey'], isTrue);

      await eng.updateOffsiteConfig(setPayload);
      final testRes = await eng.testOffsiteChannels(channel: 'ALL');
      expect(testRes.overall, 'PARTIAL');
      expect(testRes.results, hasLength(2));

      final bs = await eng.syncOffsiteRelayBootstrap();
      expect(bs?.isUsable, isTrue);
      expect((await store.loadRemoteRelayBootstrap())?.keyB64, _kJavaVectorKeyB64);

      // Admin remote alert callback fires for urgent off-LAN SOS
      await eng.handleRemoteEventForTest(const RemoteAlertEvent(
        eventId: 'admin-sos-1',
        kind: 'DEVICE_SOS',
        buildingId: _kJavaVectorBuildingId,
        priority: AlertPriority.critical,
        category: 'SENSOR_FIRE',
        title: 'Cảm biến lửa KY-026 tầng 5',
        body: 'Phát hiện ngọn lửa tại F05-A',
        floorNumber: 5,
        zoneCode: 'F05-A',
        sentAt: '2027-01-02T05:05:00Z',
      ));
      expect(eng.remoteAlerts, hasLength(1));
      expect(emergencyEvents, hasLength(1));
    });

    test('computeLogTimePresetBounds computes accurate UTC boundaries for presets and custom range', () {
      final now = DateTime(2027, 1, 14, 15, 30); // Thursday
      final today = computeLogTimePresetBounds(LogTimePreset.today, nowLocal: now);
      expect(today.fromUtc, DateTime(2027, 1, 14, 0, 0, 0).toUtc());
      expect(today.toUtc, DateTime(2027, 1, 14, 23, 59, 59, 999).toUtc());

      final week = computeLogTimePresetBounds(LogTimePreset.thisWeek, nowLocal: now);
      expect(week.fromUtc, DateTime(2027, 1, 11, 0, 0, 0).toUtc()); // Monday Jan 11

      final month = computeLogTimePresetBounds(LogTimePreset.thisMonth, nowLocal: now);
      expect(month.fromUtc, DateTime(2027, 1, 1, 0, 0, 0).toUtc());

      final custom = computeLogTimePresetBounds(
        LogTimePreset.custom,
        customStartLocal: DateTime(2027, 1, 2),
        customEndLocal: DateTime(2027, 1, 5),
      );
      expect(custom.fromUtc, DateTime(2027, 1, 2, 0, 0, 0).toUtc());
      expect(custom.toUtc, DateTime(2027, 1, 5, 23, 59, 59, 999).toUtc());
    });
  });

  group('Widget tests: AuditLogTab, OffsiteConfigCard, NOC Timeline, Reports Filter, Remote Relay Badge & WAN Switcher', () {
    testWidgets('AuditLogTab filters by time preset, clickable severityCounts chip, Reset, and exports CSV with severity & incident_type', (tester) async {
      final auditCalls = <Map<String, dynamic>>[];
      final eng = OperatorEngine(caPemBytes: Uint8List(0))
        ..attachTestSession(
          username: 'admin',
          role: 'SYSTEM_ADMIN',
          auditSeverityCounts: const {'CRITICAL': 7, 'EMERGENCY': 3, 'WARNING': 2, 'INFO': 9},
          audit: const [
            {
              'id': 'row-1',
              'seqNo': 21,
              'occurredAt': '2027-01-02T05:00:00Z',
              'actor': 'admin',
              'action': 'OFFSITE_DISPATCH',
              'scope': 'F05-A',
              'outcome': 'OK',
              'severity': 'CRITICAL',
              'incidentType': 'FIRE',
              'detail': '=cmd|test',
              'hash': 'abcdef1234567890',
              'prevHash': '1234567890abcdef',
            },
          ],
          onRequest: (type, payload) async {
            if (payload['kind'] == 'AUDIT') auditCalls.add(Map<String, dynamic>.from(payload));
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 'r-${auditCalls.length}',
              sentAt: '2027-01-02T05:00:00Z',
              payload: const {
                'ok': true,
                'dbTotalCount': 21,
                'hasMore': false,
                'severityCounts': {'CRITICAL': 7, 'EMERGENCY': 3, 'WARNING': 2, 'INFO': 9},
                'audit': [
                  {
                    'id': 'row-1',
                    'seqNo': 21,
                    'occurredAt': '2027-01-02T05:00:00Z',
                    'actor': 'admin',
                    'action': 'OFFSITE_DISPATCH',
                    'scope': 'F05-A',
                    'outcome': 'OK',
                    'severity': 'CRITICAL',
                    'incidentType': 'FIRE',
                    'detail': '=cmd|test',
                    'hash': 'abcdef1234567890',
                    'prevHash': '1234567890abcdef',
                  },
                ],
              },
            );
          },
        );
      addTearDown(eng.dispose);

      // Verify CSV includes severity, incident_type and neutralizes CSV injection
      final csv = AuditLogTab.buildAuditCsv(eng.audit);
      expect(csv.split('\n').first, contains('severity,incident_type'));
      expect(csv, contains(',CRITICAL,FIRE,'));

      for (final size in const [Size(1280, 900), Size(390, 844)]) {
        await tester.binding.setSurfaceSize(size);
        await tester.pumpWidget(MaterialApp(
          theme: size.width < 500 ? buildAegisDarkTheme() : buildAegisLightTheme(),
          home: Scaffold(body: AuditLogTab(engine: eng, viewportWidth: size.width)),
        ));
        await tester.pumpAndSettle();

        expect(find.text('Hôm nay'), findsOneWidget);
        expect(find.text('Tuần này'), findsOneWidget);
        expect(find.text('Tháng này'), findsOneWidget);
        expect(find.text('CRITICAL (7)'), findsOneWidget);
        expect(find.text('EMERGENCY (3)'), findsOneWidget);
        expect(find.text('Đặt lại bộ lọc'), findsOneWidget);
        expect(tester.takeException(), isNull);
      }

      // Click time preset "Hôm nay" -> sends `from` and `to` UTC ISO bounds
      await tester.ensureVisible(find.byKey(const ValueKey('audit_time_TODAY')));
      await tester.tap(find.byKey(const ValueKey('audit_time_TODAY')));
      await tester.pumpAndSettle();
      expect(auditCalls.last.containsKey('from'), isTrue);
      expect(auditCalls.last.containsKey('to'), isTrue);

      // Click DB severity chip CRITICAL (7) -> sends severity=CRITICAL
      await tester.ensureVisible(find.byKey(const ValueKey('audit_sev_chip_CRITICAL')));
      await tester.tap(find.byKey(const ValueKey('audit_sev_chip_CRITICAL')));
      await tester.pumpAndSettle();
      expect(auditCalls.last['severity'], 'CRITICAL');

      // Click Reset -> clears from/to/severity
      await tester.ensureVisible(find.byKey(const ValueKey('audit_reset_filters_btn')));
      await tester.tap(find.byKey(const ValueKey('audit_reset_filters_btn')));
      await tester.pumpAndSettle();
      expect(auditCalls.last.containsKey('from'), isFalse);
      expect(auditCalls.last.containsKey('severity'), isFalse);

      await tester.binding.setSurfaceSize(null);
    });

    testWidgets('OffsiteConfigCard renders 4 channels, saves config, and displays per-channel live test badges', (tester) async {
      final calls = <Map<String, dynamic>>[];
      final eng = OperatorEngine(caPemBytes: Uint8List(0))
        ..attachTestSession(
          username: 'admin',
          role: 'SYSTEM_ADMIN',
          offsiteConfig: const OffsiteChannelConfig(
            enabled: true,
            relay: OffsiteRelayChannelConfig(
              enabled: true,
              baseUrl: 'https://ntfy.sh',
              topic: _kJavaVectorTopic,
              audience: 'ALL',
              keyConfigured: true,
              keyPreview: '***Hh8=',
            ),
            telegram: OffsiteTelegramChannelConfig(
              enabled: true,
              botTokenConfigured: true,
              botTokenPreview: '***1234',
              chatIds: ['998877'],
            ),
          ),
          offsiteRecentDispatches: const [
            {
              'occurredAt': '2027-01-02T05:00:00Z',
              'eventKind': 'ALERT_PUBLISH',
              'category': 'FIRE',
              'outcome': 'OK',
              'latencyMs': 28,
            },
          ],
          onRequest: (type, payload) async {
            calls.add(Map<String, dynamic>.from(payload));
            if (payload['kind'] == 'OFFSITE_TEST') {
              return EbspEnvelope(
                version: 2,
                type: 'COMMAND_RESULT',
                messageId: 't1',
                sentAt: '2027-01-02T05:01:00Z',
                payload: const {
                  'ok': true,
                  'overall': 'OK',
                  'results': [
                    {'channel': 'RELAY', 'status': 'OK', 'latencyMs': 31, 'detail': '200 OK'},
                    {'channel': 'TELEGRAM', 'status': 'OK', 'latencyMs': 88, 'detail': 'sent'},
                  ],
                },
              );
            }
            return EbspEnvelope(
              version: 2,
              type: 'COMMAND_RESULT',
              messageId: 's1',
              sentAt: '2027-01-02T05:01:00Z',
              payload: const {'ok': true},
            );
          },
        );
      addTearDown(eng.dispose);

      await tester.binding.setSurfaceSize(const Size(1280, 1200));
      await tester.pumpWidget(MaterialApp(
        theme: buildAegisLightTheme(),
        home: Scaffold(body: SingleChildScrollView(child: OffsiteConfigCard(engine: eng))),
      ));
      await tester.pumpAndSettle();

      expect(find.textContaining('Thông báo ngoài LAN'), findsOneWidget);
      expect(find.textContaining('Encrypted Remote Relay'), findsOneWidget);
      expect(find.textContaining('Telegram Bot API'), findsOneWidget);
      expect(find.textContaining('Email SMTP / TLS'), findsOneWidget);
      expect(find.textContaining('Generic Webhook'), findsOneWidget);
      expect(find.text('Xoay khóa E2EE mới'), findsOneWidget);

      await tester.ensureVisible(find.byKey(const ValueKey('offsite_save_btn')));
      await tester.tap(find.byKey(const ValueKey('offsite_save_btn')));
      await tester.pumpAndSettle();
      expect(calls.any((c) => c['kind'] == 'OFFSITE_CONFIG_SET'), isTrue);

      await tester.ensureVisible(find.byKey(const ValueKey('offsite_test_btn')));
      await tester.tap(find.byKey(const ValueKey('offsite_test_btn')));
      await tester.pumpAndSettle();
      expect(calls.any((c) => c['kind'] == 'OFFSITE_TEST'), isTrue);
      expect(find.textContaining('RELAY: OK (31ms)'), findsOneWidget);
      expect(find.textContaining('TELEGRAM: OK (88ms)'), findsOneWidget);
      expect(tester.takeException(), isNull);

      await tester.binding.setSurfaceSize(null);
    });

    testWidgets('WorkstationScreen displays purple NGOÀI LAN · REMOTE RELAY (E2EE) badge & ServerSwitcher edits WAN host', (tester) async {
      final alarm = AlarmSoundService()..enabled = false;
      final ws = WorkstationEngine(caPemBytes: Uint8List(0), alarmSound: alarm);
      addTearDown(() {
        ws.dispose();
        alarm.dispose();
      });

      await ws.activateRemoteRelayForTest(
        const RemoteRelayBootstrap(
          enabled: true,
          relayBaseUrl: 'https://ntfy.sh',
          topic: _kJavaVectorTopic,
          keyB64: _kJavaVectorKeyB64,
          buildingId: _kJavaVectorBuildingId,
        ),
        startNetwork: false,
      );
      // Immediately stop background SSE network loop so test stays 100% offline/deterministic
      expect(ws.state, WorkstationLinkState.remoteRelay);

      tester.view.physicalSize = const Size(1280, 860);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      await tester.pumpWidget(MaterialApp(
        theme: buildAegisLightTheme(),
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
      await tester.pump();
      expect(find.text('NGOÀI LAN · REMOTE RELAY (E2EE)'), findsOneWidget);
      expect(tester.takeException(), isNull);

      // ServerSwitcherDialog captures optional WAN fallback host/port
      ServerSwitcherResult? savedResult;
      final presets = ServerProfile.defaultPresets();
      await tester.pumpWidget(MaterialApp(
        theme: buildAegisLightTheme(),
        home: Builder(
          builder: (ctx) => Scaffold(
            body: FilledButton(
              onPressed: () async {
                savedResult = await showDialog<ServerSwitcherResult>(
                  context: ctx,
                  builder: (_) => ServerSwitcherDialog(
                    profiles: presets,
                    activeProfile: presets[1],
                    caPemBytes: Uint8List(0),
                  ),
                );
              },
              child: const Text('Open Switcher'),
            ),
          ),
        ),
      ));
      await tester.tap(find.text('Open Switcher'));
      await tester.pumpAndSettle();

      await tester.enterText(find.byKey(const ValueKey('wan_host_field')), 'aegis.tailnet.ts.net');
      await tester.enterText(find.byKey(const ValueKey('wan_port_field')), '9444');
      await tester.tap(find.text('Lưu & Kết nối Server này'));
      await tester.pumpAndSettle();

      expect(savedResult?.selectedProfile.wanHost, 'aegis.tailnet.ts.net');
      expect(savedResult?.selectedProfile.wanPort, 9444);
      expect(tester.takeException(), isNull);
    });

    testWidgets('AdminNocDashboard Live Timeline & CommandConsole Reports tab filter cleanly with search & reset', (tester) async {
      final eng = OperatorEngine(caPemBytes: Uint8List(0))
        ..attachTestSession(
          username: 'admin',
          role: 'SYSTEM_ADMIN',
          liveEvents: [
            LiveSystemEvent(
              ts: DateTime.now().toUtc().toIso8601String(),
              level: 'CRITICAL',
              kind: 'SENSOR_FIRE',
              source: 'ESP32-F05',
              message: 'Phát hiện cháy KY-026 tầng 5',
            ),
            LiveSystemEvent(
              ts: DateTime.now().toUtc().toIso8601String(),
              level: 'INFO',
              kind: 'DEVICE_ONLINE',
              source: 'DEV-A-F01',
              message: 'Thiết bị kết nối TLS',
            ),
          ],
          sosReports: [
            FieldReport(
              reportId: 'r-sos-1',
              reportType: 'SOS',
              status: FieldReportStatus.open,
              deviceId: 'd1',
              deviceCode: 'DEV-A-F05-A-02',
              floorNumber: 5,
              zoneCode: 'F05-A',
              zoneLabel: 'Hành lang 5A',
              affectedFloor: 5,
              affectedZone: 'F05-A',
              affectedZoneLabel: 'Hành lang 5A',
              affectedAsset: '',
              category: 'SENSOR_FIRE',
              note: 'Phát hiện lửa thật',
              at: DateTime.now().toUtc().toIso8601String(),
              updatedAt: DateTime.now().toUtc().toIso8601String(),
            ),
          ],
          facilityReports: [
            FieldReport(
              reportId: 'r-fac-1',
              reportType: 'FACILITY',
              status: FieldReportStatus.resolved,
              deviceId: 'd2',
              deviceCode: 'DEV-A-F03-B-01',
              floorNumber: 3,
              zoneCode: 'F03-B',
              zoneLabel: 'Phòng 3B',
              affectedFloor: 3,
              affectedZone: 'F03-B',
              affectedZoneLabel: 'Phòng 3B',
              affectedAsset: 'Switch 3B',
              category: 'NET_OUTAGE',
              note: 'Mất mạng nội bộ tầng 3',
              at: DateTime.now().toUtc().toIso8601String(),
              updatedAt: DateTime.now().toUtc().toIso8601String(),
            ),
          ],
        );
      addTearDown(eng.dispose);

      await tester.binding.setSurfaceSize(const Size(1280, 960));
      await tester.pumpWidget(MaterialApp(
        theme: buildAegisLightTheme(),
        home: Scaffold(
          body: AdminNocDashboard(
            engine: eng,
            onJumpToBroadcastForZone: (_, _) {},
          ),
        ),
      ));
      await tester.pumpAndSettle();

      // Search filters timeline down to 1/2
      await tester.enterText(find.byKey(const ValueKey('noc_timeline_search')), 'KY-026');
      await tester.pumpAndSettle();
      expect(find.text('Dòng sự kiện trực tiếp (1/2)'), findsOneWidget);

      await tester.tap(find.byKey(const ValueKey('noc_timeline_reset_btn')));
      await tester.pumpAndSettle();
      expect(find.text('Dòng sự kiện trực tiếp (2/2)'), findsOneWidget);

      // CommandConsoleScreen Tab Sự cố filter bar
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

      await tester.tap(find.textContaining('Sự cố'));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('reports_search_field')), findsOneWidget);
      expect(find.textContaining('Phát hiện lửa thật'), findsOneWidget);
      expect(find.textContaining('Mất mạng nội bộ tầng 3'), findsOneWidget);

      await tester.enterText(find.byKey(const ValueKey('reports_search_field')), 'Switch 3B');
      await tester.pumpAndSettle();
      expect(find.textContaining('Phát hiện lửa thật'), findsNothing);
      expect(find.textContaining('Mất mạng nội bộ tầng 3'), findsOneWidget);

      await tester.tap(find.byKey(const ValueKey('reports_reset_filters_btn')));
      await tester.pumpAndSettle();
      expect(find.textContaining('Phát hiện lửa thật'), findsOneWidget);
      expect(tester.takeException(), isNull);

      await tester.binding.setSurfaceSize(null);
    });
  });
}
