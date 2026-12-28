/// Operational Facility Report categories (distinct from life-safety SOS Report — ADR-0005).
enum FacilityCategory {
  netOutage('NET_OUTAGE', 'Mất mạng LAN / Wi-Fi', 'Phòng hoặc máy không vào được mạng'),
  powerOutage('POWER_OUTAGE', 'Mất điện cục bộ', 'Mất điện ổ cắm, dãy bàn hoặc cả phòng'),
  waterLeak('WATER_LEAK', 'Cúp nước / Rò rỉ nước', 'Cúp nước, vỡ ống hoặc rò rỉ nước'),
  hardware('HARDWARE', 'Hỏng máy tính / Thiết bị', 'Máy trạm, máy in, màn hình hoặc thiết bị phòng họp'),
  hvac('HVAC', 'Điều hòa / Chiếu sáng', 'Hỏng máy lạnh, quạt thông gió hoặc đèn'),
  other('OTHER', 'Sự cố vận hành khác', 'Báo cáo kỹ thuật hoặc hạ tầng khác');

  const FacilityCategory(this.wire, this.labelVi, this.hintVi);
  final String wire;
  final String labelVi;
  final String hintVi;

  static FacilityCategory fromWire(String? raw) {
    final norm = (raw ?? '').trim().toUpperCase();
    for (final c in values) {
      if (c.wire == norm) return c;
    }
    return FacilityCategory.other;
  }
}

enum FieldReportStatus {
  queuedOffline('QUEUED_OFFLINE', 'Chờ gửi (ngoại tuyến)'),
  open('OPEN', 'Mới tiếp nhận'),
  acknowledged('ACKNOWLEDGED', 'Đã tiếp nhận'),
  inProgress('IN_PROGRESS', 'Đang xử lý'),
  resolved('RESOLVED', 'Đã khắc phục'),
  escalated('ESCALATED', 'Đã nâng cấp cảnh báo');

  const FieldReportStatus(this.wire, this.labelVi);
  final String wire;
  final String labelVi;

  static FieldReportStatus parse(String? raw) {
    final norm = (raw ?? '').trim().toUpperCase();
    for (final s in values) {
      if (s.wire == norm) return s;
    }
    return FieldReportStatus.open;
  }
}

class FieldReport {
  const FieldReport({
    required this.reportId,
    required this.reportType,
    required this.status,
    required this.deviceId,
    required this.deviceCode,
    required this.floorNumber,
    required this.zoneCode,
    required this.zoneLabel,
    required this.affectedFloor,
    required this.affectedZone,
    required this.affectedZoneLabel,
    required this.affectedAsset,
    required this.category,
    required this.note,
    required this.at,
    required this.updatedAt,
    this.updatedBy,
    this.operatorNote,
    this.escalatedAlertId,
    this.localQueued = false,
  });

  final String reportId;
  final String reportType; // 'SOS' | 'FACILITY'
  final FieldReportStatus status;
  final String deviceId;
  final String deviceCode;
  final int floorNumber;
  final String zoneCode;
  final String zoneLabel;
  final int affectedFloor;
  final String affectedZone;
  final String affectedZoneLabel;
  final String affectedAsset;
  final String category;
  final String note;
  final String at;
  final String updatedAt;
  final String? updatedBy;
  final String? operatorNote;
  final String? escalatedAlertId;
  final bool localQueued;

  bool get isFacility => reportType.toUpperCase() == 'FACILITY';
  bool get isSos => !isFacility;
  bool get isSensorFire => category.trim().toUpperCase() == 'SENSOR_FIRE';
  bool get isSensorGas => category.trim().toUpperCase() == 'SENSOR_GAS';
  bool get isSensorReport => isSensorFire || isSensorGas;

  /// Prominent Vietnamese hardware sensor badge label when SOS originated from KY-026 / MQ-2.
  String? get sensorBadgeLabel {
    if (isSensorFire) return '🔥 CẢM BIẾN LỬA KY-026';
    if (isSensorGas) return '💨 CẢM BIẾN KHÍ MQ-2';
    return null;
  }

  factory FieldReport.fromJson(Map<String, dynamic> j) {
    final id = (j['reportId'] ?? j['sosId'] ?? '').toString();
    final senderFloor = (j['floorNumber'] as num?)?.toInt() ?? 0;
    final senderZone = (j['zoneCode'] ?? '').toString();
    final affFloor = (j['affectedFloor'] as num?)?.toInt() ?? senderFloor;
    final affZone = (j['affectedZone'] ?? senderZone).toString();
    return FieldReport(
      reportId: id,
      reportType: (j['reportType'] ?? 'SOS').toString().toUpperCase(),
      status: FieldReportStatus.parse(j['status']?.toString()),
      deviceId: (j['deviceId'] ?? '').toString(),
      deviceCode: (j['deviceCode'] ?? '').toString(),
      floorNumber: senderFloor,
      zoneCode: senderZone,
      zoneLabel: (j['zoneLabel'] ?? senderZone).toString(),
      affectedFloor: affFloor,
      affectedZone: affZone,
      affectedZoneLabel: (j['affectedZoneLabel'] ?? affZone).toString(),
      affectedAsset: (j['affectedAsset'] ?? '').toString(),
      category: (j['category'] ?? j['kind'] ?? 'SOS').toString(),
      note: (j['note'] ?? '').toString(),
      at: (j['at'] ?? DateTime.now().toUtc().toIso8601String()).toString(),
      updatedAt: (j['updatedAt'] ?? j['at'] ?? '').toString(),
      updatedBy: j['updatedBy']?.toString(),
      operatorNote: j['operatorNote']?.toString(),
      escalatedAlertId: j['escalatedAlertId']?.toString(),
    );
  }
}

/// Locally queued report waiting to be flushed over TLS once LAN reconnects.
class QueuedFieldReport {
  const QueuedFieldReport({
    required this.localId,
    required this.reportType,
    required this.category,
    required this.affectedFloor,
    required this.affectedZone,
    required this.affectedAsset,
    required this.note,
    required this.createdAt,
  });

  final String localId;
  final String reportType;
  final String category;
  final int affectedFloor;
  final String affectedZone;
  final String affectedAsset;
  final String note;
  final String createdAt;

  Map<String, Object?> toDbRow() => {
        'local_id': localId,
        'report_type': reportType,
        'category': category,
        'affected_floor': affectedFloor,
        'affected_zone': affectedZone,
        'affected_asset': affectedAsset,
        'note': note,
        'created_at': createdAt,
      };

  factory QueuedFieldReport.fromDbRow(Map<String, Object?> row) {
    return QueuedFieldReport(
      localId: (row['local_id'] ?? '').toString(),
      reportType: (row['report_type'] ?? 'FACILITY').toString(),
      category: (row['category'] ?? 'OTHER').toString(),
      affectedFloor: (row['affected_floor'] as num?)?.toInt() ?? 0,
      affectedZone: (row['affected_zone'] ?? '').toString(),
      affectedAsset: (row['affected_asset'] ?? '').toString(),
      note: (row['note'] ?? '').toString(),
      createdAt: (row['created_at'] ?? '').toString(),
    );
  }

  FieldReport toDisplayReport({
    required String deviceId,
    required String deviceCode,
    required int senderFloor,
    required String senderZone,
    required String senderZoneLabel,
  }) {
    return FieldReport(
      reportId: localId,
      reportType: reportType,
      status: FieldReportStatus.queuedOffline,
      deviceId: deviceId,
      deviceCode: deviceCode,
      floorNumber: senderFloor,
      zoneCode: senderZone,
      zoneLabel: senderZoneLabel,
      affectedFloor: affectedFloor > 0 ? affectedFloor : senderFloor,
      affectedZone: affectedZone.isNotEmpty ? affectedZone : senderZone,
      affectedZoneLabel: affectedZone.isNotEmpty ? affectedZone : senderZoneLabel,
      affectedAsset: affectedAsset,
      category: category,
      note: note,
      at: createdAt,
      updatedAt: createdAt,
      localQueued: true,
    );
  }
}
