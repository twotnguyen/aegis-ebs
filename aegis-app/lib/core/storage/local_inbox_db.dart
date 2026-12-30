import 'dart:io';

import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';

import '../models/alert_item.dart';
import '../models/field_report.dart';

enum StoreAlertOutcome { stored, duplicate, ignoredStale }

/// Durable local SQLite store for Workstation & Mobile clients:
/// - Persists received alerts, cancel tombstones & durable ACK_RECEIVED / ACK_USER state
///   (exact durable-first semantics before sending ACK_RECEIVED).
/// - Persists offline Facility/SOS report queue when the workstation loses LAN connectivity.
class LocalInboxDb {
  LocalInboxDb._(this._db);

  final Database _db;
  static bool _ffiInitialized = false;

  static void ensureFactory() {
    if (!_ffiInitialized && (Platform.isMacOS || Platform.isWindows || Platform.isLinux)) {
      sqfliteFfiInit();
      databaseFactory = databaseFactoryFfi;
      _ffiInitialized = true;
    }
  }

  static Future<LocalInboxDb> openForDevice(String deviceCode) async {
    ensureFactory();
    final safe = deviceCode.replaceAll(RegExp(r'[^A-Za-z0-9._-]'), '_');
    final dir = await getApplicationSupportDirectory();
    final dbDir = Directory(p.join(dir.path, 'inbox'));
    if (!await dbDir.exists()) {
      await dbDir.create(recursive: true);
    }
    return openPath(p.join(dbDir.path, 'aegis_inbox_$safe.db'));
  }

  static Future<LocalInboxDb> openPath(String path) async {
    ensureFactory();
    final db = await databaseFactory.openDatabase(
      path,
      options: OpenDatabaseOptions(
        version: 1,
        onCreate: (db, _) async {
          await db.execute('''
            CREATE TABLE alerts (
              alert_id TEXT PRIMARY KEY,
              revision INTEGER NOT NULL,
              delivery_id TEXT NOT NULL,
              message_id TEXT NOT NULL,
              priority TEXT NOT NULL,
              category TEXT NOT NULL,
              title TEXT NOT NULL,
              instruction TEXT NOT NULL,
              simulation INTEGER NOT NULL DEFAULT 1,
              received_at TEXT NOT NULL,
              sent_at TEXT,
              expires_at TEXT,
              cancelled INTEGER NOT NULL DEFAULT 0,
              cancel_reason TEXT,
              ack_received_sent_at TEXT,
              ack_user_at TEXT,
              ack_user_sent_at TEXT,
              ack_user_by TEXT
            )
          ''');
          await db.execute('''
            CREATE TABLE offline_reports (
              local_id TEXT PRIMARY KEY,
              report_type TEXT NOT NULL,
              category TEXT NOT NULL,
              affected_floor INTEGER NOT NULL DEFAULT 0,
              affected_zone TEXT NOT NULL DEFAULT '',
              affected_asset TEXT NOT NULL DEFAULT '',
              note TEXT NOT NULL DEFAULT '',
              created_at TEXT NOT NULL
            )
          ''');
        },
      ),
    );
    return LocalInboxDb._(db);
  }

  /// Durable-first store with revision & tombstone guard.
  Future<StoreAlertOutcome> storeAlert(AlertItem item) async {
    final rows = await _db.query(
      'alerts',
      where: 'alert_id = ?',
      whereArgs: [item.alertId],
      limit: 1,
    );
    if (rows.isEmpty) {
      await _db.insert('alerts', item.toDbRow(), conflictAlgorithm: ConflictAlgorithm.replace);
      return StoreAlertOutcome.stored;
    }
    final existing = AlertItem.fromDbRow(rows.first);
    if (existing.cancelled && item.revision <= existing.revision) {
      return StoreAlertOutcome.ignoredStale;
    }
    if (item.revision < existing.revision) {
      return StoreAlertOutcome.ignoredStale;
    }
    if (item.revision == existing.revision) {
      return StoreAlertOutcome.duplicate;
    }
    // Higher revision supersedes older content and resets human ACK for the updated instruction.
    await _db.update(
      'alerts',
      item.toDbRow(),
      where: 'alert_id = ?',
      whereArgs: [item.alertId],
    );
    return StoreAlertOutcome.stored;
  }

  Future<void> markAckReceivedSent(String alertId, int revision, String at) async {
    await _db.update(
      'alerts',
      {'ack_received_sent_at': at},
      where: 'alert_id = ? AND revision = ?',
      whereArgs: [alertId, revision],
    );
  }

  Future<bool> markUserAck(String alertId, int revision, String userBy, String at) async {
    final count = await _db.update(
      'alerts',
      {'ack_user_at': at, 'ack_user_by': userBy},
      where: "alert_id = ? AND revision = ? AND cancelled = 0 AND (ack_user_at IS NULL OR ack_user_at = '')",
      whereArgs: [alertId, revision],
    );
    return count > 0;
  }

  Future<void> markUserAckSent(String alertId, int revision, String at) async {
    await _db.update(
      'alerts',
      {'ack_user_sent_at': at},
      where: 'alert_id = ? AND revision = ?',
      whereArgs: [alertId, revision],
    );
  }

  /// Applies a CANCEL_PUSH / tombstone so stale alerts never reappear on reconnect/SYNC.
  Future<bool> applyCancel({
    required String alertId,
    required int revision,
    String? reason,
    required String nowIso,
  }) async {
    final rows = await _db.query(
      'alerts',
      where: 'alert_id = ?',
      whereArgs: [alertId],
      limit: 1,
    );
    if (rows.isEmpty) {
      await _db.insert('alerts', {
        'alert_id': alertId,
        'revision': revision,
        'delivery_id': '',
        'message_id': '',
        'priority': 'INFO',
        'category': 'CANCELLED',
        'title': '',
        'instruction': '',
        'simulation': 1,
        'received_at': nowIso,
        'cancelled': 1,
        'cancel_reason': reason,
      });
      return true;
    }
    final existing = AlertItem.fromDbRow(rows.first);
    if (existing.cancelled && revision <= existing.revision) return false;
    final newRev = revision > existing.revision ? revision : existing.revision;
    await _db.update(
      'alerts',
      {
        'revision': newRev,
        'cancelled': 1,
        'cancel_reason': reason ?? existing.cancelReason,
      },
      where: 'alert_id = ?',
      whereArgs: [alertId],
    );
    return true;
  }

  Future<AlertItem?> findAlert(String alertId) async {
    final rows = await _db.query('alerts', where: 'alert_id = ?', whereArgs: [alertId], limit: 1);
    return rows.isEmpty ? null : AlertItem.fromDbRow(rows.first);
  }

  /// Permanently removes a single alert that was purged from the server DB (e.g. DB reset).
  Future<void> deleteAlert(String alertId) async {
    await _db.delete('alerts', where: 'alert_id = ?', whereArgs: [alertId]);
  }

  /// Wipes all cached alerts & history so the client mirrors a freshly reset server DB.
  Future<void> clearAllAlerts() async {
    await _db.delete('alerts');
  }

  /// Wipes locally queued offline reports after an authoritative server DB reset.
  Future<void> clearAllOfflineReports() async {
    await _db.delete('offline_reports');
  }

  Future<List<AlertItem>> listAlerts() async {
    final rows = await _db.query(
      'alerts',
      where: "title != ''",
      orderBy: 'received_at DESC',
      limit: 200,
    );
    return rows.map(AlertItem.fromDbRow).toList();
  }

  Future<Map<String, int>> knownRevisions() async {
    final rows = await _db.query('alerts', columns: ['alert_id', 'revision']);
    final map = <String, int>{};
    for (final r in rows) {
      map[(r['alert_id'] ?? '').toString()] = (r['revision'] as num?)?.toInt() ?? 1;
    }
    return map;
  }

  Future<List<AlertItem>> pendingUserAcks() async {
    final rows = await _db.query(
      'alerts',
      where: "cancelled = 0 AND ack_user_at IS NOT NULL AND ack_user_at != '' "
          "AND (ack_user_sent_at IS NULL OR ack_user_sent_at = '')",
    );
    return rows.map(AlertItem.fromDbRow).toList();
  }

  // ---- Offline Facility/SOS Report Queue -----------------------------------

  Future<void> enqueueOfflineReport(QueuedFieldReport report) async {
    await _db.insert(
      'offline_reports',
      report.toDbRow(),
      conflictAlgorithm: ConflictAlgorithm.replace,
    );
  }

  Future<List<QueuedFieldReport>> listOfflineReports() async {
    final rows = await _db.query('offline_reports', orderBy: 'created_at ASC');
    return rows.map(QueuedFieldReport.fromDbRow).toList();
  }

  Future<void> removeOfflineReport(String localId) async {
    await _db.delete('offline_reports', where: 'local_id = ?', whereArgs: [localId]);
  }

  Future<void> close() => _db.close();
}
