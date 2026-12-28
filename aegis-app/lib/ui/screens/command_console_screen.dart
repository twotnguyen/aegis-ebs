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
        color: color.withValues(alpha: 0.2),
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
/// Strictly overflow-safe across narrow mobile screens (360dp+) and wide desktop consoles.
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
    final isNarrow = MediaQuery.sizeOf(context).width < 720;

    return Column(
      mainAxisSize: MainAxisSize.min,
      children: widget.countdowns.map((item) {
        final color = item.isFire ? AegisColors.critical : AegisColors.emergency;
        final rem = item.liveRemainingSeconds();
        final loc = item.zoneLabel.isNotEmpty
            ? 'Tầng ${item.floorNumber} · ${item.zoneLabel}'
            : 'Tầng ${item.floorNumber} · ${item.zoneCode}';
        final scopeLabel = item.targetScope == 'BUILDING' ? 'Toàn tòa nhà' : 'Tầng ${item.floorNumber}';

        final infoRow = Row(
          crossAxisAlignment: CrossAxisAlignment.center,
          children: [
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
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
                  fontFeatures: [FontFeature.tabularFigures()],
                ),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    item.isFire
                        ? '🔥 CẢM BIẾN LỬA KY-026 — Đếm ngược tự phát ${item.targetPriority} ($scopeLabel)'
                        : '💨 CẢM BIẾN KHÍ MQ-2 — Đếm ngược tự phát ${item.targetPriority} ($scopeLabel)',
                    style: TextStyle(fontWeight: FontWeight.w800, color: color, fontSize: 13),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    '${item.deviceCode} · $loc${item.note.isNotEmpty ? ' · ${item.note}' : ''}',
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(fontSize: 12, color: AegisColors.text),
                  ),
                ],
              ),
            ),
          ],
        );

        final actions = Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            FilledButton.icon(
              style: FilledButton.styleFrom(
                backgroundColor: AegisColors.critical,
                foregroundColor: Colors.white,
              ),
              onPressed: () => widget.onFireNow(item.reportId),
              icon: const Icon(Icons.campaign, size: 17),
              label: const Text('Phát ngay'),
            ),
            FilledButton.tonalIcon(
              style: FilledButton.styleFrom(
                backgroundColor: AegisColors.ok.withValues(alpha: 0.2),
                foregroundColor: AegisColors.ok,
              ),
              onPressed: () => widget.onDismiss(item.reportId),
              icon: const Icon(Icons.check_circle_outline, size: 17),
              label: const Text('Hủy (Báo giả)'),
            ),
          ],
        );

        return Container(
          width: double.infinity,
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
          decoration: BoxDecoration(
            color: color.withValues(alpha: 0.18),
            border: Border(bottom: BorderSide(color: color, width: 1.8)),
          ),
          child: isNarrow
              ? Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    infoRow,
                    const SizedBox(height: 8),
                    actions,
                  ],
                )
              : Row(
                  children: [
                    Expanded(child: infoRow),
                    const SizedBox(width: 12),
                    actions,
                  ],
                ),
        );
      }).toList(),
    );
  }
}

/// Full 3-tab Operator & SYSTEM_ADMIN Command Console over EBSP/2.0 TLS (:9443):
/// 1. Command & Safety Roll-Call (Desktop 2-col split: Composer+SensorPolicy | Live Roll-Call)
/// 2. Live SOS & Facility Reports Inbox (Desktop 2-col split: SOS | Facility)
/// 3. SYSTEM_ADMIN Console (Responsive KPIs + 2-col Devices | Users/Grants/Audit)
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
  bool _obscurePass = true;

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

  Color _priorityColor(String p) {
    switch (p.toUpperCase()) {
      case 'CRITICAL':
        return AegisColors.critical;
      case 'EMERGENCY':
        return AegisColors.emergency;
      case 'WARNING':
        return AegisColors.warning;
      default:
        return AegisColors.info;
    }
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
    final width = MediaQuery.sizeOf(context).width;
    final isCompact = width < 680;

    return AnimatedBuilder(
      animation: widget.engine,
      builder: (context, _) {
        final eng = widget.engine;
        if (!eng.connected) {
          return _buildLoginView(eng, isCompact);
        }
        final totalReports = eng.sosReports.length + eng.facilityReports.length;
        return Column(
          children: [
            _buildOperatorHeaderBar(eng, isCompact),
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
            Container(
              color: AegisColors.surface,
              child: TabBar(
                controller: _tabs,
                tabs: isCompact
                    ? [
                        Tab(
                          height: 44,
                          child: Text(
                            'Điều hành (${eng.activeAlerts.length})',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ),
                        Tab(
                          height: 44,
                          child: Text(
                            'SOS/Sự cố ($totalReports)',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ),
                        const Tab(
                          height: 44,
                          child: Text('Quản trị', maxLines: 1, overflow: TextOverflow.ellipsis),
                        ),
                      ]
                    : [
                        Tab(
                          height: 46,
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Icon(Icons.campaign_outlined, size: 17),
                              const SizedBox(width: 7),
                              Text('Điều hành & Roll-Call (${eng.activeAlerts.length})'),
                            ],
                          ),
                        ),
                        Tab(
                          height: 46,
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Icon(Icons.inbox_outlined, size: 17),
                              const SizedBox(width: 7),
                              Text('SOS (${eng.sosReports.length}) & Sự cố (${eng.facilityReports.length})'),
                            ],
                          ),
                        ),
                        const Tab(
                          height: 46,
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Icon(Icons.security_outlined, size: 17),
                              SizedBox(width: 7),
                              Text('Quản trị SYSTEM_ADMIN'),
                            ],
                          ),
                        ),
                      ],
              ),
            ),
            Expanded(
              child: TabBarView(
                controller: _tabs,
                children: [
                  _buildCommandTab(eng, width),
                  _buildReportsTab(eng, width),
                  _buildAdminTab(eng, width),
                ],
              ),
            ),
          ],
        );
      },
    );
  }

  /// Structured single-row header on Desktop (no wrapped Logout button!) and compact 2-row header on Mobile.
  Widget _buildOperatorHeaderBar(OperatorEngine eng, bool isCompact) {
    return Container(
      width: double.infinity,
      padding: EdgeInsets.symmetric(horizontal: isCompact ? 12 : 16, vertical: isCompact ? 8 : 9),
      decoration: const BoxDecoration(
        color: AegisColors.surface,
        border: Border(bottom: BorderSide(color: AegisColors.border)),
      ),
      child: isCompact
          ? Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    AegisStatusBadge(
                      label: '${eng.username} · ${eng.role}',
                      color: AegisColors.ok,
                      icon: Icons.admin_panel_settings,
                      compact: true,
                    ),
                    const Spacer(),
                    IconButton(
                      tooltip: 'Làm mới dữ liệu',
                      visualDensity: VisualDensity.compact,
                      constraints: const BoxConstraints(minWidth: 34, minHeight: 34),
                      padding: EdgeInsets.zero,
                      onPressed: eng.refreshLiveStatus,
                      icon: const Icon(Icons.refresh, size: 19),
                    ),
                    IconButton(
                      tooltip: 'Đăng xuất',
                      visualDensity: VisualDensity.compact,
                      constraints: const BoxConstraints(minWidth: 34, minHeight: 34),
                      padding: EdgeInsets.zero,
                      onPressed: eng.logout,
                      icon: const Icon(Icons.logout, size: 19, color: AegisColors.critical),
                    ),
                  ],
                ),
                if (eng.lastLog.isNotEmpty) ...[
                  const SizedBox(height: 4),
                  Text(
                    eng.lastLog,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(color: AegisColors.muted, fontSize: 11.5),
                  ),
                ],
              ],
            )
          : Row(
              children: [
                AegisStatusBadge(
                  label: '${eng.username} (${eng.role})',
                  color: AegisColors.ok,
                  icon: Icons.admin_panel_settings,
                  compact: true,
                ),
                const SizedBox(width: 10),
                Text(
                  '${eng.buildingId} @ ${eng.host}:${eng.port}',
                  style: const TextStyle(
                    fontWeight: FontWeight.w600,
                    fontSize: 12.5,
                    color: AegisColors.textSecondary,
                    fontFeatures: [FontFeature.tabularFigures()],
                  ),
                ),
                if (eng.lastLog.isNotEmpty) ...[
                  const SizedBox(width: 12),
                  const Text('·', style: TextStyle(color: AegisColors.muted)),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Text(
                      eng.lastLog,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(color: AegisColors.muted, fontSize: 12),
                    ),
                  ),
                ] else
                  const Spacer(),
                const SizedBox(width: 12),
                OutlinedButton.icon(
                  style: OutlinedButton.styleFrom(
                    visualDensity: VisualDensity.compact,
                    padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                  ),
                  onPressed: eng.refreshLiveStatus,
                  icon: const Icon(Icons.refresh, size: 15),
                  label: const Text('Làm mới'),
                ),
                const SizedBox(width: 8),
                TextButton.icon(
                  style: TextButton.styleFrom(
                    visualDensity: VisualDensity.compact,
                    foregroundColor: AegisColors.critical,
                    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
                  ),
                  onPressed: eng.logout,
                  icon: const Icon(Icons.logout, size: 15),
                  label: const Text('Đăng xuất'),
                ),
              ],
            ),
    );
  }

  Widget _buildLoginView(OperatorEngine eng, bool isCompact) {
    return Center(
      child: SingleChildScrollView(
        padding: EdgeInsets.all(isCompact ? 14 : 24),
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 460),
          child: Card(
            child: Padding(
              padding: EdgeInsets.all(isCompact ? 18 : 24),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                mainAxisSize: MainAxisSize.min,
                children: [
                  Row(
                    children: [
                      ClipRRect(
                        borderRadius: BorderRadius.circular(12),
                        child: Image.asset(
                          'assets/icons/app_logo_mark.png',
                          width: 46,
                          height: 46,
                          filterQuality: FilterQuality.medium,
                          errorBuilder: (_, _, _) => Container(
                            padding: const EdgeInsets.all(10),
                            decoration: BoxDecoration(
                              color: AegisColors.info.withValues(alpha: 0.14),
                              borderRadius: BorderRadius.circular(12),
                              border: Border.all(color: AegisColors.info.withValues(alpha: 0.35)),
                            ),
                            child: const Icon(Icons.admin_panel_settings, color: AegisColors.info, size: 26),
                          ),
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              'Đăng nhập Command Console',
                              style: TextStyle(
                                fontSize: isCompact ? 17 : 19,
                                fontWeight: FontWeight.w800,
                              ),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              '${widget.activeServer.name} (${widget.activeServer.host}:${widget.activeServer.port})',
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: const TextStyle(color: AegisColors.muted, fontSize: 12),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 18),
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
                    obscureText: _obscurePass,
                    onSubmitted: (_) => _login(),
                    decoration: InputDecoration(
                      labelText: 'Mật khẩu',
                      prefixIcon: const Icon(Icons.lock_outline),
                      suffixIcon: IconButton(
                        icon: Icon(_obscurePass ? Icons.visibility : Icons.visibility_off),
                        onPressed: () => setState(() => _obscurePass = !_obscurePass),
                      ),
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
                        label: const Text('Demo: floor7 (RBAC)'),
                        onPressed: () {
                          _userCtrl.text = 'floor7';
                          _passCtrl.text = 'floor7-demo-secret';
                        },
                      ),
                    ],
                  ),
                  const SizedBox(height: 18),
                  if (isCompact) ...[
                    FilledButton.icon(
                      style: FilledButton.styleFrom(padding: const EdgeInsets.symmetric(vertical: 14)),
                      onPressed: eng.connecting ? null : _login,
                      icon: eng.connecting
                          ? const SizedBox(
                              width: 15, height: 15, child: CircularProgressIndicator(strokeWidth: 2))
                          : const Icon(Icons.login),
                      label: Text(eng.connecting ? 'Đang kết nối TLS...' : 'Đăng nhập qua TLS :9443'),
                    ),
                    const SizedBox(height: 8),
                    OutlinedButton.icon(
                      onPressed: widget.onOpenServerSwitcher,
                      icon: const Icon(Icons.router, size: 17),
                      label: const Text('Đổi IP Server'),
                    ),
                  ] else
                    Row(
                      children: [
                        Expanded(
                          flex: 3,
                          child: FilledButton.icon(
                            style: FilledButton.styleFrom(padding: const EdgeInsets.symmetric(vertical: 14)),
                            onPressed: eng.connecting ? null : _login,
                            icon: eng.connecting
                                ? const SizedBox(
                                    width: 15, height: 15, child: CircularProgressIndicator(strokeWidth: 2))
                                : const Icon(Icons.login),
                            label: Text(eng.connecting ? 'Đang kết nối TLS...' : 'Đăng nhập qua TLS :9443'),
                          ),
                        ),
                        const SizedBox(width: 10),
                        Expanded(
                          flex: 2,
                          child: OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(padding: const EdgeInsets.symmetric(vertical: 14)),
                            onPressed: widget.onOpenServerSwitcher,
                            icon: const Icon(Icons.router, size: 17),
                            label: const Text('Đổi IP Server'),
                          ),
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

  Widget _buildCommandTab(OperatorEngine eng, double width) {
    final isSplit = width >= 1040;
    final pad = width < 640 ? 12.0 : 18.0;

    final composerCard = _buildAlertComposerCard(eng, width < 640);
    final sensorCard = _buildSensorPolicyCard(eng, width < 640);
    final activeRollCallCard = _buildActiveAlertsAndRollCallCard(eng, width < 640);

    if (isSplit) {
      return Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 1460),
          child: SingleChildScrollView(
            padding: EdgeInsets.all(pad),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(
                  flex: 11,
                  child: Column(
                    children: [
                      composerCard,
                      const SizedBox(height: 14),
                      sensorCard,
                    ],
                  ),
                ),
                const SizedBox(width: 16),
                Expanded(
                  flex: 9,
                  child: activeRollCallCard,
                ),
              ],
            ),
          ),
        ),
      );
    }

    return SingleChildScrollView(
      padding: EdgeInsets.all(pad),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          composerCard,
          const SizedBox(height: 12),
          activeRollCallCard,
          const SizedBox(height: 12),
          sensorCard,
        ],
      ),
    );
  }

  Widget _buildAlertComposerCard(OperatorEngine eng, bool isMobile) {
    final floorZones = eng.zones.where((z) => z.floorNumber == _targetFloor).toList();
    if (_targetZone.isNotEmpty && !floorZones.any((z) => z.zoneCode == _targetZone)) {
      _targetZone = '';
    }
    final prioColor = _priorityColor(_priority);

    return Card(
      child: Padding(
        padding: EdgeInsets.all(isMobile ? 14 : 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(Icons.campaign_rounded, color: prioColor, size: 20),
                const SizedBox(width: 8),
                const Expanded(
                  child: Text(
                    'Phát cảnh báo khẩn cấp / Mẫu SOP',
                    style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15),
                  ),
                ),
                AegisStatusBadge(label: _priority, color: prioColor, compact: true),
              ],
            ),
            const SizedBox(height: 14),
            if (eng.templates.isNotEmpty) ...[
              DropdownButtonFormField<SopTemplate>(
                isExpanded: true,
                initialValue: _selectedTpl,
                decoration: const InputDecoration(
                  isDense: true,
                  labelText: 'Chọn nhanh 9 mẫu kịch bản SOP (VI/EN)',
                ),
                items: eng.templates
                    .map((t) => DropdownMenuItem(
                          value: t,
                          child: Text(
                            '[${t.priority}] ${t.code} — ${t.titleVi}',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ))
                    .toList(),
                onChanged: (t) {
                  if (t != null) _applyTemplate(t);
                },
              ),
              const SizedBox(height: 12),
            ],

            // Visual Priority Selector Chips (instant color-coded clarity)
            const Text('Mức ưu tiên phát:', style: TextStyle(color: AegisColors.muted, fontSize: 12, fontWeight: FontWeight.w600)),
            const SizedBox(height: 6),
            Wrap(
              spacing: 8,
              runSpacing: 6,
              children: ['CRITICAL', 'EMERGENCY', 'WARNING', 'INFO'].map((p) {
                final selected = _priority == p;
                final c = _priorityColor(p);
                return ChoiceChip(
                  label: Text(
                    p,
                    style: TextStyle(
                      color: selected ? Colors.white : c,
                      fontWeight: FontWeight.w800,
                      fontSize: 12,
                    ),
                  ),
                  selected: selected,
                  selectedColor: c,
                  side: BorderSide(color: c.withValues(alpha: selected ? 1 : 0.45)),
                  backgroundColor: c.withValues(alpha: 0.08),
                  showCheckmark: false,
                  onSelected: (_) => setState(() => _priority = p),
                );
              }).toList(),
            ),
            const SizedBox(height: 16),

            // Responsive Scope Pickers (Floor + Zone)
            LayoutBuilder(
              builder: (ctx, c) {
                final stack = c.maxWidth < 420;
                final floorDropdown = DropdownButtonFormField<int>(
                  isExpanded: true,
                  initialValue: _targetFloor,
                  decoration: const InputDecoration(isDense: true, labelText: 'Phạm vi Tầng'),
                  items: [
                    const DropdownMenuItem(value: 0, child: Text('Toàn tòa nhà', overflow: TextOverflow.ellipsis)),
                    for (var i = 1; i <= 10; i++)
                      DropdownMenuItem(value: i, child: Text('Tầng $i', overflow: TextOverflow.ellipsis)),
                  ],
                  onChanged: (v) => setState(() {
                    _targetFloor = v ?? 0;
                    _targetZone = '';
                  }),
                );
                final zoneDropdown = DropdownButtonFormField<String>(
                  isExpanded: true,
                  initialValue: _targetZone,
                  decoration: const InputDecoration(isDense: true, labelText: 'Phạm vi Phòng / Zone'),
                  items: [
                    const DropdownMenuItem(value: '', child: Text('— Toàn tầng —', overflow: TextOverflow.ellipsis)),
                    ...floorZones.map(
                      (z) => DropdownMenuItem(
                        value: z.zoneCode,
                        child: Text(z.display, overflow: TextOverflow.ellipsis),
                      ),
                    ),
                  ],
                  onChanged: (v) => setState(() => _targetZone = v ?? ''),
                );

                if (_targetFloor == 0) return floorDropdown;
                if (stack) {
                  return Column(
                    children: [
                      floorDropdown,
                      const SizedBox(height: 10),
                      zoneDropdown,
                    ],
                  );
                }
                return Row(
                  children: [
                    Expanded(flex: 2, child: floorDropdown),
                    const SizedBox(width: 10),
                    Expanded(flex: 3, child: zoneDropdown),
                  ],
                );
              },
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
                  style: FilledButton.styleFrom(
                    backgroundColor: prioColor,
                    foregroundColor: Colors.white,
                  ),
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
                  icon: const Icon(Icons.send, size: 17),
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
                    icon: const Icon(Icons.edit_note, size: 18),
                    label: const Text('Cập nhật Rev+1'),
                  ),
                FilledButton.tonalIcon(
                  style: FilledButton.styleFrom(
                    backgroundColor: AegisColors.ok.withValues(alpha: 0.16),
                    foregroundColor: AegisColors.ok,
                    side: BorderSide(color: AegisColors.ok.withValues(alpha: 0.45)),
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
                  icon: const Icon(Icons.verified_user, size: 17),
                  label: const Text('Báo an toàn (All-Clear)'),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildActiveAlertsAndRollCallCard(OperatorEngine eng, bool isMobile) {
    return Card(
      child: Padding(
        padding: EdgeInsets.all(isMobile ? 14 : 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Icon(Icons.fact_check_outlined, color: AegisColors.info, size: 20),
                const SizedBox(width: 8),
                const Expanded(
                  child: Text(
                    'Cảnh báo hiệu lực & Safety Roll-Call',
                    style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15),
                  ),
                ),
                AegisStatusBadge(
                  label: '${eng.activeAlerts.length} đang chạy',
                  color: eng.activeAlerts.isEmpty ? AegisColors.ok : AegisColors.critical,
                  compact: true,
                ),
              ],
            ),
            const SizedBox(height: 12),
            if (eng.activeAlerts.isEmpty)
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(18),
                decoration: BoxDecoration(
                  color: AegisColors.bg,
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: AegisColors.border),
                ),
                child: const Column(
                  children: [
                    Icon(Icons.verified_user_outlined, color: AegisColors.ok, size: 30),
                    SizedBox(height: 8),
                    Text(
                      'Không có cảnh báo đang hiệu lực',
                      style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5),
                    ),
                    SizedBox(height: 3),
                    Text(
                      'Sau khi bấm Phát cảnh báo, tiến độ nhận máy & điểm danh ACK_USER sẽ hiển thị trực tiếp tại đây.',
                      textAlign: TextAlign.center,
                      style: TextStyle(color: AegisColors.muted, fontSize: 12, height: 1.4),
                    ),
                  ],
                ),
              )
            else
              ...eng.activeAlerts.map((a) {
                final selected = eng.selectedAlertId == a.alertId;
                final sevColor = _priorityColor(a.severity);
                return Container(
                  margin: const EdgeInsets.only(bottom: 8),
                  padding: const EdgeInsets.all(12),
                  decoration: BoxDecoration(
                    color: selected ? AegisColors.surfaceHigh : AegisColors.bg,
                    borderRadius: BorderRadius.circular(12),
                    border: Border.all(
                      color: selected ? sevColor : AegisColors.border,
                      width: selected ? 1.4 : 1,
                    ),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Icon(Icons.campaign, color: sevColor, size: 19),
                          const SizedBox(width: 8),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  '[${a.severity.toUpperCase()}] ${a.message}',
                                  style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5),
                                ),
                                const SizedBox(height: 3),
                                Text(
                                  '${a.floor == 0 ? 'Toàn tòa nhà' : 'Tầng ${a.floor}${a.zone.isNotEmpty ? ' · ${a.zone}' : ''}'}'
                                  ' · ACK_USER: ${a.userAcknowledged}/${a.targeted} · ${_fmtTime(a.ts)}',
                                  style: const TextStyle(color: AegisColors.muted, fontSize: 12),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      Row(
                        mainAxisAlignment: MainAxisAlignment.end,
                        children: [
                          OutlinedButton(
                            style: OutlinedButton.styleFrom(
                              visualDensity: VisualDensity.compact,
                              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                            ),
                            onPressed: () => eng.fetchRollCall(a.alertId),
                            child: const Text('Roll-Call'),
                          ),
                          const SizedBox(width: 6),
                          TextButton(
                            style: TextButton.styleFrom(
                              visualDensity: VisualDensity.compact,
                              foregroundColor: AegisColors.critical,
                            ),
                            onPressed: () => eng.cancelAlert(a.alertId),
                            child: const Text('Hủy'),
                          ),
                        ],
                      ),
                    ],
                  ),
                );
              }),
            if (eng.rollCall != null) ...[
              const Divider(height: 24),
              RollCallPanel(
                rollCall: eng.rollCall!,
                onExportHtml: () => _exportPostIncidentReport(eng, eng.rollCall!, asCsv: false),
                onExportCsv: () => _exportPostIncidentReport(eng, eng.rollCall!, asCsv: true),
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _buildSensorPolicyCard(OperatorEngine eng, bool isMobile) {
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
    final modeColor = _sensorMode == 'INSTANT'
        ? AegisColors.critical
        : (_sensorMode == 'COUNTDOWN' ? AegisColors.warning : AegisColors.info);

    return Card(
      child: Padding(
        padding: EdgeInsets.all(isMobile ? 14 : 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Icon(Icons.sensors, color: AegisColors.emergency, size: 20),
                const SizedBox(width: 8),
                const Expanded(
                  child: Text(
                    'Chính sách tự động cảm biến lửa (KY-026) & khí gas (MQ-2)',
                    style: TextStyle(fontWeight: FontWeight.w800, fontSize: 14.5),
                  ),
                ),
                const SizedBox(width: 8),
                AegisStatusBadge(
                  label: pol.mode == 'COUNTDOWN' ? 'Đếm ngược ${pol.countdownSec}s' : pol.mode,
                  color: modeColor,
                  compact: true,
                ),
              ],
            ),
            const SizedBox(height: 6),
            const Text(
              'Positive Alarm Sequence: Đếm ngược cho phép trực ban hủy báo giả kịp thời nhưng vẫn tự động phát cảnh báo nếu không có người trực.',
              style: TextStyle(fontSize: 12, color: AegisColors.muted, height: 1.4),
            ),
            const SizedBox(height: 12),
            LayoutBuilder(
              builder: (ctx, c) {
                final twoCol = c.maxWidth >= 500;
                final modeField = DropdownButtonFormField<String>(
                  isExpanded: true,
                  initialValue: _sensorMode,
                  decoration: const InputDecoration(isDense: true, labelText: 'Chế độ cảm biến'),
                  items: const [
                    DropdownMenuItem(value: 'COUNTDOWN', child: Text('Đếm ngược tự phát (Positive Alarm)', overflow: TextOverflow.ellipsis)),
                    DropdownMenuItem(value: 'INSTANT', child: Text('Tự phát ngay lập tức (0 giây)', overflow: TextOverflow.ellipsis)),
                    DropdownMenuItem(value: 'MANUAL', child: Text('Thủ công (HITL — Chờ duyệt tay)', overflow: TextOverflow.ellipsis)),
                  ],
                  onChanged: eng.canEditSensorPolicy
                      ? (v) => setState(() => _sensorMode = v ?? 'COUNTDOWN')
                      : null,
                );
                final cdField = DropdownButtonFormField<int>(
                  isExpanded: true,
                  initialValue: cdValue,
                  decoration: const InputDecoration(isDense: true, labelText: 'Đếm ngược'),
                  items: countdownChoices
                      .map((s) => DropdownMenuItem(value: s, child: Text('$s giây')))
                      .toList(),
                  onChanged: eng.canEditSensorPolicy && _sensorMode == 'COUNTDOWN'
                      ? (v) => setState(() => _sensorCountdownSec = v ?? 10)
                      : null,
                );
                final fireField = DropdownButtonFormField<String>(
                  isExpanded: true,
                  initialValue: _sensorFireScope,
                  decoration: const InputDecoration(isDense: true, labelText: 'Phạm vi Lửa (KY-026)'),
                  items: const [
                    DropdownMenuItem(value: 'BUILDING', child: Text('Toàn tòa nhà', overflow: TextOverflow.ellipsis)),
                    DropdownMenuItem(value: 'FLOOR', child: Text('Tầng cảm biến', overflow: TextOverflow.ellipsis)),
                  ],
                  onChanged: eng.canEditSensorPolicy
                      ? (v) => setState(() => _sensorFireScope = v ?? 'BUILDING')
                      : null,
                );
                final gasField = DropdownButtonFormField<String>(
                  isExpanded: true,
                  initialValue: _sensorGasScope,
                  decoration: const InputDecoration(isDense: true, labelText: 'Phạm vi Gas (MQ-2)'),
                  items: const [
                    DropdownMenuItem(value: 'FLOOR', child: Text('Tầng cảm biến', overflow: TextOverflow.ellipsis)),
                    DropdownMenuItem(value: 'BUILDING', child: Text('Toàn tòa nhà', overflow: TextOverflow.ellipsis)),
                  ],
                  onChanged: eng.canEditSensorPolicy
                      ? (v) => setState(() => _sensorGasScope = v ?? 'FLOOR')
                      : null,
                );

                return Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    if (twoCol) ...[
                      Row(
                        children: [
                          Expanded(flex: 3, child: modeField),
                          const SizedBox(width: 10),
                          Expanded(flex: 2, child: cdField),
                        ],
                      ),
                      const SizedBox(height: 10),
                      Row(
                        children: [
                          Expanded(child: fireField),
                          const SizedBox(width: 10),
                          Expanded(child: gasField),
                        ],
                      ),
                    ] else ...[
                      modeField,
                      const SizedBox(height: 10),
                      cdField,
                      const SizedBox(height: 10),
                      fireField,
                      const SizedBox(height: 10),
                      gasField,
                    ],
                    const SizedBox(height: 12),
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
                );
              },
            ),
          ],
        ),
      ),
    );
  }

  // ---- Tab 2: SOS Reports & Facility Reports Inbox -------------------------

  Widget _buildReportsTab(OperatorEngine eng, double width) {
    final isSplit = width >= 1000;
    final pad = width < 640 ? 12.0 : 18.0;

    final sosColumn = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            const Icon(Icons.sos, color: AegisColors.critical),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                'Báo khẩn sinh mạng (SOS — ${eng.sosReports.length})',
                style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w800, color: AegisColors.critical),
              ),
            ),
          ],
        ),
        const SizedBox(height: 10),
        if (eng.sosReports.isEmpty)
          const Card(
            child: Padding(
              padding: EdgeInsets.all(16),
              child: SizedBox(
                width: double.infinity,
                child: Text('Không có tín hiệu SOS khẩn cấp trong 30 phút qua.',
                    style: TextStyle(color: AegisColors.muted, fontSize: 13)),
              ),
            ),
          )
        else
          ...eng.sosReports.map((r) => _buildReportCard(eng, r)),
      ],
    );

    final facilityColumn = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            const Icon(Icons.build_circle_outlined, color: AegisColors.warning),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                'Báo cáo sự cố vận hành (Facility — ${eng.facilityReports.length})',
                style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w800, color: AegisColors.warning),
              ),
            ),
          ],
        ),
        const SizedBox(height: 10),
        if (eng.facilityReports.isEmpty)
          const Card(
            child: Padding(
              padding: EdgeInsets.all(16),
              child: SizedBox(
                width: double.infinity,
                child: Text('Chưa có báo cáo sự cố vận hành nào từ nhân viên.',
                    style: TextStyle(color: AegisColors.muted, fontSize: 13)),
              ),
            ),
          )
        else
          ...eng.facilityReports.map((r) => _buildReportCard(eng, r)),
      ],
    );

    if (isSplit) {
      return Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 1460),
          child: SingleChildScrollView(
            padding: EdgeInsets.all(pad),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(child: sosColumn),
                const SizedBox(width: 16),
                Expanded(child: facilityColumn),
              ],
            ),
          ),
        ),
      );
    }

    return SingleChildScrollView(
      padding: EdgeInsets.all(pad),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          sosColumn,
          const SizedBox(height: 18),
          facilityColumn,
        ],
      ),
    );
  }

  Widget _buildReportCard(OperatorEngine eng, FieldReport r) {
    final accent = r.isSos ? AegisColors.critical : AegisColors.forReportStatus(r.status);
    return Card(
      margin: const EdgeInsets.only(bottom: 10),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: BorderSide(color: accent.withValues(alpha: 0.65)),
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
                AegisStatusBadge(
                  label: '${r.reportType} · ${r.category} · ${r.status.labelVi}',
                  color: accent,
                  compact: true,
                ),
                Text(
                  '${r.deviceCode} (Tầng ${r.floorNumber} · ${r.zoneCode}) · ${_fmtTime(r.at)}',
                  style: const TextStyle(color: AegisColors.muted, fontSize: 11.5),
                ),
              ],
            ),
            const SizedBox(height: 8),
            Text(
              'Khu vực: Tầng ${r.affectedFloor} · ${r.affectedZone}'
              '${r.affectedZoneLabel.isNotEmpty && r.affectedZoneLabel != r.affectedZone ? ' (${r.affectedZoneLabel})' : ''}'
              '${r.affectedAsset.isNotEmpty ? ' · ${r.affectedAsset}' : ''}',
              style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5),
            ),
            if (r.note.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(r.note, style: const TextStyle(color: AegisColors.textSecondary, fontSize: 13, height: 1.4)),
            ],
            if (r.operatorNote != null && r.operatorNote!.isNotEmpty) ...[
              const SizedBox(height: 8),
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(9),
                decoration: BoxDecoration(
                  color: AegisColors.ok.withValues(alpha: 0.12),
                  borderRadius: BorderRadius.circular(8),
                  border: Border.all(color: AegisColors.ok.withValues(alpha: 0.4)),
                ),
                child: Text(
                  'Ghi chú xử lý (${r.updatedBy ?? 'Operator'}): ${r.operatorNote}',
                  style: const TextStyle(color: AegisColors.ok, fontSize: 12.5, fontWeight: FontWeight.w600),
                ),
              ),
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
                  style: FilledButton.styleFrom(backgroundColor: AegisColors.ok, foregroundColor: Colors.black),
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

  Widget _buildAdminTab(OperatorEngine eng, double width) {
    if (!eng.isAdmin) {
      return const Center(
        child: Padding(
          padding: EdgeInsets.all(24),
          child: Text(
            'Tab Quản trị yêu cầu vai trò SYSTEM_ADMIN (tài khoản hiện tại không có quyền).',
            textAlign: TextAlign.center,
            style: TextStyle(color: AegisColors.muted),
          ),
        ),
      );
    }
    final ov = eng.overview;
    final isSplit = width >= 1040;
    final pad = width < 640 ? 12.0 : 18.0;

    final kpiItems = [
      ('Thiết bị online', '${ov['devicesOnline'] ?? 0} / ${ov['devicesTotal'] ?? 0}', AegisColors.ok),
      ('Cảnh báo đang chạy', '${ov['activeAlerts'] ?? 0}', AegisColors.critical),
      ('Người dùng', '${ov['users'] ?? 0}', AegisColors.info),
      ('Scoped Grants', '${ov['grants'] ?? 0}', AegisColors.warning),
      ('Bản ghi Audit', '${ov['audit'] ?? 0}', AegisColors.textSecondary),
    ];

    final devicesCard = Card(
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
                  'Thiết bị (${eng.devices.length} / ${eng.devicesTotal}${eng.devicesTruncated ? ' · <=50KiB' : ''})',
                  style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 14.5),
                ),
                FilledButton.icon(
                  style: FilledButton.styleFrom(visualDensity: VisualDensity.compact),
                  onPressed: () => _openEnrollDeviceDialog(eng),
                  icon: const Icon(Icons.qr_code, size: 16),
                  label: const Text('Cấp phát thiết bị + QR'),
                ),
              ],
            ),
            const SizedBox(height: 10),
            LayoutBuilder(
              builder: (_, c) {
                final narrow = c.maxWidth < 400;
                final searchField = TextField(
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
                );
                final floorField = DropdownButtonFormField<int>(
                  isExpanded: true,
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
                );
                if (narrow) {
                  return Column(children: [searchField, const SizedBox(height: 8), floorField]);
                }
                return Row(
                  children: [
                    Expanded(flex: 3, child: searchField),
                    const SizedBox(width: 8),
                    Expanded(flex: 2, child: floorField),
                  ],
                );
              },
            ),
            const SizedBox(height: 8),
            ...eng.devices.take(25).map((d) {
              final enabled = d['enabled'] == true;
              final online = d['online'] == true;
              return ListTile(
                dense: true,
                contentPadding: const EdgeInsets.symmetric(horizontal: 6),
                leading: Icon(
                  Icons.circle,
                  size: 11,
                  color: online ? AegisColors.ok : AegisColors.muted,
                ),
                title: Text(
                  '${d['deviceCode']} · Tầng ${d['floorNumber']} · ${d['zoneCode']}',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13),
                ),
                subtitle: Text(
                  '${d['zoneLabel'] ?? ''} · ${online ? 'ONLINE' : 'offline'}',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontSize: 11.5),
                ),
                trailing: Switch(
                  value: enabled,
                  onChanged: (v) => eng.toggleDevice(d['deviceId'].toString(), v),
                ),
              );
            }),
          ],
        ),
      ),
    );

    final usersGrantsCard = Card(
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Wrap(
              spacing: 10,
              runSpacing: 8,
              crossAxisAlignment: WrapCrossAlignment.center,
              alignment: WrapAlignment.spaceBetween,
              children: [
                const Text(
                  'Người dùng & Phân quyền (Scoped Grants)',
                  style: TextStyle(fontWeight: FontWeight.w800, fontSize: 14.5),
                ),
                FilledButton.tonalIcon(
                  style: FilledButton.styleFrom(visualDensity: VisualDensity.compact),
                  onPressed: () => _openApproveGrantDialog(eng),
                  icon: const Icon(Icons.add_moderator, size: 16),
                  label: const Text('Cấp quyền phát'),
                ),
              ],
            ),
            const SizedBox(height: 6),
            ...eng.users.map((u) => ListTile(
                  dense: true,
                  contentPadding: const EdgeInsets.symmetric(horizontal: 6),
                  title: Text('${u['username']} (${u['role']})', style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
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
                  contentPadding: const EdgeInsets.symmetric(horizontal: 6),
                  title: Text(
                    '${g['username']} · ${g['scope']} · '
                    '${g['floorNumber'] != null ? 'Tầng ${g['floorNumber']}' : 'Toàn tòa nhà'}',
                    style: const TextStyle(fontSize: 13),
                  ),
                  trailing: TextButton(
                    onPressed: () => eng.revokeGrant(g['grantId'].toString()),
                    child: const Text('Thu hồi', style: TextStyle(color: AegisColors.critical)),
                  ),
                )),
          ],
        ),
      ),
    );

    final auditCard = Card(
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            LayoutBuilder(
              builder: (_, c) {
                final narrow = c.maxWidth < 420;
                final filterDropdown = SizedBox(
                  width: narrow ? double.infinity : 210,
                  child: DropdownButtonFormField<String>(
                    isExpanded: true,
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
                    ].map((a) => DropdownMenuItem(value: a, child: Text(a, overflow: TextOverflow.ellipsis))).toList(),
                    onChanged: (v) {
                      setState(() => _auditActionFilter = v ?? 'ALL');
                      eng.refreshAdminAudit(action: _auditActionFilter);
                    },
                  ),
                );
                if (narrow) {
                  return Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text('Nhật ký kiểm toán (Audit Trail SHA-256)',
                          style: TextStyle(fontWeight: FontWeight.w800, fontSize: 14.5)),
                      const SizedBox(height: 8),
                      filterDropdown,
                    ],
                  );
                }
                return Row(
                  children: [
                    const Expanded(
                      child: Text('Nhật ký kiểm toán (Audit Trail SHA-256)',
                          style: TextStyle(fontWeight: FontWeight.w800, fontSize: 14.5)),
                    ),
                    filterDropdown,
                  ],
                );
              },
            ),
            const SizedBox(height: 10),
            Container(
              width: double.infinity,
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: const Color(0xFF060B14),
                borderRadius: BorderRadius.circular(10),
                border: Border.all(color: AegisColors.border),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: eng.audit
                    .take(30)
                    .map((a) => Padding(
                          padding: const EdgeInsets.symmetric(vertical: 3),
                          child: Text(
                            '${_fmtTime(a['occurredAt']?.toString())} · [${a['outcome']}] ${a['action']} · '
                            'scope=${a['scope'] ?? '—'} · actor=${a['actor'] ?? a['actorId'] ?? '—'}',
                            style: const TextStyle(
                              fontSize: 11.5,
                              fontFamily: 'monospace',
                              color: AegisColors.textSecondary,
                            ),
                          ),
                        ))
                    .toList(),
              ),
            ),
          ],
        ),
      ),
    );

    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 1460),
        child: SingleChildScrollView(
          padding: EdgeInsets.all(pad),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              LayoutBuilder(
                builder: (_, c) {
                  final cols = c.maxWidth >= 900 ? 5 : (c.maxWidth >= 520 ? 3 : 2);
                  const gap = 10.0;
                  final itemW = (c.maxWidth - gap * (cols - 1)) / cols;
                  return Wrap(
                    spacing: gap,
                    runSpacing: gap,
                    children: kpiItems
                        .map((k) => SizedBox(
                              width: itemW,
                              child: _KpiCard(k.$1, k.$2, k.$3),
                            ))
                        .toList(),
                  );
                },
              ),
              const SizedBox(height: 16),
              if (isSplit)
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(flex: 10, child: devicesCard),
                    const SizedBox(width: 16),
                    Expanded(
                      flex: 11,
                      child: Column(
                        children: [
                          usersGrantsCard,
                          const SizedBox(height: 14),
                          auditCard,
                        ],
                      ),
                    ),
                  ],
                )
              else ...[
                devicesCard,
                const SizedBox(height: 12),
                usersGrantsCard,
                const SizedBox(height: 12),
                auditCard,
              ],
            ],
          ),
        ),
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
          title: const Text('Cấp phát Thiết bị mới (ADMIN_DEVICE_ENROLL)'),
          content: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 400),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                TextField(
                  controller: codeCtrl,
                  decoration: const InputDecoration(labelText: 'Mã thiết bị mới (Device Code)'),
                ),
                const SizedBox(height: 10),
                DropdownButtonFormField<int>(
                  isExpanded: true,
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
          title: const Text('Cấp Scoped Grant (ADMIN_GRANT_APPROVE)'),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(controller: userCtrl, decoration: const InputDecoration(labelText: 'Username')),
              const SizedBox(height: 10),
              DropdownButtonFormField<int>(
                isExpanded: true,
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

/// Reusable Safety Roll-Call summary + visual ACK progress bar + Post-Incident HTML/PDF & CSV export.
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
    final ackRatio = rc.targeted > 0 ? (rc.userAcked / rc.targeted).clamp(0.0, 1.0) : 0.0;
    final pct = (ackRatio * 100).round();

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        // Visual ACK progress header
        Row(
          children: [
            Expanded(
              child: Text(
                'Alert ${rc.alertId.substring(0, rc.alertId.length.clamp(0, 8))} · Rev ${rc.revision}',
                style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13.5),
              ),
            ),
            Text(
              'ACK_USER: ${rc.userAcked}/${rc.targeted} ($pct%)',
              style: const TextStyle(
                color: AegisColors.ok,
                fontWeight: FontWeight.w800,
                fontSize: 12.5,
                fontFeatures: [FontFeature.tabularFigures()],
              ),
            ),
          ],
        ),
        const SizedBox(height: 6),
        ClipRRect(
          borderRadius: BorderRadius.circular(999),
          child: LinearProgressIndicator(
            value: ackRatio,
            minHeight: 7,
            backgroundColor: AegisColors.bg,
            color: AegisColors.ok,
          ),
        ),
        const SizedBox(height: 10),
        Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            AegisStatusBadge(label: 'Đích: ${rc.targeted}', color: AegisColors.textSecondary, compact: true),
            AegisStatusBadge(label: 'Máy nhận (ACK_RECEIVED): ${rc.received}', color: AegisColors.info, compact: true),
            AegisStatusBadge(label: 'Người đọc (ACK_USER): ${rc.userAcked}/${rc.targeted}', color: AegisColors.ok, compact: true),
            if (rc.failed > 0)
              AegisStatusBadge(label: 'Thất bại (FAILED): ${rc.failed}', color: AegisColors.critical, compact: true),
          ],
        ),
        const SizedBox(height: 12),
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            FilledButton.tonalIcon(
              style: FilledButton.styleFrom(
                backgroundColor: AegisColors.info.withValues(alpha: 0.16),
                foregroundColor: AegisColors.info,
              ),
              onPressed: onExportHtml,
              icon: const Icon(Icons.picture_as_pdf_outlined, size: 17),
              label: const Text('Xuất Biên bản HTML/PDF'),
            ),
            OutlinedButton.icon(
              onPressed: onExportCsv,
              icon: const Icon(Icons.table_view_outlined, size: 17),
              label: const Text('Xuất CSV'),
            ),
          ],
        ),
        const SizedBox(height: 10),
        if (rc.unconfirmed.isEmpty)
          const Text(
            '✓ Toàn bộ thiết bị mục tiêu đã xác nhận ACK_USER!',
            style: TextStyle(color: AegisColors.ok, fontWeight: FontWeight.w700, fontSize: 13),
          )
        else ...[
          Text(
            'Chưa xác nhận ACK_USER (${rc.unconfirmed.length}):',
            style: const TextStyle(color: AegisColors.warning, fontWeight: FontWeight.w700, fontSize: 12.5),
          ),
          const SizedBox(height: 6),
          Container(
            width: double.infinity,
            constraints: const BoxConstraints(maxHeight: 240),
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: AegisColors.bg,
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: AegisColors.border),
            ),
            child: ListView.builder(
              shrinkWrap: true,
              itemCount: rc.unconfirmed.length.clamp(0, 20),
              itemBuilder: (_, idx) {
                final u = rc.unconfirmed[idx];
                return Padding(
                  padding: const EdgeInsets.symmetric(vertical: 2.5),
                  child: Text(
                    '• ${u['deviceCode']} — Tầng ${u['floorNumber']} · ${u['zoneCode']} (${u['zoneLabel'] ?? ''}) '
                    '[${u['state']} · attempts=${u['attempts']}]',
                    style: const TextStyle(fontSize: 12, color: AegisColors.textSecondary),
                  ),
                );
              },
            ),
          ),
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
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: AegisColors.surface,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AegisColors.border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            label,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: const TextStyle(color: AegisColors.muted, fontSize: 12, fontWeight: FontWeight.w600),
          ),
          const SizedBox(height: 6),
          Text(
            value,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              fontSize: 22,
              fontWeight: FontWeight.w900,
              color: color,
              fontFeatures: const [FontFeature.tabularFigures()],
            ),
          ),
        ],
      ),
    );
  }
}
