import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../core/models/building_topology.dart';
import '../../core/models/field_report.dart';
import '../theme/aegis_theme.dart';

class FieldReportSubmission {
  const FieldReportSubmission({
    required this.reportType,
    required this.category,
    required this.affectedFloor,
    required this.affectedZone,
    required this.affectedAsset,
    required this.note,
  });

  final String reportType; // 'SOS' | 'FACILITY'
  final String category;
  final int affectedFloor;
  final String affectedZone;
  final String affectedAsset;
  final String note;
}

/// Urgent life-safety SOS Report dialog (Cháy/Khói, Rò rỉ khí, An ninh, Y tế).
class SosReportDialog extends StatefulWidget {
  const SosReportDialog({
    super.key,
    required this.senderLocation,
    required this.senderFloor,
    required this.senderZone,
    required this.isOnline,
  });

  final String senderLocation;
  final int senderFloor;
  final String senderZone;
  final bool isOnline;

  @override
  State<SosReportDialog> createState() => _SosReportDialogState();
}

class _SosReportDialogState extends State<SosReportDialog> {
  static const _kinds = [
    ('FIRE', 'Phát hiện khói / cháy'),
    ('GAS_LEAK', 'Rò rỉ khí / hóa chất'),
    ('SECURITY', 'Sự cố an ninh / người lạ'),
    ('MEDICAL', 'Cần hỗ trợ y tế khẩn cấp'),
  ];

  String _selectedKind = 'FIRE';
  final _noteCtrl = TextEditingController();

  @override
  void dispose() {
    _noteCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final screenW = MediaQuery.sizeOf(context).width;
    final dialogW = math.min(480.0, math.max(280.0, screenW - 48));

    return AlertDialog(
      title: const Row(
        children: [
          Icon(Icons.sos, color: AegisColors.critical, size: 26),
          SizedBox(width: 10),
          Expanded(
            child: Text(
              'Gửi báo khẩn sinh mạng (SOS)',
              style: TextStyle(color: AegisColors.critical, fontWeight: FontWeight.w800, fontSize: 17),
            ),
          ),
        ],
      ),
      content: SizedBox(
        width: dialogW,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'Vị trí xác thực từ phiên TLS: ${widget.senderLocation}',
                style: const TextStyle(fontSize: 12.5, color: AegisColors.muted),
              ),
              if (!widget.isOnline) ...[
                const SizedBox(height: 8),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(9),
                  decoration: BoxDecoration(
                    color: AegisColors.warning.withValues(alpha: 0.14),
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(color: AegisColors.warning.withValues(alpha: 0.5)),
                  ),
                  child: const Text(
                    'Đang ngoại tuyến — SOS sẽ được xếp hàng đợi cục bộ và gửi ngay khi nối lại mạng.',
                    style: TextStyle(fontSize: 12, color: AegisColors.warning),
                  ),
                ),
              ],
              const SizedBox(height: 14),
              const Text('Loại tình huống khẩn cấp:', style: TextStyle(fontWeight: FontWeight.w600)),
              const SizedBox(height: 8),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: _kinds
                    .map((k) => ChoiceChip(
                          label: Text(k.$2),
                          selected: _selectedKind == k.$1,
                          selectedColor: AegisColors.critical.withValues(alpha: 0.32),
                          onSelected: (_) => setState(() => _selectedKind = k.$1),
                        ))
                    .toList(),
              ),
              const SizedBox(height: 14),
              TextField(
                controller: _noteCtrl,
                maxLines: 3,
                maxLength: 200,
                decoration: const InputDecoration(
                  labelText: 'Mô tả ngắn gọn tình huống',
                  hintText: 'VD: Có khói gần cầu thang bộ B tầng 5...',
                ),
              ),
            ],
          ),
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context), child: const Text('Hủy')),
        FilledButton.icon(
          style: FilledButton.styleFrom(
            backgroundColor: AegisColors.critical,
            foregroundColor: Colors.white,
          ),
          onPressed: () {
            final label = _kinds.firstWhere((e) => e.$1 == _selectedKind).$2;
            final extra = _noteCtrl.text.trim();
            Navigator.pop(
              context,
              FieldReportSubmission(
                reportType: 'SOS',
                category: _selectedKind,
                affectedFloor: widget.senderFloor,
                affectedZone: widget.senderZone,
                affectedAsset: '',
                note: extra.isEmpty ? label : '$label — $extra',
              ),
            );
          },
          icon: const Icon(Icons.campaign, size: 18),
          label: const Text('GỬI SOS NGAY'),
        ),
      ],
    );
  }
}

/// Operational Facility Report dialog (mất mạng, mất điện, cúp/rò nước, hỏng máy...)
/// supporting reporting on behalf of another room/offline machine + local offline outbox.
class FacilityReportDialog extends StatefulWidget {
  const FacilityReportDialog({
    super.key,
    required this.senderLocation,
    required this.senderFloor,
    required this.senderZone,
    required this.floors,
    required this.zones,
    required this.isOnline,
  });

  final String senderLocation;
  final int senderFloor;
  final String senderZone;
  final List<FloorInfo> floors;
  final List<ZoneInfo> zones;
  final bool isOnline;

  @override
  State<FacilityReportDialog> createState() => _FacilityReportDialogState();
}

class _FacilityReportDialogState extends State<FacilityReportDialog> {
  FacilityCategory _category = FacilityCategory.netOutage;
  late int _affectedFloor;
  late String _affectedZone;
  final _assetCtrl = TextEditingController();
  final _noteCtrl = TextEditingController();

  @override
  void initState() {
    super.initState();
    _affectedFloor = widget.senderFloor > 0 ? widget.senderFloor : 5;
    _affectedZone = widget.senderZone;
  }

  @override
  void dispose() {
    _assetCtrl.dispose();
    _noteCtrl.dispose();
    super.dispose();
  }

  List<ZoneInfo> get _zonesForSelectedFloor =>
      widget.zones.where((z) => z.floorNumber == _affectedFloor).toList();

  @override
  Widget build(BuildContext context) {
    final screenW = MediaQuery.sizeOf(context).width;
    final dialogW = math.min(540.0, math.max(280.0, screenW - 48));
    final isNarrow = dialogW < 420;

    final floorNumbers = widget.floors.isNotEmpty
        ? widget.floors.map((f) => f.floorNumber).toList()
        : List<int>.generate(10, (i) => i + 1);
    final floorZones = _zonesForSelectedFloor;
    if (floorZones.isNotEmpty && !floorZones.any((z) => z.zoneCode == _affectedZone)) {
      _affectedZone = floorZones.first.zoneCode;
    }

    final floorField = DropdownButtonFormField<int>(
      isExpanded: true,
      initialValue: floorNumbers.contains(_affectedFloor) ? _affectedFloor : floorNumbers.first,
      decoration: const InputDecoration(isDense: true, labelText: 'Tầng'),
      items: floorNumbers
          .map((n) => DropdownMenuItem(value: n, child: Text('Tầng $n', overflow: TextOverflow.ellipsis)))
          .toList(),
      onChanged: (v) {
        if (v == null) return;
        setState(() {
          _affectedFloor = v;
          final zs = widget.zones.where((z) => z.floorNumber == v).toList();
          _affectedZone = zs.isNotEmpty ? zs.first.zoneCode : 'F${v.toString().padLeft(2, '0')}-A';
        });
      },
    );

    final zoneField = floorZones.isNotEmpty
        ? DropdownButtonFormField<String>(
            isExpanded: true,
            initialValue: _affectedZone,
            decoration: const InputDecoration(isDense: true, labelText: 'Phòng / Khu vực'),
            items: floorZones
                .map((z) => DropdownMenuItem(
                    value: z.zoneCode, child: Text(z.display, overflow: TextOverflow.ellipsis)))
                .toList(),
            onChanged: (v) {
              if (v != null) setState(() => _affectedZone = v);
            },
          )
        : TextFormField(
            initialValue: _affectedZone,
            decoration: const InputDecoration(
              isDense: true,
              labelText: 'Mã phòng / khu vực',
              hintText: 'VD: F05-B',
            ),
            onChanged: (v) => _affectedZone = v.trim(),
          );

    return AlertDialog(
      titlePadding: EdgeInsets.fromLTRB(isNarrow ? 16 : 22, 18, isNarrow ? 16 : 22, 8),
      contentPadding: EdgeInsets.fromLTRB(isNarrow ? 16 : 22, 8, isNarrow ? 16 : 22, 12),
      title: Row(
        children: [
          const Icon(Icons.build_circle_outlined, color: AegisColors.warning, size: 24),
          const SizedBox(width: 9),
          Expanded(
            child: Text(
              'Báo cáo sự cố vận hành (Facility Report)',
              style: TextStyle(fontSize: isNarrow ? 15.5 : 17.5, fontWeight: FontWeight.w800),
            ),
          ),
        ],
      ),
      content: SizedBox(
        width: dialogW,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'Máy gửi (xác thực TLS): ${widget.senderLocation}',
                style: const TextStyle(fontSize: 12.5, color: AegisColors.muted),
              ),
              if (!widget.isOnline) ...[
                const SizedBox(height: 8),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: const Color(0xFFA855F7).withValues(alpha: 0.14),
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(color: const Color(0xFFA855F7)),
                  ),
                  child: const Text(
                    'Máy đang ngoại tuyến (mất mạng LAN) — báo cáo sẽ được lưu vào hàng đợi cục bộ và tự gửi ngay khi kết nối lại.',
                    style: TextStyle(fontSize: 12, color: Color(0xFFD8B4FE)),
                  ),
                ),
              ],
              const SizedBox(height: 14),
              const Text('1. Loại sự cố:', style: TextStyle(fontWeight: FontWeight.w600)),
              const SizedBox(height: 8),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: FacilityCategory.values
                    .map((c) => ChoiceChip(
                          label: Text(c.labelVi),
                          selected: _category == c,
                          onSelected: (_) => setState(() => _category = c),
                        ))
                    .toList(),
              ),
              const SizedBox(height: 14),
              const Text(
                '2. Khu vực / phòng bị sự cố (có thể chọn phòng khác nếu báo hộ máy mất mạng):',
                style: TextStyle(fontWeight: FontWeight.w600, fontSize: 13),
              ),
              const SizedBox(height: 8),
              if (isNarrow) ...[
                floorField,
                const SizedBox(height: 10),
                zoneField,
              ] else
                Row(
                  children: [
                    SizedBox(width: 138, child: floorField),
                    const SizedBox(width: 10),
                    Expanded(child: zoneField),
                  ],
                ),
              const SizedBox(height: 12),
              TextField(
                controller: _assetCtrl,
                maxLength: 80,
                decoration: const InputDecoration(
                  labelText: 'Thiết bị / vị trí cụ thể bị ảnh hưởng (tùy chọn)',
                  hintText: 'VD: Máy PC-06-03, ổ điện dãy B, nhà vệ sinh khu C...',
                ),
              ),
              const SizedBox(height: 8),
              TextField(
                controller: _noteCtrl,
                maxLines: 3,
                maxLength: 300,
                decoration: InputDecoration(
                  labelText: 'Mô tả chi tiết sự cố',
                  hintText: _category.hintVi,
                ),
              ),
            ],
          ),
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context), child: const Text('Hủy')),
        FilledButton.icon(
          onPressed: () {
            final note = _noteCtrl.text.trim();
            Navigator.pop(
              context,
              FieldReportSubmission(
                reportType: 'FACILITY',
                category: _category.wire,
                affectedFloor: _affectedFloor,
                affectedZone: _affectedZone,
                affectedAsset: _assetCtrl.text.trim(),
                note: note.isEmpty ? _category.labelVi : note,
              ),
            );
          },
          icon: const Icon(Icons.send, size: 17),
          label: Text(widget.isOnline ? 'Gửi về Trung tâm / Admin' : 'Lưu hàng đợi gửi tự động'),
        ),
      ],
    );
  }
}
