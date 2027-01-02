import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:intl/intl.dart';

import '../../core/models/building_topology.dart';
import '../../core/models/field_report.dart';
import '../../core/models/building_directory.dart';
import '../../core/models/offsite_models.dart';
import '../../core/models/server_profile.dart';
import '../../core/services/operator_engine.dart';
import '../../core/services/post_incident_exporter.dart';
import '../theme/aegis_theme.dart';
import '../widgets/admin_noc_dashboard.dart';
import '../widgets/admin_ops_dialogs.dart';
import '../widgets/audit_log_tab.dart';
import '../widgets/offsite_config_card.dart';
import '../widgets/qr_dialog.dart';

/// Prominent sensor badge chip for hardware-originated SOS reports (KY-026 Flame & MQ-2 Gas).
class SosSensorBadge extends StatelessWidget {
  const SosSensorBadge({super.key, required this.report});

  final FieldReport report;

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final label = report.sensorBadgeLabel;
    if (label == null) return const SizedBox.shrink();
    final color = report.isSensorFire ? AegisColors.critical : AegisColors.emergency;
    final fg = p.semanticText(color);
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
      decoration: BoxDecoration(
        color: color.withValues(alpha: p.isDark ? 0.2 : 0.12),
        borderRadius: BorderRadius.circular(999),
        border: Border.all(color: color, width: 1.3),
      ),
      child: Text(
        label,
        style: TextStyle(
          color: fg,
          fontWeight: FontWeight.w800,
          fontSize: 12,
          letterSpacing: 0.15,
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
    final p = AegisPalette.of(context);
    final isNarrow = MediaQuery.sizeOf(context).width < 720;

    return Column(
      mainAxisSize: MainAxisSize.min,
      children: widget.countdowns.map((item) {
        final color = item.isFire ? AegisColors.critical : AegisColors.emergency;
        final fg = p.semanticText(color);
        final okFg = p.semanticText(AegisColors.ok);
        final rem = item.liveRemainingSeconds();
        final loc = item.zoneLabel.isNotEmpty
            ? 'Tầng ${item.floorNumber} · ${item.zoneLabel}'
            : 'Tầng ${item.floorNumber} · ${item.zoneCode}';
        final scopeLabel =
            item.targetScope == 'BUILDING' ? 'Toàn tòa nhà' : 'Tầng ${item.floorNumber}';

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
                    style: TextStyle(fontWeight: FontWeight.w800, color: fg, fontSize: 13),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    '${item.deviceCode} · $loc${item.note.isNotEmpty ? ' · ${item.note}' : ''}',
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(fontSize: 12, color: p.text),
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
            OutlinedButton.icon(
              style: OutlinedButton.styleFrom(
                foregroundColor: okFg,
                backgroundColor: AegisColors.ok.withValues(alpha: p.isDark ? 0.16 : 0.10),
                side: BorderSide(color: AegisColors.ok.withValues(alpha: 0.5)),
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
            color: color.withValues(alpha: p.isDark ? 0.18 : 0.10),
            border: Border(bottom: BorderSide(color: color, width: 1.6)),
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

/// Clean 4-tab Operator & SYSTEM_ADMIN Command Console over EBSP/2.0 TLS (:9443):
/// 1. Giám sát (NOC Dashboard: KPI, LIVE/DRILL, 2D Heatmap, ESP32 Telemetry, Live Event Timeline)
/// 2. Điều hành (Broadcast Composer + Live Roll-Call + collapsible Sensor Policy)
/// 3. Sự cố (Live SOS & Facility Reports Inbox)
/// 4. Quản trị (KPI strip + Full Users/Devices lifecycle via Modals + collapsible Audit Hash)
class CommandConsoleScreen extends StatefulWidget {
  const CommandConsoleScreen({
    super.key,
    required this.engine,
    required this.activeServer,
    required this.lastUsername,
    required this.onSaveUsername,
    required this.onOpenServerSwitcher,
    this.auditHeadHashProvider,
    this.onOpenWeb3dTwin,
  });

  final OperatorEngine engine;
  final ServerProfile activeServer;
  final String lastUsername;
  final Future<void> Function(String user) onSaveUsername;
  final VoidCallback onOpenServerSwitcher;
  final String? Function()? auditHeadHashProvider;
  final VoidCallback? onOpenWeb3dTwin;

  @override
  State<CommandConsoleScreen> createState() => _CommandConsoleScreenState();
}

class _QuickAlertPreset {
  const _QuickAlertPreset({
    required this.id,
    required this.chipLabel,
    required this.category,
    required this.title,
    required this.instructionTemplate,
  });

  final String id;
  final String chipLabel;
  final String category;
  final String title;
  final String instructionTemplate;

  String resolveInstruction(String scopeLabel) =>
      instructionTemplate.replaceAll('{scope}', scopeLabel);
}

const Map<String, List<_QuickAlertPreset>> _kPriorityQuickPresets = {
  'CRITICAL': [
    _QuickAlertPreset(
      id: 'crit_fire',
      chipLabel: 'Cháy / Khói sơ tán',
      category: 'FIRE_EVAC',
      title: 'Sơ tán khẩn cấp — Phát hiện cháy/khói',
      instructionTemplate:
          'Phát hiện cháy/khói tại {scope}. Di chuyển ngay lập tức theo cầu thang bộ gần nhất, tuyệt đối không sử dụng thang máy.',
    ),
    _QuickAlertPreset(
      id: 'crit_gas',
      chipLabel: 'Rò rỉ khí gas',
      category: 'GAS_LEAK',
      title: 'Báo động khẩn cấp — Rò rỉ khí gas nguy hiểm',
      instructionTemplate:
          'Phát hiện rò rỉ khí gas nồng độ cao tại {scope}. Không bật/tắt công tắc điện hay tạo tia lửa, lập tức sơ tán ra khu vực thông thoáng.',
    ),
    _QuickAlertPreset(
      id: 'crit_lockdown',
      chipLabel: 'Phong tỏa an ninh',
      category: 'SECURITY_LOCKDOWN',
      title: 'Cảnh báo an ninh tối đa — Đóng cửa tại chỗ',
      instructionTemplate:
          'Sự cố an ninh nghiêm trọng tại {scope}. Ở yên trong phòng, khóa chặt cửa, tắt đèn và chờ thông báo an toàn từ lực lượng an ninh.',
    ),
  ],
  'EMERGENCY': [
    _QuickAlertPreset(
      id: 'emerg_med',
      chipLabel: 'Cấp cứu y tế',
      category: 'MEDICAL_EMERGENCY',
      title: 'Hỗ trợ y tế khẩn cấp — Nhường lối hành lang',
      instructionTemplate:
          'Đội cấp cứu y tế đang tiếp cận {scope}. Đề nghị nhân viên giữ thông thoáng hành lang và nhường thang máy ưu tiên.',
    ),
    _QuickAlertPreset(
      id: 'emerg_hazmat',
      chipLabel: 'Tràn hóa chất',
      category: 'HAZMAT_LEAK',
      title: 'Cảnh báo khẩn — Sự cố hóa chất nguy hại',
      instructionTemplate:
          'Phát hiện sự cố hóa chất tại {scope}. Đóng kín cửa thông gió, tránh tiếp xúc và di chuyển sang khu vực an toàn theo hướng dẫn trực ban.',
    ),
    _QuickAlertPreset(
      id: 'emerg_power',
      chipLabel: 'Chập / Cắt điện khẩn',
      category: 'POWER_OUTAGE',
      title: 'Sự cố điện khẩn cấp — Ngắt nguồn khu vực',
      instructionTemplate:
          'Phát hiện quá tải/chập điện tại {scope}. Đề nghị lưu ngay công việc, rút thiết bị công suất lớn và tránh xa khu vực tủ điện.',
    ),
  ],
  'WARNING': [
    _QuickAlertPreset(
      id: 'warn_weather',
      chipLabel: 'Mưa bão / Thời tiết',
      category: 'SEVERE_WEATHER',
      title: 'Cảnh báo thời tiết xấu — Đóng kín cửa sổ',
      instructionTemplate:
          'Dự báo mưa lớn kèm gió giật mạnh. Nhân viên tại {scope} kiểm tra đóng kín cửa sổ, hạn chế di chuyển ra khu vực ban công và sân thượng.',
    ),
    _QuickAlertPreset(
      id: 'warn_water',
      chipLabel: 'Rò rỉ / Mất nước',
      category: 'WATER_LEAK',
      title: 'Cảnh báo sự cố hệ thống cấp nước',
      instructionTemplate:
          'Đang xử lý rò rỉ đường ống nước tại {scope}. Tạm ngưng cấp nước cục bộ khoảng 30 phút, lưu ý sàn trơn trượt khi di chuyển.',
    ),
    _QuickAlertPreset(
      id: 'warn_net',
      chipLabel: 'Gián đoạn mạng LAN',
      category: 'NET_OUTAGE',
      title: 'Cảnh báo gián đoạn mạng nội bộ',
      instructionTemplate:
          'Đội IT đang khắc phục sự cố thiết bị mạng tại {scope}. Kết nối LAN/Wi-Fi có thể chập chờn trong khoảng 15 phút tới.',
    ),
  ],
  'INFO': [
    _QuickAlertPreset(
      id: 'info_maint',
      chipLabel: 'Bảo trì định kỳ',
      category: 'PLANNED_MAINT',
      title: 'Thông báo bảo trì kỹ thuật định kỳ',
      instructionTemplate:
          'Ban quản lý tiến hành kiểm tra định kỳ hệ thống kỹ thuật tại {scope}. Mọi hoạt động làm việc diễn ra bình thường.',
    ),
    _QuickAlertPreset(
      id: 'info_drill',
      chipLabel: 'Kiểm tra hệ thống',
      category: 'DRILL_TEST',
      title: 'Thông báo kiểm tra thử hệ thống cảnh báo',
      instructionTemplate:
          'Hệ thống AEGIS-EBS đang chạy bài kiểm tra kết nối định kỳ tại {scope}. Nhân viên chỉ cần bấm Xác nhận đã đọc.',
    ),
    _QuickAlertPreset(
      id: 'info_notice',
      chipLabel: 'Thông báo tòa nhà',
      category: 'GENERAL_NOTICE',
      title: 'Thông báo nội bộ từ Ban quản lý tòa nhà',
      instructionTemplate:
          'Nhắc lịch kiểm tra an toàn PCCC và vệ sinh khu vực chung tại {scope} vào cuối giờ chiều nay.',
    ),
  ],
};

class _CommandConsoleScreenState extends State<CommandConsoleScreen>
    with SingleTickerProviderStateMixin {
  late final TabController _tabs;
  late final TextEditingController _userCtrl;
  final _passCtrl = TextEditingController();
  bool _obscurePass = true;
  bool _usedDemoPassword = false;

  // Command form state
  SopTemplate? _selectedTpl;
  String _priority = 'CRITICAL';
  String _category = 'FIRE_EVAC';
  int _targetFloor = 5;
  String _targetZone = '';
  String? _activeQuickPresetId = 'crit_fire';
  final _titleCtrl = TextEditingController(text: 'Sơ tán khẩn cấp — Phát hiện cháy/khói');
  final _instrCtrl = TextEditingController(
    text:
        'Phát hiện cháy/khói tại Tầng 5. Di chuyển ngay lập tức theo cầu thang bộ gần nhất, tuyệt đối không sử dụng thang máy.',
  );

  // Admin filters
  final _devSearchCtrl = TextEditingController();
  int _devFloorFilter = 0;
  bool _devOnlyOnline = true;

  // Reports (Tab Sự cố) unified filters
  final _reportSearchCtrl = TextEditingController();
  LogTimePreset _reportTimePreset = LogTimePreset.all;
  DateTimeRange? _reportCustomRange;
  String _reportTypeFilter = 'ALL'; // ALL | SOS | SENSOR_FIRE | SENSOR_GAS | POWER_OUTAGE | NET_OUTAGE | WATER_LEAK | HARDWARE | HVAC
  String _reportStatusFilter = 'ALL'; // ALL | OPEN | ACKNOWLEDGED | IN_PROGRESS | ESCALATED | RESOLVED

  // Sensor auto-alert policy draft state
  String _sensorPolicyKey = '';
  String _sensorMode = 'COUNTDOWN';
  int _sensorCountdownSec = 10;
  String _sensorFireScope = 'BUILDING';
  String _sensorGasScope = 'FLOOR';
  final Set<String> _seenCountdownIds = {};

  void _onEngineChanged() {
    final currentIds = widget.engine.pendingSensorCountdowns.map((c) => c.reportId).toSet();
    final hasBrandNew = currentIds.any((id) => !_seenCountdownIds.contains(id));
    _seenCountdownIds
      ..clear()
      ..addAll(currentIds);
    if (hasBrandNew) {
      unawaited(SystemSound.play(SystemSoundType.alert));
    }
  }

  @override
  void initState() {
    super.initState();
    _tabs = TabController(length: 5, vsync: this);
    _tabs.addListener(() {
      if (!_tabs.indexIsChanging && _tabs.index == 4 && widget.engine.isAdmin) {
        if (widget.engine.audit.isEmpty) {
          widget.engine.refreshAdminAudit();
        }
        if (widget.engine.auditVerification == null) {
          widget.engine.verifyAdminAuditChain();
        }
      }
    });
    _userCtrl = TextEditingController(text: widget.lastUsername);
    widget.engine.addListener(_onEngineChanged);
  }

  @override
  void dispose() {
    widget.engine.removeListener(_onEngineChanged);
    _tabs.dispose();
    _userCtrl.dispose();
    _passCtrl.dispose();
    _titleCtrl.dispose();
    _instrCtrl.dispose();
    _devSearchCtrl.dispose();
    _reportSearchCtrl.dispose();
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

  Color _roleColor(String role) {
    switch (role.toUpperCase()) {
      case 'SYSTEM_ADMIN':
        return AegisColors.critical;
      case 'SECURITY_OPERATOR':
        return AegisColors.warning;
      case 'FLOOR_MANAGER':
        return AegisColors.info;
      default:
        return AegisColors.ok;
    }
  }

  String _activeHostForMagicLink(OperatorEngine eng) {
    if (eng.host.trim().isNotEmpty && eng.host.trim().toLowerCase() != 'auto') {
      return eng.host.trim();
    }
    final srv = widget.activeServer.host.trim();
    if (srv.isNotEmpty && srv.toLowerCase() != 'auto') return srv;
    return '127.0.0.1';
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
    if (err == null && mounted) {
      setState(() {
        _usedDemoPassword = pass == 'admin-demo-secret' ||
            pass == 'secops-demo-secret' ||
            pass == 'floor7-demo-secret';
      });
    } else if (err != null && mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(err)));
    }
  }

  String _currentScopeLabel() {
    if (_targetFloor <= 0) return 'Toàn tòa nhà';
    if (_targetZone.isNotEmpty) return 'Tầng $_targetFloor · $_targetZone';
    return 'Tầng $_targetFloor';
  }

  void _applyQuickPreset(_QuickAlertPreset preset) {
    setState(() {
      _selectedTpl = null;
      _activeQuickPresetId = preset.id;
      _category = preset.category;
      _titleCtrl.text = preset.title;
      _instrCtrl.text = preset.resolveInstruction(_currentScopeLabel());
    });
  }

  void _refreshActivePresetScope() {
    if (_activeQuickPresetId == null) return;
    final presets = _kPriorityQuickPresets[_priority];
    if (presets == null) return;
    for (final preset in presets) {
      if (preset.id == _activeQuickPresetId) {
        _instrCtrl.text = preset.resolveInstruction(_currentScopeLabel());
        return;
      }
    }
  }

  void _applyTemplate(SopTemplate tpl) {
    setState(() {
      _selectedTpl = tpl;
      _activeQuickPresetId = null;
      _priority = tpl.priority;
      _category = tpl.category;
      _titleCtrl.text = tpl.titleVi;
      _instrCtrl.text = tpl.bodyVi;
    });
  }

  void _prefillEscalate(FieldReport r) {
    setState(() {
      _selectedTpl = null;
      _activeQuickPresetId = null;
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
      _tabs.index = 1;
    });
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(
        content: Text('Đã nạp sẵn lệnh từ báo cáo hiện trường — kiểm tra và bấm Phát cảnh báo.'),
      ),
    );
  }

  Future<void> _exportPostIncidentReport(
    OperatorEngine eng,
    RollCallResult rc, {
    required bool asCsv,
  }) async {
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
      messenger.showSnackBar(SnackBar(content: Text('Xuất biên bản thất bại: $e')));
    }
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final width = MediaQuery.sizeOf(context).width;
    final isCompact = width < 680;

    return AnimatedBuilder(
      animation: widget.engine,
      builder: (context, _) {
        final eng = widget.engine;
        if (!eng.connected) {
          return _buildLoginView(context, eng, isCompact);
        }
        final totalReports = eng.sosReports.length + eng.facilityReports.length;
        return Column(
          children: [
            _buildOperatorHeaderBar(context, eng, isCompact),
            if (eng.isLiveMode && _usedDemoPassword)
              Container(
                width: double.infinity,
                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                decoration: BoxDecoration(
                  color: AegisColors.warning.withValues(alpha: p.isDark ? 0.18 : 0.12),
                  border: Border(bottom: BorderSide(color: AegisColors.warning.withValues(alpha: 0.6))),
                ),
                child: Row(
                  children: [
                    Icon(Icons.gpp_maybe_outlined, size: 17, color: p.semanticText(AegisColors.warning)),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        'Cảnh báo bảo mật LIVE: Đang dùng mật khẩu mặc định. Hãy đổi mật khẩu trong tab Quản trị.',
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontSize: 12,
                          fontWeight: FontWeight.w700,
                          color: p.semanticText(AegisColors.warning),
                        ),
                      ),
                    ),
                    TextButton(
                      onPressed: () => _tabs.animateTo(3),
                      child: const Text('Đổi ngay'),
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
            Container(
              color: p.surface,
              child: TabBar(
                controller: _tabs,
                labelPadding: EdgeInsets.symmetric(horizontal: isCompact ? 2 : 8),
                tabs: isCompact
                    ? [
                        Tab(
                          height: 44,
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Flexible(
                                child: Text(
                                  'Giám sát',
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(fontSize: 11.5),
                                ),
                              ),
                              if (eng.healthAnomaliesCount > 0 ||
                                  eng.pendingSensorCountdowns.isNotEmpty) ...[
                                const SizedBox(width: 3),
                                Container(
                                  width: 6,
                                  height: 6,
                                  decoration: const BoxDecoration(
                                    color: AegisColors.critical,
                                    shape: BoxShape.circle,
                                  ),
                                ),
                              ],
                            ],
                          ),
                        ),
                        Tab(
                          height: 44,
                          child: Text(
                            eng.activeAlerts.isNotEmpty
                                ? 'Điều hành (${eng.activeAlerts.length})'
                                : 'Điều hành',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: const TextStyle(fontSize: 11.5),
                          ),
                        ),
                        Tab(
                          height: 44,
                          child: Text(
                            totalReports > 0 ? 'Sự cố ($totalReports)' : 'Sự cố',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: const TextStyle(fontSize: 11.5),
                          ),
                        ),
                        const Tab(
                          height: 44,
                          child: Text(
                            'Quản trị',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(fontSize: 11.5),
                          ),
                        ),
                        const Tab(
                          height: 44,
                          child: Text(
                            'Nhật ký',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(fontSize: 11.5),
                          ),
                        ),
                      ]
                    : [
                        Tab(
                          height: 46,
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Icon(Icons.monitor_heart_outlined, size: 16),
                              const SizedBox(width: 6),
                              Flexible(
                                child: Text(
                                  'Giám sát (${eng.deviceTelemetry.length} IoT)',
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                ),
                              ),
                            ],
                          ),
                        ),
                        Tab(
                          height: 46,
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Icon(Icons.campaign_outlined, size: 16),
                              const SizedBox(width: 6),
                              Flexible(
                                child: Text(
                                  'Điều hành (${eng.activeAlerts.length})',
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                ),
                              ),
                            ],
                          ),
                        ),
                        Tab(
                          height: 46,
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Icon(Icons.inbox_outlined, size: 16),
                              const SizedBox(width: 6),
                              Flexible(
                                child: Text(
                                  'Sự cố (${eng.sosReports.length} SOS · ${eng.facilityReports.length})',
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                ),
                              ),
                            ],
                          ),
                        ),
                        const Tab(
                          height: 46,
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Icon(Icons.security_outlined, size: 16),
                              SizedBox(width: 6),
                              Flexible(
                                child: Text(
                                  'Quản trị',
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                ),
                              ),
                            ],
                          ),
                        ),
                        Tab(
                          height: 46,
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Icon(Icons.receipt_long_outlined, size: 16),
                              const SizedBox(width: 6),
                              Flexible(
                                child: Text(
                                  eng.auditTotal > 0 ? 'Nhật ký (${eng.auditTotal})' : 'Nhật ký',
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                ),
                              ),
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
                  AdminNocDashboard(
                    engine: eng,
                    onJumpToBroadcastForZone: (floor, zone) {
                      setState(() {
                        _targetFloor = floor;
                        _targetZone = zone;
                        _tabs.index = 1;
                      });
                    },
                    onOpenWeb3dTwin: widget.onOpenWeb3dTwin,
                  ),
                  _buildCommandTab(context, eng, width),
                  _buildReportsTab(context, eng, width),
                  _buildAdminTab(context, eng, width),
                  AuditLogTab(engine: eng, viewportWidth: width),
                ],
              ),
            ),
          ],
        );
      },
    );
  }

  Widget _buildOperatorHeaderBar(BuildContext context, OperatorEngine eng, bool isCompact) {
    final p = AegisPalette.of(context);
    final critFg = p.semanticText(AegisColors.critical);
    return Container(
      width: double.infinity,
      padding: EdgeInsets.symmetric(horizontal: isCompact ? 12 : 16, vertical: isCompact ? 8 : 9),
      decoration: BoxDecoration(
        color: p.surface,
        border: Border(bottom: BorderSide(color: p.border)),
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
                      icon: Icon(Icons.refresh, size: 19, color: p.muted),
                    ),
                    IconButton(
                      tooltip: 'Đăng xuất',
                      visualDensity: VisualDensity.compact,
                      constraints: const BoxConstraints(minWidth: 34, minHeight: 34),
                      padding: EdgeInsets.zero,
                      onPressed: eng.logout,
                      icon: Icon(Icons.logout, size: 19, color: critFg),
                    ),
                  ],
                ),
                if (eng.lastLog.isNotEmpty) ...[
                  const SizedBox(height: 4),
                  Text(
                    eng.lastLog,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(color: p.muted, fontSize: 11.5),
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
                if (eng.isViaWanFallback) ...[
                  const SizedBox(width: 6),
                  const AegisStatusBadge(
                    label: 'WAN TLS',
                    color: AegisColors.remoteRelay,
                    icon: Icons.public_outlined,
                    compact: true,
                  ),
                ],
                const SizedBox(width: 10),
                Text(
                  '${eng.buildingId} @ ${eng.host}:${eng.port}',
                  style: TextStyle(
                    fontWeight: FontWeight.w600,
                    fontSize: 12.5,
                    color: p.textSecondary,
                    fontFeatures: const [FontFeature.tabularFigures()],
                  ),
                ),
                if (eng.lastLog.isNotEmpty) ...[
                  const SizedBox(width: 12),
                  Text('·', style: TextStyle(color: p.muted)),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Text(
                      eng.lastLog,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(color: p.muted, fontSize: 12),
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
                    foregroundColor: critFg,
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

  Widget _buildLoginView(BuildContext context, OperatorEngine eng, bool isCompact) {
    final p = AegisPalette.of(context);
    return Center(
      child: SingleChildScrollView(
        padding: EdgeInsets.all(isCompact ? 14 : 28),
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 448),
          child: Card(
            child: Padding(
              padding: EdgeInsets.all(isCompact ? 18 : 26),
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
                            child: Icon(Icons.admin_panel_settings, color: p.brand, size: 24),
                          ),
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              'Đăng nhập Điều hành & Quản trị',
                              style: TextStyle(
                                fontSize: isCompact ? 17 : 19,
                                fontWeight: FontWeight.w800,
                                color: p.text,
                              ),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              '${widget.activeServer.name} (${widget.activeServer.host}:${widget.activeServer.port})',
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(color: p.muted, fontSize: 12),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 20),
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
                        icon: Icon(
                          _obscurePass ? Icons.visibility_outlined : Icons.visibility_off_outlined,
                        ),
                        onPressed: () => setState(() => _obscurePass = !_obscurePass),
                      ),
                    ),
                  ),
                  const SizedBox(height: 10),
                  if (kDebugMode || const bool.fromEnvironment('AEGIS_DEMO_MODE'))
                    Theme(
                      data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
                      child: ExpansionTile(
                        tilePadding: EdgeInsets.zero,
                        childrenPadding: const EdgeInsets.only(bottom: 4),
                        iconColor: p.muted,
                        collapsedIconColor: p.muted,
                        title: Text(
                          'Tài khoản mẫu (Chỉ dùng khi Diễn tập)',
                          style: TextStyle(fontSize: 12.5, color: p.brand, fontWeight: FontWeight.w600),
                        ),
                        children: [
                          Align(
                            alignment: Alignment.centerLeft,
                            child: Wrap(
                              spacing: 8,
                              runSpacing: 6,
                              children: [
                                ActionChip(
                                  label: const Text('admin'),
                                  onPressed: () {
                                    _userCtrl.text = 'admin';
                                    _passCtrl.text = 'admin-demo-secret';
                                  },
                                ),
                                ActionChip(
                                  label: const Text('secops'),
                                  onPressed: () {
                                    _userCtrl.text = 'secops';
                                    _passCtrl.text = 'secops-demo-secret';
                                  },
                                ),
                                ActionChip(
                                  label: const Text('floor7 (RBAC)'),
                                  onPressed: () {
                                    _userCtrl.text = 'floor7';
                                    _passCtrl.text = 'floor7-demo-secret';
                                  },
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                    ),
                  const SizedBox(height: 14),
                  if (isCompact) ...[
                    FilledButton.icon(
                      style: FilledButton.styleFrom(padding: const EdgeInsets.symmetric(vertical: 14)),
                      onPressed: eng.connecting ? null : _login,
                      icon: eng.connecting
                          ? const SizedBox(
                              width: 15,
                              height: 15,
                              child: CircularProgressIndicator(strokeWidth: 2),
                            )
                          : const Icon(Icons.login),
                      label: Text(
                        eng.connecting ? 'Đang kết nối TLS...' : 'Đăng nhập qua TLS :9443',
                      ),
                    ),
                    const SizedBox(height: 8),
                    OutlinedButton.icon(
                      onPressed: widget.onOpenServerSwitcher,
                      icon: const Icon(Icons.router_outlined, size: 17),
                      label: const Text('Đổi IP Server'),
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
                            onPressed: eng.connecting ? null : _login,
                            icon: eng.connecting
                                ? const SizedBox(
                                    width: 15,
                                    height: 15,
                                    child: CircularProgressIndicator(strokeWidth: 2),
                                  )
                                : const Icon(Icons.login),
                            label: Text(
                              eng.connecting ? 'Đang kết nối TLS...' : 'Đăng nhập qua TLS :9443',
                            ),
                          ),
                        ),
                        const SizedBox(width: 10),
                        Expanded(
                          flex: 2,
                          child: OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(
                              padding: const EdgeInsets.symmetric(vertical: 14),
                            ),
                            onPressed: widget.onOpenServerSwitcher,
                            icon: const Icon(Icons.router_outlined, size: 17),
                            label: const Text('Đổi IP Server'),
                          ),
                        ),
                      ],
                    ),
                  if (eng.lastLog.isNotEmpty) ...[
                    const SizedBox(height: 12),
                    Text(eng.lastLog, style: TextStyle(color: p.muted, fontSize: 12)),
                  ],
                  if (eng.remoteRelayActive || eng.remoteAlerts.isNotEmpty) ...[
                    const SizedBox(height: 14),
                    Container(
                      width: double.infinity,
                      padding: const EdgeInsets.all(12),
                      decoration: BoxDecoration(
                        color: AegisColors.remoteRelay.withValues(alpha: p.isDark ? 0.16 : 0.08),
                        borderRadius: BorderRadius.circular(11),
                        border: Border.all(color: AegisColors.remoteRelay.withValues(alpha: 0.48)),
                      ),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Row(
                            children: [
                              const Flexible(
                                child: AegisStatusBadge(
                                  label: 'NGOÀI LAN · REMOTE RELAY (E2EE)',
                                  color: AegisColors.remoteRelay,
                                  icon: Icons.cloud_sync_outlined,
                                  compact: true,
                                ),
                              ),
                              if (eng.remoteAlerts.isNotEmpty) ...[
                                const Spacer(),
                                TextButton(
                                  style: TextButton.styleFrom(visualDensity: VisualDensity.compact),
                                  onPressed: eng.clearRemoteAlerts,
                                  child: const Text('Xóa danh sách'),
                                ),
                              ],
                            ],
                          ),
                          const SizedBox(height: 6),
                          Text(
                            eng.remoteAlerts.isEmpty
                                ? 'Đang lắng nghe cảnh báo mã hóa AES-256-GCM ngoài LAN — sẽ bật popup/chuông ngay khi tòa nhà phát sự cố.'
                                : 'Đã nhận ${eng.remoteAlerts.length} cảnh báo từ xa (AES-256-GCM):',
                            style: TextStyle(
                              fontSize: 12,
                              color: p.textSecondary,
                              height: 1.35,
                            ),
                          ),
                          if (eng.remoteAlerts.isNotEmpty) ...[
                            const SizedBox(height: 8),
                            ...eng.remoteAlerts.take(5).map((ev) {
                              final c = _priorityColor(ev.priority.wire);
                              return Container(
                                margin: const EdgeInsets.only(bottom: 6),
                                padding: const EdgeInsets.all(9),
                                decoration: BoxDecoration(
                                  color: p.surface,
                                  borderRadius: BorderRadius.circular(8),
                                  border: Border.all(color: c.withValues(alpha: 0.5)),
                                ),
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Wrap(
                                      spacing: 6,
                                      runSpacing: 4,
                                      crossAxisAlignment: WrapCrossAlignment.center,
                                      children: [
                                        AegisStatusBadge(
                                          label: ev.isAllClear ? 'ALL-CLEAR' : ev.priority.wire,
                                          color: ev.isAllClear ? AegisColors.ok : c,
                                          compact: true,
                                        ),
                                        Text(
                                          _fmtTime(ev.sentAt),
                                          style: TextStyle(fontSize: 11, color: p.muted),
                                        ),
                                      ],
                                    ),
                                    const SizedBox(height: 4),
                                    Text(
                                      ev.title.isNotEmpty ? ev.title : ev.category,
                                      style: TextStyle(
                                        fontWeight: FontWeight.w700,
                                        fontSize: 12.5,
                                        color: p.text,
                                      ),
                                    ),
                                    if (ev.body.isNotEmpty) ...[
                                      const SizedBox(height: 2),
                                      Text(
                                        ev.body,
                                        maxLines: 2,
                                        overflow: TextOverflow.ellipsis,
                                        style: TextStyle(fontSize: 12, color: p.textSecondary),
                                      ),
                                    ],
                                  ],
                                ),
                              );
                            }),
                          ],
                        ],
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  // ---- Tab 1: Điều hành (Composer + Roll-Call + Collapsible Sensor Policy) --

  Widget _buildCommandTab(BuildContext context, OperatorEngine eng, double width) {
    final isSplit = width >= 1040;
    final pad = width < 640 ? 12.0 : 18.0;

    final composerCard = _buildAlertComposerCard(context, eng, width < 640);
    final sensorDisclosure = _buildSensorPolicyDisclosure(context, eng);
    final activeRollCallCard = _buildActiveAlertsAndRollCallCard(context, eng, width < 640);

    if (isSplit) {
      return SingleChildScrollView(
        padding: EdgeInsets.all(pad),
        child: Align(
          alignment: Alignment.topCenter,
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 1560),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(
                  flex: 11,
                  child: Column(
                    children: [
                      composerCard,
                      const SizedBox(height: 12),
                      sensorDisclosure,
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
          sensorDisclosure,
        ],
      ),
    );
  }

  Widget _buildAlertComposerCard(BuildContext context, OperatorEngine eng, bool isMobile) {
    final p = AegisPalette.of(context);
    final floorZones = eng.zones.where((z) => z.floorNumber == _targetFloor).toList();
    if (_targetZone.isNotEmpty && !floorZones.any((z) => z.zoneCode == _targetZone)) {
      _targetZone = '';
    }
    final prioColor = _priorityColor(_priority);
    final okFg = p.semanticText(AegisColors.ok);

    return Card(
      child: Padding(
        padding: EdgeInsets.all(isMobile ? 14 : 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(Icons.campaign_rounded, color: p.semanticText(prioColor), size: 20),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    'Phát cảnh báo khẩn cấp',
                    style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15, color: p.text),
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
                  labelText: 'Chọn nhanh mẫu kịch bản SOP (VI/EN)',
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
            Text(
              'Mức ưu tiên phát:',
              style: TextStyle(color: p.muted, fontSize: 12, fontWeight: FontWeight.w600),
            ),
            const SizedBox(height: 6),
            Wrap(
              spacing: 8,
              runSpacing: 6,
              children: ['CRITICAL', 'EMERGENCY', 'WARNING', 'INFO'].map((prio) {
                final selected = _priority == prio;
                final c = _priorityColor(prio);
                return ChoiceChip(
                  label: Text(
                    prio,
                    style: TextStyle(
                      color: selected ? Colors.white : p.semanticText(c),
                      fontWeight: FontWeight.w800,
                      fontSize: 12,
                    ),
                  ),
                  selected: selected,
                  selectedColor: c,
                  side: BorderSide(color: c.withValues(alpha: selected ? 1 : 0.45)),
                  backgroundColor: c.withValues(alpha: p.isDark ? 0.12 : 0.06),
                  showCheckmark: false,
                  onSelected: (_) {
                    final presets = _kPriorityQuickPresets[prio];
                    setState(() {
                      _priority = prio;
                      _selectedTpl = null;
                      if (presets != null && presets.isNotEmpty) {
                        final first = presets.first;
                        _activeQuickPresetId = first.id;
                        _category = first.category;
                        _titleCtrl.text = first.title;
                        _instrCtrl.text = first.resolveInstruction(_currentScopeLabel());
                      } else {
                        _activeQuickPresetId = null;
                      }
                    });
                  },
                );
              }).toList(),
            ),
            const SizedBox(height: 10),
            Row(
              children: [
                Icon(Icons.bolt_rounded, size: 15, color: p.semanticText(prioColor)),
                const SizedBox(width: 4),
                Text(
                  'Mẫu nhanh cho mức $_priority:',
                  style: TextStyle(color: p.muted, fontSize: 12, fontWeight: FontWeight.w600),
                ),
              ],
            ),
            const SizedBox(height: 6),
            Wrap(
              spacing: 8,
              runSpacing: 6,
              children: (_kPriorityQuickPresets[_priority] ?? const <_QuickAlertPreset>[])
                  .map((preset) {
                final active = _activeQuickPresetId == preset.id;
                return ActionChip(
                  avatar: Icon(
                    active ? Icons.check_circle_rounded : Icons.flash_on_rounded,
                    size: 15,
                    color: active ? p.semanticText(prioColor) : p.muted,
                  ),
                  label: Text(
                    preset.chipLabel,
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: active ? FontWeight.w700 : FontWeight.w500,
                      color: active ? p.semanticText(prioColor) : p.text,
                    ),
                  ),
                  backgroundColor: active
                      ? prioColor.withValues(alpha: p.isDark ? 0.22 : 0.12)
                      : p.surfaceHigh,
                  side: BorderSide(
                    color: active
                        ? prioColor.withValues(alpha: 0.65)
                        : p.border,
                  ),
                  visualDensity: VisualDensity.compact,
                  onPressed: () => _applyQuickPreset(preset),
                );
              }).toList(),
            ),
            const SizedBox(height: 14),
            LayoutBuilder(
              builder: (ctx, c) {
                final stack = c.maxWidth < 420;
                final floorDropdown = DropdownButtonFormField<int>(
                  isExpanded: true,
                  initialValue: _targetFloor,
                  decoration: const InputDecoration(isDense: true, labelText: 'Phạm vi Tầng'),
                  items: [
                    const DropdownMenuItem(
                      value: 0,
                      child: Text('Toàn tòa nhà', overflow: TextOverflow.ellipsis),
                    ),
                    for (var i = 1; i <= 10; i++)
                      DropdownMenuItem(
                        value: i,
                        child: Text('Tầng $i', overflow: TextOverflow.ellipsis),
                      ),
                  ],
                  onChanged: (v) => setState(() {
                    _targetFloor = v ?? 0;
                    _targetZone = '';
                    _refreshActivePresetScope();
                  }),
                );
                final zoneDropdown = DropdownButtonFormField<String>(
                  isExpanded: true,
                  initialValue: _targetZone,
                  decoration: const InputDecoration(isDense: true, labelText: 'Phòng / Zone'),
                  items: [
                    const DropdownMenuItem(
                      value: '',
                      child: Text('— Toàn tầng —', overflow: TextOverflow.ellipsis),
                    ),
                    ...floorZones.map(
                      (z) => DropdownMenuItem(
                        value: z.zoneCode,
                        child: Text(z.display, overflow: TextOverflow.ellipsis),
                      ),
                    ),
                  ],
                  onChanged: (v) => setState(() {
                    _targetZone = v ?? '';
                    _refreshActivePresetScope();
                  }),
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
              onChanged: (_) {
                if (_activeQuickPresetId != null) {
                  setState(() => _activeQuickPresetId = null);
                }
              },
            ),
            const SizedBox(height: 10),
            TextField(
              controller: _instrCtrl,
              maxLines: 3,
              decoration: const InputDecoration(labelText: 'Hướng dẫn ứng phó / sơ tán'),
              onChanged: (_) {
                if (_activeQuickPresetId != null) {
                  setState(() => _activeQuickPresetId = null);
                }
              },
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
                      simulation: !eng.isLiveMode,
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
                OutlinedButton.icon(
                  style: OutlinedButton.styleFrom(
                    foregroundColor: okFg,
                    backgroundColor: AegisColors.ok.withValues(alpha: p.isDark ? 0.14 : 0.08),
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

  Widget _buildActiveAlertsAndRollCallCard(BuildContext context, OperatorEngine eng, bool isMobile) {
    final p = AegisPalette.of(context);
    final critFg = p.semanticText(AegisColors.critical);
    return Card(
      child: Padding(
        padding: EdgeInsets.all(isMobile ? 14 : 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(Icons.fact_check_outlined, color: p.brand, size: 20),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    'Cảnh báo hiệu lực & Roll-Call',
                    style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15, color: p.text),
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
                  color: p.surfaceHigh,
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: p.border),
                ),
                child: Column(
                  children: [
                    Icon(
                      Icons.verified_user_outlined,
                      color: p.semanticText(AegisColors.ok),
                      size: 30,
                    ),
                    const SizedBox(height: 8),
                    Text(
                      'Không có cảnh báo đang hiệu lực',
                      style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5, color: p.text),
                    ),
                    const SizedBox(height: 3),
                    Text(
                      'Khi phát cảnh báo, tiến độ nhận máy & điểm danh ACK_USER sẽ cập nhật trực tiếp tại đây.',
                      textAlign: TextAlign.center,
                      style: TextStyle(color: p.muted, fontSize: 12, height: 1.4),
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
                    color: selected ? p.surfaceHigh : p.bg,
                    borderRadius: BorderRadius.circular(11),
                    border: Border.all(
                      color: selected ? sevColor : p.border,
                      width: selected ? 1.4 : 1,
                    ),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Icon(Icons.campaign, color: p.semanticText(sevColor), size: 19),
                          const SizedBox(width: 8),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  '[${a.severity.toUpperCase()}] ${a.message}',
                                  style: TextStyle(
                                    fontWeight: FontWeight.w700,
                                    fontSize: 13.5,
                                    color: p.text,
                                  ),
                                ),
                                const SizedBox(height: 3),
                                Text(
                                  '${a.floor == 0 ? 'Toàn tòa nhà' : 'Tầng ${a.floor}${a.zone.isNotEmpty ? ' · ${a.zone}' : ''}'}'
                                  ' · ACK_USER: ${a.userAcknowledged}/${a.targeted} · ${_fmtTime(a.ts)}',
                                  style: TextStyle(color: p.muted, fontSize: 12),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      Align(
                        alignment: Alignment.centerRight,
                        child: Wrap(
                          spacing: 6,
                          runSpacing: 6,
                          alignment: WrapAlignment.end,
                          children: [
                            if (!a.isAllClear)
                              FilledButton.icon(
                                style: FilledButton.styleFrom(
                                  backgroundColor: AegisColors.ok,
                                  foregroundColor: Colors.white,
                                  visualDensity: VisualDensity.compact,
                                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                                ),
                                onPressed: () async {
                                  final messenger = ScaffoldMessenger.of(context);
                                  final msg = await eng.sendAllClear(
                                    alertId: a.alertId,
                                    floorNumber: a.floor > 0 ? a.floor : null,
                                    zoneCode: (a.zone.isNotEmpty && a.zone.toUpperCase() != 'ALL')
                                        ? a.zone
                                        : null,
                                  );
                                  if (mounted) {
                                    messenger.showSnackBar(SnackBar(content: Text(msg)));
                                  }
                                },
                                icon: const Icon(Icons.verified_user, size: 15),
                                label: const Text('Báo xanh (All-Clear)'),
                              ),
                            OutlinedButton(
                              style: OutlinedButton.styleFrom(
                                visualDensity: VisualDensity.compact,
                                padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                              ),
                              onPressed: () => eng.fetchRollCall(a.alertId),
                              child: const Text('Roll-Call'),
                            ),
                            TextButton(
                              style: TextButton.styleFrom(
                                visualDensity: VisualDensity.compact,
                                foregroundColor: critFg,
                              ),
                              onPressed: () => eng.cancelAlert(a.alertId),
                              child: const Text('Hủy'),
                            ),
                          ],
                        ),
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

  /// Compact collapsible disclosure for KY-026 Flame & MQ-2 Gas auto-alert policy (collapsed by default).
  Widget _buildSensorPolicyDisclosure(BuildContext context, OperatorEngine eng) {
    final p = AegisPalette.of(context);
    final pol = eng.sensorPolicy;
    final key = '${pol.mode}|${pol.countdownSec}|${pol.fireScope}|${pol.gasScope}';
    if (_sensorPolicyKey != key) {
      _sensorPolicyKey = key;
      _sensorMode = pol.mode;
      _sensorCountdownSec = pol.countdownSec;
      _sensorFireScope = pol.fireScope;
      _sensorGasScope = pol.gasScope;
    }
    const countdownChoices = [0, 5, 10, 15, 20, 30];
    final cdValue = _sensorMode == 'INSTANT'
        ? 0
        : (countdownChoices.contains(_sensorCountdownSec) && _sensorCountdownSec > 0
            ? _sensorCountdownSec
            : 10);
    final modeColor = _sensorMode == 'INSTANT'
        ? AegisColors.critical
        : (_sensorMode == 'COUNTDOWN' ? AegisColors.warning : AegisColors.info);
    final badgeLabel = pol.mode == 'INSTANT'
        ? 'Phát ngay (0s)'
        : (pol.mode == 'COUNTDOWN' ? 'Đếm ngược ${pol.countdownSec}s' : 'Thủ công');
    final helperText = _sensorMode == 'INSTANT'
        ? 'Phát ngay (0s): Cảm biến lửa/gas xác minh duy trì đủ 5 giây trên ESP32 là phát cảnh báo CRITICAL lập tức, không chờ Admin đếm ngược.'
        : (_sensorMode == 'MANUAL'
            ? 'Thủ công (HITL): Cảm biến xác minh đủ 5 giây chỉ gửi SOS về phòng trực ban, Admin tự quyết định phát cảnh báo.'
            : 'Positive Alarm Sequence: Đếm ngược cho phép trực ban hủy báo giả kịp thời nhưng vẫn tự phát nếu không có người trực.');

    return AegisDisclosureSection(
      title: 'Chính sách cảm biến KY-026 & MQ-2',
      subtitle: 'Lửa: ${pol.fireScope} · Khí gas: ${pol.gasScope}',
      icon: Icons.sensors,
      initiallyExpanded: false,
      trailingBadge: AegisStatusBadge(
        label: badgeLabel,
        color: modeColor,
        compact: true,
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            helperText,
            style: TextStyle(fontSize: 12, color: p.muted, height: 1.4),
          ),
          const SizedBox(height: 12),
          LayoutBuilder(
            builder: (ctx, c) {
              final twoCol = c.maxWidth >= 500;
              final modeField = DropdownButtonFormField<String>(
                key: ValueKey('sensor_mode_$_sensorMode'),
                isExpanded: true,
                initialValue: _sensorMode,
                decoration: const InputDecoration(isDense: true, labelText: 'Chế độ cảm biến'),
                items: const [
                  DropdownMenuItem(
                    value: 'COUNTDOWN',
                    child: Text('Đếm ngược tự phát (Positive Alarm)', overflow: TextOverflow.ellipsis),
                  ),
                  DropdownMenuItem(
                    value: 'INSTANT',
                    child: Text('Tự phát ngay lập tức (0 giây)', overflow: TextOverflow.ellipsis),
                  ),
                  DropdownMenuItem(
                    value: 'MANUAL',
                    child: Text('Thủ công (Chờ duyệt tay)', overflow: TextOverflow.ellipsis),
                  ),
                ],
                onChanged: eng.canEditSensorPolicy
                    ? (v) => setState(() => _sensorMode = v ?? 'COUNTDOWN')
                    : null,
              );
              final cdField = DropdownButtonFormField<int>(
                key: ValueKey('sensor_cd_${_sensorMode}_$cdValue'),
                isExpanded: true,
                initialValue: cdValue,
                decoration: const InputDecoration(isDense: true, labelText: 'Đếm ngược'),
                items: countdownChoices
                    .map(
                      (s) => DropdownMenuItem(
                        value: s,
                        child: Text(
                          s == 0 ? '0 giây (Phát ngay)' : '$s giây',
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                    )
                    .toList(),
                onChanged: eng.canEditSensorPolicy && _sensorMode != 'MANUAL'
                    ? (v) {
                        if (v == null) return;
                        setState(() {
                          if (v == 0) {
                            _sensorMode = 'INSTANT';
                          } else {
                            _sensorMode = 'COUNTDOWN';
                            _sensorCountdownSec = v;
                          }
                        });
                      }
                    : null,
              );
              final fireField = DropdownButtonFormField<String>(
                isExpanded: true,
                initialValue: _sensorFireScope,
                decoration: const InputDecoration(isDense: true, labelText: 'Phạm vi Lửa (KY-026)'),
                items: const [
                  DropdownMenuItem(
                    value: 'BUILDING',
                    child: Text('Toàn tòa nhà', overflow: TextOverflow.ellipsis),
                  ),
                  DropdownMenuItem(
                    value: 'FLOOR',
                    child: Text('Tầng cảm biến', overflow: TextOverflow.ellipsis),
                  ),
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
                  DropdownMenuItem(
                    value: 'FLOOR',
                    child: Text('Tầng cảm biến', overflow: TextOverflow.ellipsis),
                  ),
                  DropdownMenuItem(
                    value: 'BUILDING',
                    child: Text('Toàn tòa nhà', overflow: TextOverflow.ellipsis),
                  ),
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
                    Text(
                      'Chỉ SYSTEM_ADMIN / SECURITY_OPERATOR được thay đổi chính sách cảm biến.',
                      style: TextStyle(fontSize: 12, color: p.semanticText(AegisColors.warning)),
                    ),
                ],
              );
            },
          ),
        ],
      ),
    );
  }

  // ---- Tab 2: Sự cố (SOS & Facility Reports Inbox + Unified Filter Bar) ---

  bool get _hasReportFilters =>
      _reportTimePreset != LogTimePreset.all ||
      _reportTypeFilter != 'ALL' ||
      _reportStatusFilter != 'ALL' ||
      _reportSearchCtrl.text.trim().isNotEmpty;

  void _resetReportFilters() {
    setState(() {
      _reportTimePreset = LogTimePreset.all;
      _reportCustomRange = null;
      _reportTypeFilter = 'ALL';
      _reportStatusFilter = 'ALL';
      _reportSearchCtrl.clear();
    });
  }

  Future<void> _pickReportDateRange() async {
    final now = DateTime.now();
    final picked = await showDateRangePicker(
      context: context,
      firstDate: DateTime(now.year - 3),
      lastDate: DateTime(now.year + 1),
      initialDateRange: _reportCustomRange ??
          DateTimeRange(start: now.subtract(const Duration(days: 6)), end: now),
      helpText: 'Chọn khoảng thời gian lọc sự cố',
      confirmText: 'Áp dụng',
      cancelText: 'Hủy',
    );
    if (picked == null || !mounted) return;
    setState(() {
      _reportCustomRange = picked;
      _reportTimePreset = LogTimePreset.custom;
    });
  }

  bool _matchesReportFilter(FieldReport r) {
    if (_reportTimePreset != LogTimePreset.all) {
      final bounds = computeLogTimePresetBounds(
        _reportTimePreset,
        customStartLocal: _reportCustomRange?.start,
        customEndLocal: _reportCustomRange?.end,
      );
      final parsed = DateTime.tryParse(r.at)?.toUtc();
      if (parsed != null) {
        if (bounds.fromUtc != null && parsed.isBefore(bounds.fromUtc!)) return false;
        if (bounds.toUtc != null && parsed.isAfter(bounds.toUtc!)) return false;
      }
    }
    if (_reportTypeFilter != 'ALL') {
      final cat = r.category.trim().toUpperCase();
      if (_reportTypeFilter == 'SOS') {
        if (!r.isSos) return false;
      } else if (_reportTypeFilter == 'SENSOR_FIRE') {
        if (!r.isSensorFire && !cat.contains('FIRE')) return false;
      } else if (_reportTypeFilter == 'SENSOR_GAS') {
        if (!r.isSensorGas && !cat.contains('GAS')) return false;
      } else if (cat != _reportTypeFilter) {
        return false;
      }
    }
    if (_reportStatusFilter != 'ALL' && r.status.wire != _reportStatusFilter) {
      return false;
    }
    final q = _reportSearchCtrl.text.trim().toLowerCase();
    if (q.isNotEmpty) {
      final hay = [
        r.reportId,
        r.reportType,
        r.category,
        r.deviceCode,
        r.zoneCode,
        r.zoneLabel,
        r.affectedZone,
        r.affectedZoneLabel,
        r.affectedAsset,
        r.note,
        r.operatorNote ?? '',
      ].join(' ').toLowerCase();
      if (!hay.contains(q)) return false;
    }
    return true;
  }

  Widget _buildReportsFilterBar(BuildContext context, bool isMobile) {
    final p = AegisPalette.of(context);
    final customLabel = _reportCustomRange == null
        ? 'Chọn ngày...'
        : '${DateFormat('dd/MM').format(_reportCustomRange!.start)} – ${DateFormat('dd/MM').format(_reportCustomRange!.end)}';

    final searchField = TextField(
      key: const ValueKey('reports_search_field'),
      controller: _reportSearchCtrl,
      decoration: InputDecoration(
        isDense: true,
        hintText: 'Tìm mã máy, phòng/tầng, nội dung sự cố, ghi chú...',
        prefixIcon: const Icon(Icons.search_rounded, size: 18),
        suffixIcon: _reportSearchCtrl.text.isNotEmpty
            ? IconButton(
                icon: const Icon(Icons.close_rounded, size: 16),
                onPressed: () => setState(() => _reportSearchCtrl.clear()),
              )
            : null,
      ),
      onChanged: (_) => setState(() {}),
    );

    final typeDropdown = DropdownButtonFormField<String>(
      key: ValueKey('reports_type_$_reportTypeFilter'),
      isExpanded: true,
      initialValue: _reportTypeFilter,
      decoration: const InputDecoration(isDense: true, labelText: 'Loại sự cố'),
      items: const [
        DropdownMenuItem(value: 'ALL', child: Text('Tất cả loại sự cố', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'SOS', child: Text('SOS sinh mạng', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'SENSOR_FIRE', child: Text('Cháy / Lửa (KY-026)', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'SENSOR_GAS', child: Text('Khí gas (MQ-2)', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'POWER_OUTAGE', child: Text('Mất điện (POWER)', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'NET_OUTAGE', child: Text('Mất mạng (NET)', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'WATER_LEAK', child: Text('Nước / Rò rỉ (WATER)', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'HARDWARE', child: Text('Phần cứng (HARDWARE)', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'HVAC', child: Text('Điều hòa / Điện lạnh (HVAC)', style: TextStyle(fontSize: 12.5))),
      ],
      onChanged: (v) => setState(() => _reportTypeFilter = v ?? 'ALL'),
    );

    final statusDropdown = DropdownButtonFormField<String>(
      key: ValueKey('reports_status_$_reportStatusFilter'),
      isExpanded: true,
      initialValue: _reportStatusFilter,
      decoration: const InputDecoration(isDense: true, labelText: 'Trạng thái'),
      items: const [
        DropdownMenuItem(value: 'ALL', child: Text('Tất cả trạng thái', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'OPEN', child: Text('Mới tiếp nhận (OPEN)', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'ACKNOWLEDGED', child: Text('Đã tiếp nhận', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'IN_PROGRESS', child: Text('Đang xử lý', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'ESCALATED', child: Text('Đã nâng cấp cảnh báo', style: TextStyle(fontSize: 12.5))),
        DropdownMenuItem(value: 'RESOLVED', child: Text('Đã khắc phục', style: TextStyle(fontSize: 12.5))),
      ],
      onChanged: (v) => setState(() => _reportStatusFilter = v ?? 'ALL'),
    );

    final resetBtn = OutlinedButton.icon(
      key: const ValueKey('reports_reset_filters_btn'),
      style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
      onPressed: _hasReportFilters ? _resetReportFilters : null,
      icon: const Icon(Icons.filter_alt_off_outlined, size: 15),
      label: const Text('Đặt lại', style: TextStyle(fontSize: 12)),
    );

    return Card(
      margin: const EdgeInsets.only(bottom: 14),
      child: Padding(
        padding: EdgeInsets.all(isMobile ? 10 : 12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Wrap(
              spacing: 6,
              runSpacing: 6,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Icon(Icons.calendar_today_outlined, size: 15, color: p.muted),
                Text(
                  'Thời gian:',
                  style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: p.muted),
                ),
                for (final preset in const [
                  LogTimePreset.all,
                  LogTimePreset.today,
                  LogTimePreset.thisWeek,
                  LogTimePreset.thisMonth,
                  LogTimePreset.custom,
                ])
                  ChoiceChip(
                    key: ValueKey('reports_time_${preset.wire}'),
                    selected: _reportTimePreset == preset,
                    showCheckmark: false,
                    visualDensity: VisualDensity.compact,
                    label: Text(
                      preset == LogTimePreset.custom ? customLabel : preset.labelVi,
                      style: const TextStyle(fontSize: 11.5, fontWeight: FontWeight.w600),
                    ),
                    onSelected: (_) {
                      if (preset == LogTimePreset.custom) {
                        _pickReportDateRange();
                      } else {
                        setState(() => _reportTimePreset = preset);
                      }
                    },
                  ),
              ],
            ),
            const SizedBox(height: 10),
            if (isMobile) ...[
              searchField,
              const SizedBox(height: 8),
              Row(
                children: [
                  Expanded(child: typeDropdown),
                  const SizedBox(width: 8),
                  Expanded(child: statusDropdown),
                ],
              ),
              const SizedBox(height: 8),
              resetBtn,
            ] else
              Row(
                children: [
                  Expanded(flex: 4, child: searchField),
                  const SizedBox(width: 8),
                  Expanded(flex: 3, child: typeDropdown),
                  const SizedBox(width: 8),
                  Expanded(flex: 3, child: statusDropdown),
                  const SizedBox(width: 8),
                  resetBtn,
                ],
              ),
          ],
        ),
      ),
    );
  }

  Widget _buildReportsTab(BuildContext context, OperatorEngine eng, double width) {
    final p = AegisPalette.of(context);
    final isSplit = width >= 1000;
    final isMobile = width < 720;
    final pad = width < 640 ? 12.0 : 18.0;

    final filteredSos = eng.sosReports.where(_matchesReportFilter).toList();
    final filteredFacility = eng.facilityReports.where(_matchesReportFilter).toList();

    final sosColumn = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Icon(Icons.sos, color: p.semanticText(AegisColors.critical)),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                'Báo khẩn sinh mạng (SOS · ${filteredSos.length}/${eng.sosReports.length})',
                style: TextStyle(
                  fontSize: 15,
                  fontWeight: FontWeight.w800,
                  color: p.semanticText(AegisColors.critical),
                ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 10),
        if (filteredSos.isEmpty)
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: SizedBox(
                width: double.infinity,
                child: Text(
                  _hasReportFilters
                      ? 'Không có tín hiệu SOS nào khớp bộ lọc hiện tại.'
                      : 'Không có tín hiệu SOS khẩn cấp trong 30 phút qua.',
                  style: TextStyle(color: p.muted, fontSize: 13),
                ),
              ),
            ),
          )
        else
          ...filteredSos.map((r) => _buildReportCard(context, eng, r)),
      ],
    );

    final facilityColumn = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Icon(Icons.build_circle_outlined, color: p.semanticText(AegisColors.warning)),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                'Sự cố vận hành (Facility · ${filteredFacility.length}/${eng.facilityReports.length})',
                style: TextStyle(
                  fontSize: 15,
                  fontWeight: FontWeight.w800,
                  color: p.semanticText(AegisColors.warning),
                ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 10),
        if (filteredFacility.isEmpty)
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: SizedBox(
                width: double.infinity,
                child: Text(
                  _hasReportFilters
                      ? 'Không có báo cáo sự cố vận hành nào khớp bộ lọc hiện tại.'
                      : 'Chưa có báo cáo sự cố vận hành nào từ nhân viên.',
                  style: TextStyle(color: p.muted, fontSize: 13),
                ),
              ),
            ),
          )
        else
          ...filteredFacility.map((r) => _buildReportCard(context, eng, r)),
      ],
    );

    final filterBar = _buildReportsFilterBar(context, isMobile);

    if (isSplit) {
      return SingleChildScrollView(
        padding: EdgeInsets.all(pad),
        child: Align(
          alignment: Alignment.topCenter,
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 1560),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                filterBar,
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(child: sosColumn),
                    const SizedBox(width: 16),
                    Expanded(child: facilityColumn),
                  ],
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
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          filterBar,
          sosColumn,
          const SizedBox(height: 18),
          facilityColumn,
        ],
      ),
    );
  }

  Widget _buildReportCard(BuildContext context, OperatorEngine eng, FieldReport r) {
    final p = AegisPalette.of(context);
    final accent = r.isSos ? AegisColors.critical : AegisColors.forReportStatus(r.status);
    final okFg = p.semanticText(AegisColors.ok);
    return Card(
      margin: const EdgeInsets.only(bottom: 10),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(13),
        side: BorderSide(color: accent.withValues(alpha: p.isDark ? 0.55 : 0.4)),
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
                  style: TextStyle(color: p.muted, fontSize: 11.5),
                ),
              ],
            ),
            const SizedBox(height: 8),
            Text(
              'Khu vực: Tầng ${r.affectedFloor} · ${r.affectedZone}'
              '${r.affectedZoneLabel.isNotEmpty && r.affectedZoneLabel != r.affectedZone ? ' (${r.affectedZoneLabel})' : ''}'
              '${r.affectedAsset.isNotEmpty ? ' · ${r.affectedAsset}' : ''}',
              style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5, color: p.text),
            ),
            if (r.note.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(
                r.note,
                style: TextStyle(color: p.textSecondary, fontSize: 13, height: 1.4),
              ),
            ],
            if (r.operatorNote != null && r.operatorNote!.isNotEmpty) ...[
              const SizedBox(height: 8),
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(9),
                decoration: BoxDecoration(
                  color: AegisColors.ok.withValues(alpha: p.isDark ? 0.14 : 0.08),
                  borderRadius: BorderRadius.circular(8),
                  border: Border.all(color: AegisColors.ok.withValues(alpha: 0.4)),
                ),
                child: Text(
                  'Ghi chú xử lý (${r.updatedBy ?? 'Operator'}): ${r.operatorNote}',
                  style: TextStyle(color: okFg, fontSize: 12.5, fontWeight: FontWeight.w600),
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
                  style: FilledButton.styleFrom(
                    backgroundColor: AegisColors.ok,
                    foregroundColor: Colors.white,
                  ),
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
    ctrl.dispose();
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

  // ---- Tab 3: Quản trị (SYSTEM_ADMIN Full Account & Device Lifecycle) ------

  Widget _buildAdminTab(BuildContext context, OperatorEngine eng, double width) {
    final p = AegisPalette.of(context);
    if (!eng.isAdmin) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Text(
            'Tab Quản trị yêu cầu vai trò SYSTEM_ADMIN (tài khoản hiện tại không có quyền).',
            textAlign: TextAlign.center,
            style: TextStyle(color: p.muted),
          ),
        ),
      );
    }
    final ov = eng.overview;
    final isSplit = width >= 1040;
    final pad = width < 640 ? 12.0 : 18.0;
    final critFg = p.semanticText(AegisColors.critical);

    final onlineTotal = (ov['devicesOnline'] as num?)?.toInt() ??
        eng.devices.where((d) => d['online'] == true).length;
    final registeredTotal = (ov['devicesTotal'] as num?)?.toInt() ?? eng.devicesTotal;
    final visibleDevices = _devOnlyOnline
        ? eng.devices.where((d) => d['online'] == true).toList()
        : eng.devices;

    final kpiItems = [
      ('Thiết bị online', '$onlineTotal', AegisColors.ok),
      ('Cảnh báo đang chạy', '${ov['activeAlerts'] ?? 0}', AegisColors.critical),
      ('Người dùng', '${ov['users'] ?? eng.users.length}', AegisColors.info),
      ('Scoped Grants', '${ov['grants'] ?? eng.grants.length}', AegisColors.warning),
      ('Bản ghi Audit', '${ov['audit'] ?? eng.audit.length}', p.textSecondary),
    ];

    // Devices Management Card
    final devicesCard = Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            SizedBox(
              width: double.infinity,
              child: Wrap(
                spacing: 10,
                runSpacing: 8,
                crossAxisAlignment: WrapCrossAlignment.center,
                alignment: WrapAlignment.spaceBetween,
                children: [
                  Text(
                    _devOnlyOnline
                        ? 'Thiết bị đang trực tuyến (${visibleDevices.length})'
                        : 'Tất cả thiết bị (${visibleDevices.length} / $registeredTotal${eng.devicesTruncated ? ' · <=50KiB' : ''})',
                    style: TextStyle(fontWeight: FontWeight.w800, fontSize: 14.5, color: p.text),
                  ),
                  FilledButton.icon(
                    style: FilledButton.styleFrom(visualDensity: VisualDensity.compact),
                    onPressed: () => _openEnrollDeviceDialog(eng),
                    icon: const Icon(Icons.devices_outlined, size: 16),
                    label: const Text('+ Đăng ký thiết bị'),
                  ),
                ],
              ),
            ),
            const SizedBox(height: 10),
            Wrap(
              spacing: 8,
              runSpacing: 6,
              children: [
                ChoiceChip(
                  avatar: Icon(
                    Icons.circle,
                    size: 9,
                    color: _devOnlyOnline ? AegisColors.ok : p.muted,
                  ),
                  label: Text(
                    'Đang online ($onlineTotal)',
                    style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
                  ),
                  selected: _devOnlyOnline,
                  visualDensity: VisualDensity.compact,
                  onSelected: (_) {
                    if (_devOnlyOnline) return;
                    setState(() => _devOnlyOnline = true);
                    eng.refreshAdminDevices(
                      query: _devSearchCtrl.text,
                      floorNumber: _devFloorFilter > 0 ? _devFloorFilter : null,
                      onlyOnline: true,
                    );
                  },
                ),
                ChoiceChip(
                  label: Text(
                    'Tất cả ($registeredTotal)',
                    style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600),
                  ),
                  selected: !_devOnlyOnline,
                  visualDensity: VisualDensity.compact,
                  onSelected: (_) {
                    if (!_devOnlyOnline) return;
                    setState(() => _devOnlyOnline = false);
                    eng.refreshAdminDevices(
                      query: _devSearchCtrl.text,
                      floorNumber: _devFloorFilter > 0 ? _devFloorFilter : null,
                      onlyOnline: false,
                    );
                  },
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
                    onlyOnline: _devOnlyOnline,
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
                      onlyOnline: _devOnlyOnline,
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
            const SizedBox(height: 10),
            if (visibleDevices.isEmpty)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 14),
                child: Text(
                  _devOnlyOnline
                      ? 'Chưa có thiết bị nào đang trực tuyến. Bật app trên Windows/Mobile/ESP32 hoặc chọn "Tất cả" để xem thiết bị đã đăng ký.'
                      : 'Không có thiết bị nào khớp bộ lọc.',
                  style: TextStyle(color: p.muted, fontSize: 13),
                ),
              )
            else if (isSplit)
              ConstrainedBox(
                constraints: const BoxConstraints(maxHeight: 540),
                child: SingleChildScrollView(
                  child: Column(
                    children: visibleDevices.take(25).map((d) => _buildDeviceAdminRow(p, eng, d)).toList(),
                  ),
                ),
              )
            else
              ...visibleDevices.take(25).map((d) => _buildDeviceAdminRow(p, eng, d)),
          ],
        ),
      ),
    );

    // Users & Scoped Grants Management Card
    final usersGrantsCard = Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            SizedBox(
              width: double.infinity,
              child: Wrap(
                spacing: 8,
                runSpacing: 8,
                crossAxisAlignment: WrapCrossAlignment.center,
                alignment: WrapAlignment.spaceBetween,
                children: [
                  Text(
                    'Tài khoản người dùng (${eng.users.length})',
                    style: TextStyle(fontWeight: FontWeight.w800, fontSize: 14.5, color: p.text),
                  ),
                  Wrap(
                    spacing: 8,
                    runSpacing: 6,
                    children: [
                      FilledButton.icon(
                        style: FilledButton.styleFrom(visualDensity: VisualDensity.compact),
                        onPressed: () => _openCreateUserDialog(eng),
                        icon: const Icon(Icons.person_add_outlined, size: 16),
                        label: const Text('+ Tạo tài khoản'),
                      ),
                      OutlinedButton.icon(
                        style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                        onPressed: () => _openApproveGrantDialog(eng),
                        icon: const Icon(Icons.add_moderator_outlined, size: 16),
                        label: const Text('Cấp quyền phát'),
                      ),
                    ],
                  ),
                ],
              ),
            ),
            const SizedBox(height: 10),
            ...eng.users.map((u) {
              final uname = (u['username'] ?? '').toString();
              final role = (u['role'] ?? 'EMPLOYEE').toString();
              final userId = (u['userId'] ?? '').toString();
              final enabled = u['enabled'] == true;
              final isSelf = uname == eng.username;

              return Container(
                margin: const EdgeInsets.only(bottom: 6),
                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
                decoration: BoxDecoration(
                  color: p.bg,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: p.border),
                ),
                child: Row(
                  children: [
                    Expanded(
                      child: Wrap(
                        spacing: 8,
                        runSpacing: 4,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          Text(
                            uname,
                            style: TextStyle(
                              fontSize: 13.5,
                              fontWeight: FontWeight.w700,
                              color: enabled ? p.text : p.muted,
                              decoration: enabled ? null : TextDecoration.lineThrough,
                            ),
                          ),
                          AegisStatusBadge(
                            label: role,
                            color: _roleColor(role),
                            compact: true,
                          ),
                          if (isSelf)
                            Text(
                              '(bạn)',
                              style: TextStyle(fontSize: 11.5, color: p.muted),
                            ),
                        ],
                      ),
                    ),
                    PopupMenuButton<String>(
                      tooltip: 'Thao tác tài khoản',
                      icon: Icon(Icons.more_vert, size: 19, color: p.muted),
                      onSelected: (action) {
                        if (action == 'role') {
                          _openUpdateUserRoleDialog(eng, username: uname, currentRole: role);
                        } else if (action == 'reset_password') {
                          _openResetUserPasswordDialog(eng, username: uname, isSelf: isSelf);
                        } else if (action == 'toggle') {
                          eng.toggleUser(userId, !enabled);
                        }
                      },
                      itemBuilder: (_) => [
                        PopupMenuItem(
                          value: 'role',
                          enabled: !isSelf,
                          child: const ListTile(
                            dense: true,
                            contentPadding: EdgeInsets.zero,
                            leading: Icon(Icons.manage_accounts_outlined, size: 18),
                            title: Text('Đổi quyền'),
                          ),
                        ),
                        const PopupMenuItem(
                          value: 'reset_password',
                          child: ListTile(
                            dense: true,
                            contentPadding: EdgeInsets.zero,
                            leading: Icon(Icons.lock_reset_outlined, size: 18),
                            title: Text('Đặt lại mật khẩu'),
                          ),
                        ),
                        PopupMenuItem(
                          value: 'toggle',
                          enabled: !isSelf,
                          child: ListTile(
                            dense: true,
                            contentPadding: EdgeInsets.zero,
                            leading: Icon(
                              enabled ? Icons.block_outlined : Icons.check_circle_outline,
                              size: 18,
                            ),
                            title: Text(enabled ? 'Khóa tài khoản' : 'Mở khóa tài khoản'),
                          ),
                        ),
                      ],
                    ),
                    Switch(
                      value: enabled,
                      onChanged: isSelf ? null : (v) => eng.toggleUser(userId, v),
                    ),
                  ],
                ),
              );
            }),
            if (eng.grants.isNotEmpty) ...[
              const Divider(height: 22),
              Text(
                'Phân quyền phát theo phạm vi (Scoped Grants · ${eng.grants.length})',
                style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13, color: p.textSecondary),
              ),
              const SizedBox(height: 6),
              ...eng.grants.map((g) => ListTile(
                    dense: true,
                    contentPadding: const EdgeInsets.symmetric(horizontal: 6),
                    title: Text(
                      '${g['username']} · ${g['scope']} · '
                      '${g['floorNumber'] != null ? 'Tầng ${g['floorNumber']}' : 'Toàn tòa nhà'}',
                      style: TextStyle(fontSize: 13, color: p.text),
                    ),
                    trailing: TextButton(
                      onPressed: () => eng.revokeGrant(g['grantId'].toString()),
                      child: Text('Thu hồi', style: TextStyle(color: critFg)),
                    ),
                  )),
            ],
          ],
        ),
      ),
    );

    // Clean shortcut card jumping directly to the dedicated full-screen Nhật ký tab
    final headHash = eng.latestAuditHeadHash;
    final shortHead = headHash != null && headHash.length > 14
        ? '${headHash.substring(0, 14)}…'
        : headHash;
    final chainVer = eng.auditVerification;
    final auditDisclosure = Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Row(
          children: [
            Container(
              padding: const EdgeInsets.all(9),
              decoration: BoxDecoration(
                color: (chainVer?.valid == false ? AegisColors.critical : AegisColors.ok)
                    .withValues(alpha: p.isDark ? 0.18 : 0.1),
                borderRadius: BorderRadius.circular(10),
              ),
              child: Icon(
                Icons.receipt_long_outlined,
                color: p.semanticText(
                  chainVer?.valid == false ? AegisColors.critical : AegisColors.ok,
                ),
                size: 20,
              ),
            ),
            const SizedBox(width: 12),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'Nhật ký kiểm toán & Audit Hash SHA-256',
                    style: TextStyle(fontWeight: FontWeight.w800, fontSize: 13.5, color: p.text),
                  ),
                  const SizedBox(height: 3),
                  Text(
                    shortHead != null
                        ? '${eng.auditTotal > 0 ? eng.auditTotal : eng.audit.length} bản ghi · head $shortHead · Xem tới 1.000 dòng có tô màu & chú thích'
                        : 'Xem tới 1.000 dòng có tô màu, chú thích tiếng Việt và kiểm tra SHA-256',
                    style: TextStyle(fontSize: 12, color: p.muted),
                  ),
                ],
              ),
            ),
            const SizedBox(width: 10),
            FilledButton.tonalIcon(
              onPressed: () => _tabs.animateTo(4),
              icon: const Icon(Icons.open_in_new_rounded, size: 15),
              label: const Text('Mở tab Nhật ký'),
            ),
          ],
        ),
      ),
    );

    return SingleChildScrollView(
      padding: EdgeInsets.all(pad),
      child: Align(
        alignment: Alignment.topCenter,
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 1560),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              // Clean Admin Header Strip with danger-outlined Reset Database action
              SizedBox(
                width: double.infinity,
                child: Wrap(
                  spacing: 10,
                  runSpacing: 8,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  alignment: WrapAlignment.spaceBetween,
                  children: [
                    Text(
                      'Quản trị hệ thống (SYSTEM_ADMIN)',
                      style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800, color: p.text),
                    ),
                    Wrap(
                      spacing: 8,
                      runSpacing: 6,
                      children: [
                        OutlinedButton.icon(
                          style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                          onPressed: () => eng.refreshAdminAll(
                            deviceQuery: _devSearchCtrl.text,
                            deviceFloor: _devFloorFilter > 0 ? _devFloorFilter : null,
                            onlyOnline: _devOnlyOnline,
                          ),
                          icon: const Icon(Icons.refresh, size: 16),
                          label: const Text('Tải lại'),
                        ),
                        OutlinedButton.icon(
                          style: OutlinedButton.styleFrom(
                            visualDensity: VisualDensity.compact,
                            foregroundColor: critFg,
                            side: BorderSide(color: AegisColors.critical.withValues(alpha: 0.55)),
                          ),
                          onPressed: () => _openResetDatabaseDialog(eng),
                          icon: const Icon(Icons.delete_sweep_outlined, size: 16),
                          label: const Text('Xóa sạch DB'),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 12),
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
                          const SizedBox(height: 12),
                          auditDisclosure,
                        ],
                      ),
                    ),
                  ],
                )
              else ...[
                usersGrantsCard,
                const SizedBox(height: 12),
                devicesCard,
                const SizedBox(height: 12),
                auditDisclosure,
              ],
              const SizedBox(height: 16),
              OffsiteConfigCard(engine: eng),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildDeviceAdminRow(AegisPalette p, OperatorEngine eng, Map<String, dynamic> d) {
    final enabled = d['enabled'] == true;
    final online = d['online'] == true;
    final deviceCode = (d['deviceCode'] ?? '').toString();
    final deviceId = (d['deviceId'] ?? '').toString();
    final floor = (d['floorNumber'] as num?)?.toInt() ?? 0;
    final zone = (d['zoneCode'] ?? '').toString();
    final isBeacon = (d['deviceKind'] ?? '').toString() == 'SENSOR_BEACON' ||
        isHardwareBeaconCode(deviceCode);
    final beaconFg = p.semanticText(AegisColors.warning);

    return Container(
      margin: const EdgeInsets.only(bottom: 6),
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
      decoration: BoxDecoration(
        color: online
            ? AegisColors.ok.withValues(alpha: p.isDark ? 0.14 : 0.08)
            : p.bg,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(
          color: online
              ? AegisColors.ok.withValues(alpha: 0.55)
              : p.border,
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                isBeacon ? Icons.sensors : Icons.circle,
                size: isBeacon ? 14 : 9,
                color: online ? AegisColors.ok : p.muted,
              ),
              const SizedBox(width: 9),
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
                          '$deviceCode · Tầng $floor · $zone',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(
                            fontWeight: FontWeight.w700,
                            fontSize: 13,
                            color: enabled ? p.text : p.muted,
                            decoration: enabled ? null : TextDecoration.lineThrough,
                          ),
                        ),
                        if (online)
                          AegisStatusBadge(
                            label: 'ONLINE',
                            color: AegisColors.ok,
                            compact: true,
                          ),
                        Container(
                          padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 1.5),
                          decoration: BoxDecoration(
                            color: isBeacon
                                ? AegisColors.warning.withValues(alpha: p.isDark ? 0.22 : 0.14)
                                : p.surfaceHigh,
                            borderRadius: BorderRadius.circular(999),
                            border: Border.all(
                              color: isBeacon
                                  ? AegisColors.warning.withValues(alpha: 0.45)
                                  : p.border,
                            ),
                          ),
                          child: Text(
                            isBeacon ? 'Cảm biến ESP32' : 'Máy trạm',
                            style: TextStyle(
                              fontSize: 10.5,
                              fontWeight: FontWeight.w700,
                              color: isBeacon ? beaconFg : p.muted,
                            ),
                          ),
                        ),
                      ],
                    ),
                    Text(
                      '${d['zoneLabel'] ?? ''} · ${online ? 'Đang kết nối' : 'Ngoại tuyến'}',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 11.5,
                        color: online ? p.semanticText(AegisColors.ok) : p.muted,
                        fontWeight: online ? FontWeight.w600 : FontWeight.w400,
                      ),
                    ),
                  ],
                ),
              ),
              Tooltip(
                message: enabled ? 'Khóa thiết bị' : 'Mở khóa thiết bị',
                child: Switch(
                  value: enabled,
                  onChanged: (v) => eng.toggleDevice(deviceId, v),
                ),
              ),
            ],
          ),
          const SizedBox(height: 6),
          Wrap(
            spacing: 6,
            runSpacing: 6,
            children: [
              Tooltip(
                message: online
                    ? 'Chạy tự kiểm tra linh kiện phần cứng từ xa'
                    : 'Thiết bị đang offline',
                child: OutlinedButton.icon(
                  style: OutlinedButton.styleFrom(
                    visualDensity: VisualDensity.compact,
                    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                  ),
                  onPressed: online
                      ? () => _openDeviceHwTestDialog(
                            eng,
                            deviceCode: deviceCode,
                            locationLabel: 'Tầng $floor · $zone',
                          )
                      : null,
                  icon: const Icon(Icons.memory_outlined, size: 15),
                  label: const Text('Test mạch', style: TextStyle(fontSize: 12)),
                ),
              ),
              Tooltip(
                message: 'Xoay secret thiết bị',
                child: OutlinedButton.icon(
                  style: OutlinedButton.styleFrom(
                    visualDensity: VisualDensity.compact,
                    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                  ),
                  onPressed: () => _openRotateDeviceSecretDialog(
                    eng,
                    deviceCode: deviceCode,
                    floorNumber: floor,
                    zoneCode: zone,
                  ),
                  icon: Icon(Icons.key_outlined, size: 15, color: p.brand),
                  label: const Text('Xoay secret', style: TextStyle(fontSize: 12)),
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }

  // ---- Admin Modal Dialog Flows (All Lifecycle & Hardware Ops) -------------

  Future<void> _openResetDatabaseDialog(OperatorEngine eng) async {
    final selection = await showDialog<ResetDatabaseSelection>(
      context: context,
      builder: (_) => const ResetDatabaseDialog(),
    );
    if (selection == null) return;
    final res = await eng.resetDatabase(
      mode: selection.mode,
      confirm: selection.confirm,
    );
    if (!mounted) return;
    final ok = res['ok'] == true;
    final head = (res['auditHeadHash'] ?? '').toString();
    final shortHead = head.length > 12 ? '${head.substring(0, 12)}…' : head;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        duration: const Duration(seconds: 5),
        content: Text(
          ok
              ? '✓ Đã xóa sạch DB (${res['mode']}): ${res['usersCount']} user, ${res['devicesCount']} thiết bị${shortHead.isNotEmpty ? ' · Audit $shortHead' : ''}'
              : 'Xóa sạch DB thất bại: ${res['message'] ?? res['code']}',
        ),
      ),
    );
  }

  Future<void> _openDeviceHwTestDialog(
    OperatorEngine eng, {
    required String deviceCode,
    required String locationLabel,
  }) async {
    await showDialog<void>(
      context: context,
      builder: (_) => DeviceHwTestDialog(
        deviceCode: deviceCode,
        locationLabel: locationLabel,
        onRunTest: (component) => eng.runDeviceHwTest(
          deviceCode: deviceCode,
          component: component,
        ),
      ),
    );
  }

  Future<void> _openCreateUserDialog(OperatorEngine eng) async {
    final form = await showDialog<_CreateUserFormData>(
      context: context,
      builder: (_) => const _CreateUserDialog(),
    );
    if (form == null) return;
    final res = await eng.createUser(
      username: form.username,
      role: form.role,
      password: form.password,
      autoGrant: form.autoGrant,
      floorNumber: form.floorNumber,
    );
    if (!mounted) return;
    if (res['ok'] == true) {
      final oneTime = OperatorEngine.extractOneTimeCredential(res);
      if (oneTime != null) {
        await _showOneTimePasswordDialog(
          title: 'Đã tạo tài khoản ${form.username}',
          username: form.username,
          role: form.role,
          oneTimePassword: oneTime,
        );
      } else {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('Đã tạo tài khoản ${form.username} (${form.role}).')),
        );
      }
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Tạo tài khoản thất bại: ${res['message'] ?? res['code']}')),
      );
    }
  }

  Future<void> _openUpdateUserRoleDialog(
    OperatorEngine eng, {
    required String username,
    required String currentRole,
  }) async {
    final form = await showDialog<_UpdateRoleFormData>(
      context: context,
      builder: (_) => _UpdateUserRoleDialog(username: username, currentRole: currentRole),
    );
    if (form == null) return;
    final res = await eng.updateUserRole(
      username: username,
      role: form.role,
      autoGrant: form.autoGrant,
      floorNumber: form.floorNumber,
    );
    if (!mounted) return;
    final ok = res['ok'] == true;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          ok
              ? 'Đã đổi quyền $username → ${form.role} (đã xóa ${res['clearedGrants'] ?? 0} grant không tương thích).'
              : 'Đổi quyền thất bại: ${res['message'] ?? res['code']}',
        ),
      ),
    );
  }

  Future<void> _openResetUserPasswordDialog(
    OperatorEngine eng, {
    required String username,
    required bool isSelf,
  }) async {
    final customPassword = await showDialog<String?>(
      context: context,
      builder: (_) => _ResetPasswordDialog(username: username, isSelf: isSelf),
    );
    // null means dismissed/cancelled; empty string '' means auto-generate; non-empty means custom
    if (customPassword == null) return;
    final res = await eng.resetUserPassword(
      username: username,
      password: customPassword.isEmpty ? null : customPassword,
    );
    if (!mounted) return;
    if (res['ok'] == true) {
      final oneTime = OperatorEngine.extractOneTimeCredential(res);
      if (oneTime != null) {
        await _showOneTimePasswordDialog(
          title: 'Đã đặt lại mật khẩu cho $username',
          username: username,
          oneTimePassword: oneTime,
        );
      } else {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('Đã đặt lại mật khẩu mới cho $username (các phiên cũ đã bị ngắt).')),
        );
      }
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Đặt lại mật khẩu thất bại: ${res['message'] ?? res['code']}')),
      );
    }
  }

  Future<void> _showOneTimePasswordDialog({
    required String title,
    required String username,
    required String oneTimePassword,
    String? role,
  }) async {
    final p = AegisPalette.of(context);
    final warnFg = p.semanticText(AegisColors.warning);
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Row(
          children: [
            Icon(Icons.vpn_key_outlined, color: p.semanticText(AegisColors.ok), size: 22),
            const SizedBox(width: 8),
            Expanded(child: Text(title, style: const TextStyle(fontSize: 16.5, fontWeight: FontWeight.w800))),
          ],
        ),
        content: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 420),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'Mật khẩu 1 lần này CHỈ HIỂN THỊ DUY NHẤT LẦN NÀY và không lưu dạng rõ trong cơ sở dữ liệu.',
                style: TextStyle(color: warnFg, fontSize: 12.5, fontWeight: FontWeight.w600, height: 1.4),
              ),
              const SizedBox(height: 12),
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: p.surfaceHigh,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: p.borderStrong),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'Tài khoản: $username${role != null ? ' ($role)' : ''}',
                      style: TextStyle(fontSize: 12.5, color: p.muted, fontWeight: FontWeight.w600),
                    ),
                    const SizedBox(height: 6),
                    SelectableText(
                      oneTimePassword,
                      style: TextStyle(
                        fontFamily: 'monospace',
                        fontSize: 15,
                        fontWeight: FontWeight.w800,
                        color: p.text,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        actions: [
          TextButton.icon(
            onPressed: () {
              Clipboard.setData(ClipboardData(text: oneTimePassword));
              ScaffoldMessenger.of(ctx).showSnackBar(
                const SnackBar(content: Text('Đã sao chép mật khẩu 1 lần vào bộ nhớ tạm.')),
              );
            },
            icon: const Icon(Icons.copy, size: 16),
            label: const Text('Sao chép mật khẩu'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('Đã lưu lại'),
          ),
        ],
      ),
    );
  }

  Future<void> _openEnrollDeviceDialog(OperatorEngine eng) async {
    final form = await showDialog<_EnrollDeviceFormData>(
      context: context,
      builder: (_) => const _EnrollDeviceDialog(),
    );
    if (form == null) return;
    final res = await eng.enrollDevice(
      deviceCode: form.deviceCode,
      floorNumber: form.floorNumber,
      zoneCode: form.zoneCode,
      secret: form.secret,
    );
    if (!mounted) return;
    if (res['ok'] == true) {
      final oneTime = OperatorEngine.extractOneTimeCredential(res);
      final effectiveSecret = oneTime ?? form.secret ?? '';
      await _showDeviceQrShareDialog(
        eng: eng,
        title: 'Đã đăng ký ${form.deviceCode}',
        deviceCode: form.deviceCode,
        secret: effectiveSecret,
        generated: oneTime != null,
        locationNote: 'Tầng ${form.floorNumber} · ${form.zoneCode}',
      );
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Đăng ký thiết bị thất bại: ${res['message'] ?? res['code']}')),
      );
    }
  }

  Future<void> _openRotateDeviceSecretDialog(
    OperatorEngine eng, {
    required String deviceCode,
    required int floorNumber,
    required String zoneCode,
  }) async {
    final customSecret = await showDialog<String?>(
      context: context,
      builder: (_) => _RotateDeviceSecretDialog(deviceCode: deviceCode),
    );
    if (customSecret == null) return;
    final res = await eng.rotateDeviceSecret(
      deviceCode: deviceCode,
      secret: customSecret.isEmpty ? null : customSecret,
    );
    if (!mounted) return;
    if (res['ok'] == true) {
      final oneTime = OperatorEngine.extractOneTimeCredential(res);
      final effectiveSecret = oneTime ?? customSecret;
      await _showDeviceQrShareDialog(
        eng: eng,
        title: 'Đã xoay secret: $deviceCode',
        deviceCode: deviceCode,
        secret: effectiveSecret,
        generated: oneTime != null,
        locationNote: 'Tầng $floorNumber · $zoneCode (phiên cũ đã bị ngắt tức thời)',
      );
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Xoay secret thất bại: ${res['message'] ?? res['code']}')),
      );
    }
  }

  Future<void> _showDeviceQrShareDialog({
    required OperatorEngine eng,
    required String title,
    required String deviceCode,
    required String secret,
    required bool generated,
    required String locationNote,
  }) async {
    final activeHost = _activeHostForMagicLink(eng);
    final nativeQr = OnboardingQrPayload(
      host: activeHost,
      port: eng.port,
      serverId: eng.buildingId,
      deviceCode: deviceCode,
      secret: secret,
      profileName: 'AEGIS ($activeHost)',
    );
    final webMagicLink = OperatorEngine.buildWebClientMagicLink(
      host: activeHost,
      deviceCode: deviceCode,
      secret: secret,
    );
    final secretLabel = generated ? 'One-time Secret (chỉ hiện 1 lần)' : 'Secret tùy chỉnh';

    await showDialog<void>(
      context: context,
      builder: (_) => QrShareDialog(
        title: title,
        primaryTabLabel: 'Web Client (Trình duyệt)',
        subtitle:
            'Quét bằng camera điện thoại để mở ngay Web Client và tự động đăng nhập (không cần cài app):',
        payload: webMagicLink,
        copyLabel: 'Sao chép Magic Link',
        extraLines: [
          'Web Client URL: http://$activeHost:9445/client',
          'Device Code: $deviceCode',
          '$secretLabel: $secret',
          'Vị trí: $locationNote',
        ],
        secondaryTabLabel: 'App Native (JSON)',
        secondarySubtitle:
            'Quét hoặc sao chép JSON vào ứng dụng AEGIS-EBS Native trên Windows / macOS / Android / iOS:',
        secondaryPayload: nativeQr.encode(),
        secondaryCopyLabel: 'Sao chép JSON',
        secondaryExtraLines: [
          'Server TLS: $activeHost:${eng.port}',
          'Device Code: $deviceCode',
          '$secretLabel: $secret',
          'Vị trí: $locationNote',
        ],
        initialTabIndex: 0,
      ),
    );
  }

  Future<void> _openApproveGrantDialog(OperatorEngine eng) async {
    final userCtrl = TextEditingController(text: 'floor7');
    var floor = 5;
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setS) => AlertDialog(
          title: const Text('Cấp quyền phát theo phạm vi'),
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
    final username = userCtrl.text.trim();
    userCtrl.dispose();
    if (ok == true && username.isNotEmpty) {
      final msg = await eng.approveGrant(
        username: username,
        floorNumber: floor > 0 ? floor : null,
      );
      if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg)));
    }
  }
}

// ---- Reusable Admin Lifecycle Modal Widgets --------------------------------

class _CreateUserFormData {
  const _CreateUserFormData({
    required this.username,
    required this.role,
    this.password,
    this.autoGrant = false,
    this.floorNumber,
  });

  final String username;
  final String role;
  final String? password;
  final bool autoGrant;
  final int? floorNumber;
}

class _CreateUserDialog extends StatefulWidget {
  const _CreateUserDialog();

  @override
  State<_CreateUserDialog> createState() => _CreateUserDialogState();
}

class _CreateUserDialogState extends State<_CreateUserDialog> {
  final _usernameCtrl = TextEditingController();
  final _passwordCtrl = TextEditingController();
  String _role = 'FLOOR_MANAGER';
  bool _autoGrant = true;
  int _floor = 5;
  bool _obscure = true;
  String? _error;

  static const _roles = [
    ('SYSTEM_ADMIN', 'SYSTEM_ADMIN — Quản trị hệ thống'),
    ('SECURITY_OPERATOR', 'SECURITY_OPERATOR — Trực ban toàn tòa nhà'),
    ('FLOOR_MANAGER', 'FLOOR_MANAGER — Quản lý tầng'),
    ('EMPLOYEE', 'EMPLOYEE — Nhân viên'),
  ];

  bool get _supportsAutoGrant => _role == 'SECURITY_OPERATOR' || _role == 'FLOOR_MANAGER';

  @override
  void dispose() {
    _usernameCtrl.dispose();
    _passwordCtrl.dispose();
    super.dispose();
  }

  void _submit() {
    final user = _usernameCtrl.text.trim();
    if (!RegExp(r'^[A-Za-z0-9._-]{3,48}$').hasMatch(user)) {
      setState(() => _error = 'Username phải từ 3–48 ký tự (chữ, số, dấu ., _, -).');
      return;
    }
    final pwd = _passwordCtrl.text;
    if (pwd.trim().isNotEmpty && (pwd.length < 8 || pwd.length > 128)) {
      setState(() => _error = 'Mật khẩu tùy chỉnh phải từ 8–128 ký tự (hoặc để trống để tự sinh).');
      return;
    }
    Navigator.of(context).pop(_CreateUserFormData(
      username: user,
      role: _role,
      password: pwd.trim().isEmpty ? null : pwd,
      autoGrant: _supportsAutoGrant ? _autoGrant : false,
      floorNumber: (_role == 'FLOOR_MANAGER' && _autoGrant) ? _floor : null,
    ));
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final dialogW = math.min(440.0, math.max(270.0, MediaQuery.sizeOf(context).width - 48));

    return AlertDialog(
      title: const Text('Tạo tài khoản mới'),
      content: SizedBox(
        width: dialogW,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              TextField(
                controller: _usernameCtrl,
                autofocus: true,
                decoration: const InputDecoration(
                  labelText: 'Tên đăng nhập (username)',
                  hintText: 'VD: floor5.lead',
                ),
              ),
              const SizedBox(height: 12),
              DropdownButtonFormField<String>(
                isExpanded: true,
                initialValue: _role,
                decoration: const InputDecoration(labelText: 'Vai trò (Role)'),
                items: _roles
                    .map((r) => DropdownMenuItem(
                          value: r.$1,
                          child: Text(r.$2, overflow: TextOverflow.ellipsis),
                        ))
                    .toList(),
                onChanged: (v) => setState(() => _role = v ?? 'EMPLOYEE'),
              ),
              const SizedBox(height: 12),
              TextField(
                controller: _passwordCtrl,
                obscureText: _obscure,
                decoration: InputDecoration(
                  labelText: 'Mật khẩu (≥8 ký tự, để trống để tự sinh)',
                  suffixIcon: IconButton(
                    icon: Icon(_obscure ? Icons.visibility_outlined : Icons.visibility_off_outlined),
                    onPressed: () => setState(() => _obscure = !_obscure),
                  ),
                ),
              ),
              if (_supportsAutoGrant) ...[
                const SizedBox(height: 8),
                CheckboxListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  controlAffinity: ListTileControlAffinity.leading,
                  value: _autoGrant,
                  onChanged: (v) => setState(() => _autoGrant = v ?? false),
                  title: Text(
                    _role == 'SECURITY_OPERATOR'
                        ? 'Tự động cấp quyền phát toàn tòa nhà'
                        : 'Tự động cấp quyền phát theo tầng',
                    style: TextStyle(fontSize: 13, color: p.text),
                  ),
                ),
                if (_role == 'FLOOR_MANAGER' && _autoGrant) ...[
                  const SizedBox(height: 6),
                  DropdownButtonFormField<int>(
                    isExpanded: true,
                    initialValue: _floor,
                    decoration: const InputDecoration(isDense: true, labelText: 'Tầng phụ trách'),
                    items: [
                      for (var i = 1; i <= 10; i++)
                        DropdownMenuItem(value: i, child: Text('Tầng $i')),
                    ],
                    onChanged: (v) => setState(() => _floor = v ?? 5),
                  ),
                ],
              ],
              if (_error != null) ...[
                const SizedBox(height: 10),
                Text(
                  _error!,
                  style: TextStyle(
                    color: p.semanticText(AegisColors.critical),
                    fontSize: 12.5,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.of(context).pop(), child: const Text('Hủy')),
        FilledButton(onPressed: _submit, child: const Text('Tạo tài khoản')),
      ],
    );
  }
}

class _UpdateRoleFormData {
  const _UpdateRoleFormData({
    required this.role,
    this.autoGrant = false,
    this.floorNumber,
  });

  final String role;
  final bool autoGrant;
  final int? floorNumber;
}

class _UpdateUserRoleDialog extends StatefulWidget {
  const _UpdateUserRoleDialog({
    required this.username,
    required this.currentRole,
  });

  final String username;
  final String currentRole;

  @override
  State<_UpdateUserRoleDialog> createState() => _UpdateUserRoleDialogState();
}

class _UpdateUserRoleDialogState extends State<_UpdateUserRoleDialog> {
  late String _role;
  bool _autoGrant = true;
  int _floor = 5;

  static const _roles = [
    'SYSTEM_ADMIN',
    'SECURITY_OPERATOR',
    'FLOOR_MANAGER',
    'EMPLOYEE',
  ];

  bool get _supportsAutoGrant => _role == 'SECURITY_OPERATOR' || _role == 'FLOOR_MANAGER';

  @override
  void initState() {
    super.initState();
    _role = _roles.contains(widget.currentRole) ? widget.currentRole : 'EMPLOYEE';
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final dialogW = math.min(420.0, math.max(270.0, MediaQuery.sizeOf(context).width - 48));

    return AlertDialog(
      title: Text('Đổi quyền: ${widget.username}'),
      content: SizedBox(
        width: dialogW,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'Vai trò hiện tại: ${widget.currentRole}. Các quyền phát (grants) không tương thích sẽ tự động bị thu hồi và phiên đăng nhập cũ sẽ bị ngắt.',
                style: TextStyle(fontSize: 12.5, color: p.muted, height: 1.4),
              ),
              const SizedBox(height: 12),
              DropdownButtonFormField<String>(
                isExpanded: true,
                initialValue: _role,
                decoration: const InputDecoration(labelText: 'Vai trò mới'),
                items: _roles.map((r) => DropdownMenuItem(value: r, child: Text(r))).toList(),
                onChanged: (v) => setState(() => _role = v ?? 'EMPLOYEE'),
              ),
              if (_supportsAutoGrant) ...[
                const SizedBox(height: 8),
                CheckboxListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  controlAffinity: ListTileControlAffinity.leading,
                  value: _autoGrant,
                  onChanged: (v) => setState(() => _autoGrant = v ?? false),
                  title: Text(
                    _role == 'SECURITY_OPERATOR'
                        ? 'Cấp quyền phát toàn tòa nhà'
                        : 'Cấp quyền phát theo tầng',
                    style: TextStyle(fontSize: 13, color: p.text),
                  ),
                ),
                if (_role == 'FLOOR_MANAGER' && _autoGrant) ...[
                  const SizedBox(height: 6),
                  DropdownButtonFormField<int>(
                    isExpanded: true,
                    initialValue: _floor,
                    decoration: const InputDecoration(isDense: true, labelText: 'Tầng phụ trách'),
                    items: [
                      for (var i = 1; i <= 10; i++)
                        DropdownMenuItem(value: i, child: Text('Tầng $i')),
                    ],
                    onChanged: (v) => setState(() => _floor = v ?? 5),
                  ),
                ],
              ],
            ],
          ),
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.of(context).pop(), child: const Text('Hủy')),
        FilledButton(
          onPressed: () => Navigator.of(context).pop(_UpdateRoleFormData(
            role: _role,
            autoGrant: _supportsAutoGrant ? _autoGrant : false,
            floorNumber: (_role == 'FLOOR_MANAGER' && _autoGrant) ? _floor : null,
          )),
          child: const Text('Lưu quyền mới'),
        ),
      ],
    );
  }
}

class _ResetPasswordDialog extends StatefulWidget {
  const _ResetPasswordDialog({
    required this.username,
    required this.isSelf,
  });

  final String username;
  final bool isSelf;

  @override
  State<_ResetPasswordDialog> createState() => _ResetPasswordDialogState();
}

class _ResetPasswordDialogState extends State<_ResetPasswordDialog> {
  final _passCtrl = TextEditingController();
  bool _obscure = true;
  String? _error;

  @override
  void dispose() {
    _passCtrl.dispose();
    super.dispose();
  }

  void _submit() {
    final pwd = _passCtrl.text;
    if (pwd.trim().isNotEmpty && (pwd.length < 8 || pwd.length > 128)) {
      setState(() => _error = 'Mật khẩu mới phải từ 8–128 ký tự (hoặc để trống để tự sinh).');
      return;
    }
    Navigator.of(context).pop(pwd.trim().isEmpty ? '' : pwd);
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final dialogW = math.min(420.0, math.max(270.0, MediaQuery.sizeOf(context).width - 48));

    return AlertDialog(
      title: Text('Đặt lại mật khẩu: ${widget.username}'),
      content: SizedBox(
        width: dialogW,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              widget.isSelf
                  ? 'Lưu ý: Bạn đang đặt lại mật khẩu của chính mình — phiên TLS hiện tại sẽ đóng ngay sau khi đổi.'
                  : 'Mọi phiên đang hoạt động của ${widget.username} sẽ bị ngắt ngay lập tức.',
              style: TextStyle(fontSize: 12.5, color: p.muted, height: 1.4),
            ),
            const SizedBox(height: 12),
            TextField(
              controller: _passCtrl,
              obscureText: _obscure,
              decoration: InputDecoration(
                labelText: 'Mật khẩu mới (≥8 ký tự, để trống để tự sinh)',
                suffixIcon: IconButton(
                  icon: Icon(_obscure ? Icons.visibility_outlined : Icons.visibility_off_outlined),
                  onPressed: () => setState(() => _obscure = !_obscure),
                ),
              ),
            ),
            if (_error != null) ...[
              const SizedBox(height: 10),
              Text(
                _error!,
                style: TextStyle(
                  color: p.semanticText(AegisColors.critical),
                  fontSize: 12.5,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ],
          ],
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.of(context).pop(), child: const Text('Hủy')),
        FilledButton(onPressed: _submit, child: const Text('Đặt lại mật khẩu')),
      ],
    );
  }
}

class _EnrollDeviceFormData {
  const _EnrollDeviceFormData({
    required this.deviceCode,
    required this.floorNumber,
    required this.zoneCode,
    this.secret,
  });

  final String deviceCode;
  final int floorNumber;
  final String zoneCode;
  final String? secret;
}

class _EnrollDeviceDialog extends StatefulWidget {
  const _EnrollDeviceDialog();

  @override
  State<_EnrollDeviceDialog> createState() => _EnrollDeviceDialogState();
}

class _EnrollDeviceDialogState extends State<_EnrollDeviceDialog> {
  final _codeCtrl = TextEditingController(text: 'DEV-A-F05-B-99');
  final _zoneCtrl = TextEditingController(text: 'F05-B');
  final _secretCtrl = TextEditingController();
  int _floor = 5;
  bool _obscure = true;
  String? _error;

  @override
  void dispose() {
    _codeCtrl.dispose();
    _zoneCtrl.dispose();
    _secretCtrl.dispose();
    super.dispose();
  }

  void _submit() {
    final code = _codeCtrl.text.trim();
    final zone = _zoneCtrl.text.trim();
    final sec = _secretCtrl.text;
    if (code.isEmpty || zone.isEmpty) {
      setState(() => _error = 'Vui lòng nhập đầy đủ Mã thiết bị và Mã Zone.');
      return;
    }
    if (sec.trim().isNotEmpty && (sec.length < 8 || sec.length > 128)) {
      setState(() => _error = 'Secret tùy chỉnh phải từ 8–128 ký tự (hoặc để trống để tự sinh).');
      return;
    }
    Navigator.of(context).pop(_EnrollDeviceFormData(
      deviceCode: code,
      floorNumber: _floor,
      zoneCode: zone,
      secret: sec.trim().isEmpty ? null : sec,
    ));
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final dialogW = math.min(430.0, math.max(270.0, MediaQuery.sizeOf(context).width - 48));

    return AlertDialog(
      title: const Text('Đăng ký thiết bị mới'),
      content: SizedBox(
        width: dialogW,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              TextField(
                controller: _codeCtrl,
                decoration: const InputDecoration(labelText: 'Mã thiết bị (Device Code)'),
              ),
              const SizedBox(height: 10),
              DropdownButtonFormField<int>(
                isExpanded: true,
                initialValue: _floor,
                decoration: const InputDecoration(labelText: 'Tầng'),
                items: [
                  for (var i = 1; i <= 10; i++)
                    DropdownMenuItem(value: i, child: Text('Tầng $i')),
                ],
                onChanged: (v) {
                  setState(() {
                    _floor = v ?? 5;
                    _zoneCtrl.text = 'F${_floor.toString().padLeft(2, '0')}-A';
                  });
                },
              ),
              const SizedBox(height: 10),
              TextField(
                controller: _zoneCtrl,
                decoration: const InputDecoration(labelText: 'Mã Zone (VD: F05-B)'),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: _secretCtrl,
                obscureText: _obscure,
                decoration: InputDecoration(
                  labelText: 'Secret tùy chỉnh (≥8 ký tự, trống = tự sinh)',
                  suffixIcon: IconButton(
                    icon: Icon(_obscure ? Icons.visibility_outlined : Icons.visibility_off_outlined),
                    onPressed: () => setState(() => _obscure = !_obscure),
                  ),
                ),
              ),
              if (_error != null) ...[
                const SizedBox(height: 10),
                Text(
                  _error!,
                  style: TextStyle(
                    color: p.semanticText(AegisColors.critical),
                    fontSize: 12.5,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.of(context).pop(), child: const Text('Hủy')),
        FilledButton(onPressed: _submit, child: const Text('Đăng ký & Hiện QR')),
      ],
    );
  }
}

class _RotateDeviceSecretDialog extends StatefulWidget {
  const _RotateDeviceSecretDialog({required this.deviceCode});

  final String deviceCode;

  @override
  State<_RotateDeviceSecretDialog> createState() => _RotateDeviceSecretDialogState();
}

class _RotateDeviceSecretDialogState extends State<_RotateDeviceSecretDialog> {
  final _secretCtrl = TextEditingController();
  bool _obscure = true;
  String? _error;

  @override
  void dispose() {
    _secretCtrl.dispose();
    super.dispose();
  }

  void _submit() {
    final sec = _secretCtrl.text;
    if (sec.trim().isNotEmpty && (sec.length < 8 || sec.length > 128)) {
      setState(() => _error = 'Secret mới phải từ 8–128 ký tự (hoặc để trống để tự sinh).');
      return;
    }
    Navigator.of(context).pop(sec.trim().isEmpty ? '' : sec);
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final dialogW = math.min(420.0, math.max(270.0, MediaQuery.sizeOf(context).width - 48));

    return AlertDialog(
      title: Text('Xoay secret: ${widget.deviceCode}'),
      content: SizedBox(
        width: dialogW,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              'Phiên TLS và Web Client hiện tại của ${widget.deviceCode} sẽ bị ngắt ngay lập tức sau khi đổi secret.',
              style: TextStyle(fontSize: 12.5, color: p.muted, height: 1.4),
            ),
            const SizedBox(height: 12),
            TextField(
              controller: _secretCtrl,
              obscureText: _obscure,
              decoration: InputDecoration(
                labelText: 'Secret mới (≥8 ký tự, để trống để tự sinh)',
                suffixIcon: IconButton(
                  icon: Icon(_obscure ? Icons.visibility_outlined : Icons.visibility_off_outlined),
                  onPressed: () => setState(() => _obscure = !_obscure),
                ),
              ),
            ),
            if (_error != null) ...[
              const SizedBox(height: 10),
              Text(
                _error!,
                style: TextStyle(
                  color: p.semanticText(AegisColors.critical),
                  fontSize: 12.5,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ],
          ],
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.of(context).pop(), child: const Text('Hủy')),
        FilledButton(onPressed: _submit, child: const Text('Xoay secret & Hiện QR')),
      ],
    );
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
    final p = AegisPalette.of(context);
    final okFg = p.semanticText(AegisColors.ok);
    final warnFg = p.semanticText(AegisColors.warning);
    final rc = rollCall;
    final ackRatio = rc.targeted > 0 ? (rc.userAcked / rc.targeted).clamp(0.0, 1.0) : 0.0;
    final pct = (ackRatio * 100).round();

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                'Alert ${rc.alertId.substring(0, rc.alertId.length.clamp(0, 8))} · Rev ${rc.revision}',
                style: TextStyle(fontWeight: FontWeight.w800, fontSize: 13.5, color: p.text),
              ),
            ),
            Text(
              'ACK_USER: ${rc.userAcked}/${rc.targeted} ($pct%)',
              style: TextStyle(
                color: okFg,
                fontWeight: FontWeight.w800,
                fontSize: 12.5,
                fontFeatures: const [FontFeature.tabularFigures()],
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
            backgroundColor: p.surfaceHigh,
            color: AegisColors.ok,
          ),
        ),
        const SizedBox(height: 10),
        Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            AegisStatusBadge(label: 'Đích: ${rc.targeted}', color: p.textSecondary, compact: true),
            AegisStatusBadge(
              label: 'Máy nhận (ACK_RECEIVED): ${rc.received}',
              color: AegisColors.info,
              compact: true,
            ),
            AegisStatusBadge(
              label: 'Người đọc (ACK_USER): ${rc.userAcked}/${rc.targeted}',
              color: AegisColors.ok,
              compact: true,
            ),
            if (rc.failed > 0)
              AegisStatusBadge(
                label: 'Thất bại (FAILED): ${rc.failed}',
                color: AegisColors.critical,
                compact: true,
              ),
          ],
        ),
        const SizedBox(height: 12),
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            FilledButton.tonalIcon(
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
          Text(
            '✓ Toàn bộ thiết bị mục tiêu đã xác nhận ACK_USER!',
            style: TextStyle(color: okFg, fontWeight: FontWeight.w700, fontSize: 13),
          )
        else ...[
          Text(
            'Chưa xác nhận ACK_USER (${rc.unconfirmed.length}):',
            style: TextStyle(color: warnFg, fontWeight: FontWeight.w700, fontSize: 12.5),
          ),
          const SizedBox(height: 6),
          Container(
            width: double.infinity,
            constraints: const BoxConstraints(maxHeight: 240),
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: p.surfaceHigh,
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: p.border),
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
                    style: TextStyle(fontSize: 12, color: p.textSecondary),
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
    final p = AegisPalette.of(context);
    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: p.surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: p.border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            label,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(color: p.muted, fontSize: 12, fontWeight: FontWeight.w600),
          ),
          const SizedBox(height: 6),
          Text(
            value,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              fontSize: 22,
              fontWeight: FontWeight.w800,
              color: p.semanticText(color),
              fontFeatures: const [FontFeature.tabularFigures()],
            ),
          ),
        ],
      ),
    );
  }
}
