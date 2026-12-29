import 'dart:math' as math;
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:uuid/uuid.dart';

import '../../core/models/server_profile.dart';
import '../../core/protocol/connection_tester.dart';
import '../../core/protocol/udp_discovery.dart';
import '../theme/aegis_theme.dart';

class ServerSwitcherResult {
  const ServerSwitcherResult({
    required this.profiles,
    required this.selectedProfile,
  });

  final List<ServerProfile> profiles;
  final ServerProfile selectedProfile;
}

/// Interactive Server IP Switcher + Saved Network Presets (Home / School Hotspot / Custom)
/// + LAN UDP Auto-Scan + Paste QR + 4-Step Live Connection Tester (TCP -> TLS Root CA -> HELLO -> Auth).
class ServerSwitcherDialog extends StatefulWidget {
  const ServerSwitcherDialog({
    super.key,
    required this.profiles,
    required this.activeProfile,
    required this.caPemBytes,
    this.deviceCode,
    this.deviceSecret,
  });

  final List<ServerProfile> profiles;
  final ServerProfile activeProfile;
  final Uint8List caPemBytes;
  final String? deviceCode;
  final String? deviceSecret;

  @override
  State<ServerSwitcherDialog> createState() => _ServerSwitcherDialogState();
}

class _ServerSwitcherDialogState extends State<ServerSwitcherDialog> {
  late List<ServerProfile> _profiles;
  late String _selectedId;
  late TextEditingController _nameCtrl;
  late TextEditingController _hostCtrl;
  late TextEditingController _portCtrl;
  bool _autoDiscover = false;

  bool _scanning = false;
  List<DiscoveredServer> _discovered = const [];
  String? _scanNotice;
  bool _testing = false;
  List<ConnectionCheckStep> _steps = const [];
  ConnectionTestResult? _testResult;

  @override
  void initState() {
    super.initState();
    _profiles = List<ServerProfile>.from(widget.profiles);
    _selectedId = widget.activeProfile.id;
    _nameCtrl = TextEditingController(text: widget.activeProfile.name);
    _hostCtrl = TextEditingController(text: widget.activeProfile.host);
    _portCtrl = TextEditingController(text: '${widget.activeProfile.port}');
    _autoDiscover = widget.activeProfile.autoDiscover;
  }

  @override
  void dispose() {
    _nameCtrl.dispose();
    _hostCtrl.dispose();
    _portCtrl.dispose();
    super.dispose();
  }

  void _selectProfile(ServerProfile p) {
    setState(() {
      _selectedId = p.id;
      _nameCtrl.text = p.name;
      _hostCtrl.text = p.host;
      _portCtrl.text = '${p.port}';
      _autoDiscover = p.autoDiscover;
      _steps = const [];
      _testResult = null;
    });
  }

  ServerProfile _currentDraft() {
    final port = int.tryParse(_portCtrl.text.trim()) ?? 9443;
    return ServerProfile(
      id: _selectedId,
      name: _nameCtrl.text.trim().isEmpty ? 'Server tùy chỉnh' : _nameCtrl.text.trim(),
      host: _autoDiscover ? 'auto' : _hostCtrl.text.trim(),
      port: port.clamp(1, 65535),
      autoDiscover: _autoDiscover,
    );
  }

  void _saveDraftIntoList() {
    final draft = _currentDraft();
    final idx = _profiles.indexWhere((e) => e.id == draft.id);
    if (idx >= 0) {
      _profiles[idx] = draft;
    } else {
      _profiles.add(draft);
    }
  }

  Future<void> _scanLan() async {
    setState(() {
      _scanning = true;
      _discovered = const [];
      _scanNotice = null;
    });
    final found = await UdpDiscoveryService.scanLan();
    if (!mounted) return;
    setState(() {
      _scanning = false;
      _discovered = found;
      if (found.isEmpty) {
        _scanNotice =
            'Không tìm thấy Server qua UDP :9999. Kiểm tra cùng mạng Wi-Fi, tắt VPN (nếu đang bật) hoặc nhập trực tiếp IP máy chủ.';
      }
    });
    if (found.isNotEmpty) {
      final first = found.first;
      setState(() {
        _autoDiscover = false;
        _hostCtrl.text = first.serverHost;
        _portCtrl.text = '${first.tlsPort}';
      });
      _saveDraftIntoList();
    }
  }

  Future<void> _runTest() async {
    final draft = _currentDraft();
    setState(() {
      _testing = true;
      _testResult = null;
      _steps = const [];
    });
    final res = await ConnectionTester.run(
      host: draft.host,
      port: draft.port,
      caPemBytes: widget.caPemBytes,
      autoDiscover: draft.autoDiscover,
      deviceCode: widget.deviceCode,
      deviceSecret: widget.deviceSecret,
      onProgress: (p) {
        if (mounted) setState(() => _steps = p);
      },
    );
    if (!mounted) return;
    setState(() {
      _testing = false;
      _testResult = res;
      _steps = res.steps;
    });
  }

  Future<void> _importQrText() async {
    final ctrl = TextEditingController();
    final raw = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Dán chuỗi QR hoặc IP:Port'),
        content: TextField(
          controller: ctrl,
          maxLines: 3,
          decoration: const InputDecoration(
            hintText: 'Dán JSON từ nút QR trên máy Mac hoặc gõ 172.20.10.2:9443',
          ),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Hủy')),
          FilledButton(onPressed: () => Navigator.pop(ctx, ctrl.text), child: const Text('Nạp')),
        ],
      ),
    );
    ctrl.dispose();
    if (raw == null || raw.trim().isEmpty) return;
    final parsed = OnboardingQrPayload.tryParse(raw);
    if (parsed == null) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('Không nhận diện được định dạng QR / IP hợp lệ.')),
        );
      }
      return;
    }
    setState(() {
      _autoDiscover = false;
      _hostCtrl.text = parsed.host;
      _portCtrl.text = '${parsed.port}';
      if (parsed.profileName != null && parsed.profileName!.isNotEmpty) {
        _nameCtrl.text = parsed.profileName!;
      }
    });
  }

  void _addCustomProfile() {
    final p = ServerProfile(
      id: 'custom-${const Uuid().v4().substring(0, 6)}',
      name: 'Mạng mới (${_profiles.length + 1})',
      host: '192.168.1.10',
      port: 9443,
    );
    setState(() {
      _profiles.add(p);
    });
    _selectProfile(p);
  }

  @override
  Widget build(BuildContext context) {
    final pal = AegisPalette.of(context);
    final draft = _currentDraft();
    final screenW = MediaQuery.sizeOf(context).width;
    final dialogW = math.min(680.0, math.max(280.0, screenW - 48));
    final isNarrow = dialogW < 480;

    final nameField = TextField(
      controller: _nameCtrl,
      decoration: const InputDecoration(labelText: 'Tên hồ sơ mạng'),
      onChanged: (_) => _saveDraftIntoList(),
    );
    final hostField = TextField(
      controller: _hostCtrl,
      enabled: !_autoDiscover,
      decoration: const InputDecoration(
        labelText: 'Địa chỉ IP / Host Server',
        hintText: 'VD: 192.168.1.145 hoặc 172.20.10.2',
      ),
      onChanged: (_) => _saveDraftIntoList(),
    );
    final portField = TextField(
      controller: _portCtrl,
      keyboardType: TextInputType.number,
      decoration: const InputDecoration(labelText: 'Cổng TLS'),
      onChanged: (_) => _saveDraftIntoList(),
    );

    final scanButton = OutlinedButton.icon(
      onPressed: _scanning ? null : _scanLan,
      icon: _scanning
          ? const SizedBox(width: 14, height: 14, child: CircularProgressIndicator(strokeWidth: 2))
          : const Icon(Icons.radar, size: 17),
      label: Text(_scanning ? 'Đang quét LAN...' : 'Quét tìm LAN ngay'),
    );

    final testButton = FilledButton.tonalIcon(
      onPressed: _testing ? null : _runTest,
      icon: _testing
          ? const SizedBox(width: 15, height: 15, child: CircularProgressIndicator(strokeWidth: 2))
          : const Icon(Icons.network_check),
      label: Text(_testing ? 'Đang kiểm tra 4 bước...' : 'Kiểm tra kết nối (4 bước)'),
    );

    final resColor = (_testResult?.ok == true) ? AegisColors.ok : AegisColors.critical;
    final resFg = pal.semanticText(resColor);
    final resultBanner = _testResult == null
        ? null
        : Container(
            width: double.infinity,
            padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 9),
            decoration: BoxDecoration(
              color: resColor.withValues(alpha: pal.isDark ? 0.14 : 0.10),
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: resColor.withValues(alpha: 0.5)),
            ),
            child: Text(
              _testResult!.ok
                  ? '✓ KẾT NỐI TỐT tới ${_testResult!.serverId} (${_testResult!.resolvedHost}:${_testResult!.port} · ${_testResult!.rttMs ?? 0} ms)'
                  : '✕ Kết nối chưa thông — xem chi tiết từng bước bên dưới',
              style: TextStyle(
                fontSize: 12.5,
                fontWeight: FontWeight.w600,
                color: resFg,
              ),
            ),
          );

    return AlertDialog(
      titlePadding: EdgeInsets.fromLTRB(isNarrow ? 16 : 22, 18, isNarrow ? 12 : 18, 8),
      contentPadding: EdgeInsets.fromLTRB(isNarrow ? 16 : 22, 8, isNarrow ? 16 : 22, 12),
      title: Row(
        children: [
          Icon(Icons.router, color: pal.brand, size: 22),
          const SizedBox(width: 9),
          Expanded(
            child: Text(
              'Đổi IP Server & Kiểm tra kết nối đa mạng',
              style: TextStyle(fontSize: isNarrow ? 15.5 : 17.5, fontWeight: FontWeight.w800, color: pal.text),
            ),
          ),
          IconButton(
            tooltip: 'Dán QR / IP nhanh',
            onPressed: _importQrText,
            icon: Icon(Icons.qr_code_2, color: pal.muted),
          ),
        ],
      ),
      content: SizedBox(
        width: dialogW,
        child: SingleChildScrollView(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'Chọn nhanh hồ sơ mạng (Ở nhà / Hotspot lên trường / Localhost) hoặc nhập IP mới của máy Mac chạy server:',
                style: TextStyle(color: pal.muted, fontSize: 12.5, height: 1.35),
              ),
              const SizedBox(height: 10),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  for (final p in _profiles)
                    ChoiceChip(
                      label: Text(
                        '${p.name} (${p.autoDiscover ? 'AUTO' : p.host})',
                        overflow: TextOverflow.ellipsis,
                      ),
                      selected: p.id == _selectedId,
                      onSelected: (_) => _selectProfile(p),
                    ),
                  ActionChip(
                    avatar: const Icon(Icons.add, size: 16),
                    label: const Text('Thêm mạng mới'),
                    onPressed: _addCustomProfile,
                  ),
                ],
              ),
              const SizedBox(height: 14),
              if (isNarrow) ...[
                nameField,
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(child: hostField),
                    const SizedBox(width: 8),
                    SizedBox(width: 88, child: portField),
                  ],
                ),
              ] else
                Row(
                  children: [
                    Expanded(flex: 2, child: nameField),
                    const SizedBox(width: 10),
                    Expanded(flex: 2, child: hostField),
                    const SizedBox(width: 10),
                    SizedBox(width: 96, child: portField),
                  ],
                ),
              const SizedBox(height: 10),
              if (isNarrow) ...[
                SwitchListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  title: Text('Tự quét Server trên LAN (UDP :9999)', style: TextStyle(fontSize: 13, color: pal.text)),
                  value: _autoDiscover,
                  onChanged: (v) {
                    setState(() {
                      _autoDiscover = v;
                      if (v) _hostCtrl.text = 'auto';
                    });
                    _saveDraftIntoList();
                  },
                ),
                SizedBox(width: double.infinity, child: scanButton),
              ] else
                Row(
                  children: [
                    Expanded(
                      child: SwitchListTile(
                        dense: true,
                        contentPadding: EdgeInsets.zero,
                        title: Text('Tự quét Server trên LAN (UDP :9999)', style: TextStyle(fontSize: 13, color: pal.text)),
                        value: _autoDiscover,
                        onChanged: (v) {
                          setState(() {
                            _autoDiscover = v;
                            if (v) _hostCtrl.text = 'auto';
                          });
                          _saveDraftIntoList();
                        },
                      ),
                    ),
                    const SizedBox(width: 8),
                    scanButton,
                  ],
                ),
              if (_discovered.isNotEmpty) ...[
                const SizedBox(height: 8),
                Wrap(
                  spacing: 8,
                  runSpacing: 6,
                  children: _discovered
                      .map((d) => ActionChip(
                            avatar: Icon(Icons.check_circle, color: pal.semanticText(AegisColors.ok), size: 16),
                            label: Text('Tìm thấy: ${d.serverId} (${d.serverHost}:${d.tlsPort})'),
                            onPressed: () {
                              setState(() {
                                _autoDiscover = false;
                                _hostCtrl.text = d.serverHost;
                                _portCtrl.text = '${d.tlsPort}';
                              });
                              _saveDraftIntoList();
                            },
                          ))
                      .toList(),
                ),
              ] else if (_scanNotice != null) ...[
                const SizedBox(height: 8),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 9),
                  decoration: BoxDecoration(
                    color: AegisColors.warning.withValues(alpha: pal.isDark ? 0.14 : 0.10),
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(color: AegisColors.warning.withValues(alpha: 0.45)),
                  ),
                  child: Text(
                    _scanNotice!,
                    style: TextStyle(
                      fontSize: 12,
                      height: 1.35,
                      color: pal.semanticText(AegisColors.warning),
                      fontWeight: FontWeight.w500,
                    ),
                  ),
                ),
              ],
              const SizedBox(height: 12),
              if (isNarrow) ...[
                SizedBox(width: double.infinity, child: testButton),
                if (resultBanner != null) ...[
                  const SizedBox(height: 8),
                  resultBanner,
                ],
              ] else
                Row(
                  children: [
                    testButton,
                    if (resultBanner != null) ...[
                      const SizedBox(width: 12),
                      Expanded(child: resultBanner),
                    ],
                  ],
                ),
              if (_steps.isNotEmpty) ...[
                const SizedBox(height: 12),
                Container(
                  padding: const EdgeInsets.all(12),
                  decoration: BoxDecoration(
                    color: pal.surfaceHigh,
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(color: pal.border),
                  ),
                  child: Column(
                    children: _steps.map((s) => _buildStepRow(s, pal)).toList(),
                  ),
                ),
              ],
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
          onPressed: () {
            _saveDraftIntoList();
            Navigator.of(context).pop(ServerSwitcherResult(
              profiles: _profiles,
              selectedProfile: draft,
            ));
          },
          icon: const Icon(Icons.save_alt, size: 18),
          label: const Text('Lưu & Kết nối Server này'),
        ),
      ],
    );
  }

  Widget _buildStepRow(ConnectionCheckStep s, AegisPalette pal) {
    IconData icon;
    Color color;
    switch (s.status) {
      case StepStatus.passed:
        icon = Icons.check_circle;
        color = pal.semanticText(AegisColors.ok);
        break;
      case StepStatus.failed:
        icon = Icons.cancel;
        color = pal.semanticText(AegisColors.critical);
        break;
      case StepStatus.running:
        icon = Icons.hourglass_top;
        color = pal.brand;
        break;
      case StepStatus.skipped:
        icon = Icons.remove_circle_outline;
        color = pal.muted;
        break;
      case StepStatus.pending:
        icon = Icons.radio_button_unchecked;
        color = pal.muted;
        break;
    }
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 5),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icon, color: color, size: 18),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(s.title, style: TextStyle(fontWeight: FontWeight.w600, fontSize: 13, color: color)),
                const SizedBox(height: 2),
                Text(s.detail, style: TextStyle(color: pal.muted, fontSize: 12)),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
