import 'dart:async';

import 'package:flutter/material.dart';
import 'package:intl/intl.dart';

import '../../core/models/building_topology.dart';
import '../../core/models/field_report.dart';
import '../../core/models/server_profile.dart';
import '../../core/services/operator_engine.dart';
import '../../core/services/post_incident_exporter.dart';
import '../theme/aegis_theme.dart';
import '../widgets/qr_dialog.dart';

/// Prominent sensor badge chip for hardware-originated SOS reports (KY-026 Flame & MQ-2 Gas).
class SosSensorBadge extends StatelessWidget {
  const SosSensorBadge({super.key, required this.report});

  final FieldReport report;

  @override
  Widget build(BuildContext context) {
    final label = report.sensorBadgeLabel;
    if (label == null) return const SizedBox.shrink();
    final color = report.isSensorFire ? AegisColors.critical : AegisColors.emergency;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.22),
        borderRadius: BorderRadius.circular(999),
        border: Border.all(color: color, width: 1.4),
      ),
      child: Text(
        label,
        style: TextStyle(
          color: color,
          fontWeight: FontWeight.w900,
          fontSize: 12,
          letterSpacing: 0.2,
        ),
      ),
    );
  }
}

/// High-visibility live Positive Alarm Sequence countdown banner for KY-026 / MQ-2 sensors.
/// Allows operators to either dismiss a false alarm or escalate immediately before timer hits 0.
class SensorCountdownBanner extends StatefulWidget {
  const SensorCountdownBanner({
    super.key,
    required this.countdowns,
    required this.onFireNow,
    required this.onDismiss,
  });

  final List<PendingSensorCountdown> countdowns;
  final void Function(String reportId) onFireNow;
  final void Function(String reportId) onDismiss;

  @override
  State<SensorCountdownBanner> createState() => _SensorCountdownBannerState();
}

class _SensorCountdownBannerState extends State<SensorCountdownBanner> {
  Timer? _tick;

  @override
  void initState() {
    super.initState();
    _syncTicker();
  }

  @override
  void didUpdateWidget(covariant SensorCountdownBanner oldWidget) {
    super.didUpdateWidget(oldWidget);
    _syncTicker();
  }

  void _syncTicker() {
    if (widget.countdowns.isNotEmpty && _tick == null) {
      _tick = Timer.periodic(const Duration(milliseconds: 250), (_) {
        if (mounted) setState(() {});
      });
    } else if (widget.countdowns.isEmpty && _tick != null) {
      _tick?.cancel();
      _tick = null;
    }
  }

  @override
  void dispose() {
    _tick?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (widget.countdowns.isEmpty) return const SizedBox.shrink();
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: widget.countdowns.map((item) {
        final color = item.isFire ? AegisColors.critical : AegisColors.emergency;
        final rem = item.liveRemainingSeconds();
        final loc = item.zoneLabel.isNotEmpty
            ? 'Tầng ${item.floorNumber} · ${item.zoneLabel}'
            : 'Tầng ${item.floorNumber} · ${item.zoneCode}';
        final scopeLabel = item.targetScope == 'BUILDING' ? 'Toàn tòa nhà' : 'Tầng ${item.floorNumber}';
        return Container(
          width: double.infinity,
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
          decoration: BoxDecoration(
            color: color.withValues(alpha: 0.22),
            border: Border(bottom: BorderSide(color: color, width: 2)),
          ),
          child: Wrap(
            spacing: 12,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            alignment: WrapAlignment.spaceBetween,
            children: [
              Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                    decoration: BoxDecoration(
                      color: color,
                      borderRadius: BorderRadius.circular(8),
                    ),
                    child: Text(
                      '${rem}s',
                      style: const TextStyle(
                        color: Colors.white,
                        fontWeight: FontWeight.w900,
                        fontSize: 16,
                      ),
                    ),
                  ),
                  const SizedBox(width: 10),
                  ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 520),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          item.isFire
                              ? '🔥 CẢM BIẾN LỬA KY-026 — Đếm ngược tự phát ${item.targetPriority} ($scopeLabel)'
                              : '💨 CẢM BIẾN KHÍ MQ-2 — Đếm ngược tự phát ${item.targetPriority} ($scopeLabel)',
                          style: TextStyle(fontWeight: FontWeight.w800, color: color, fontSize: 13.5),
                        ),
                        Text(
                          '${item.deviceCode} · $loc${item.note.isNotEmpty ? ' · ${item.note}' : ''}',
                          style: const TextStyle(fontSize: 12, color: AegisColors.text),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
              Wrap(
                spacing: 8,
                runSpacing: 6,
                children: [
                  FilledButton.icon(
                    style: FilledButton.styleFrom(backgroundColor: AegisColors.critical),
                    onPressed: () => widget.onFireNow(item.reportId),
                    icon: const Icon(Icons.campaign, size: 17),
                    label: const Text('Phát ngay'),
                  ),
                  FilledButton.tonalIcon(
                    style: FilledButton.styleFrom(
                      backgroundColor: AegisColors.ok.withValues(alpha: 0.22),
                      foregroundColor: AegisColors.ok,
                    ),
                    onPressed: () => widget.onDismiss(item.reportId),
                    icon: const Icon(Icons.check_circle_outline, size: 17),
                    label: const Text('Hủy (Báo giả)'),
                  ),
                ],
              ),
            ],
          ),
        );
      }).toList(),
    );
  }
}

/// Full 3-tab Operator & SYSTEM_ADMIN Command Console over EBSP/2.0 TLS (:9443):
/// 1. Command & Safety Roll-Call (SOP templates, Publish / Update / Cancel / All-Clear)
/// 2. Live SOS & Facility Reports Inbox (1-click Escalate + status transitions with operatorNote)
/// 3. SYSTEM_ADMIN Console (Overview, Users toggle, Grants approve/revoke, Devices search + QR enroll, Audit)
class CommandConsoleScreen extends StatefulWidget {
  const CommandConsoleScreen({
    super.key,
    required this.engine,
    required this.activeServer,
    required this.lastUsername,
    required this.onSaveUsername,
    required this.onOpenServerSwitcher,
    this.auditHeadHashProvider,
  });

  final OperatorEngine engine;
  final ServerProfile activeServer;
  final String lastUsername;
  final Future<void> Function(String user) onSaveUsername;
  final VoidCallback onOpenServerSwitcher;
  final String? Function()? auditHeadHashProvider;

  @override
  State<CommandConsoleScreen> createState() => _CommandConsoleScreenState();
}

class _CommandConsoleScreenState extends State<CommandConsoleScreen>
    with SingleTickerProviderStateMixin {
  late final TabController _tabs;
  late final TextEditingController _userCtrl;
  final _passCtrl = TextEditingController();

  // Command form state
  SopTemplate? _selectedTpl;
  String _priority = 'CRITICAL';
  String _category = 'FIRE_EVAC';
  int _targetFloor = 5; // 0 = whole building
  String _targetZone = ''; // '' = whole floor/building
  final _titleCtrl = TextEditingController(text: 'Sơ tán khẩn cấp — Cháy/Khói Tầng 5');
  final _instrCtrl = TextEditingController(
    text: 'Phát hiện khói tại Tầng 5. Di chuyển ngay theo cầu thang bộ gần nhất, không dùng thang máy. (MÔ PHỎNG)',
  );

  // Admin filters
  final _devSearchCtrl = TextEditingController();
  int _devFloorFilter = 0;
  String _auditActionFilter = 'ALL';

  // Sensor auto-alert policy draft state (synced with server snapshot)
  String _sensorPolicyKey = '';
  String _sensorMode = 'COUNTDOWN';
  int _sensorCountdownSec = 10;
  String _sensorFireScope = 'BUILDING';
  String _sensorGasScope = 'FLOOR';

  @override
  void initState() {
    super.initState();
    _tabs = TabController(length: 3, vsync: this);
    _userCtrl = TextEditingController(text: widget.lastUsername);
  }

  @override
  void dispose() {
    _tabs.dispose();
    _userCtrl.dispose();
    _passCtrl.dispose();
    _titleCtrl.dispose();
    _instrCtrl.dispose();
    _devSearchCtrl.dispose();
    super.dispose();
  }

  String _fmtTime(String? iso) {
    if (iso == null || iso.isEmpty) return '—';
    final dt = DateTime.tryParse(iso)?.toLocal();
    return dt == null ? iso : DateFormat('HH:mm:ss dd/MM').format(dt);
  }

  Future<void> _login() async {
    final user = _userCtrl.text.trim();
    final pass = _passCtrl.text;
    if (user.isEmpty || pass.isEmpty) return;
    await widget.onSaveUsername(user);
    final err = await widget.engine.login(
      server: widget.activeServer,
      username: user,
      password: pass,
    );
    if (err != null && mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(err)));
    }
  }

  void _applyTemplate(SopTemplate tpl) {
    setState(() {
      _selectedTpl = tpl;
      _priority = tpl.priority;
      _category = tpl.category;
      _titleCtrl.text = tpl.titleVi;
      _instrCtrl.text = tpl.bodyVi;
    });
  }

  void _prefillEscalate(FieldReport r) {
    setState(() {
      _priority = r.isSos ? 'CRITICAL' : 'WARNING';
      _category = r.isSensorFire
          ? 'FIRE_EVAC'
          : (r.isSensorGas ? 'HAZMAT_LEAK' : (r.isSos ? 'FIRE_EVAC' : r.category));
      _targetFloor = r.affectedFloor > 0 ? r.affectedFloor : r.floorNumber;
      _targetZone = '';
      _titleCtrl.text = r.isSensorFire
          ? 'KHẨN CẤP CẢM BIẾN LỬA KY-026 — Tầng $_targetFloor (${r.affectedZone})'
          : (r.isSensorGas
              ? 'KHẨN CẤP CẢM BIẾN KHÍ MQ-2 — Tầng $_targetFloor (${r.affectedZone})'
              : (r.isSos
                  ? 'KHẨN CẤP TỪ SOS — Tầng $_targetFloor (${r.affectedZone})'
                  : 'CẢNH BÁO SỰ CỐ ${r.category} — Tầng $_targetFloor'));
      _instrCtrl.text =
          'Ghi nhận từ ${r.deviceCode} (${r.affectedZone}${r.affectedAsset.isNotEmpty ? ' · ${r.affectedAsset}' : ''}): ${r.note}. (MÔ PHỎNG)';
      _tabs.index = 0;
    });
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('Đã nạp sẵn lệnh từ báo cáo hiện trường — kiểm tra và bấm Phát cảnh báo.')),
    );
  }

  Future<void> _exportPostIncidentReport(OperatorEngine eng, RollCallResult rc, {required bool asCsv}) async {
    ActiveAlertSummary? matchedAlert;
    for (final a in eng.activeAlerts) {
      if (a.alertId == rc.alertId) {
        matchedAlert = a;
        break;
      }
    }
    final providerHash = widget.auditHeadHashProvider?.call()?.trim();
    final auditHash = (providerHash != null && providerHash.isNotEmpty)
        ? providerHash
        : eng.latestAuditHeadHash;

    final input = PostIncidentReportInput(
      rollCall: rc,
      alert: matchedAlert,
      sosReports: eng.sosReports,
      facilityReports: eng.facilityReports,
      auditHeadHash: auditHash,
      buildingId: eng.buildingId,
      operatorUsername: eng.username,
      serverHost: '${eng.host}:${eng.port}',
      fallbackTitle: _titleCtrl.text.trim(),
      fallbackPriority: _priority,
      fallbackFloor: _targetFloor > 0 ? _targetFloor : null,
      fallbackZone: _targetZone.isNotEmpty ? _targetZone : null,
    );

    final messenger = ScaffoldMessenger.of(context);
    try {
      final file = asCsv
          ? await PostIncidentExporter.saveCsvReport(input)
          : await PostIncidentExporter.saveHtmlReport(input);
      final opened = await PostIncidentExporter.openFile(file);
      if (!mounted) return;
      messenger.showSnackBar(
        SnackBar(
          duration: const Duration(seconds: 6),
          content: Text(
            opened
                ? 'Đã xuất & mở Biên bản ${asCsv ? 'CSV' : 'HTML/PDF'}: ${file.path}'
                : 'Đã lưu Biên bản ${asCsv ? 'CSV' : 'HTML/PDF'} tại: ${file.path}',
          ),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      messenger.showSnackBar(
        SnackBar(content: Text('Xuất biên bản thất bại: $e')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: widget.engine,
      builder: (context, _) {
        final eng = widget.engine;
        if (!eng.connected) {
          return _buildLoginView(eng);
        }
        return Column(
          children: [
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
              decoration: const BoxDecoration(
                color: AegisColors.surface,
                border: Border(bottom: BorderSide(color: AegisColors.border)),
              ),
              child: Wrap(
                spacing: 12,
                runSpacing: 8,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  const Icon(Icons.admin_panel_settings, color: AegisColors.ok),
                  Text(
                    '${eng.username} (${eng.role}) · ${eng.buildingId} @ ${eng.host}:${eng.port}',
                    style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5),
                  ),
                  Text(eng.lastLog, style: const TextStyle(color: AegisColors.muted, fontSize: 12)),
                  OutlinedButton.icon(
                    onPressed: eng.refreshLiveStatus,
                    icon: const Icon(Icons.refresh, size: 16),
                    label: const Text('Làm mới'),
                  ),
                  TextButton.icon(
                    onPressed: eng.logout,
                    icon: const Icon(Icons.logout, size: 16, color: AegisColors.critical),
                    label: const Text('Đăng xuất', style: TextStyle(color: AegisColors.critical)),
                  ),
                ],
              ),
            ),
            SensorCountdownBanner(
              countdowns: eng.pendingSensorCountdowns,
              onFireNow: (reportId) async {
                final messenger = ScaffoldMessenger.of(context);
                final msg = await eng.fireSensorCountdownNow(reportId);
                if (mounted) messenger.showSnackBar(SnackBar(content: Text(msg)));
              },
              onDismiss: (reportId) async {
                final messenger = ScaffoldMessenger.of(context);
                final msg = await eng.dismissSensorCountdown(reportId);
                if (mounted) messenger.showSnackBar(SnackBar(content: Text(msg)));
              },
            ),
            TabBar(
              controller: _tabs,
              tabs: [
                Tab(
                  icon: const Icon(Icons.campaign_outlined, size: 18),
                  text: '1. Điều hành & Roll-Call (${eng.activeAlerts.length})',
                ),
                Tab(
                  icon: const Icon(Icons.inbox_outlined, size: 18),
                  text: '2. SOS (${eng.sosReports.length}) & Sự cố (${eng.facilityReports.length})',
                ),
                Tab(
                  icon: const Icon(Icons.security_outlined, size: 18),
                  text: '3. Quản trị SYSTEM_ADMIN',
                ),
              ],
            ),
            Expanded(
              child: TabBarView(
                controller: _tabs,
                children: [
                  _buildCommandTab(eng),
                  _buildReportsTab(eng),
                  _buildAdminTab(eng),
                ],
              ),
            ),
          ],
        );
      },
    );
  }

  Widget _buildLoginView(OperatorEngine eng) {
    return Center(
      child: SingleChildScrollView(
        padding: const EdgeInsets.all(24),
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 500),
          child: Card(
            child: Padding(
              padding: const EdgeInsets.all(24),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  const Row(
                    children: [
                      Icon(Icons.admin_panel_settings, color: AegisColors.info, size: 30),
                      SizedBox(width: 10),
                      Expanded(
                        child: Text(
                          'Đăng nhập Command Console (Operator / Admin)',
                          style: TextStyle(fontSize: 18, fontWeight: FontWeight.w800),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 6),
                  Text(
                    'Server: ${widget.activeServer.name} (${widget.activeServer.host}:${widget.activeServer.port})',
                    style: const TextStyle(color: AegisColors.muted, fontSize: 12.5),
                  ),
                  const SizedBox(height: 16),
                  TextField(
                    controller: _userCtrl,
                    decoration: const InputDecoration(
                      labelText: 'Tên đăng nhập (username)',
                      prefixIcon: Icon(Icons.person_outline),
                    ),
                  ),
                  const SizedBox(height: 12),
                  TextField(
                    controller: _passCtrl,
                    obscureText: true,
                    onSubmitted: (_) => _login(),
                    decoration: const InputDecoration(
                      labelText: 'Mật khẩu',
                      prefixIcon: Icon(Icons.lock_outline),
                    ),
                  ),
                  const SizedBox(height: 12),
                  Wrap(
                    spacing: 8,
                    runSpacing: 6,
                    children: [
                      ActionChip(
                        label: const Text('Demo: admin'),
                        onPressed: () {
                          _userCtrl.text = 'admin';
                          _passCtrl.text = 'admin-demo-secret';
                        },
                      ),
                      ActionChip(
                        label: const Text('Demo: secops'),
                        onPressed: () {
                          _userCtrl.text = 'secops';
                          _passCtrl.text = 'secops-demo-secret';
                        },
                      ),
                      ActionChip(
                        label: const Text('Demo: floor7 (RBAC Tầng 7)'),
                        onPressed: () {
                          _userCtrl.text = 'floor7';
                          _passCtrl.text = 'floor7-demo-secret';
                        },
                      ),
                    ],
                  ),
                  const SizedBox(height: 18),
                  Row(
                    children: [
                      FilledButton.icon(
                        onPressed: eng.connecting ? null : _login,
                        icon: eng.connecting
                            ? const SizedBox(
                                width: 15, height: 15, child: CircularProgressIndicator(strokeWidth: 2))
                            : const Icon(Icons.login),
                        label: Text(eng.connecting ? 'Đang kết nối TLS...' : 'Đăng nhập qua TLS :9443'),
                      ),
                      const SizedBox(width: 10),
                      OutlinedButton.icon(
                        onPressed: widget.onOpenServerSwitcher,
                        icon: const Icon(Icons.router, size: 17),
                        label: const Text('Đổi IP Server'),
                      ),
                    ],
                  ),
                  if (eng.lastLog.isNotEmpty) ...[
                    const SizedBox(height: 12),
                    Text(eng.lastLog, style: const TextStyle(color: AegisColors.muted, fontSize: 12)),
                  ],
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  // ---- Tab 1: Command & Safety Roll-Call -----------------------------------

  Widget _buildCommandTab(OperatorEngine eng) {
    final floorZones = eng.zones.where((z) => z.floorNumber == _targetFloor).toList();
    if (_targetZone.isNotEmpty && !floorZones.any((z) => z.zoneCode == _targetZone)) {
      _targetZone = '';
    }
    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text('Phát cảnh báo khẩn cấp / Mẫu SOP', style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15)),
                  const SizedBox(height: 12),
                  if (eng.templates.isNotEmpty)
                    DropdownButtonFormField<SopTemplate>(
                      initialValue: _selectedTpl,
                      decoration: const InputDecoration(labelText: 'Chọn nhanh 9 mẫu kịch bản SOP (VI/EN)'),
                      items: eng.templates
                          .map((t) => DropdownMenuItem(
                                value: t,
                                child: Text('[${t.priority}] ${t.code} — ${t.titleVi}'),
                              ))
                          .toList(),
                      onChanged: (t) {
                        if (t != null) _applyTemplate(t);
                      },
                    ),
                  const SizedBox(height: 10),
                  Wrap(
                    spacing: 10,
                    runSpacing: 10,
                    children: [
                      SizedBox(
                        width: 175,
                        child: DropdownButtonFormField<String>(
                          initialValue: _priority,
                          decoration: const InputDecoration(labelText: 'Mức ưu tiên'),
                          items: const ['CRITICAL', 'EMERGENCY', 'WARNING', 'INFO']
                              .map((p) => DropdownMenuItem(value: p, child: Text(p)))
                              .toList(),
                          onChanged: (v) => setState(() => _priority = v ?? 'CRITICAL'),
                        ),
                      ),
                      SizedBox(
                        width: 190,
                        child: DropdownButtonFormField<int>(
                          initialValue: _targetFloor,
                          decoration: const InputDecoration(labelText: 'Phạm vi Tầng'),
                          items: [
                            const DropdownMenuItem(value: 0, child: Text('Toàn tòa nhà')),
                            for (var i = 1; i <= 10; i++)
                              DropdownMenuItem(value: i, child: Text('Tầng $i')),
                          ],
                          onChanged: (v) => setState(() {
                            _targetFloor = v ?? 0;
                            _targetZone = '';
                          }),
                        ),
                      ),
                      if (_targetFloor > 0)
                        SizedBox(
                          width: 260,
                          child: DropdownButtonFormField<String>(
                            initialValue: _targetZone,
                            decoration: const InputDecoration(labelText: 'Phạm vi Phòng / Zone'),
                            items: [
                              const DropdownMenuItem(value: '', child: Text('— Toàn tầng —')),
                              ...floorZones.map(
                                (z) => DropdownMenuItem(value: z.zoneCode, child: Text(z.display)),
                              ),
                            ],
                            onChanged: (v) => setState(() => _targetZone = v ?? ''),
                          ),
                        ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: _titleCtrl,
                    decoration: const InputDecoration(labelText: 'Tiêu đề cảnh báo (<= 120 ký tự)'),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: _instrCtrl,
                    maxLines: 3,
                    decoration: const InputDecoration(labelText: 'Hướng dẫn ứng phó / sơ tán'),
                  ),
                  const SizedBox(height: 14),
                  Wrap(
                    spacing: 10,
                    runSpacing: 8,
                    children: [
                      FilledButton.icon(
                        style: FilledButton.styleFrom(backgroundColor: AegisColors.critical),
                        onPressed: () async {
                          final messenger = ScaffoldMessenger.of(context);
                          final msg = await eng.publishAlert(
                            priority: _priority,
                            category: _category,
                            title: _titleCtrl.text,
                            instruction: _instrCtrl.text,
                            floorNumber: _targetFloor > 0 ? _targetFloor : null,
                            zoneCode: _targetZone.isNotEmpty ? _targetZone : null,
                          );
                          if (mounted) {
                            messenger.showSnackBar(SnackBar(content: Text(msg)));
                          }
                        },
                        icon: const Icon(Icons.send),
                        label: const Text('Phát cảnh báo ngay'),
                      ),
                      if (eng.selectedAlertId != null)
                        OutlinedButton.icon(
                          onPressed: () async {
                            final messenger = ScaffoldMessenger.of(context);
                            final msg = await eng.updateAlert(
                              alertId: eng.selectedAlertId!,
                              title: _titleCtrl.text,
                              instruction: _instrCtrl.text,
                            );
                            if (mounted) {
                              messenger.showSnackBar(SnackBar(content: Text(msg)));
                            }
                          },
                          icon: const Icon(Icons.edit_note),
                          label: const Text('Cập nhật Rev+1'),
                        ),
                      FilledButton.tonalIcon(
                        style: FilledButton.styleFrom(
                          backgroundColor: AegisColors.ok.withValues(alpha: 0.2),
                          foregroundColor: AegisColors.ok,
                        ),
                        onPressed: () async {
                          final messenger = ScaffoldMessenger.of(context);
                          final msg = await eng.sendAllClear(
                            alertId: eng.selectedAlertId,
                            floorNumber: _targetFloor > 0 ? _targetFloor : null,
                            zoneCode: _targetZone.isNotEmpty ? _targetZone : null,
                          );
                          if (mounted) {
                            messenger.showSnackBar(SnackBar(content: Text(msg)));
                          }
                        },
                        icon: const Icon(Icons.verified_user),
                        label: const Text('Báo an toàn (All-Clear)'),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 14),
          _buildSensorPolicyCard(eng),
          const SizedBox(height: 14),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text('Cảnh báo đang hoạt động & Điểm danh an toàn (Safety Roll-Call)',
                      style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15)),
                  const SizedBox(height: 10),
                  if (eng.activeAlerts.isEmpty)
                    const Text('Không có cảnh báo đang hiệu lực.', style: TextStyle(color: AegisColors.muted))
                  else
                    ...eng.activeAlerts.map((a) {
                      final selected = eng.selectedAlertId == a.alertId;
                      return ListTile(
                        dense: true,
                        selected: selected,
                        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
                        leading: Icon(
                          Icons.campaign,
                          color: a.severity == 'CRITICAL' ? AegisColors.critical : AegisColors.warning,
                        ),
                        title: Text('[${a.severity}] ${a.message}', style: const TextStyle(fontWeight: FontWeight.w700)),
                        subtitle: Text(
                          'Phạm vi: ${a.floor == 0 ? 'Toàn tòa nhà' : 'Tầng ${a.floor} ${a.zone}'} · '
                          'ACK_USER: ${a.userAcknowledged}/${a.targeted} · ${_fmtTime(a.ts)}',
                        ),
                        trailing: Wrap(
                          spacing: 6,
                          children: [
                            OutlinedButton(
                              onPressed: () => eng.fetchRollCall(a.alertId),
                              child: const Text('Roll-Call'),
                            ),
                            TextButton(
                              onPressed: () => eng.cancelAlert(a.alertId),
                              child: const Text('Hủy', style: TextStyle(color: AegisColors.critical)),
                            ),
                          ],
                        ),
                      );
                    }),
                  if (eng.rollCall != null) ...[
                    const Divider(height: 22),
                    _buildRollCallBox(eng, eng.rollCall!),
                  ],
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildRollCallBox(OperatorEngine eng, RollCallResult rc) {
    return RollCallPanel(
      rollCall: rc,
      onExportHtml: () => _exportPostIncidentReport(eng, rc, asCsv: false),
      onExportCsv: () => _exportPostIncidentReport(eng, rc, asCsv: true),
    );
  }

  Widget _buildSensorPolicyCard(OperatorEngine eng) {
    final pol = eng.sensorPolicy;
    final key = '${pol.mode}|${pol.countdownSec}|${pol.fireScope}|${pol.gasScope}';
    if (_sensorPolicyKey != key) {
      _sensorPolicyKey = key;
      _sensorMode = pol.mode;
      _sensorCountdownSec = pol.countdownSec;
      _sensorFireScope = pol.fireScope;
      _sensorGasScope = pol.gasScope;
    }
    const countdownChoices = [5, 10, 15, 20, 30];
    final cdValue = countdownChoices.contains(_sensorCountdownSec) ? _sensorCountdownSec : 10;

    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Wrap(
              spacing: 10,
              runSpacing: 6,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                const Icon(Icons.sensors, color: AegisColors.emergency, size: 22),
                const Text(
                  'Chính sách tự động cảm biến lửa (KY-026) & khí gas (MQ-2)',
                  style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15),
                ),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                  decoration: BoxDecoration(
                    color: (_sensorMode == 'INSTANT'
                            ? AegisColors.critical
                            : (_sensorMode == 'COUNTDOWN' ? AegisColors.warning : AegisColors.info))
                        .withValues(alpha: 0.16),
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: Text(
                    pol.mode == 'COUNTDOWN' ? 'Đếm ngược ${pol.countdownSec}s' : pol.mode,
                    style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 12),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 6),
            const Text(
              'Positive Alarm Sequence: Chế độ Đếm ngược cho phép trực ban hủy báo giả kịp thời nhưng vẫn tự động phát cảnh báo nếu không có người trực. Chế độ Tự phát ngay (0s) kích hoạt báo động toàn mạng tức thì.',
              style: TextStyle(fontSize: 12, color: AegisColors.muted),
            ),
            const SizedBox(height: 12),
            Wrap(
              spacing: 10,
              runSpacing: 10,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                SizedBox(
                  width: 280,
                  child: DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: _sensorMode,
                    decoration: const InputDecoration(isDense: true, labelText: 'Chế độ cảm biến'),
                    items: const [
                      DropdownMenuItem(value: 'COUNTDOWN', child: Text('Đếm ngược tự phát (Positive Alarm)')),
                      DropdownMenuItem(value: 'INSTANT', child: Text('Tự phát ngay lập tức (0 giây)')),
                      DropdownMenuItem(value: 'MANUAL', child: Text('Thủ công (HITL — Chờ duyệt tay)')),
                    ],
                    onChanged: eng.canEditSensorPolicy
                        ? (v) => setState(() => _sensorMode = v ?? 'COUNTDOWN')
                        : null,
                  ),
                ),
                SizedBox(
                  width: 140,
                  child: DropdownButtonFormField<int>(
                    isExpanded: true,
                    initialValue: cdValue,
                    decoration: const InputDecoration(isDense: true, labelText: 'Đếm ngược'),
                    items: countdownChoices
                        .map((s) => DropdownMenuItem(value: s, child: Text('$s giây')))
                        .toList(),
                    onChanged: eng.canEditSensorPolicy && _sensorMode == 'COUNTDOWN'
                        ? (v) => setState(() => _sensorCountdownSec = v ?? 10)
                        : null,
                  ),
                ),
                SizedBox(
                  width: 175,
                  child: DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: _sensorFireScope,
                    decoration: const InputDecoration(isDense: true, labelText: 'Phạm vi Lửa (KY-026)'),
                    items: const [
                      DropdownMenuItem(value: 'BUILDING', child: Text('Toàn tòa nhà')),
                      DropdownMenuItem(value: 'FLOOR', child: Text('Tầng cảm biến')),
                    ],
                    onChanged: eng.canEditSensorPolicy
                        ? (v) => setState(() => _sensorFireScope = v ?? 'BUILDING')
                        : null,
                  ),
                ),
                SizedBox(
                  width: 175,
                  child: DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: _sensorGasScope,
                    decoration: const InputDecoration(isDense: true, labelText: 'Phạm vi Gas (MQ-2)'),
                    items: const [
                      DropdownMenuItem(value: 'FLOOR', child: Text('Tầng cảm biến')),
                      DropdownMenuItem(value: 'BUILDING', child: Text('Toàn tòa nhà')),
                    ],
                    onChanged: eng.canEditSensorPolicy
                        ? (v) => setState(() => _sensorGasScope = v ?? 'FLOOR')
                        : null,
                  ),
                ),
                if (eng.canEditSensorPolicy)
                  FilledButton.icon(
                    onPressed: () async {
                      final messenger = ScaffoldMessenger.of(context);
                      final msg = await eng.updateSensorPolicy(
                        mode: _sensorMode,
                        countdownSec: _sensorCountdownSec,
                        fireScope: _sensorFireScope,
                        gasScope: _sensorGasScope,
                      );
                      if (mounted) {
                        messenger.showSnackBar(SnackBar(content: Text(msg)));
                      }
                    },
                    icon: const Icon(Icons.save_outlined, size: 17),
                    label: const Text('Áp dụng chế độ'),
                  )
                else
                  const Text(
                    'Chỉ SYSTEM_ADMIN / SECURITY_OPERATOR được thay đổi chính sách cảm biến toàn tòa nhà.',
                    style: TextStyle(fontSize: 12, color: AegisColors.warning),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  // ---- Tab 2: SOS Reports & Facility Reports Inbox -------------------------

  Widget _buildReportsTab(OperatorEngine eng) {
    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Icon(Icons.sos, color: AegisColors.critical),
              const SizedBox(width: 8),
              Text(
                'Báo khẩn sinh mạng (SOS Reports — ${eng.sosReports.length})',
                style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w800, color: AegisColors.critical),
              ),
            ],
          ),
          const SizedBox(height: 8),
          if (eng.sosReports.isEmpty)
            const Card(
              child: Padding(
                padding: EdgeInsets.all(14),
                child: Text('Không có tín hiệu SOS khẩn cấp trong 30 phút qua.', style: TextStyle(color: AegisColors.muted)),
              ),
            )
          else
            ...eng.sosReports.map((r) => _buildReportCard(eng, r)),
          const SizedBox(height: 20),
          Row(
            children: [
              const Icon(Icons.build_circle_outlined, color: AegisColors.warning),
              const SizedBox(width: 8),
              Text(
                'Báo cáo sự cố vận hành (Facility Reports — ${eng.facilityReports.length})',
                style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w800, color: AegisColors.warning),
              ),
            ],
          ),
          const SizedBox(height: 8),
          if (eng.facilityReports.isEmpty)
            const Card(
              child: Padding(
                padding: EdgeInsets.all(14),
                child: Text('Chưa có báo cáo sự cố vận hành nào từ nhân viên.', style: TextStyle(color: AegisColors.muted)),
              ),
            )
          else
            ...eng.facilityReports.map((r) => _buildReportCard(eng, r)),
        ],
      ),
    );
  }

  Widget _buildReportCard(OperatorEngine eng, FieldReport r) {
    final accent = r.isSos ? AegisColors.critical : AegisColors.forReportStatus(r.status);
    return Card(
      margin: const EdgeInsets.only(bottom: 10),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(12),
        side: BorderSide(color: accent.withValues(alpha: 0.7)),
      ),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Wrap(
              spacing: 8,
              runSpacing: 6,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                if (r.isSensorReport) SosSensorBadge(report: r),
                Chip(
                  backgroundColor: accent.withValues(alpha: 0.2),
                  label: Text('${r.reportType} · ${r.category} · ${r.status.labelVi}',
                      style: TextStyle(color: accent, fontWeight: FontWeight.w700, fontSize: 12)),
                ),
                Text(
                  'Gửi từ: ${r.deviceCode} (Tầng ${r.floorNumber} · ${r.zoneCode}) · ${_fmtTime(r.at)}',
                  style: const TextStyle(color: AegisColors.muted, fontSize: 12),
                ),
              ],
            ),
            const SizedBox(height: 6),
            Text(
              'Khu vực ảnh hưởng: Tầng ${r.affectedFloor} · ${r.affectedZone}'
              '${r.affectedZoneLabel.isNotEmpty && r.affectedZoneLabel != r.affectedZone ? ' (${r.affectedZoneLabel})' : ''}'
              '${r.affectedAsset.isNotEmpty ? ' · Thiết bị: ${r.affectedAsset}' : ''}',
              style: const TextStyle(fontWeight: FontWeight.w700),
            ),
            if (r.note.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(r.note),
            ],
            if (r.operatorNote != null && r.operatorNote!.isNotEmpty) ...[
              const SizedBox(height: 6),
              Text('Ghi chú xử lý (${r.updatedBy ?? 'Operator'}): ${r.operatorNote}',
                  style: const TextStyle(color: AegisColors.ok, fontSize: 12.5)),
            ],
            const SizedBox(height: 10),
            Wrap(
              spacing: 8,
              runSpacing: 6,
              children: [
                FilledButton.tonalIcon(
                  onPressed: () => _prefillEscalate(r),
                  icon: const Icon(Icons.bolt, size: 17),
                  label: const Text('Escalate → Cảnh báo'),
                ),
                OutlinedButton(
                  onPressed: () => _promptReportStatus(eng, r, 'ACKNOWLEDGED', 'Đã tiếp nhận sự cố'),
                  child: const Text('Tiếp nhận'),
                ),
                OutlinedButton(
                  onPressed: () => _promptReportStatus(eng, r, 'IN_PROGRESS', 'Kỹ thuật đang xử lý'),
                  child: const Text('Đang xử lý'),
                ),
                FilledButton(
                  style: FilledButton.styleFrom(backgroundColor: AegisColors.ok),
                  onPressed: () => _promptReportStatus(eng, r, 'RESOLVED', 'Đã khắc phục xong'),
                  child: const Text('Đã khắc phục'),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _promptReportStatus(
    OperatorEngine eng,
    FieldReport r,
    String status,
    String defaultNote,
  ) async {
    final ctrl = TextEditingController(text: defaultNote);
    final note = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AegisColors.surface,
        title: Text('Cập nhật báo cáo → $status'),
        content: TextField(
          controller: ctrl,
          maxLines: 2,
          decoration: const InputDecoration(labelText: 'Ghi chú phản hồi gửi về máy nhân viên'),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Hủy')),
          FilledButton(onPressed: () => Navigator.pop(ctx, ctrl.text), child: const Text('Cập nhật')),
        ],
      ),
    );
    if (note == null) return;
    final msg = await eng.updateReportStatus(
      reportId: r.reportId,
      status: status,
      operatorNote: note,
    );
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg)));
    }
  }

  // ---- Tab 3: SYSTEM_ADMIN Console -----------------------------------------

  Widget _buildAdminTab(OperatorEngine eng) {
    if (!eng.isAdmin) {
      return const Center(
        child: Text(
          'Tab Quản trị yêu cầu vai trò SYSTEM_ADMIN (tài khoản hiện tại không có quyền).',
          style: TextStyle(color: AegisColors.muted),
        ),
      );
    }
    final ov = eng.overview;
    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Wrap(
            spacing: 10,
            runSpacing: 10,
            children: [
              _KpiCard('Thiết bị online', '${ov['devicesOnline'] ?? 0} / ${ov['devicesTotal'] ?? 0}', AegisColors.ok),
              _KpiCard('Cảnh báo đang chạy', '${ov['activeAlerts'] ?? 0}', AegisColors.critical),
              _KpiCard('Người dùng', '${ov['users'] ?? 0}', AegisColors.info),
              _KpiCard('Scoped Grants', '${ov['grants'] ?? 0}', AegisColors.warning),
              _KpiCard('Bản ghi Audit', '${ov['audit'] ?? 0}', AegisColors.muted),
            ],
          ),
          const SizedBox(height: 16),

          // Devices + Search + Enroll QR
          Card(
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Wrap(
                    spacing: 10,
                    runSpacing: 8,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      Text(
                        'Thiết bị (${eng.devices.length} / ${eng.devicesTotal}${eng.devicesTruncated ? ' · có cắt gọn <=50KiB' : ''})',
                        style: const TextStyle(fontWeight: FontWeight.w800),
                      ),
                      SizedBox(
                        width: 220,
                        child: TextField(
                          controller: _devSearchCtrl,
                          decoration: const InputDecoration(
                            isDense: true,
                            hintText: 'Tìm mã máy / phòng...',
                            prefixIcon: Icon(Icons.search, size: 18),
                          ),
                          onSubmitted: (_) => eng.refreshAdminDevices(
                            query: _devSearchCtrl.text,
                            floorNumber: _devFloorFilter > 0 ? _devFloorFilter : null,
                          ),
                        ),
                      ),
                      SizedBox(
                        width: 130,
                        child: DropdownButtonFormField<int>(
                          initialValue: _devFloorFilter,
                          decoration: const InputDecoration(isDense: true, labelText: 'Tầng'),
                          items: [
                            const DropdownMenuItem(value: 0, child: Text('Tất cả')),
                            for (var i = 1; i <= 10; i++)
                              DropdownMenuItem(value: i, child: Text('Tầng $i')),
                          ],
                          onChanged: (v) {
                            setState(() => _devFloorFilter = v ?? 0);
                            eng.refreshAdminDevices(
                              query: _devSearchCtrl.text,
                              floorNumber: _devFloorFilter > 0 ? _devFloorFilter : null,
                            );
                          },
                        ),
                      ),
                      FilledButton.icon(
                        onPressed: () => _openEnrollDeviceDialog(eng),
                        icon: const Icon(Icons.qr_code, size: 17),
                        label: const Text('Cấp phát thiết bị + QR'),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  ...eng.devices.take(25).map((d) {
                    final enabled = d['enabled'] == true;
                    final online = d['online'] == true;
                    return ListTile(
                      dense: true,
                      leading: Icon(
                        Icons.circle,
                        size: 12,
                        color: online ? AegisColors.ok : AegisColors.muted,
                      ),
                      title: Text('${d['deviceCode']} · Tầng ${d['floorNumber']} · ${d['zoneCode']}'),
                      subtitle: Text('${d['zoneLabel'] ?? ''} · ${online ? 'ONLINE' : 'offline'}'),
                      trailing: Switch(
                        value: enabled,
                        onChanged: (v) => eng.toggleDevice(d['deviceId'].toString(), v),
                      ),
                    );
                  }),
                ],
              ),
            ),
          ),
          const SizedBox(height: 14),

          // Users & Grants
          Card(
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      const Expanded(
                        child: Text('Người dùng & Phân quyền theo phạm vi (Scoped Grants)',
                            style: TextStyle(fontWeight: FontWeight.w800)),
                      ),
                      FilledButton.tonalIcon(
                        onPressed: () => _openApproveGrantDialog(eng),
                        icon: const Icon(Icons.add_moderator, size: 17),
                        label: const Text('Cấp quyền phát'),
                      ),
                    ],
                  ),
                  const SizedBox(height: 6),
                  ...eng.users.map((u) => ListTile(
                        dense: true,
                        title: Text('${u['username']} (${u['role']})'),
                        trailing: Switch(
                          value: u['enabled'] == true,
                          onChanged: u['username'] == eng.username
                              ? null
                              : (v) => eng.toggleUser(u['userId'].toString(), v),
                        ),
                      )),
                  const Divider(),
                  ...eng.grants.map((g) => ListTile(
                        dense: true,
                        title: Text(
                          '${g['username']} · ${g['scope']} · '
                          '${g['floorNumber'] != null ? 'Tầng ${g['floorNumber']}' : 'Toàn tòa nhà'}',
                        ),
                        trailing: TextButton(
                          onPressed: () => eng.revokeGrant(g['grantId'].toString()),
                          child: const Text('Thu hồi', style: TextStyle(color: AegisColors.critical)),
                        ),
                      )),
                ],
              ),
            ),
          ),
          const SizedBox(height: 14),

          // Audit Log
          Card(
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      const Expanded(
                        child: Text('Nhật ký kiểm toán (Audit Trail SHA-256)',
                            style: TextStyle(fontWeight: FontWeight.w800)),
                      ),
                      SizedBox(
                        width: 220,
                        child: DropdownButtonFormField<String>(
                          initialValue: _auditActionFilter,
                          decoration: const InputDecoration(isDense: true, labelText: 'Lọc hành động'),
                          items: const [
                            'ALL',
                            'ALERT_PUBLISH',
                            'ACK_USER',
                            'DEVICE_SOS',
                            'REPORT_STATUS_UPDATE',
                            'ADMIN_DEVICE_ENROLL',
                            'ADMIN_GRANT_APPROVE',
                            'HA_PROMOTED',
                          ].map((a) => DropdownMenuItem(value: a, child: Text(a))).toList(),
                          onChanged: (v) {
                            setState(() => _auditActionFilter = v ?? 'ALL');
                            eng.refreshAdminAudit(action: _auditActionFilter);
                          },
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  ...eng.audit.take(30).map((a) => Padding(
                        padding: const EdgeInsets.symmetric(vertical: 3),
                        child: Text(
                          '${_fmtTime(a['occurredAt']?.toString())} · [${a['outcome']}] ${a['action']} · '
                          'scope=${a['scope'] ?? '—'} · actor=${a['actor'] ?? a['actorId'] ?? '—'}',
                          style: const TextStyle(fontSize: 12, fontFamily: 'monospace'),
                        ),
                      )),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }

  Future<void> _openEnrollDeviceDialog(OperatorEngine eng) async {
    final codeCtrl = TextEditingController(text: 'DEV-A-F05-B-99');
    var floor = 5;
    var zone = 'F05-B';
    final submitted = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setS) => AlertDialog(
          backgroundColor: AegisColors.surface,
          title: const Text('Cấp phát Thiết bị mới (ADMIN_DEVICE_ENROLL)'),
          content: SizedBox(
            width: 400,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                TextField(
                  controller: codeCtrl,
                  decoration: const InputDecoration(labelText: 'Mã thiết bị mới (Device Code)'),
                ),
                const SizedBox(height: 10),
                DropdownButtonFormField<int>(
                  initialValue: floor,
                  decoration: const InputDecoration(labelText: 'Tầng'),
                  items: [for (var i = 1; i <= 10; i++) DropdownMenuItem(value: i, child: Text('Tầng $i'))],
                  onChanged: (v) => setS(() {
                    floor = v ?? 5;
                    zone = 'F${floor.toString().padLeft(2, '0')}-A';
                  }),
                ),
                const SizedBox(height: 10),
                TextFormField(
                  key: ValueKey(zone),
                  initialValue: zone,
                  decoration: const InputDecoration(labelText: 'Mã Zone (VD: F05-B)'),
                  onChanged: (v) => zone = v.trim(),
                ),
              ],
            ),
          ),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Hủy')),
            FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Cấp phát & tạo QR')),
          ],
        ),
      ),
    );
    if (submitted != true) return;
    final res = await eng.enrollDevice(
      deviceCode: codeCtrl.text.trim(),
      floorNumber: floor,
      zoneCode: zone,
    );
    if (!mounted) return;
    if (res['ok'] == true) {
      final secret = (res['oneTimeSecret'] ?? '').toString();
      final qr = OnboardingQrPayload(
        host: eng.host,
        port: eng.port,
        serverId: eng.buildingId,
        deviceCode: codeCtrl.text.trim(),
        secret: secret,
        profileName: 'AEGIS (${eng.host})',
      );
      await showDialog<void>(
        context: context,
        builder: (_) => QrShareDialog(
          title: 'Đã cấp phát ${codeCtrl.text.trim()}',
          subtitle: 'Mật khẩu 1 lần (One-time Secret) CHỈ HIỂN THỊ DUY NHẤT LẦN NÀY — quét QR hoặc sao chép vào máy trạm:',
          payload: qr.encode(),
          extraLines: [
            'Server: ${eng.host}:${eng.port}',
            'Device Code: ${codeCtrl.text.trim()}',
            'One-time Secret: $secret',
            'Vị trí: Tầng $floor · $zone',
          ],
        ),
      );
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Cấp phát thất bại: ${res['message'] ?? res['code']}')),
      );
    }
  }

  Future<void> _openApproveGrantDialog(OperatorEngine eng) async {
    final userCtrl = TextEditingController(text: 'floor7');
    var floor = 5;
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setS) => AlertDialog(
          backgroundColor: AegisColors.surface,
          title: const Text('Cấp Scoped Grant (ADMIN_GRANT_APPROVE)'),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(controller: userCtrl, decoration: const InputDecoration(labelText: 'Username')),
              const SizedBox(height: 10),
              DropdownButtonFormField<int>(
                initialValue: floor,
                decoration: const InputDecoration(labelText: 'Phạm vi tầng'),
                items: [
                  const DropdownMenuItem(value: 0, child: Text('Toàn tòa nhà')),
                  for (var i = 1; i <= 10; i++) DropdownMenuItem(value: i, child: Text('Tầng $i')),
                ],
                onChanged: (v) => setS(() => floor = v ?? 0),
              ),
            ],
          ),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Hủy')),
            FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Phê duyệt')),
          ],
        ),
      ),
    );
    if (ok == true) {
      final msg = await eng.approveGrant(
        username: userCtrl.text.trim(),
        floorNumber: floor > 0 ? floor : null,
      );
      if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg)));
    }
  }
}

/// Reusable Safety Roll-Call summary + Post-Incident HTML/PDF & CSV export actions.
class RollCallPanel extends StatelessWidget {
  const RollCallPanel({
    super.key,
    required this.rollCall,
    required this.onExportHtml,
    required this.onExportCsv,
  });

  final RollCallResult rollCall;
  final VoidCallback onExportHtml;
  final VoidCallback onExportCsv;

  @override
  Widget build(BuildContext context) {
    final rc = rollCall;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Wrap(
          spacing: 10,
          runSpacing: 8,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            Chip(label: Text('Alert: ${rc.alertId.substring(0, rc.alertId.length.clamp(0, 8))} · Rev ${rc.revision}')),
            Chip(label: Text('Đích: ${rc.targeted}')),
            Chip(label: Text('Máy nhận (ACK_RECEIVED): ${rc.received}')),
            Chip(
              backgroundColor: AegisColors.ok.withValues(alpha: 0.2),
              label: Text('Người đọc (ACK_USER): ${rc.userAcked}/${rc.targeted}'),
            ),
            if (rc.failed > 0)
              Chip(
                backgroundColor: AegisColors.critical.withValues(alpha: 0.2),
                label: Text('Thất bại (FAILED): ${rc.failed}'),
              ),
          ],
        ),
        const SizedBox(height: 10),
        Wrap(
          spacing: 10,
          runSpacing: 8,
          children: [
            FilledButton.tonalIcon(
              style: FilledButton.styleFrom(
                backgroundColor: AegisColors.info.withValues(alpha: 0.18),
                foregroundColor: AegisColors.info,
              ),
              onPressed: onExportHtml,
              icon: const Icon(Icons.picture_as_pdf_outlined, size: 18),
              label: const Text('Xuất Biên bản HTML/PDF'),
            ),
            OutlinedButton.icon(
              onPressed: onExportCsv,
              icon: const Icon(Icons.table_view_outlined, size: 18),
              label: const Text('Xuất CSV'),
            ),
          ],
        ),
        const SizedBox(height: 8),
        if (rc.unconfirmed.isEmpty)
          const Text('✓ Toàn bộ thiết bị mục tiêu đã xác nhận ACK_USER!',
              style: TextStyle(color: AegisColors.ok, fontWeight: FontWeight.w700))
        else ...[
          Text('Chưa xác nhận ACK_USER (${rc.unconfirmed.length}):',
              style: const TextStyle(color: AegisColors.warning, fontWeight: FontWeight.w700)),
          const SizedBox(height: 6),
          ...rc.unconfirmed.take(20).map((u) => Padding(
                padding: const EdgeInsets.symmetric(vertical: 2),
                child: Text(
                  '• ${u['deviceCode']} — Tầng ${u['floorNumber']} · ${u['zoneCode']} (${u['zoneLabel'] ?? ''}) '
                  '[${u['state']} · attempts=${u['attempts']}]',
                  style: const TextStyle(fontSize: 12.5),
                ),
              )),
        ],
      ],
    );
  }
}

class _KpiCard extends StatelessWidget {
  const _KpiCard(this.label, this.value, this.color);

  final String label;
  final String value;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: 175,
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: AegisColors.surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: AegisColors.border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: const TextStyle(color: AegisColors.muted, fontSize: 12)),
          const SizedBox(height: 6),
          Text(value, style: TextStyle(fontSize: 22, fontWeight: FontWeight.w900, color: color)),
        ],
      ),
    );
  }
}
