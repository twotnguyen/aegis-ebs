import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../theme/aegis_theme.dart';

/// User selection returned by [ResetDatabaseDialog].
class ResetDatabaseSelection {
  const ResetDatabaseSelection({
    required this.mode,
    required this.confirm,
    this.alsoClearEsp32Inbox = false,
  });

  final String mode; // 'FACTORY' | 'HISTORY_ONLY'
  final String confirm;
  final bool alsoClearEsp32Inbox;

  bool get isHistoryOnly => mode == 'HISTORY_ONLY';
}

/// Clean Light/Dark modal dialog for confirming `ADMIN_DB_RESET` / `./run demo wipe`.
/// Requires exact text `RESET` before enabling the danger confirm CTA.
class ResetDatabaseDialog extends StatefulWidget {
  const ResetDatabaseDialog({
    super.key,
    this.title = 'Xóa sạch cơ sở dữ liệu (Demo mới)',
    this.subtitle =
        'Chọn phạm vi xóa sạch dữ liệu. Hệ thống sẽ ghi lại bản ghi genesis SHA-256 (seq=1) ngay trong giao dịch.',
    this.showClearEsp32Option = false,
    this.initialClearEsp32Inbox = true,
  });

  final String title;
  final String subtitle;
  final bool showClearEsp32Option;
  final bool initialClearEsp32Inbox;

  @override
  State<ResetDatabaseDialog> createState() => _ResetDatabaseDialogState();
}

class _ResetDatabaseDialogState extends State<ResetDatabaseDialog> {
  String _mode = 'FACTORY';
  final _confirmCtrl = TextEditingController();
  late bool _alsoClearEsp32;

  @override
  void initState() {
    super.initState();
    _alsoClearEsp32 = widget.showClearEsp32Option && widget.initialClearEsp32Inbox;
  }

  bool get _canConfirm => _confirmCtrl.text.trim() == 'RESET';

  @override
  void dispose() {
    _confirmCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final critFg = p.semanticText(AegisColors.critical);
    final dialogW = math.min(480.0, math.max(280.0, MediaQuery.sizeOf(context).width - 48));

    return AlertDialog(
      title: Row(
        children: [
          Icon(Icons.delete_sweep_outlined, color: critFg, size: 24),
          const SizedBox(width: 9),
          Expanded(
            child: Text(
              widget.title,
              style: TextStyle(fontSize: 16.5, fontWeight: FontWeight.w800, color: p.text),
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
                widget.subtitle,
                style: TextStyle(fontSize: 12.5, color: p.muted, height: 1.4),
              ),
              const SizedBox(height: 14),
              _ModeChoiceCard(
                selected: _mode == 'FACTORY',
                title: 'Reset sạch về mặc định — 4 user & thiết bị chuẩn',
                description:
                    'Xóa toàn bộ cảnh báo, ACK, SOS/Sự cố, audit & tài khoản tạo thêm; khôi phục 4 user mẫu, toàn bộ thiết bị bật sẵn và chuỗi Audit mới.',
                badge: 'FACTORY',
                accent: AegisColors.critical,
                onTap: () => setState(() => _mode = 'FACTORY'),
              ),
              const SizedBox(height: 8),
              _ModeChoiceCard(
                selected: _mode == 'HISTORY_ONLY',
                title: 'Chỉ xóa lịch sử, giữ User & Device',
                description:
                    'Xóa toàn bộ lịch sử cảnh báo, điểm danh, SOS/Sự cố & audit nhưng giữ nguyên tài khoản, phân quyền và thiết bị hiện có.',
                badge: 'HISTORY_ONLY',
                accent: AegisColors.warning,
                onTap: () => setState(() => _mode = 'HISTORY_ONLY'),
              ),
              const SizedBox(height: 12),
              if (widget.showClearEsp32Option) ...[
                CheckboxListTile(
                  value: _alsoClearEsp32,
                  onChanged: (v) => setState(() => _alsoClearEsp32 = v ?? false),
                  contentPadding: EdgeInsets.zero,
                  dense: true,
                  controlAffinity: ListTileControlAffinity.leading,
                  title: Text(
                    'Đồng thời xóa sạch bộ nhớ cảnh báo (Inbox) trên ESP32-S3',
                    style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: p.text),
                  ),
                  subtitle: Text(
                    'Gửi lệnh CLEAR_INBOX qua Wi-Fi/TLS (hoặc qua USB nếu đang cắm) để màn hình ESP32 sạch hoàn toàn.',
                    style: TextStyle(fontSize: 11.5, color: p.muted),
                  ),
                ),
                const SizedBox(height: 8),
              ],
              TextField(
                controller: _confirmCtrl,
                onChanged: (_) => setState(() {}),
                decoration: const InputDecoration(
                  labelText: 'Nhập chính xác RESET để xác nhận',
                  hintText: 'RESET',
                  prefixIcon: Icon(Icons.warning_amber_rounded, size: 19),
                ),
              ),
            ],
          ),
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Hủy'),
        ),
        FilledButton.icon(
          style: FilledButton.styleFrom(
            backgroundColor: AegisColors.critical,
            foregroundColor: Colors.white,
          ),
          onPressed: _canConfirm
              ? () => Navigator.of(context).pop(
                    ResetDatabaseSelection(
                      mode: _mode,
                      confirm: 'RESET',
                      alsoClearEsp32Inbox: _alsoClearEsp32,
                    ),
                  )
              : null,
          icon: const Icon(Icons.delete_forever_outlined, size: 18),
          label: const Text('Xác nhận xóa sạch DB'),
        ),
      ],
    );
  }
}

class _ModeChoiceCard extends StatelessWidget {
  const _ModeChoiceCard({
    required this.selected,
    required this.title,
    required this.description,
    required this.badge,
    required this.accent,
    required this.onTap,
  });

  final bool selected;
  final String title;
  final String description;
  final String badge;
  final Color accent;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final fg = p.semanticText(accent);
    return InkWell(
      borderRadius: BorderRadius.circular(11),
      onTap: onTap,
      child: Container(
        width: double.infinity,
        padding: const EdgeInsets.all(12),
        decoration: BoxDecoration(
          color: selected ? accent.withValues(alpha: p.isDark ? 0.14 : 0.07) : p.surfaceHigh,
          borderRadius: BorderRadius.circular(11),
          border: Border.all(
            color: selected ? accent.withValues(alpha: 0.7) : p.border,
            width: selected ? 1.4 : 1,
          ),
        ),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Padding(
              padding: const EdgeInsets.only(top: 1),
              child: Icon(
                selected ? Icons.radio_button_checked : Icons.radio_button_unchecked,
                size: 19,
                color: selected ? fg : p.muted,
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Wrap(
                    spacing: 6,
                    runSpacing: 4,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      Text(
                        title,
                        style: TextStyle(
                          fontWeight: FontWeight.w700,
                          fontSize: 13,
                          color: p.text,
                        ),
                      ),
                      AegisStatusBadge(label: badge, color: accent, compact: true),
                    ],
                  ),
                  const SizedBox(height: 4),
                  Text(
                    description,
                    style: TextStyle(fontSize: 11.5, color: p.muted, height: 1.38),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _HwComponentSpec {
  const _HwComponentSpec(this.code, this.label, this.icon);

  final String code;
  final String label;
  final IconData icon;
}

/// Interactive ESP32-S3 Board Hardware Self-Test modal sending `DEVICE_HW_TEST` over TLS `:9443`.
class DeviceHwTestDialog extends StatefulWidget {
  const DeviceHwTestDialog({
    super.key,
    required this.deviceCode,
    required this.onRunTest,
    this.locationLabel = '',
  });

  final String deviceCode;
  final String locationLabel;
  final Future<Map<String, dynamic>> Function(String component) onRunTest;

  @override
  State<DeviceHwTestDialog> createState() => _DeviceHwTestDialogState();
}

class _DeviceHwTestDialogState extends State<DeviceHwTestDialog> {
  static const List<_HwComponentSpec> _components = [
    _HwComponentSpec('LED_RED', 'LED Đỏ (GPIO 4)', Icons.lightbulb_outline),
    _HwComponentSpec('LED_YELLOW', 'LED Vàng (GPIO 5)', Icons.lightbulb_outline),
    _HwComponentSpec('LED_GREEN', 'LED Xanh (GPIO 6)', Icons.lightbulb_outline),
    _HwComponentSpec('LED_ALL', 'Chạy 3 LED', Icons.flare_outlined),
    _HwComponentSpec('RGB', 'LED RGB Onboard', Icons.palette_outlined),
    _HwComponentSpec('BUZZER', 'Còi Buzzer', Icons.volume_up_outlined),
    _HwComponentSpec('TFT', 'Màn hình TFT', Icons.screenshot_monitor_outlined),
    _HwComponentSpec('TOUCH', 'Cảm ứng Touch', Icons.touch_app_outlined),
    _HwComponentSpec('BUTTONS', '3 Nút nhấn', Icons.smart_button_outlined),
    _HwComponentSpec('SENSORS', 'Cảm biến Lửa/Gas', Icons.sensors),
    _HwComponentSpec('FLASH', 'Flash & Wi-Fi', Icons.sd_storage_outlined),
    _HwComponentSpec('CLEAR_INBOX', 'Xóa Inbox mạch', Icons.cleaning_services_outlined),
    _HwComponentSpec('REBOOT', 'Khởi động lại mạch', Icons.restart_alt_rounded),
    _HwComponentSpec('EXIT', 'Thoát menu Test', Icons.exit_to_app_outlined),
  ];

  bool _running = false;
  String? _runningComponent;
  Map<String, dynamic>? _result;

  Future<void> _trigger(String component) async {
    if (_running) return;
    if (component == 'REBOOT') {
      final ok = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: const Text('Khởi động lại ESP32-S3?'),
          content: Text(
            'Thiết bị ${widget.deviceCode} sẽ ngắt kết nối TLS trong khoảng 4–8 giây để khởi động lại sạch.',
          ),
          actions: [
            TextButton(onPressed: () => Navigator.of(ctx).pop(false), child: const Text('Hủy')),
            FilledButton(
              style: FilledButton.styleFrom(
                backgroundColor: AegisColors.warning,
                foregroundColor: Colors.white,
              ),
              onPressed: () => Navigator.of(ctx).pop(true),
              child: const Text('Khởi động lại'),
            ),
          ],
        ),
      );
      if (ok != true || !mounted) return;
    }
    setState(() {
      _running = true;
      _runningComponent = component;
    });
    final res = await widget.onRunTest(component);
    if (!mounted) return;
    setState(() {
      _running = false;
      _runningComponent = null;
      _result = res;
    });
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final screenW = MediaQuery.sizeOf(context).width;
    final dialogW = math.min(580.0, math.max(280.0, screenW - 40));

    return AlertDialog(
      titlePadding: const EdgeInsets.fromLTRB(20, 16, 12, 8),
      contentPadding: const EdgeInsets.fromLTRB(20, 8, 20, 12),
      title: Row(
        children: [
          Icon(Icons.memory_outlined, color: p.brand, size: 23),
          const SizedBox(width: 9),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'Test mạch: ${widget.deviceCode}',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(fontSize: 16.5, fontWeight: FontWeight.w800, color: p.text),
                ),
                if (widget.locationLabel.isNotEmpty)
                  Text(
                    widget.locationLabel,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(fontSize: 12, color: p.muted, fontWeight: FontWeight.w500),
                  ),
              ],
            ),
          ),
          IconButton(
            tooltip: 'Đóng',
            onPressed: () => Navigator.of(context).pop(),
            icon: Icon(Icons.close, size: 19, color: p.muted),
          ),
        ],
      ),
      content: SizedBox(
        width: dialogW,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              // Prominent Auto-Test All CTA
              FilledButton.icon(
                style: FilledButton.styleFrom(
                  padding: const EdgeInsets.symmetric(vertical: 14, horizontal: 16),
                ),
                onPressed: _running ? null : () => _trigger('ALL'),
                icon: _running && _runningComponent == 'ALL'
                    ? const SizedBox(
                        width: 16,
                        height: 16,
                        child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white),
                      )
                    : const Icon(Icons.playlist_play_rounded, size: 22),
                label: Text(
                  _running && _runningComponent == 'ALL'
                      ? 'Đang chạy Auto-Test tất cả...'
                      : 'Chạy Auto-Test tất cả',
                ),
              ),
              const SizedBox(height: 12),

              // Individual component grid (2 columns on standard screens, 1 col on ultra-narrow)
              Text(
                'Kiểm tra từng linh kiện riêng lẻ:',
                style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: p.muted),
              ),
              const SizedBox(height: 8),
              LayoutBuilder(
                builder: (_, c) {
                  final cols = c.maxWidth >= 320 ? 2 : 1;
                  const gap = 8.0;
                  final itemW = (c.maxWidth - gap * (cols - 1)) / cols;
                  return Wrap(
                    spacing: gap,
                    runSpacing: gap,
                    children: _components.map((spec) {
                      final busyThis = _running && _runningComponent == spec.code;
                      final isExit = spec.code == 'EXIT';
                      return SizedBox(
                        width: itemW,
                        child: OutlinedButton.icon(
                          style: OutlinedButton.styleFrom(
                            alignment: Alignment.centerLeft,
                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 10),
                            foregroundColor: isExit ? p.muted : p.text,
                          ),
                          onPressed: _running ? null : () => _trigger(spec.code),
                          icon: busyThis
                              ? const SizedBox(
                                  width: 14,
                                  height: 14,
                                  child: CircularProgressIndicator(strokeWidth: 2),
                                )
                              : Icon(spec.icon, size: 16, color: isExit ? p.muted : p.brand),
                          label: Text(
                            spec.label,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600),
                          ),
                        ),
                      );
                    }).toList(),
                  );
                },
              ),

              if (_running) ...[
                const SizedBox(height: 14),
                const LinearProgressIndicator(),
                const SizedBox(height: 6),
                Text(
                  'Đang gửi lệnh $_runningComponent tới ${widget.deviceCode} qua TLS :9443 (chờ tối đa 12s)...',
                  style: TextStyle(fontSize: 12, color: p.brand, fontWeight: FontWeight.w600),
                ),
              ],

              if (_result != null) ...[
                const SizedBox(height: 14),
                _buildResultCard(context, _result!, p),
              ],
            ],
          ),
        ),
      ),
      actions: [
        OutlinedButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Đóng'),
        ),
      ],
    );
  }

  Widget _buildResultCard(BuildContext context, Map<String, dynamic> res, AegisPalette p) {
    final ok = res['ok'] == true;
    final passed = res['passed'] == true;
    final code = (res['code'] ?? (ok && passed ? 'PASS' : 'FAIL')).toString().toUpperCase();
    final component = (res['component'] ?? '').toString();
    final summary = (res['summary'] ?? res['message'] ?? '').toString();
    final durationMs = (res['durationMs'] as num?)?.toInt() ?? 0;
    final details = res['details'] is Map<String, dynamic>
        ? res['details'] as Map<String, dynamic>
        : const <String, dynamic>{};

    final bool isWarnCode = code == 'DEVICE_OFFLINE' || code == 'TIMEOUT';
    final Color statusColor = (ok && passed)
        ? AegisColors.ok
        : (isWarnCode ? AegisColors.warning : AegisColors.critical);
    final String statusLabel = (ok && passed)
        ? 'PASS'
        : (isWarnCode ? code : 'FAIL');

    final telemetryChips = _extractTelemetryChips(details);
    final items = (details['items'] as List? ?? const [])
        .whereType<Map>()
        .map((m) => Map<String, dynamic>.from(m))
        .toList();

    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: statusColor.withValues(alpha: p.isDark ? 0.12 : 0.06),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: statusColor.withValues(alpha: 0.55)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              AegisStatusBadge(
                label: statusLabel,
                color: statusColor,
                icon: (ok && passed)
                    ? Icons.check_circle_outline
                    : (isWarnCode ? Icons.schedule : Icons.error_outline),
                compact: true,
              ),
              if (component.isNotEmpty)
                Text(
                  component,
                  style: TextStyle(fontWeight: FontWeight.w800, fontSize: 13, color: p.text),
                ),
              if (durationMs > 0)
                Text(
                  '${durationMs}ms',
                  style: TextStyle(
                    fontSize: 11.5,
                    color: p.muted,
                    fontFeatures: const [FontFeature.tabularFigures()],
                  ),
                ),
            ],
          ),
          if (summary.isNotEmpty) ...[
            const SizedBox(height: 6),
            Text(
              summary,
              style: TextStyle(fontSize: 12.5, color: p.text, height: 1.38),
            ),
          ],
          if (telemetryChips.isNotEmpty) ...[
            const SizedBox(height: 10),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: telemetryChips
                  .map((chip) => Container(
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                        decoration: BoxDecoration(
                          color: p.surface,
                          borderRadius: BorderRadius.circular(7),
                          border: Border.all(color: p.border),
                        ),
                        child: Text(
                          chip,
                          style: TextStyle(
                            fontSize: 11.5,
                            fontWeight: FontWeight.w600,
                            color: p.textSecondary,
                            fontFeatures: const [FontFeature.tabularFigures()],
                          ),
                        ),
                      ))
                  .toList(),
            ),
          ],
          if (items.isNotEmpty) ...[
            const SizedBox(height: 10),
            Divider(height: 1, color: p.border),
            const SizedBox(height: 8),
            ...items.map((item) {
              final itemPass = item['passed'] == true;
              final c = itemPass ? AegisColors.ok : AegisColors.critical;
              return Padding(
                padding: const EdgeInsets.symmetric(vertical: 3),
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Icon(
                      itemPass ? Icons.check_circle : Icons.cancel,
                      size: 15,
                      color: p.semanticText(c),
                    ),
                    const SizedBox(width: 7),
                    Expanded(
                      child: Text(
                        '${item['component'] ?? ''}: ${item['summary'] ?? (itemPass ? 'PASS' : 'FAIL')}',
                        style: TextStyle(fontSize: 12, color: p.text),
                      ),
                    ),
                  ],
                ),
              );
            }),
          ],
        ],
      ),
    );
  }

  List<String> _extractTelemetryChips(Map<String, dynamic> d) {
    final chips = <String>[];
    if (d['ky026Do'] != null || d['ky026AoMv'] != null) {
      final doVal = d['ky026Do'];
      final aoVal = d['ky026AoMv'];
      chips.add('KY-026: DO=${doVal ?? '—'} · AO=${aoVal ?? '—'} mV');
    }
    if (d['mq2AoMv'] != null) {
      final ao = d['mq2AoMv'];
      final base = d['mq2BaselineMv'];
      final delta = d['mq2DeltaMv'];
      chips.add('MQ-2: $ao mV${base != null ? ' (base $base' : ''}${delta != null ? ', Δ$delta mV)' : (base != null ? ')' : '')}');
    }
    if (d['flashUsedBytes'] != null && d['flashTotalBytes'] != null) {
      final usedKb = ((d['flashUsedBytes'] as num).toDouble() / 1024).toStringAsFixed(0);
      final totalKb = ((d['flashTotalBytes'] as num).toDouble() / 1024).toStringAsFixed(0);
      chips.add('Flash: $usedKb / $totalKb KB');
    } else if (d['flashOk'] != null) {
      chips.add('Flash: ${d['flashOk'] == true ? 'OK' : 'ERR'}');
    }
    if (d['rssiDbm'] != null) {
      chips.add('Wi-Fi: ${d['rssiDbm']} dBm');
    }
    if (d['freeHeap'] != null) {
      final heapKb = ((d['freeHeap'] as num).toDouble() / 1024).toStringAsFixed(0);
      chips.add('Heap: $heapKb KB');
    }
    if (d['inboxCount'] != null) {
      chips.add('Inbox: ${d['inboxCount']}');
    }
    return chips;
  }
}
