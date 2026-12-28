class FloorInfo {
  const FloorInfo({
    required this.floorId,
    required this.floorNumber,
    required this.label,
  });

  final String floorId;
  final int floorNumber;
  final String label;

  factory FloorInfo.fromJson(Map<String, dynamic> j) => FloorInfo(
        floorId: (j['floorId'] ?? '').toString(),
        floorNumber: (j['floorNumber'] as num?)?.toInt() ?? 0,
        label: (j['label'] ?? 'Tầng ${j['floorNumber'] ?? ''}').toString(),
      );
}

class ZoneInfo {
  const ZoneInfo({
    required this.floorNumber,
    required this.floorId,
    required this.zoneCode,
    required this.label,
  });

  final int floorNumber;
  final String floorId;
  final String zoneCode;
  final String label;

  String get display => '$zoneCode · $label';

  factory ZoneInfo.fromJson(Map<String, dynamic> j) => ZoneInfo(
        floorNumber: (j['floorNumber'] as num?)?.toInt() ?? 0,
        floorId: (j['floorId'] ?? '').toString(),
        zoneCode: (j['zoneCode'] ?? '').toString(),
        label: (j['label'] ?? j['zoneCode'] ?? '').toString(),
      );
}

class SopTemplate {
  const SopTemplate({
    required this.code,
    required this.category,
    required this.priority,
    required this.titleVi,
    required this.bodyVi,
    required this.titleEn,
    required this.bodyEn,
  });

  final String code;
  final String category;
  final String priority;
  final String titleVi;
  final String bodyVi;
  final String titleEn;
  final String bodyEn;

  factory SopTemplate.fromJson(Map<String, dynamic> j) => SopTemplate(
        code: (j['code'] ?? '').toString(),
        category: (j['category'] ?? '').toString(),
        priority: (j['priority'] ?? 'INFO').toString(),
        titleVi: (j['titleVi'] ?? '').toString(),
        bodyVi: (j['bodyVi'] ?? '').toString(),
        titleEn: (j['titleEn'] ?? '').toString(),
        bodyEn: (j['bodyEn'] ?? '').toString(),
      );
}
