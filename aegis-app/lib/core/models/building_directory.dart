/// Official 40-room office workstation directory for AEGIS Tower A
/// (10 floors × 4 zones A/B/C/D = 40 company workstations, matching
/// `ServerStore.officeZoneLabel()` and 3D Digital Twin `ZONE_LABELS`).
///
/// Wall-mounted ESP32-S3 fire/gas sensor beacons (such as `DEV-A-F05-A-02`)
/// are physical alarm hardware — intentionally excluded from this office
/// workstation list.
class DemoWorkstationPreset {
  const DemoWorkstationPreset({
    required this.deviceCode,
    required this.secret,
    required this.floor,
    required this.zoneLetter,
    required this.zoneCode,
    required this.roomLabel,
  });

  final String deviceCode;
  final String secret;
  final int floor;
  final String zoneLetter;
  final String zoneCode;
  final String roomLabel;

  String get displayLabel => 'Tầng $floor · $roomLabel';
}

const String kDemoDeviceSecret = 'device-demo-secret';
const String kHardwareBeaconDeviceCode = 'DEV-A-F05-A-02';

/// Returns true when [deviceCode] represents a wall-mounted IoT fire/gas
/// sensor & alarm beacon rather than a company workstation.
bool isHardwareBeaconCode(String deviceCode) {
  final upper = deviceCode.trim().toUpperCase();
  return upper == kHardwareBeaconDeviceCode ||
      upper.startsWith('BEACON-') ||
      upper.startsWith('ESP32-') ||
      upper.startsWith('SENSOR-');
}

const List<DemoWorkstationPreset> kBuildingDemoWorkstations = [
  // Tầng 1
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F01-A-01',
    secret: kDemoDeviceSecret,
    floor: 1,
    zoneLetter: 'A',
    zoneCode: 'F01-A',
    roomLabel: 'Sảnh lễ tân & Cửa chính',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F01-B-01',
    secret: kDemoDeviceSecret,
    floor: 1,
    zoneLetter: 'B',
    zoneCode: 'F01-B',
    roomLabel: 'Phòng trực An ninh',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F01-C-01',
    secret: kDemoDeviceSecret,
    floor: 1,
    zoneLetter: 'C',
    zoneCode: 'F01-C',
    roomLabel: 'Phòng Kỹ thuật điện & UPS',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F01-D-01',
    secret: kDemoDeviceSecret,
    floor: 1,
    zoneLetter: 'D',
    zoneCode: 'F01-D',
    roomLabel: 'Khu thang máy & Hầm xe',
  ),

  // Tầng 2
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F02-A-01',
    secret: kDemoDeviceSecret,
    floor: 2,
    zoneLetter: 'A',
    zoneCode: 'F02-A',
    roomLabel: 'Khu Dịch vụ khách hàng',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F02-B-01',
    secret: kDemoDeviceSecret,
    floor: 2,
    zoneLetter: 'B',
    zoneCode: 'F02-B',
    roomLabel: 'Phòng Hành chính & Pháp lý',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F02-C-01',
    secret: kDemoDeviceSecret,
    floor: 2,
    zoneLetter: 'C',
    zoneCode: 'F02-C',
    roomLabel: 'Phòng họp lớn 2C',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F02-D-01',
    secret: kDemoDeviceSecret,
    floor: 2,
    zoneLetter: 'D',
    zoneCode: 'F02-D',
    roomLabel: 'Khu tiếp khách & Thang bộ B',
  ),

  // Tầng 3
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F03-A-01',
    secret: kDemoDeviceSecret,
    floor: 3,
    zoneLetter: 'A',
    zoneCode: 'F03-A',
    roomLabel: 'Phòng Kế toán & Tài chính',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F03-B-01',
    secret: kDemoDeviceSecret,
    floor: 3,
    zoneLetter: 'B',
    zoneCode: 'F03-B',
    roomLabel: 'Phòng Nhân sự (HR)',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F03-C-01',
    secret: kDemoDeviceSecret,
    floor: 3,
    zoneLetter: 'C',
    zoneCode: 'F03-C',
    roomLabel: 'Phòng lưu trữ hồ sơ',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F03-D-01',
    secret: kDemoDeviceSecret,
    floor: 3,
    zoneLetter: 'D',
    zoneCode: 'F03-D',
    roomLabel: 'Khu Pantry tầng 3',
  ),

  // Tầng 4
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F04-A-01',
    secret: kDemoDeviceSecret,
    floor: 4,
    zoneLetter: 'A',
    zoneCode: 'F04-A',
    roomLabel: 'Phòng Marketing & Truyền thông',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F04-B-01',
    secret: kDemoDeviceSecret,
    floor: 4,
    zoneLetter: 'B',
    zoneCode: 'F04-B',
    roomLabel: 'Phòng Thiết kế sáng tạo',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F04-C-01',
    secret: kDemoDeviceSecret,
    floor: 4,
    zoneLetter: 'C',
    zoneCode: 'F04-C',
    roomLabel: 'Studio & Phòng họp 4C',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F04-D-01',
    secret: kDemoDeviceSecret,
    floor: 4,
    zoneLetter: 'D',
    zoneCode: 'F04-D',
    roomLabel: 'Khu nghỉ giải lao tầng 4',
  ),

  // Tầng 5
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F05-A-01',
    secret: kDemoDeviceSecret,
    floor: 5,
    zoneLetter: 'A',
    zoneCode: 'F05-A',
    roomLabel: 'Phòng Kỹ thuật & Hành lang A',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F05-B-01',
    secret: kDemoDeviceSecret,
    floor: 5,
    zoneLetter: 'B',
    zoneCode: 'F05-B',
    roomLabel: 'Văn phòng Kinh doanh',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F05-C-01',
    secret: kDemoDeviceSecret,
    floor: 5,
    zoneLetter: 'C',
    zoneCode: 'F05-C',
    roomLabel: 'Phòng họp 5C',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F05-D-01',
    secret: kDemoDeviceSecret,
    floor: 5,
    zoneLetter: 'D',
    zoneCode: 'F05-D',
    roomLabel: 'Khu Pantry & Thang bộ B',
  ),

  // Tầng 6
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F06-A-01',
    secret: kDemoDeviceSecret,
    floor: 6,
    zoneLetter: 'A',
    zoneCode: 'F06-A',
    roomLabel: 'Phòng Phát triển Phần mềm A',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F06-B-01',
    secret: kDemoDeviceSecret,
    floor: 6,
    zoneLetter: 'B',
    zoneCode: 'F06-B',
    roomLabel: 'Phòng Kiểm thử (QA/QC)',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F06-C-01',
    secret: kDemoDeviceSecret,
    floor: 6,
    zoneLetter: 'C',
    zoneCode: 'F06-C',
    roomLabel: 'Phòng Lab Thiết bị IoT',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F06-D-01',
    secret: kDemoDeviceSecret,
    floor: 6,
    zoneLetter: 'D',
    zoneCode: 'F06-D',
    roomLabel: 'Khu sinh hoạt chung tầng 6',
  ),

  // Tầng 7
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F07-A-01',
    secret: kDemoDeviceSecret,
    floor: 7,
    zoneLetter: 'A',
    zoneCode: 'F07-A',
    roomLabel: 'Phòng Vận hành Hệ thống (IT Ops)',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F07-B-01',
    secret: kDemoDeviceSecret,
    floor: 7,
    zoneLetter: 'B',
    zoneCode: 'F07-B',
    roomLabel: 'Phòng An ninh mạng (SOC)',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F07-C-01',
    secret: kDemoDeviceSecret,
    floor: 7,
    zoneLetter: 'C',
    zoneCode: 'F07-C',
    roomLabel: 'Phòng họp kỹ thuật 7C',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F07-D-01',
    secret: kDemoDeviceSecret,
    floor: 7,
    zoneLetter: 'D',
    zoneCode: 'F07-D',
    roomLabel: 'Khu hành lang & Thang bộ B',
  ),

  // Tầng 8
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F08-A-01',
    secret: kDemoDeviceSecret,
    floor: 8,
    zoneLetter: 'A',
    zoneCode: 'F08-A',
    roomLabel: 'Khối Nghiên cứu & Phát triển (R&D)',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F08-B-01',
    secret: kDemoDeviceSecret,
    floor: 8,
    zoneLetter: 'B',
    zoneCode: 'F08-B',
    roomLabel: 'Phòng Phân tích Dữ liệu',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F08-C-01',
    secret: kDemoDeviceSecret,
    floor: 8,
    zoneLetter: 'C',
    zoneCode: 'F08-C',
    roomLabel: 'Phòng Đào tạo nội bộ',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F08-D-01',
    secret: kDemoDeviceSecret,
    floor: 8,
    zoneLetter: 'D',
    zoneCode: 'F08-D',
    roomLabel: 'Khu Pantry tầng 8',
  ),

  // Tầng 9
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F09-A-01',
    secret: kDemoDeviceSecret,
    floor: 9,
    zoneLetter: 'A',
    zoneCode: 'F09-A',
    roomLabel: 'Hội trường lớn tầng 9',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F09-B-01',
    secret: kDemoDeviceSecret,
    floor: 9,
    zoneLetter: 'B',
    zoneCode: 'F09-B',
    roomLabel: 'Phòng Hội thảo & Tiếp đón',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F09-C-01',
    secret: kDemoDeviceSecret,
    floor: 9,
    zoneLetter: 'C',
    zoneCode: 'F09-C',
    roomLabel: 'Phòng Điều khiển Âm thanh',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F09-D-01',
    secret: kDemoDeviceSecret,
    floor: 9,
    zoneLetter: 'D',
    zoneCode: 'F09-D',
    roomLabel: 'Sảnh chờ & Lối thoát hiểm B',
  ),

  // Tầng 10
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F10-A-01',
    secret: kDemoDeviceSecret,
    floor: 10,
    zoneLetter: 'A',
    zoneCode: 'F10-A',
    roomLabel: 'Văn phòng Ban Giám đốc',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F10-B-01',
    secret: kDemoDeviceSecret,
    floor: 10,
    zoneLetter: 'B',
    zoneCode: 'F10-B',
    roomLabel: 'Phòng họp Hội đồng',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F10-C-01',
    secret: kDemoDeviceSecret,
    floor: 10,
    zoneLetter: 'C',
    zoneCode: 'F10-C',
    roomLabel: 'Trung tâm Dữ liệu (Server Room)',
  ),
  DemoWorkstationPreset(
    deviceCode: 'DEV-A-F10-D-01',
    secret: kDemoDeviceSecret,
    floor: 10,
    zoneLetter: 'D',
    zoneCode: 'F10-D',
    roomLabel: 'Lối lên sân thượng & Kỹ thuật',
  ),
];

List<DemoWorkstationPreset> workstationsForFloor(int? floor) {
  if (floor == null) return kBuildingDemoWorkstations;
  return kBuildingDemoWorkstations.where((w) => w.floor == floor).toList(growable: false);
}
