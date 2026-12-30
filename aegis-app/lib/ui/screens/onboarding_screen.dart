import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';

import '../../core/models/building_directory.dart';
import '../../core/models/server_profile.dart';
import '../theme/aegis_theme.dart';
import '../widgets/qr_scanner_dialog.dart';
import '../widgets/server_switcher_sheet.dart';

class OnboardingScreen extends StatefulWidget {
  const OnboardingScreen({
    super.key,
    required this.serverProfiles,
    required this.activeServer,
    required this.caPemBytes,
    required this.onServerUpdated,
    required this.onDeviceConfigured,
    required this.onJumpToCommandConsole,
    this.onJumpToHostServer,
  });

  final List<ServerProfile> serverProfiles;
  final ServerProfile activeServer;
  final Uint8List caPemBytes;
  final Future<void> Function(List<ServerProfile> profiles, ServerProfile selected) onServerUpdated;
  final Future<void> Function(DeviceProfile device) onDeviceConfigured;
  final VoidCallback onJumpToCommandConsole;
  final VoidCallback? onJumpToHostServer;

  @override
  State<OnboardingScreen> createState() => _OnboardingScreenState();
}

class _OnboardingScreenState extends State<OnboardingScreen> {
  final _codeCtrl = TextEditingController();
  final _secretCtrl = TextEditingController();
  final _labelCtrl = TextEditingController();
  final _presetScrollCtrl = ScrollController();
  bool _obscure = true;
  bool _submitting = false;
  int? _presetFloorFilter; // null = tất cả 40 máy trạm (10 tầng × 4 khu)

  @override
  void dispose() {
    _codeCtrl.dispose();
    _secretCtrl.dispose();
    _labelCtrl.dispose();
    _presetScrollCtrl.dispose();
    super.dispose();
  }

  Future<void> _openServerSwitcher() async {
    final res = await showDialog<ServerSwitcherResult>(
      context: context,
      builder: (_) => ServerSwitcherDialog(
        profiles: widget.serverProfiles,
        activeProfile: widget.activeServer,
        caPemBytes: widget.caPemBytes,
        deviceCode: _codeCtrl.text.trim(),
        deviceSecret: _secretCtrl.text,
      ),
    );
    if (res != null) {
      await widget.onServerUpdated(res.profiles, res.selectedProfile);
    }
  }

  Future<void> _scanOrPasteQr() async {
    final parsed = await QrScannerDialog.show(
      context,
      title: 'Quét mã QR kết nối',
    );
    if (parsed == null || !mounted) return;
    final updated = List<ServerProfile>.from(widget.serverProfiles);
    final profile = ServerProfile(
      id: 'qr-${parsed.host.replaceAll('.', '-')}',
      name: parsed.profileName ?? 'QR Server (${parsed.host})',
      host: parsed.host,
      port: parsed.port,
    );
    updated.removeWhere((e) => e.id == profile.id);
    updated.add(profile);
    await widget.onServerUpdated(updated, profile);
    setState(() {
      if (parsed.deviceCode != null && parsed.deviceCode!.isNotEmpty) {
        _codeCtrl.text = parsed.deviceCode!;
      }
      if (parsed.secret != null && parsed.secret!.isNotEmpty) {
        _secretCtrl.text = parsed.secret!;
      }
    });
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Đã nạp máy chủ ${parsed.host}:${parsed.port}'
            '${parsed.deviceCode != null ? ' · thiết bị ${parsed.deviceCode}' : ''}.',
          ),
        ),
      );
    }
  }

  Future<void> _connect() async {
    final code = _codeCtrl.text.trim();
    final secret = _secretCtrl.text;
    if (code.isEmpty || secret.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Vui lòng nhập đầy đủ Mã thiết bị và Mã bí mật.')),
      );
      return;
    }
    setState(() => _submitting = true);
    await widget.onDeviceConfigured(DeviceProfile(
      deviceCode: code,
      secret: secret,
      label: _labelCtrl.text.trim(),
    ));
    if (mounted) setState(() => _submitting = false);
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final srv = widget.activeServer;
    final isNarrow = MediaQuery.sizeOf(context).width < 540;

    return Center(
      child: SingleChildScrollView(
        padding: EdgeInsets.all(isNarrow ? 14 : 28),
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 560),
          child: Card(
            child: Padding(
              padding: EdgeInsets.all(isNarrow ? 18 : 28),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Row(
                    children: [
                      ClipRRect(
                        borderRadius: BorderRadius.circular(12),
                        child: Image.asset(
                          'assets/icons/app_logo_mark.png',
                          width: 44,
                          height: 44,
                          filterQuality: FilterQuality.medium,
                          errorBuilder: (_, _, _) => Container(
                            width: 44,
                            height: 44,
                            decoration: BoxDecoration(
                              color: p.brandSoft,
                              borderRadius: BorderRadius.circular(12),
                              border: Border.all(color: p.brand.withValues(alpha: 0.35)),
                            ),
                            child: Icon(Icons.shield_outlined, color: p.brand, size: 24),
                          ),
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              'Kết nối Máy trạm AEGIS-EBS',
                              style: TextStyle(
                                fontSize: isNarrow ? 17 : 20,
                                fontWeight: FontWeight.w800,
                                color: p.text,
                              ),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              'Root CA tích hợp sẵn · Mã hóa TLS 1.3 :9443',
                              style: TextStyle(color: p.muted, fontSize: 12.5),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 20),

                  // Compact Server target pill
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 13, vertical: 11),
                    decoration: BoxDecoration(
                      color: p.surfaceHigh,
                      borderRadius: BorderRadius.circular(11),
                      border: Border.all(color: p.border),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Icon(Icons.dns_outlined, color: p.semanticText(AegisColors.ok), size: 19),
                            const SizedBox(width: 10),
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    srv.name,
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                    style: TextStyle(
                                      fontWeight: FontWeight.w700,
                                      fontSize: 13.5,
                                      color: p.text,
                                    ),
                                  ),
                                  Text(
                                    srv.autoDiscover
                                        ? 'Tự động tìm Server trên LAN (UDP :9999)'
                                        : '${srv.host}:${srv.port} (TLS 1.3)',
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                    style: TextStyle(color: p.muted, fontSize: 12),
                                  ),
                                ],
                              ),
                            ),
                            if (!isNarrow) ...[
                              const SizedBox(width: 10),
                              OutlinedButton.icon(
                                onPressed: _openServerSwitcher,
                                icon: const Icon(Icons.tune, size: 16),
                                label: const Text('Đổi IP & Test'),
                              ),
                            ],
                          ],
                        ),
                        if (isNarrow) ...[
                          const SizedBox(height: 10),
                          SizedBox(
                            width: double.infinity,
                            child: OutlinedButton.icon(
                              onPressed: _openServerSwitcher,
                              icon: const Icon(Icons.tune, size: 16),
                              label: const Text('Đổi IP Server & Test kết nối'),
                            ),
                          ),
                        ],
                      ],
                    ),
                  ),
                  const SizedBox(height: 18),

                  TextField(
                    controller: _codeCtrl,
                    decoration: const InputDecoration(
                      labelText: 'Mã thiết bị (Device Code)',
                      hintText: 'VD: DEV-A-F05-B-01',
                      prefixIcon: Icon(Icons.computer_outlined),
                    ),
                  ),
                  const SizedBox(height: 12),
                  TextField(
                    controller: _secretCtrl,
                    obscureText: _obscure,
                    decoration: InputDecoration(
                      labelText: 'Mã bí mật thiết bị (Secret)',
                      hintText: 'Nhập secret do Admin cấp hoặc quét mã QR',
                      prefixIcon: const Icon(Icons.vpn_key_outlined),
                      suffixIcon: IconButton(
                        icon: Icon(_obscure ? Icons.visibility_outlined : Icons.visibility_off_outlined),
                        onPressed: () => setState(() => _obscure = !_obscure),
                      ),
                    ),
                  ),
                  const SizedBox(height: 12),
                  TextField(
                    controller: _labelCtrl,
                    decoration: const InputDecoration(
                      labelText: 'Nhãn gợi nhớ (tùy chọn)',
                      hintText: 'VD: Điện thoại bảo vệ tầng 5',
                      prefixIcon: Icon(Icons.label_outline),
                    ),
                  ),
                  const SizedBox(height: 10),

                  // Quick demo presets: only visible in debug/demo builds (mitigates APP-04)
                  if (kDebugMode || const bool.fromEnvironment('AEGIS_DEMO_MODE'))
                    Theme(
                      data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
                      child: ExpansionTile(
                        tilePadding: EdgeInsets.zero,
                        childrenPadding: const EdgeInsets.only(bottom: 8),
                        iconColor: p.muted,
                        collapsedIconColor: p.muted,
                        title: Text(
                          'Dùng thiết bị mẫu — 40 máy trạm (10 tầng × 4 khu)',
                          style: TextStyle(fontSize: 13, color: p.brand, fontWeight: FontWeight.w700),
                        ),
                        subtitle: Text(
                          'Chọn bất kỳ phòng nào trong 10 tầng · Khu A–D (máy tính văn phòng)',
                          style: TextStyle(fontSize: 11.5, color: p.muted),
                        ),
                        children: [
                          _buildDemoPresetPicker(p, isNarrow),
                        ],
                      ),
                    ),
                  const SizedBox(height: 14),

                  if (isNarrow) ...[
                    FilledButton.icon(
                      style: FilledButton.styleFrom(
                        padding: const EdgeInsets.symmetric(vertical: 14),
                      ),
                      onPressed: _submitting ? null : _connect,
                      icon: const Icon(Icons.power_settings_new),
                      label: const Text('Kết nối & Chạy nền ngay'),
                    ),
                    const SizedBox(height: 8),
                    OutlinedButton.icon(
                      onPressed: _scanOrPasteQr,
                      icon: const Icon(Icons.qr_code_scanner),
                      label: const Text('Quét mã QR'),
                    ),
                  ] else
                    Row(
                      children: [
                        Expanded(
                          flex: 3,
                          child: FilledButton.icon(
                            style: FilledButton.styleFrom(
                              padding: const EdgeInsets.symmetric(vertical: 14),
                            ),
                            onPressed: _submitting ? null : _connect,
                            icon: const Icon(Icons.power_settings_new),
                            label: const Text('Kết nối & Chạy nền ngay'),
                          ),
                        ),
                        const SizedBox(width: 10),
                        Expanded(
                          flex: 2,
                          child: OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(
                              padding: const EdgeInsets.symmetric(vertical: 14),
                            ),
                            onPressed: _scanOrPasteQr,
                            icon: const Icon(Icons.qr_code_scanner, size: 18),
                            label: const Text('Quét mã QR'),
                          ),
                        ),
                      ],
                    ),
                  const Divider(height: 28),
                  Wrap(
                    spacing: 8,
                    runSpacing: 4,
                    children: [
                      TextButton.icon(
                        onPressed: widget.onJumpToCommandConsole,
                        icon: const Icon(Icons.admin_panel_settings_outlined, size: 18),
                        label: const Text('Đăng nhập Điều hành / Admin'),
                      ),
                      if (widget.onJumpToHostServer != null)
                        TextButton.icon(
                          onPressed: widget.onJumpToHostServer,
                          icon: const Icon(Icons.dns_outlined, size: 18),
                          label: const Text('Khởi chạy Máy chủ Mac'),
                        ),
                    ],
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildDemoPresetPicker(AegisPalette p, bool isNarrow) {
    final floors = _presetFloorFilter == null
        ? List<int>.generate(10, (i) => i + 1)
        : <int>[_presetFloorFilter!];
    final selectedCode = _codeCtrl.text.trim().toUpperCase();

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SingleChildScrollView(
          scrollDirection: Axis.horizontal,
          child: Row(
            children: [
              Padding(
                padding: const EdgeInsets.only(right: 6),
                child: ChoiceChip(
                  label: const Text('Tất cả (40)'),
                  selected: _presetFloorFilter == null,
                  visualDensity: VisualDensity.compact,
                  onSelected: (_) => setState(() => _presetFloorFilter = null),
                ),
              ),
              for (int f = 1; f <= 10; f++)
                Padding(
                  padding: const EdgeInsets.only(right: 6),
                  child: ChoiceChip(
                    label: Text('T$f'),
                    selected: _presetFloorFilter == f,
                    visualDensity: VisualDensity.compact,
                    onSelected: (_) => setState(() => _presetFloorFilter = f),
                  ),
                ),
            ],
          ),
        ),
        const SizedBox(height: 8),
        Container(
          decoration: BoxDecoration(
            color: p.surfaceHigh,
            borderRadius: BorderRadius.circular(11),
            border: Border.all(color: p.border),
          ),
          constraints: BoxConstraints(maxHeight: isNarrow ? 260 : 300),
          child: Scrollbar(
            controller: _presetScrollCtrl,
            thumbVisibility: true,
            child: LayoutBuilder(
              builder: (context, constraints) {
                final twoCols = constraints.maxWidth >= 420;
                return ListView.separated(
                  controller: _presetScrollCtrl,
                  shrinkWrap: true,
                  padding: const EdgeInsets.all(10),
                  itemCount: floors.length,
                  separatorBuilder: (_, _) => const SizedBox(height: 10),
                  itemBuilder: (_, idx) {
                    final floor = floors[idx];
                    final items = workstationsForFloor(floor);
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Padding(
                          padding: const EdgeInsets.only(left: 2, bottom: 6),
                          child: Row(
                            children: [
                              Text(
                                'Tầng $floor',
                                style: TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.w800,
                                  color: p.text,
                                ),
                              ),
                              const SizedBox(width: 6),
                              Text(
                                '· 4 khu (A–D)',
                                style: TextStyle(fontSize: 11, color: p.muted),
                              ),
                            ],
                          ),
                        ),
                        if (twoCols)
                          Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            children: items.map((d) {
                              final tileW = (constraints.maxWidth - 20 - 8) / 2;
                              return SizedBox(
                                width: tileW,
                                child: _buildPresetTile(p, d, selectedCode == d.deviceCode),
                              );
                            }).toList(),
                          )
                        else
                          Column(
                            children: [
                              for (int i = 0; i < items.length; i++) ...[
                                _buildPresetTile(p, items[i], selectedCode == items[i].deviceCode),
                                if (i < items.length - 1) const SizedBox(height: 6),
                              ],
                            ],
                          ),
                      ],
                    );
                  },
                );
              },
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildPresetTile(AegisPalette p, DemoWorkstationPreset d, bool active) {
    return Material(
      color: active ? p.brandSoft : p.surface,
      borderRadius: BorderRadius.circular(9),
      child: InkWell(
        borderRadius: BorderRadius.circular(9),
        onTap: () {
          setState(() {
            _codeCtrl.text = d.deviceCode;
            _secretCtrl.text = d.secret;
            _labelCtrl.text = d.displayLabel;
          });
        },
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(9),
            border: Border.all(
              color: active ? p.brand : p.border,
              width: active ? 1.4 : 1,
            ),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Expanded(
                    child: Text(
                      d.deviceCode,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontFamily: 'monospace',
                        fontSize: 12,
                        fontWeight: FontWeight.w700,
                        color: active ? p.brand : p.text,
                      ),
                    ),
                  ),
                  if (active)
                    Icon(Icons.check_circle, size: 15, color: p.brand)
                  else
                    Text(
                      d.zoneCode,
                      style: TextStyle(
                        fontSize: 10.5,
                        fontWeight: FontWeight.w600,
                        color: p.muted,
                      ),
                    ),
                ],
              ),
              const SizedBox(height: 2),
              Text(
                d.roomLabel,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(fontSize: 11.5, color: p.muted),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
