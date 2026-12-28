import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../../core/models/server_profile.dart';
import '../theme/aegis_theme.dart';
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
  final _codeCtrl = TextEditingController(text: 'DEV-A-F05-B-01');
  final _secretCtrl = TextEditingController(text: 'device-demo-secret');
  final _labelCtrl = TextEditingController(text: 'Máy trạm Tầng 5 · Kinh doanh');
  bool _obscure = true;
  bool _submitting = false;

  static const _demoPresets = [
    ('DEV-A-F05-B-01', 'device-demo-secret', 'Tầng 5 · Kinh doanh'),
    ('DEV-A-F05-C-01', 'device-demo-secret', 'Tầng 5 · Phòng họp 5C'),
    ('DEV-A-F07-A-01', 'device-demo-secret', 'Tầng 7 · Kỹ thuật (RBAC)'),
    ('DEV-A-F01-A-01', 'device-demo-secret', 'Tầng 1 · Sảnh lễ tân'),
  ];

  @override
  void dispose() {
    _codeCtrl.dispose();
    _secretCtrl.dispose();
    _labelCtrl.dispose();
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

  Future<void> _pasteQr() async {
    final ctrl = TextEditingController();
    final raw = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Nhập chuỗi QR từ Admin / Host Server'),
        content: TextField(
          controller: ctrl,
          maxLines: 3,
          decoration: const InputDecoration(
            hintText: 'Dán JSON QR (chứa IP server + Device Code + One-time Secret)',
          ),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Hủy')),
          FilledButton(onPressed: () => Navigator.pop(ctx, ctrl.text), child: const Text('Áp dụng')),
        ],
      ),
    );
    if (raw == null || raw.trim().isEmpty) return;
    final parsed = OnboardingQrPayload.tryParse(raw);
    if (parsed == null) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('Chuỗi QR không hợp lệ.')),
        );
      }
      return;
    }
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
    final srv = widget.activeServer;
    final isNarrow = MediaQuery.sizeOf(context).width < 540;

    return Center(
      child: SingleChildScrollView(
        padding: EdgeInsets.all(isNarrow ? 14 : 24),
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 620),
          child: Card(
            child: Padding(
              padding: EdgeInsets.all(isNarrow ? 16 : 24),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Row(
                    children: [
                      ClipRRect(
                        borderRadius: BorderRadius.circular(12),
                        child: Image.asset(
                          'assets/icons/app_logo_mark.png',
                          width: 48,
                          height: 48,
                          filterQuality: FilterQuality.medium,
                          errorBuilder: (_, _, _) => Container(
                            padding: const EdgeInsets.all(10),
                            decoration: BoxDecoration(
                              color: AegisColors.info.withValues(alpha: 0.14),
                              borderRadius: BorderRadius.circular(12),
                              border: Border.all(color: AegisColors.info.withValues(alpha: 0.35)),
                            ),
                            child: const Icon(Icons.shield_outlined, color: AegisColors.info, size: 26),
                          ),
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              'Thiết lập Máy trạm AEGIS-EBS',
                              style: TextStyle(
                                fontSize: isNarrow ? 17 : 20,
                                fontWeight: FontWeight.w800,
                              ),
                            ),
                            const SizedBox(height: 2),
                            const Text(
                              'Internal Root CA nhúng sẵn · Kết nối trực tiếp TLS 1.3 :9443',
                              style: TextStyle(color: AegisColors.muted, fontSize: 12),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 16),

                  // Server target card — stacks cleanly on narrow phones
                  Container(
                    padding: const EdgeInsets.all(13),
                    decoration: BoxDecoration(
                      color: AegisColors.bg,
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(color: AegisColors.border),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            const Icon(Icons.dns_outlined, color: AegisColors.ok, size: 20),
                            const SizedBox(width: 10),
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    srv.name,
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                    style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5),
                                  ),
                                  Text(
                                    srv.autoDiscover
                                        ? 'Tự động quét LAN UDP :9999 → TLS :${srv.port}'
                                        : '${srv.host}:${srv.port} (TLS 1.3)',
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                    style: const TextStyle(color: AegisColors.muted, fontSize: 12),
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
                              label: const Text('Đổi IP Server & Test 4 bước'),
                            ),
                          ),
                        ],
                      ],
                    ),
                  ),
                  const SizedBox(height: 16),

                  TextField(
                    controller: _codeCtrl,
                    decoration: const InputDecoration(
                      labelText: 'Mã thiết bị (Device Code)',
                      hintText: 'VD: DEV-A-F05-B-01',
                      prefixIcon: Icon(Icons.computer),
                    ),
                  ),
                  const SizedBox(height: 12),
                  TextField(
                    controller: _secretCtrl,
                    obscureText: _obscure,
                    decoration: InputDecoration(
                      labelText: 'Mã bí mật thiết bị (Secret)',
                      prefixIcon: const Icon(Icons.vpn_key_outlined),
                      suffixIcon: IconButton(
                        icon: Icon(_obscure ? Icons.visibility : Icons.visibility_off),
                        onPressed: () => setState(() => _obscure = !_obscure),
                      ),
                    ),
                  ),
                  const SizedBox(height: 12),
                  TextField(
                    controller: _labelCtrl,
                    decoration: const InputDecoration(
                      labelText: 'Nhãn gợi nhớ (tùy chọn)',
                      prefixIcon: Icon(Icons.label_outline),
                    ),
                  ),
                  const SizedBox(height: 12),

                  Theme(
                    data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
                    child: ExpansionTile(
                      tilePadding: EdgeInsets.zero,
                      childrenPadding: const EdgeInsets.only(bottom: 6),
                      title: const Text(
                        'Chọn nhanh thiết bị Demo (Lab / Bảo vệ)',
                        style: TextStyle(fontSize: 13, color: AegisColors.info, fontWeight: FontWeight.w600),
                      ),
                      children: [
                        Align(
                          alignment: Alignment.centerLeft,
                          child: Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            children: _demoPresets
                                .map((d) => ActionChip(
                                      label: Text('${d.$1} · ${d.$3}'),
                                      onPressed: () {
                                        setState(() {
                                          _codeCtrl.text = d.$1;
                                          _secretCtrl.text = d.$2;
                                          _labelCtrl.text = d.$3;
                                        });
                                      },
                                    ))
                                .toList(),
                          ),
                        ),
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
                      label: const Text('Lưu & Kết nối chạy nền ngay'),
                    ),
                    const SizedBox(height: 8),
                    OutlinedButton.icon(
                      onPressed: _pasteQr,
                      icon: const Icon(Icons.qr_code_scanner),
                      label: const Text('Nạp từ chuỗi QR'),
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
                            label: const Text('Lưu & Kết nối chạy nền ngay'),
                          ),
                        ),
                        const SizedBox(width: 10),
                        Expanded(
                          flex: 2,
                          child: OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(
                              padding: const EdgeInsets.symmetric(vertical: 14),
                            ),
                            onPressed: _pasteQr,
                            icon: const Icon(Icons.qr_code_scanner, size: 18),
                            label: const Text('Nạp từ QR'),
                          ),
                        ),
                      ],
                    ),
                  const Divider(height: 26),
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
                          icon: const Icon(Icons.developer_board, size: 18),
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
}
