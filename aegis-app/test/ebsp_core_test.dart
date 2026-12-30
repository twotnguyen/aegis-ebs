import 'dart:convert';
import 'dart:typed_data';

import 'package:cryptography/cryptography.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';

import 'package:aegis_app/core/audio/alarm_sound_service.dart';
import 'package:aegis_app/core/models/alert_item.dart';
import 'package:aegis_app/core/models/field_report.dart';
import 'package:aegis_app/core/models/server_profile.dart';
import 'package:aegis_app/core/protocol/ebsp_envelope.dart';
import 'package:aegis_app/core/protocol/multicast_hint_listener.dart';
import 'package:aegis_app/core/protocol/udp_discovery.dart';
import 'package:aegis_app/core/services/workstation_engine.dart';
import 'package:aegis_app/core/storage/local_inbox_db.dart';

void main() {
  group('EBSP/2.0 FrameCodec & StreamDecoder', () {
    test('round-trips Vietnamese Unicode across 1-byte chunks and coalesced frames', () {
      final env1 = EbspEnvelope(
        version: 2,
        type: 'ALERT_PUSH',
        messageId: 'msg-1',
        correlationId: 'corr-1',
        sentAt: '2026-12-28T08:00:00Z',
        payload: const {'title': 'KHẨN CẤP — Sơ tán Tầng 5 🔥', 'priority': 'CRITICAL'},
      );
      final env2 = EbspEnvelope(
        version: 2,
        type: 'REPORT_UPDATE',
        messageId: 'msg-2',
        sentAt: '2026-12-28T08:00:01Z',
        payload: const {'status': 'RESOLVED'},
      );
      final wire = Uint8List.fromList([
        ...EbspFrameCodec.encode(env1),
        ...EbspFrameCodec.encode(env2),
      ]);

      final decoder = EbspStreamDecoder();
      final decoded = <EbspEnvelope>[];
      // Feed 1 byte at a time to verify partial read resilience
      for (final b in wire) {
        decoded.addAll(decoder.addChunk(Uint8List.fromList([b])));
      }
      expect(decoded.length, 2);
      expect(decoded[0].type, 'ALERT_PUSH');
      expect(decoded[0].payload['title'], 'KHẨN CẤP — Sơ tán Tầng 5 🔥');
      expect(decoded[1].type, 'REPORT_UPDATE');
      expect(decoded[1].payload['status'], 'RESOLVED');
    });

    test('rejects oversize length (>65536) before payload allocation and rejects bad version', () {
      final badLen = Uint8List(4);
      ByteData.sublistView(badLen).setUint32(0, 65537, Endian.big);
      final decoder = EbspStreamDecoder();
      expect(() => decoder.addChunk(badLen), throwsA(isA<EbspFrameException>()));

      final badVer = EbspEnvelope(
        version: 1,
        type: 'HEARTBEAT',
        messageId: 'm',
        sentAt: '2026-12-28T08:00:00Z',
        payload: const {},
      );
      expect(() => EbspFrameCodec.encode(badVer), throwsA(isA<EbspFrameException>()));
    });
  });

  group('Ed25519 Scoped Multicast Hint Verification', () {
    test('verifies Java-compatible X.509 SPKI Ed25519 signature and drops out-of-scope or skewed hints', () async {
      final ed = Ed25519();
      final kp = await ed.newKeyPair();
      final pub = await kp.extractPublicKey();
      // Wrap 32B public key in Java X.509 SPKI 44-byte DER
      final x509 = Uint8List.fromList([
        0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00,
        ...pub.bytes,
      ]);
      final decodedPub = HintSignatureVerifier.decodeX509PublicKey(base64Encode(x509));
      expect(decodedPub, isNotNull);

      final nowMs = DateTime.now().millisecondsSinceEpoch;
      final canonical = HintSignatureVerifier.canonicalBytes(
        alertId: 'al-1',
        revision: 2,
        serverId: 'AEGIS-BLD-A',
        issuedAtMillis: nowMs,
        floorNumber: 5,
        zoneCode: 'F05-B',
      );
      expect(utf8.decode(canonical), 'ALERT_HINT|al-1|2|AEGIS-BLD-A|$nowMs|5|F05-B');

      final sig = await ed.sign(canonical, keyPair: kp);
      final hint = MulticastHint(
        alertId: 'al-1',
        revision: 2,
        serverId: 'AEGIS-BLD-A',
        issuedAtMillis: nowMs,
        signatureBase64: base64Encode(sig.bytes),
        floorNumber: 5,
        zoneCode: 'F05-B',
      );

      expect(await HintSignatureVerifier.verify(hint: hint, publicKey: decodedPub!, nowMillis: nowMs), isTrue);
      // Skewed >30s rejected
      expect(
        await HintSignatureVerifier.verify(hint: hint, publicKey: decodedPub, nowMillis: nowMs + 45000),
        isFalse,
      );
      // Scope filtering
      expect(HintSignatureVerifier.matchesScope(hint: hint, myFloorNumber: 5, myZoneCode: 'F05-B'), isTrue);
      expect(HintSignatureVerifier.matchesScope(hint: hint, myFloorNumber: 7, myZoneCode: 'F07-A'), isFalse);
      expect(HintSignatureVerifier.matchesScope(hint: hint, myFloorNumber: 5, myZoneCode: 'F05-A'), isFalse);
    });
  });

  group('LocalInboxDb durable alerts, tombstones & offline Facility Report queue', () {
    test('enforces revision guard, cancel tombstone, pending ACK_USER and offline report queue', () async {
      sqfliteFfiInit();
      final db = await LocalInboxDb.openPath(inMemoryDatabasePath);
      addTearDown(db.close);

      final a1 = AlertItem(
        alertId: 'alert-fire',
        revision: 1,
        deliveryId: 'del-1',
        messageId: 'm-1',
        priority: AlertPriority.critical,
        category: 'FIRE_EVAC',
        title: 'Cháy Tầng 5',
        instruction: 'Sơ tán ngay',
        simulation: true,
        receivedAt: '2026-12-28T08:00:00Z',
      );
      expect(await db.storeAlert(a1), StoreAlertOutcome.stored);
      expect(await db.storeAlert(a1), StoreAlertOutcome.duplicate);

      // Durable human ACK stays pending until ACK_USER is sent
      expect(await db.markUserAck('alert-fire', 1, 'DEV-A-F05-B-01', '2026-12-28T08:00:05Z'), isTrue);
      expect((await db.pendingUserAcks()).length, 1);
      await db.markUserAckSent('alert-fire', 1, '2026-12-28T08:00:06Z');
      expect((await db.pendingUserAcks()).length, 0);

      // Cancel tombstone suppresses stale redisplay
      expect(
        await db.applyCancel(alertId: 'alert-fire', revision: 2, reason: 'All clear', nowIso: '2026-12-28T08:01:00Z'),
        isTrue,
      );
      expect(await db.storeAlert(a1), StoreAlertOutcome.ignoredStale);

      // Offline Facility Report queue
      const queued = QueuedFieldReport(
        localId: 'local-1',
        reportType: 'FACILITY',
        category: 'NET_OUTAGE',
        affectedFloor: 6,
        affectedZone: 'F06-A',
        affectedAsset: 'PC-06-03',
        note: 'Mất mạng LAN',
        createdAt: '2026-12-28T08:02:00Z',
      );
      await db.enqueueOfflineReport(queued);
      final pending = await db.listOfflineReports();
      expect(pending.length, 1);
      expect(pending.first.affectedAsset, 'PC-06-03');
      await db.removeOfflineReport('local-1');
      expect(await db.listOfflineReports(), isEmpty);
    });

    test('WorkstationEngine wipes local alerts & history on fullReset and PURGED tombstones', () async {
      sqfliteFfiInit();
      final db = await LocalInboxDb.openPath(inMemoryDatabasePath);
      addTearDown(db.close);

      final engine = WorkstationEngine(
        caPemBytes: Uint8List(0),
        alarmSound: AlarmSoundService(),
      );
      await engine.attachTestDb(db);

      // Seed active + cancelled (history) alerts + queued offline report locally
      await db.storeAlert(const AlertItem(
        alertId: 'old-active-1',
        revision: 1,
        deliveryId: 'd1',
        messageId: 'm1',
        priority: AlertPriority.critical,
        category: 'FIRE_EVAC',
        title: 'Old Active Fire',
        instruction: 'Stale',
        simulation: true,
        receivedAt: '2026-12-29T08:00:00Z',
      ));
      await db.storeAlert(const AlertItem(
        alertId: 'old-history-2',
        revision: 1,
        deliveryId: 'd2',
        messageId: 'm2',
        priority: AlertPriority.info,
        category: 'NOTICE',
        title: 'Old History Alert',
        instruction: 'Stale history',
        simulation: true,
        receivedAt: '2026-12-29T07:00:00Z',
        cancelled: true,
      ));
      await db.enqueueOfflineReport(const QueuedFieldReport(
        localId: 'q-old',
        reportType: 'FACILITY',
        category: 'POWER_OUTAGE',
        affectedFloor: 5,
        affectedZone: 'F05-C',
        affectedAsset: 'UPS',
        note: 'Old queued report',
        createdAt: '2026-12-29T07:05:00Z',
      ));
      await engine.attachTestDb(db);
      expect(engine.alerts, hasLength(2));
      expect(engine.offlineReportQueueCount, 1);

      // 1. PURGED tombstone deletes ONLY pre-reset alert from active+history while keeping new server alert
      await engine.applySyncEnvelopeForTest(const EbspEnvelope(
        version: 2,
        type: 'SYNC_RESULT',
        messageId: 'sync-1',
        sentAt: '2026-12-30T08:00:00Z',
        payload: {
          'alerts': [
            {
              'alertId': 'new-post-reset',
              'revision': 1,
              'deliveryId': 'd-new',
              'priority': 'INFO',
              'category': 'NOTICE',
              'title': 'Fresh Post-Reset Alert',
              'instruction': 'Valid',
              'simulation': true,
            },
          ],
          'tombstones': [
            {'alertId': 'old-active-1', 'revision': 1, 'state': 'PURGED', 'reason': 'server_reset'},
            {'alertId': 'old-history-2', 'revision': 1, 'state': 'PURGED', 'reason': 'server_reset'},
          ],
          'more': false,
        },
      ));
      expect(engine.alerts.map((a) => a.alertId).toList(), ['new-post-reset']);
      expect(await db.knownRevisions(), {'new-post-reset': 1});

      // 2. fullReset: true wipes ALL alerts, history, and stale queued offline reports completely
      await engine.applySyncEnvelopeForTest(const EbspEnvelope(
        version: 2,
        type: 'SYNC_RESULT',
        messageId: 'sync-reset',
        sentAt: '2026-12-30T08:01:00Z',
        payload: {
          'alerts': <dynamic>[],
          'tombstones': <dynamic>[],
          'more': false,
          'fullReset': true,
          'reason': 'db_reset',
        },
      ));
      expect(engine.alerts, isEmpty);
      expect(engine.activeAlerts, isEmpty);
      expect(engine.offlineReportQueueCount, 0);
      expect(await db.knownRevisions(), isEmpty);
    });
  });

  group('Alert presentation tiers, WAV synthesis & QR onboarding payload', () {
    test('maps 4 Priority Tiers and ALL_CLEAR accurately', () {
      AlertItem mk(AlertPriority p, String cat) => AlertItem(
            alertId: 'a',
            revision: 1,
            deliveryId: 'd',
            messageId: 'm',
            priority: p,
            category: cat,
            title: 'T',
            instruction: 'I',
            simulation: true,
            receivedAt: '2026-12-28T08:00:00Z',
          );
      expect(mk(AlertPriority.critical, 'FIRE_EVAC').presentationMode, AlertPresentationMode.fullscreenCritical);
      expect(mk(AlertPriority.emergency, 'HAZMAT_LEAK').presentationMode, AlertPresentationMode.centerEmergency);
      expect(mk(AlertPriority.warning, 'POWER_OUTAGE').presentationMode, AlertPresentationMode.cornerWarning);
      expect(mk(AlertPriority.info, 'PLANNED_MAINT').presentationMode, AlertPresentationMode.cornerInfo);
      expect(mk(AlertPriority.info, 'ALL_CLEAR').presentationMode, AlertPresentationMode.cornerInfo);
    });

    test('synthesizes valid RIFF WAVE PCM audio and parses QR/IP payloads', () {
      final wav = AlarmSoundService.buildWavBytes(AlertPriority.critical);
      expect(wav.length, greaterThan(44));
      expect(ascii.decode(wav.sublist(0, 4)), 'RIFF');
      expect(ascii.decode(wav.sublist(8, 12)), 'WAVE');

      const qr = OnboardingQrPayload(
        host: '172.20.10.2',
        port: 9443,
        deviceCode: 'DEV-A-F05-B-01',
        secret: 'device-demo-secret',
        profileName: 'Hotspot Trường',
      );
      final parsed = OnboardingQrPayload.tryParse(qr.encode());
      expect(parsed, isNotNull);
      expect(parsed!.host, '172.20.10.2');
      expect(parsed.deviceCode, 'DEV-A-F05-B-01');
      expect(OnboardingQrPayload.tryParse('192.168.1.50:9443')!.host, '192.168.1.50');
    });

    test('parses Java DiscoveryServer DISCOVER_EBS_REPLY and rejects mismatched nonce', () {
      const nonce = 'nonce-12345678';
      final ok = UdpDiscoveryService.parseReply(
        const {
          'type': 'DISCOVER_EBS_REPLY',
          'serverHost': '192.168.1.45',
          'tlsPort': 9443,
          'nonce': nonce,
          'serverId': 'AEGIS-BLD-A',
        },
        expectedNonce: nonce,
      );
      expect(ok, isNotNull);
      expect(ok!.serverHost, '192.168.1.45');
      expect(ok.tlsPort, 9443);
      expect(ok.serverId, 'AEGIS-BLD-A');

      expect(
        UdpDiscoveryService.parseReply(
          const {
            'type': 'DISCOVER_EBS_REPLY',
            'serverHost': '192.168.1.45',
            'tlsPort': 9443,
            'nonce': 'wrong-nonce',
            'serverId': 'AEGIS-BLD-A',
          },
          expectedNonce: nonce,
        ),
        isNull,
      );
    });
  });
}
