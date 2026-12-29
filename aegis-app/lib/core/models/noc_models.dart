/// Real-time Admin NOC monitoring models parsed from EBSP/2.0 `STATUS_SNAPSHOT` / `STATUS_DELTA`.
class ZoneStatusInfo {
  const ZoneStatusInfo({
    required this.floorNumber,
    required this.zoneCode,
    required this.zoneLabel,
    required this.devicesTotal,
    required this.online,
    required this.received,
    required this.acknowledged,
    required this.userAcknowledged,
    required this.failed,
  });

  final int floorNumber;
  final String zoneCode;
  final String zoneLabel;
  final int devicesTotal;
  final int online;
  final int received;
  final int acknowledged;
  final int userAcknowledged;
  final int failed;

  factory ZoneStatusInfo.fromJson(int floorNumber, Map<String, dynamic> j) {
    final code = (j['zoneCode'] ?? '').toString();
    return ZoneStatusInfo(
      floorNumber: floorNumber,
      zoneCode: code,
      zoneLabel: (j['zoneLabel'] ?? code).toString(),
      devicesTotal: (j['devicesTotal'] as num?)?.toInt() ?? 0,
      online: (j['online'] as num?)?.toInt() ?? 0,
      received: (j['received'] as num?)?.toInt() ?? 0,
      acknowledged: (j['acknowledged'] as num?)?.toInt() ?? 0,
      userAcknowledged: (j['userAcknowledged'] as num?)?.toInt() ?? 0,
      failed: (j['failed'] as num?)?.toInt() ?? 0,
    );
  }
}

class FloorStatusInfo {
  const FloorStatusInfo({
    required this.floorNumber,
    required this.zones,
  });

  final int floorNumber;
  final List<ZoneStatusInfo> zones;

  int get onlineTotal => zones.fold(0, (s, z) => s + z.online);
  int get devicesTotal => zones.fold(0, (s, z) => s + z.devicesTotal);

  factory FloorStatusInfo.fromJson(Map<String, dynamic> j) {
    final f = (j['floorNumber'] as num?)?.toInt() ?? 0;
    final rawZones = (j['zones'] as List? ?? const [])
        .whereType<Map>()
        .map((m) => ZoneStatusInfo.fromJson(f, Map<String, dynamic>.from(m)))
        .toList();
    return FloorStatusInfo(floorNumber: f, zones: rawZones);
  }
}

class DeviceTelemetryInfo {
  const DeviceTelemetryInfo({
    required this.deviceId,
    required this.deviceCode,
    required this.floorNumber,
    required this.zoneCode,
    required this.zoneLabel,
    required this.online,
    required this.lastSeenAt,
    required this.sensorStage,
    this.ky026Do,
    this.ky026AoMv,
    this.mq2AoMv,
    this.mq2BaselineMv,
    this.mq2Available,
    this.mq2Calibrated,
    this.rssiDbm,
    this.uptimeSec,
    this.freeHeap,
    this.inboxCount,
    this.firmwareVersion = '',
    this.healthFlags = const [],
  });

  final String deviceId;
  final String deviceCode;
  final int floorNumber;
  final String zoneCode;
  final String zoneLabel;
  final bool online;
  final String lastSeenAt;
  final String sensorStage; // IDLE | VERIFYING | WAITING_ADMIN | DISMISSED | LOCAL_CRITICAL
  final String? ky026Do;
  final int? ky026AoMv;
  final int? mq2AoMv;
  final int? mq2BaselineMv;
  final bool? mq2Available;
  final bool? mq2Calibrated;
  final int? rssiDbm;
  final int? uptimeSec;
  final int? freeHeap;
  final int? inboxCount;
  final String firmwareVersion;
  final List<String> healthFlags;

  bool get hasWarning =>
      !online ||
      healthFlags.any((f) =>
          f == 'OFFLINE' ||
          f == 'WEAK_WIFI' ||
          f == 'SENSOR_VERIFYING' ||
          f == 'SENSOR_WAITING_ADMIN' ||
          f == 'SENSOR_LOCAL_CRITICAL');

  factory DeviceTelemetryInfo.fromJson(Map<String, dynamic> j) {
    return DeviceTelemetryInfo(
      deviceId: (j['deviceId'] ?? '').toString(),
      deviceCode: (j['deviceCode'] ?? j['deviceId'] ?? '').toString(),
      floorNumber: (j['floorNumber'] as num?)?.toInt() ?? 0,
      zoneCode: (j['zoneCode'] ?? '').toString(),
      zoneLabel: (j['zoneLabel'] ?? j['zoneCode'] ?? '').toString(),
      online: j['online'] == true,
      lastSeenAt: (j['lastSeenAt'] ?? '').toString(),
      sensorStage: (j['sensorStage'] ?? 'IDLE').toString().toUpperCase(),
      ky026Do: j['ky026Do']?.toString(),
      ky026AoMv: (j['ky026AoMv'] as num?)?.toInt(),
      mq2AoMv: (j['mq2AoMv'] as num?)?.toInt(),
      mq2BaselineMv: (j['mq2BaselineMv'] as num?)?.toInt(),
      mq2Available: j['mq2Available'] as bool?,
      mq2Calibrated: j['mq2Calibrated'] as bool?,
      rssiDbm: (j['rssiDbm'] as num?)?.toInt(),
      uptimeSec: (j['uptimeSec'] as num?)?.toInt(),
      freeHeap: (j['freeHeap'] as num?)?.toInt(),
      inboxCount: (j['inboxCount'] as num?)?.toInt(),
      firmwareVersion: (j['firmwareVersion'] ?? '').toString(),
      healthFlags: (j['healthFlags'] as List? ?? const []).map((e) => e.toString()).toList(),
    );
  }
}

class LiveSystemEvent {
  const LiveSystemEvent({
    required this.ts,
    required this.level,
    required this.kind,
    required this.source,
    required this.message,
  });

  final String ts;
  final String level; // INFO | OK | WARN | CRITICAL
  final String kind;
  final String source;
  final String message;

  factory LiveSystemEvent.fromJson(Map<String, dynamic> j) {
    return LiveSystemEvent(
      ts: (j['ts'] ?? '').toString(),
      level: (j['level'] ?? 'INFO').toString().toUpperCase(),
      kind: (j['kind'] ?? 'EVENT').toString(),
      source: (j['source'] ?? '').toString(),
      message: (j['message'] ?? '').toString(),
    );
  }
}

class SystemMetricsInfo {
  const SystemMetricsInfo({
    this.connected = 0,
    this.p50 = 0,
    this.p95 = 0,
    this.p99 = 0,
    this.retryCount = 0,
  });

  final int connected;
  final double p50;
  final double p95;
  final double p99;
  final int retryCount;

  factory SystemMetricsInfo.fromJson(Map<String, dynamic> j) {
    return SystemMetricsInfo(
      connected: (j['connected'] as num?)?.toInt() ?? 0,
      p50: (j['p50'] as num?)?.toDouble() ?? 0,
      p95: (j['p95'] as num?)?.toDouble() ?? 0,
      p99: (j['p99'] as num?)?.toDouble() ?? 0,
      retryCount: (j['retryCount'] as num?)?.toInt() ?? 0,
    );
  }
}
