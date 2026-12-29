import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../core/services/esp32_control_service.dart';
import '../theme/aegis_theme.dart';

class _EspComponentAction {
  const _EspComponentAction(this.code, this.label, this.icon, {this.usbOnly = false});

  final String code;
  final String label;
  final IconData icon;
  final bool usbOnly;
}

/// Sub-tab 3 of the Desktop Control Center:
/// Complete ESP32-S3 hardware management (USB Serial + Remote Wi-Fi/TLS),
/// `secrets.h` Wi-Fi/IP/Device configuration, PlatformIO Build & Flash,
/// Live 115200 Serial Monitor, and Android USB ADB helper.
class Esp32ControlTab extends StatefulWidget {
  const Esp32ControlTab({
    super.key,
    required this.esp32,
    required this.primaryLanIp,
  });

  final Esp32ControlService esp32;
  final String primaryLanIp;

  @override
  State<Esp32ControlTab> createState() => _Esp32ControlTabState();
}

class _Esp32ControlTabState extends State<Esp32ControlTab> {
  static const List<_EspComponentAction> _componentActions = [
    _EspComponentAction('LED_RED', 'LED Đỏ (GPIO 4)', Icons.lightbulb_outline),
    _EspComponentAction('LED_YELLOW', 'LED Vàng (GPIO 5)', Icons.lightbulb_outline),
    _EspComponentAction('LED_GREEN', 'LED Xanh (GPIO 6)', Icons.lightbulb_outline),
    _EspComponentAction('LED_ALL', 'Chạy 3 LED', Icons.flare_outlined),
    _EspComponentAction('RGB', 'LED RGB Onboard', Icons.palette_outlined),
    _EspComponentAction('BUZZER', 'Còi Buzzer', Icons.volume_up_outlined),
    _EspComponentAction('TFT', 'Màn hình TFT', Icons.screenshot_monitor_outlined),
    _EspComponentAction('TOUCH', 'Cảm ứng Touch', Icons.touch_app_outlined),
    _EspComponentAction('CAL', 'Hiệu chuẩn Touch', Icons.tune_outlined, usbOnly: true),
    _EspComponentAction('BUTTONS', '3 Nút nhấn', Icons.smart_button_outlined),
    _EspComponentAction('SENSORS', 'Cảm biến Lửa/Gas', Icons.sensors),
    _EspComponentAction('FLASH', 'Flash & Wi-Fi', Icons.sd_storage_outlined),
    _EspComponentAction('STATUS', 'Đọc trạng thái', Icons.info_outline, usbOnly: true),
    _EspComponentAction('MENU', 'Mở menu Test', Icons.grid_view_outlined, usbOnly: true),
    _EspComponentAction('EXIT', 'Thoát menu Test', Icons.exit_to_app_outlined),
  ];

  final _deviceCodeCtrl = TextEditingController();
  final _serialInputCtrl = TextEditingController();
  final _ssidCtrl = TextEditingController();
  final _passCtrl = TextEditingController();
  final _secDeviceCodeCtrl = TextEditingController();
  final _secDeviceSecretCtrl = TextEditingController();
  final _fallbackHostCtrl = TextEditingController();
  final _fallbackPortCtrl = TextEditingController();

  bool _obscureWifiPass = true;
  bool _obscureDevSecret = true;
  bool _secretsSyncedOnce = false;
  String _lastSyncedPath = '';

  @override
  void initState() {
    super.initState();
    _deviceCodeCtrl.text = widget.esp32.targetDeviceCode;
    _syncSecretsFields(widget.esp32.secrets);
  }

  void _syncSecretsFields(Esp32SecretsConfig s) {
    _ssidCtrl.text = s.wifiSsid;
    _passCtrl.text = s.wifiPass;
    _secDeviceCodeCtrl.text = s.deviceCode;
    _secDeviceSecretCtrl.text = s.deviceSecret;
    _fallbackHostCtrl.text = s.fallbackHost;
    _fallbackPortCtrl.text = s.fallbackPort.toString();
    _secretsSyncedOnce = true;
    _lastSyncedPath = '${s.path}|${s.wifiSsid}|${s.deviceCode}|${s.fallbackHost}';
  }

  @override
  void dispose() {
    _deviceCodeCtrl.dispose();
    _serialInputCtrl.dispose();
    _ssidCtrl.dispose();
    _passCtrl.dispose();
    _secDeviceCodeCtrl.dispose();
    _secDeviceSecretCtrl.dispose();
    _fallbackHostCtrl.dispose();
    _fallbackPortCtrl.dispose();
    super.dispose();
  }

  Future<void> _confirmAndReboot(Esp32ControlService ctrl) async {
    final modeLabel = ctrl.useRemoteTls
        ? 'Từ xa qua Wi-Fi/TLS (${ctrl.targetDeviceCode})'
        : 'Qua USB Serial (${ctrl.selectedPort.isEmpty ? 'tự quét' : ctrl.selectedPort})';
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Khởi động lại ESP32-S3?'),
        content: Text(
          'Đường điều khiển: $modeLabel.\n'
          'Mạch sẽ khởi động lại sạch (normal boot) và tự kết nối lại Wi-Fi/Server trong khoảng 5–10 giây.',
        ),
        actions: [
          TextButton(onPressed: () => Navigator.of(ctx).pop(false), child: const Text('Hủy')),
          FilledButton.icon(
            style: FilledButton.styleFrom(
              backgroundColor: AegisColors.warning,
              foregroundColor: Colors.white,
            ),
            onPressed: () => Navigator.of(ctx).pop(true),
            icon: const Icon(Icons.restart_alt_rounded, size: 18),
            label: const Text('Khởi động lại ngay'),
          ),
        ],
      ),
    );
    if (confirmed == true) {
      await ctrl.rebootEsp32();
    }
  }

  Future<void> _saveSecrets(Esp32ControlService ctrl) async {
    final port = int.tryParse(_fallbackPortCtrl.text.trim()) ?? 9443;
    final ok = await ctrl.saveSecrets(Esp32SecretsConfig(
      exists: true,
      path: ctrl.secrets.path,
      wifiSsid: _ssidCtrl.text.trim(),
      wifiPass: _passCtrl.text,
      deviceCode: _secDeviceCodeCtrl.text.trim(),
      deviceSecret: _secDeviceSecretCtrl.text,
      fallbackHost: _fallbackHostCtrl.text.trim(),
      fallbackPort: port,
    ));
    if (ok && mounted) {
      _deviceCodeCtrl.text = ctrl.targetDeviceCode;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Đã lưu firmware/zone-beacon/include/secrets.h thành công.')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    return AnimatedBuilder(
      animation: widget.esp32,
      builder: (context, _) {
        final ctrl = widget.esp32;
        final sig = '${ctrl.secrets.path}|${ctrl.secrets.wifiSsid}|${ctrl.secrets.deviceCode}|${ctrl.secrets.fallbackHost}';
        if (!_secretsSyncedOnce || (_lastSyncedPath != sig && ctrl.secrets.exists && _ssidCtrl.text.isEmpty)) {
          _syncSecretsFields(ctrl.secrets);
        }

        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            // 1. Primary ESP32-S3 Control Card (USB + Remote TLS)
            Card(
              child: Padding(
                padding: const EdgeInsets.all(18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Container(
                          padding: const EdgeInsets.all(10),
                          decoration: BoxDecoration(
                            color: p.brandSoft,
                            borderRadius: BorderRadius.circular(11),
                          ),
                          child: Icon(Icons.memory_outlined, color: p.brand, size: 22),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Wrap(
                                spacing: 8,
                                runSpacing: 6,
                                crossAxisAlignment: WrapCrossAlignment.center,
                                children: [
                                  Text(
                                    'Điều khiển mạch ESP32-S3 Zone Beacon',
                                    style: TextStyle(
                                      fontSize: 17,
                                      fontWeight: FontWeight.w800,
                                      color: p.text,
                                    ),
                                  ),
                                  AegisStatusBadge(
                                    label: ctrl.hasUsbPort ? 'USB SẴN SÀNG' : 'CHƯA CẮM USB',
                                    color: ctrl.hasUsbPort ? AegisColors.ok : p.muted,
                                    icon: ctrl.hasUsbPort ? Icons.usb : Icons.usb_off,
                                    compact: true,
                                  ),
                                ],
                              ),
                              const SizedBox(height: 4),
                              Text(
                                'Khởi động lại mạch, xóa sạch bộ nhớ cảnh báo LittleFS và kiểm tra toàn bộ 9 linh kiện — hỗ trợ cả dây USB lẫn từ xa qua Wi-Fi/TLS.',
                                style: TextStyle(fontSize: 12.5, color: p.muted),
                              ),
                            ],
                          ),
                        ),
                        IconButton(
                          tooltip: 'Quét lại cổng USB Serial',
                          onPressed: ctrl.busy || ctrl.flashing ? null : ctrl.scanPorts,
                          icon: Icon(Icons.refresh, size: 20, color: p.muted),
                        ),
                      ],
                    ),
                    const SizedBox(height: 14),

                    // Transport Mode Selector + Target Port / Device Code
                    Wrap(
                      spacing: 12,
                      runSpacing: 10,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        SegmentedButton<bool>(
                          showSelectedIcon: false,
                          segments: const [
                            ButtonSegment(
                              value: false,
                              icon: Icon(Icons.usb, size: 16),
                              label: Text('Qua dây USB Serial'),
                            ),
                            ButtonSegment(
                              value: true,
                              icon: Icon(Icons.wifi_tethering, size: 16),
                              label: Text('Từ xa Wi-Fi / TLS'),
                            ),
                          ],
                          selected: {ctrl.useRemoteTls},
                          onSelectionChanged: (s) => ctrl.setUseRemoteTls(s.first),
                        ),
                        if (!ctrl.useRemoteTls) ...[
                          ConstrainedBox(
                            constraints: const BoxConstraints(maxWidth: 340),
                            child: DropdownButtonFormField<String>(
                              initialValue: ctrl.ports.any((e) => e.port == ctrl.selectedPort)
                                  ? ctrl.selectedPort
                                  : null,
                              isExpanded: true,
                              isDense: true,
                              decoration: const InputDecoration(
                                labelText: 'Cổng USB ESP32-S3',
                                prefixIcon: Icon(Icons.cable, size: 18),
                              ),
                              hint: const Text(
                                'Chưa thấy cổng USB — cắm & Quét',
                                overflow: TextOverflow.ellipsis,
                              ),
                              items: ctrl.ports
                                  .map((e) => DropdownMenuItem<String>(
                                        value: e.port,
                                        child: Text(
                                          e.label,
                                          overflow: TextOverflow.ellipsis,
                                          style: const TextStyle(fontSize: 12.5),
                                        ),
                                      ))
                                  .toList(),
                              onChanged: (v) {
                                if (v != null) ctrl.setSelectedPort(v);
                              },
                            ),
                          ),
                          OutlinedButton.icon(
                            onPressed: ctrl.busy || ctrl.flashing ? null : ctrl.scanPorts,
                            icon: const Icon(Icons.search, size: 16),
                            label: const Text('Quét cổng USB'),
                          ),
                        ] else ...[
                          SizedBox(
                            width: 240,
                            child: TextField(
                              controller: _deviceCodeCtrl,
                              decoration: const InputDecoration(
                                isDense: true,
                                labelText: 'Mã thiết bị mục tiêu',
                                hintText: 'DEV-A-F05-A-02',
                                prefixIcon: Icon(Icons.devices_outlined, size: 18),
                              ),
                              onChanged: ctrl.setTargetDeviceCode,
                            ),
                          ),
                        ],
                      ],
                    ),
                    const SizedBox(height: 16),

                    // 3 Hero Actions: Reboot, Clear Inbox, Auto-Test All
                    Wrap(
                      spacing: 10,
                      runSpacing: 10,
                      children: [
                        FilledButton.icon(
                          style: FilledButton.styleFrom(
                            backgroundColor: AegisColors.warning,
                            foregroundColor: Colors.white,
                            padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 14),
                          ),
                          onPressed: ctrl.busy || ctrl.flashing ? null : () => _confirmAndReboot(ctrl),
                          icon: const Icon(Icons.restart_alt_rounded, size: 20),
                          label: Text(
                            ctrl.useRemoteTls
                                ? 'Khởi động lại ESP32 (Wi-Fi/TLS)'
                                : 'Khởi động lại ESP32 (USB Reset)',
                          ),
                        ),
                        FilledButton.tonalIcon(
                          style: FilledButton.styleFrom(
                            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
                          ),
                          onPressed: ctrl.busy || ctrl.flashing ? null : () => ctrl.clearEsp32Inbox(),
                          icon: const Icon(Icons.cleaning_services_outlined, size: 18),
                          label: const Text('Xóa sạch Inbox mạch'),
                        ),
                        FilledButton.icon(
                          style: FilledButton.styleFrom(
                            padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 14),
                          ),
                          onPressed: ctrl.busy || ctrl.flashing
                              ? null
                              : () => ctrl.runComponentAction('ALL'),
                          icon: const Icon(Icons.playlist_play_rounded, size: 21),
                          label: const Text('Auto-Test tất cả 9 linh kiện'),
                        ),
                        if (!ctrl.useRemoteTls) ...[
                          OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(
                              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 14),
                            ),
                            onPressed: ctrl.busy || ctrl.flashing ? null : ctrl.queryStatusViaUsb,
                            icon: const Icon(Icons.sensors_outlined, size: 18),
                            label: const Text('Đọc nhanh trạng thái mạch'),
                          ),
                          OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(
                              foregroundColor: p.semanticText(AegisColors.critical),
                              side: BorderSide(color: AegisColors.critical.withValues(alpha: 0.45)),
                              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 14),
                            ),
                            onPressed: ctrl.busy || ctrl.flashing
                                ? null
                                : () => ctrl.runUsbCliCommand('sim fire', label: 'Mô phỏng Lửa 5s→10s'),
                            icon: const Icon(Icons.local_fire_department_outlined, size: 18),
                            label: const Text('Mô phỏng Lửa (5s→10s)'),
                          ),
                          OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(
                              foregroundColor: p.semanticText(AegisColors.emergency),
                              side: BorderSide(color: AegisColors.emergency.withValues(alpha: 0.45)),
                              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 14),
                            ),
                            onPressed: ctrl.busy || ctrl.flashing
                                ? null
                                : () => ctrl.runUsbCliCommand('sim gas', label: 'Mô phỏng Gas 5s→10s'),
                            icon: const Icon(Icons.air_outlined, size: 18),
                            label: const Text('Mô phỏng Gas (5s→10s)'),
                          ),
                          OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(
                              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 14),
                            ),
                            onPressed: ctrl.busy || ctrl.flashing
                                ? null
                                : () => ctrl.runUsbCliCommand('wifi-setup', label: 'Mở Wi-Fi AP Setup'),
                            icon: const Icon(Icons.wifi_tethering_outlined, size: 18),
                            label: const Text('Mở Wi-Fi Setup (AP)'),
                          ),
                        ],
                      ],
                    ),

                    if (ctrl.busy) ...[
                      const SizedBox(height: 12),
                      const LinearProgressIndicator(),
                    ],
                    if (ctrl.statusMessage.isNotEmpty) ...[
                      const SizedBox(height: 12),
                      _buildStatusBanner(p, ctrl.statusMessage, ctrl.statusOk),
                    ],
                    if (ctrl.lastUsbStatus != null) ...[
                      const SizedBox(height: 12),
                      _buildLiveTelemetryStrip(p, ctrl.lastUsbStatus!),
                    ],
                    if (ctrl.useRemoteTls && ctrl.lastRemoteResult != null) ...[
                      const SizedBox(height: 12),
                      _buildRemoteResultCard(p, ctrl.lastRemoteResult!),
                    ],
                    const SizedBox(height: 14),

                    // Individual Component Grid
                    Text(
                      'Kiểm tra từng linh kiện trên board (${ctrl.useRemoteTls ? 'từ xa Wi-Fi/TLS' : 'qua USB Serial'}):',
                      style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: p.muted),
                    ),
                    const SizedBox(height: 8),
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      children: _componentActions
                          .where((a) => !ctrl.useRemoteTls || !a.usbOnly)
                          .map((spec) => OutlinedButton.icon(
                                style: OutlinedButton.styleFrom(
                                  visualDensity: VisualDensity.compact,
                                  padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
                                ),
                                onPressed: ctrl.busy || ctrl.flashing
                                    ? null
                                    : () => ctrl.runComponentAction(spec.code),
                                icon: Icon(spec.icon, size: 16, color: p.brand),
                                label: Text(spec.label, style: const TextStyle(fontSize: 12.5)),
                              ))
                          .toList(),
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 12),

            // 2. Live USB Serial Monitor (115200 baud)
            Card(
              child: Padding(
                padding: const EdgeInsets.all(18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Wrap(
                      spacing: 10,
                      runSpacing: 8,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      alignment: WrapAlignment.spaceBetween,
                      children: [
                        Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Icon(Icons.terminal_rounded, color: p.brand, size: 20),
                            const SizedBox(width: 8),
                            Text(
                              'USB Serial Monitor (115200 baud)',
                              style: TextStyle(
                                fontSize: 15,
                                fontWeight: FontWeight.w800,
                                color: p.text,
                              ),
                            ),
                            const SizedBox(width: 8),
                            AegisStatusBadge(
                              label: ctrl.monitorConnected ? 'ĐANG MỞ' : 'ĐÃ NGẮT',
                              color: ctrl.monitorConnected ? AegisColors.ok : p.muted,
                              compact: true,
                            ),
                          ],
                        ),
                        Wrap(
                          spacing: 8,
                          runSpacing: 6,
                          children: [
                            if (!ctrl.monitorConnected)
                              FilledButton.tonalIcon(
                                onPressed: ctrl.flashing ? null : ctrl.startSerialMonitor,
                                icon: const Icon(Icons.play_arrow_rounded, size: 18),
                                label: const Text('Mở Serial Monitor'),
                              )
                            else
                              FilledButton.icon(
                                style: FilledButton.styleFrom(
                                  backgroundColor: AegisColors.critical,
                                  foregroundColor: Colors.white,
                                ),
                                onPressed: ctrl.stopSerialMonitor,
                                icon: const Icon(Icons.stop_rounded, size: 18),
                                label: const Text('Ngắt Monitor'),
                              ),
                            OutlinedButton.icon(
                              onPressed: ctrl.serialLogs.isEmpty ? null : ctrl.clearSerialLogs,
                              icon: const Icon(Icons.clear_all, size: 16),
                              label: const Text('Xóa log'),
                            ),
                          ],
                        ),
                      ],
                    ),
                    const SizedBox(height: 10),
                    Container(
                      width: double.infinity,
                      height: 210,
                      padding: const EdgeInsets.all(11),
                      decoration: BoxDecoration(
                        color: p.codeBg,
                        borderRadius: BorderRadius.circular(10),
                        border: Border.all(color: p.border),
                      ),
                      child: ctrl.serialLogs.isEmpty
                          ? Text(
                              'Bấm "Mở Serial Monitor" hoặc bấm bất kỳ nút test USB nào ở trên để xem log trực tiếp từ ESP32-S3.',
                              style: TextStyle(color: p.muted, fontSize: 12),
                            )
                          : ListView.builder(
                              itemCount: ctrl.serialLogs.length,
                              itemBuilder: (_, i) => SelectableText(
                                ctrl.serialLogs[i],
                                style: TextStyle(
                                  fontFamily: 'monospace',
                                  fontSize: 11.5,
                                  height: 1.4,
                                  color: p.codeText,
                                ),
                              ),
                            ),
                    ),
                    const SizedBox(height: 10),
                    Row(
                      children: [
                        Expanded(
                          child: TextField(
                            controller: _serialInputCtrl,
                            decoration: const InputDecoration(
                              isDense: true,
                              labelText: 'Gửi lệnh Serial CLI tới ESP32-S3',
                              hintText: 'VD: status · reboot · clear-inbox · test all · test sensors · help',
                              prefixIcon: Icon(Icons.keyboard_arrow_right, size: 19),
                            ),
                            onSubmitted: (v) async {
                              if (v.trim().isEmpty) return;
                              await ctrl.sendSerialLine(v);
                              _serialInputCtrl.clear();
                            },
                          ),
                        ),
                        const SizedBox(width: 8),
                        FilledButton.tonalIcon(
                          onPressed: ctrl.flashing
                              ? null
                              : () async {
                                  final v = _serialInputCtrl.text.trim();
                                  if (v.isEmpty) return;
                                  await ctrl.sendSerialLine(v);
                                  _serialInputCtrl.clear();
                                },
                          icon: const Icon(Icons.send_rounded, size: 16),
                          label: const Text('Gửi'),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 12),

            // 3. secrets.h Wi-Fi / Server IP Config & PlatformIO Build / Flash
            AegisDisclosureSection(
              title: 'Cấu hình Wi-Fi, IP máy chủ & Nạp firmware ESP32-S3 (PlatformIO)',
              subtitle: 'Sửa trực tiếp firmware/zone-beacon/include/secrets.h (gitignored) & bấm nạp thẳng qua USB',
              icon: Icons.system_update_alt_outlined,
              initiallyExpanded: false,
              trailingBadge: ctrl.flashing
                  ? const AegisStatusBadge(label: 'ĐANG NẠP...', color: AegisColors.info, compact: true)
                  : null,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Wrap(
                    spacing: 10,
                    runSpacing: 10,
                    children: [
                      SizedBox(
                        width: 240,
                        child: TextField(
                          controller: _ssidCtrl,
                          decoration: const InputDecoration(
                            isDense: true,
                            labelText: 'Wi-Fi SSID (2.4 GHz)',
                            prefixIcon: Icon(Icons.wifi, size: 18),
                          ),
                        ),
                      ),
                      SizedBox(
                        width: 240,
                        child: TextField(
                          controller: _passCtrl,
                          obscureText: _obscureWifiPass,
                          decoration: InputDecoration(
                            isDense: true,
                            labelText: 'Mật khẩu Wi-Fi',
                            prefixIcon: const Icon(Icons.lock_outline, size: 18),
                            suffixIcon: IconButton(
                              icon: Icon(
                                _obscureWifiPass ? Icons.visibility_outlined : Icons.visibility_off_outlined,
                                size: 17,
                              ),
                              onPressed: () => setState(() => _obscureWifiPass = !_obscureWifiPass),
                            ),
                          ),
                        ),
                      ),
                      SizedBox(
                        width: 210,
                        child: TextField(
                          controller: _secDeviceCodeCtrl,
                          decoration: const InputDecoration(
                            isDense: true,
                            labelText: 'Mã thiết bị (AEGIS_DEVICE_CODE)',
                          ),
                        ),
                      ),
                      SizedBox(
                        width: 240,
                        child: TextField(
                          controller: _secDeviceSecretCtrl,
                          obscureText: _obscureDevSecret,
                          decoration: InputDecoration(
                            isDense: true,
                            labelText: 'Device Secret',
                            suffixIcon: IconButton(
                              icon: Icon(
                                _obscureDevSecret ? Icons.visibility_outlined : Icons.visibility_off_outlined,
                                size: 17,
                              ),
                              onPressed: () => setState(() => _obscureDevSecret = !_obscureDevSecret),
                            ),
                          ),
                        ),
                      ),
                      SizedBox(
                        width: 220,
                        child: TextField(
                          controller: _fallbackHostCtrl,
                          decoration: const InputDecoration(
                            isDense: true,
                            labelText: 'Fallback Server IP (tùy chọn)',
                            hintText: '192.168.1.45',
                          ),
                        ),
                      ),
                      SizedBox(
                        width: 110,
                        child: TextField(
                          controller: _fallbackPortCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(
                            isDense: true,
                            labelText: 'Cổng TLS',
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: [
                      OutlinedButton.icon(
                        onPressed: () {
                          _fallbackHostCtrl.text = widget.primaryLanIp;
                          if (_fallbackPortCtrl.text.trim().isEmpty) {
                            _fallbackPortCtrl.text = '9443';
                          }
                        },
                        icon: const Icon(Icons.my_location, size: 16),
                        label: Text('Điền IP LAN máy này (${widget.primaryLanIp})'),
                      ),
                      OutlinedButton.icon(
                        onPressed: ctrl.busy || ctrl.flashing
                            ? null
                            : () async {
                                final loaded = await ctrl.loadSecrets();
                                _syncSecretsFields(loaded);
                              },
                        icon: const Icon(Icons.refresh, size: 16),
                        label: const Text('Đọc lại secrets.h'),
                      ),
                      FilledButton.tonalIcon(
                        onPressed: ctrl.busy || ctrl.flashing ? null : () => _saveSecrets(ctrl),
                        icon: const Icon(Icons.save_outlined, size: 17),
                        label: const Text('Lưu secrets.h'),
                      ),
                      OutlinedButton.icon(
                        onPressed: ctrl.busy || ctrl.flashing ? null : ctrl.buildFirmware,
                        icon: const Icon(Icons.build_outlined, size: 16),
                        label: const Text('Biên dịch (pio run)'),
                      ),
                      FilledButton.icon(
                        onPressed: ctrl.busy || ctrl.flashing ? null : ctrl.flashFirmware,
                        icon: ctrl.flashing
                            ? const SizedBox(
                                width: 15,
                                height: 15,
                                child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white),
                              )
                            : const Icon(Icons.flash_on_rounded, size: 18),
                        label: Text(ctrl.flashing ? 'Đang nạp firmware...' : 'Nạp Firmware xuống ESP32'),
                      ),
                    ],
                  ),
                  if (ctrl.flashLogs.isNotEmpty) ...[
                    const SizedBox(height: 12),
                    Container(
                      width: double.infinity,
                      height: 180,
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: p.codeBg,
                        borderRadius: BorderRadius.circular(10),
                        border: Border.all(color: p.border),
                      ),
                      child: ListView.builder(
                        itemCount: ctrl.flashLogs.length,
                        itemBuilder: (_, i) => SelectableText(
                          ctrl.flashLogs[i],
                          style: TextStyle(
                            fontFamily: 'monospace',
                            fontSize: 11,
                            height: 1.38,
                            color: p.codeText,
                          ),
                        ),
                      ),
                    ),
                  ],
                ],
              ),
            ),
            const SizedBox(height: 12),

            // 4. Android USB ADB Helper Card
            AegisDisclosureSection(
              title: 'Điện thoại Android cắm USB (ADB)',
              subtitle: 'Quét thiết bị đang cắm cáp, cài lại APK mới nhất hoặc mở nhanh app trên điện thoại',
              icon: Icons.phone_android_outlined,
              initiallyExpanded: false,
              trailingBadge: AegisStatusBadge(
                label: '${ctrl.adbDevices.length} máy',
                color: ctrl.adbDevices.isNotEmpty ? AegisColors.ok : p.muted,
                compact: true,
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Wrap(
                    spacing: 10,
                    runSpacing: 8,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      ConstrainedBox(
                        constraints: const BoxConstraints(maxWidth: 300),
                        child: DropdownButtonFormField<String>(
                          initialValue: ctrl.adbDevices.any((d) => d.serial == ctrl.selectedAdbSerial)
                              ? ctrl.selectedAdbSerial
                              : null,
                          isExpanded: true,
                          isDense: true,
                          decoration: const InputDecoration(
                            labelText: 'Thiết bị Android (ADB)',
                            prefixIcon: Icon(Icons.smartphone, size: 18),
                          ),
                          hint: const Text(
                            'Chưa thấy máy Android (USB Debug)',
                            overflow: TextOverflow.ellipsis,
                          ),
                          items: ctrl.adbDevices
                              .map((d) => DropdownMenuItem<String>(
                                    value: d.serial,
                                    child: Text(d.displayLabel, overflow: TextOverflow.ellipsis),
                                  ))
                              .toList(),
                          onChanged: (v) {
                            if (v != null) ctrl.setSelectedAdbSerial(v);
                          },
                        ),
                      ),
                      OutlinedButton.icon(
                        onPressed: ctrl.adbBusy ? null : ctrl.scanAdbDevices,
                        icon: const Icon(Icons.refresh, size: 16),
                        label: const Text('Quét ADB'),
                      ),
                      FilledButton.tonalIcon(
                        onPressed: ctrl.adbBusy ? null : ctrl.installExistingApk,
                        icon: const Icon(Icons.install_mobile_outlined, size: 17),
                        label: const Text('Cài APK có sẵn'),
                      ),
                      OutlinedButton.icon(
                        onPressed: ctrl.adbBusy ? null : ctrl.launchAndroidApp,
                        icon: const Icon(Icons.open_in_new, size: 16),
                        label: const Text('Mở App trên máy'),
                      ),
                      FilledButton.icon(
                        onPressed: ctrl.adbBusy ? null : ctrl.buildAndInstallApk,
                        icon: ctrl.adbBusy
                            ? const SizedBox(
                                width: 14,
                                height: 14,
                                child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white),
                              )
                            : const Icon(Icons.build_circle_outlined, size: 17),
                        label: Text(ctrl.adbBusy ? 'Đang build/cài APK...' : 'Build & Cài APK mới'),
                      ),
                    ],
                  ),
                  if (ctrl.adbLogs.isNotEmpty) ...[
                    const SizedBox(height: 10),
                    Container(
                      width: double.infinity,
                      height: 140,
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: p.codeBg,
                        borderRadius: BorderRadius.circular(10),
                        border: Border.all(color: p.border),
                      ),
                      child: ListView.builder(
                        itemCount: ctrl.adbLogs.length,
                        itemBuilder: (_, i) => SelectableText(
                          ctrl.adbLogs[i],
                          style: TextStyle(
                            fontFamily: 'monospace',
                            fontSize: 11,
                            color: p.codeText,
                          ),
                        ),
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ],
        );
      },
    );
  }

  Widget _buildStatusBanner(AegisPalette p, String text, bool? ok) {
    final base = ok == true ? AegisColors.ok : (ok == false ? AegisColors.critical : AegisColors.info);
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
      decoration: BoxDecoration(
        color: base.withValues(alpha: p.isDark ? 0.14 : 0.08),
        borderRadius: BorderRadius.circular(9),
        border: Border.all(color: base.withValues(alpha: 0.45)),
      ),
      child: Row(
        children: [
          Expanded(
            child: Text(
              text,
              style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: p.semanticText(base)),
            ),
          ),
          IconButton(
            tooltip: 'Sao chép',
            visualDensity: VisualDensity.compact,
            icon: Icon(Icons.copy, size: 15, color: p.muted),
            onPressed: () => Clipboard.setData(ClipboardData(text: text)),
          ),
        ],
      ),
    );
  }

  Widget _buildLiveTelemetryStrip(AegisPalette p, Map<String, dynamic> st) {
    final details = st['details'] is Map<String, dynamic>
        ? st['details'] as Map<String, dynamic>
        : const <String, dynamic>{};
    final chips = <String>[
      if (st['deviceCode'] != null) 'Device: ${st['deviceCode']}',
      if (st['wifiConnected'] == true)
        'Wi-Fi: ${st['ip']} (${st['rssiDbm']} dBm)'
      else
        'Wi-Fi: Chưa kết nối',
      if (st['uptimeSec'] != null) 'Uptime: ${st['uptimeSec']}s',
      if (details['inboxCount'] != null) 'Inbox: ${details['inboxCount']}',
      if (details['ky026Do'] != null) 'KY-026: DO=${details['ky026Do']} (${details['ky026AoMv']} mV)',
      if (details['mq2AoMv'] != null) 'MQ-2: ${details['mq2AoMv']} mV',
      if (details['freeHeap'] != null)
        'Heap: ${((details['freeHeap'] as num) / 1024).toStringAsFixed(0)} KB',
    ];
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(11),
      decoration: BoxDecoration(
        color: p.surfaceHigh,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: p.border),
      ),
      child: Wrap(
        spacing: 8,
        runSpacing: 6,
        children: chips
            .map((c) => Container(
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                  decoration: BoxDecoration(
                    color: p.surface,
                    borderRadius: BorderRadius.circular(7),
                    border: Border.all(color: p.border),
                  ),
                  child: Text(
                    c,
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
    );
  }

  Widget _buildRemoteResultCard(AegisPalette p, Map<String, dynamic> res) {
    final ok = res['ok'] == true && res['passed'] == true;
    final c = ok ? AegisColors.ok : AegisColors.critical;
    final details = res['details'] is Map<String, dynamic>
        ? res['details'] as Map<String, dynamic>
        : const <String, dynamic>{};
    final items = (details['items'] as List? ?? const [])
        .whereType<Map>()
        .map((m) => Map<String, dynamic>.from(m))
        .toList();
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: c.withValues(alpha: p.isDark ? 0.12 : 0.06),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: c.withValues(alpha: 0.45)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              AegisStatusBadge(label: ok ? 'PASS' : (res['code'] ?? 'FAIL').toString(), color: c, compact: true),
              Text(
                '${res['component'] ?? ''}: ${res['summary'] ?? ''}',
                style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: p.text),
              ),
              if ((res['durationMs'] as num?) != null && (res['durationMs'] as num) > 0)
                Text('${res['durationMs']}ms', style: TextStyle(fontSize: 11.5, color: p.muted)),
            ],
          ),
          if (items.isNotEmpty) ...[
            const SizedBox(height: 8),
            ...items.map((it) {
              final pass = it['passed'] == true;
              return Padding(
                padding: const EdgeInsets.symmetric(vertical: 2),
                child: Row(
                  children: [
                    Icon(
                      pass ? Icons.check_circle : Icons.cancel,
                      size: 14,
                      color: p.semanticText(pass ? AegisColors.ok : AegisColors.critical),
                    ),
                    const SizedBox(width: 6),
                    Expanded(
                      child: Text(
                        '${it['component']}: ${it['summary']}',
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
}
