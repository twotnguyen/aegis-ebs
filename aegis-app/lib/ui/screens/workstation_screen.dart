import 'package:flutter/material.dart';
import 'package:intl/intl.dart';

import '../../core/audio/alarm_sound_service.dart';
import '../../core/models/alert_item.dart';
import '../../core/models/field_report.dart';
import '../../core/models/server_profile.dart';
import '../../core/services/desktop_integration.dart';
import '../../core/services/workstation_engine.dart';
import '../theme/aegis_theme.dart';

class WorkstationScreen extends StatefulWidget {
  const WorkstationScreen({
    super.key,
    required this.engine,
    required this.alarmSound,
    required this.savedDevices,
    required this.launchAtLogin,
    required this.onToggleLaunchAtLogin,
    required this.onOpenServerSwitcher,
    required this.onOpenQuickSos,
    required this.onOpenFacilityReport,
    required this.onSwitchDevice,
    required this.onAddNewDevice,
    required this.onAcknowledge,
  });

  final WorkstationEngine engine;
  final AlarmSoundService alarmSound;
  final List<DeviceProfile> savedDevices;
  final bool launchAtLogin;
  final Future<void> Function(bool enabled) onToggleLaunchAtLogin;
  final VoidCallback onOpenServerSwitcher;
  final VoidCallback onOpenQuickSos;
  final VoidCallback onOpenFacilityReport;
  final Future<void> Function(DeviceProfile device) onSwitchDevice;
  final VoidCallback onAddNewDevice;
  final Future<void> Function(AlertItem alert) onAcknowledge;

  @override
  State<WorkstationScreen> createState() => _WorkstationScreenState();
}

class _WorkstationScreenState extends State<WorkstationScreen> with SingleTickerProviderStateMixin {
  late final TabController _tabs;

  @override
  void initState() {
    super.initState();
    _tabs = TabController(length: 2, vsync: this);
  }

  @override
  void dispose() {
    _tabs.dispose();
    super.dispose();
  }

  String _fmtTime(String? iso) {
    if (iso == null || iso.isEmpty) return '—';
    final dt = DateTime.tryParse(iso)?.toLocal();
    return dt == null ? iso : DateFormat('HH:mm:ss · dd/MM').format(dt);
  }

  Color _statusColor(WorkstationEngine eng) {
    if (eng.isOnline) return AegisColors.ok;
    if (eng.isRemoteRelay) return AegisColors.remoteRelay;
    if (eng.state == WorkstationLinkState.authRejected) return AegisColors.critical;
    return AegisColors.warning;
  }

  String _statusLabel(WorkstationEngine eng, {bool compact = false}) {
    if (eng.isOnline) {
      return eng.isViaWanFallback ? (compact ? 'WAN TLS' : 'ONLINE · WAN TLS') : 'ONLINE';
    }
    if (eng.isRemoteRelay) {
      return compact ? 'REMOTE RELAY (E2EE)' : 'NGOÀI LAN · REMOTE RELAY (E2EE)';
    }
    if (eng.state == WorkstationLinkState.authRejected) return 'TỪ CHỐI XÁC THỰC';
    return compact ? 'KẾT NỐI LẠI' : 'ĐANG KẾT NỐI LẠI';
  }

  IconData _statusIcon(WorkstationEngine eng) {
    if (eng.isOnline) return Icons.verified_user;
    if (eng.isRemoteRelay) return Icons.cloud_sync_outlined;
    if (eng.state == WorkstationLinkState.authRejected) return Icons.gpp_bad_outlined;
    return Icons.sync_problem;
  }

  @override
  Widget build(BuildContext context) {
    final isDesktopSplit = AegisBreakpoints.isDesktopSplit(context);

    return AnimatedBuilder(
      animation: Listenable.merge([widget.engine, widget.alarmSound]),
      builder: (context, _) {
        final eng = widget.engine;
        final active = eng.activeAlerts;
        final heroAlert = active.isNotEmpty
            ? (List<AlertItem>.from(active)
                  ..sort((a, b) => b.priority.rank.compareTo(a.priority.rank)))
                .first
            : null;
        final reports = eng.myReports;

        if (isDesktopSplit) {
          return _buildDesktopSplit(context, eng, heroAlert, reports);
        }
        return _buildMobileLayout(context, eng, heroAlert, reports);
      },
    );
  }

  // ---- Desktop 2-Column Clean Workstation (>= 900px) -----------------------

  Widget _buildDesktopSplit(
    BuildContext context,
    WorkstationEngine eng,
    AlertItem? heroAlert,
    List<FieldReport> reports,
  ) {
    final p = AegisPalette.of(context);
    final statusColor = _statusColor(eng);
    final isOnline = eng.isOnline;

    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 1420),
        child: Padding(
          padding: const EdgeInsets.all(20),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              // Left Column: Hero Status + Prominent SOS/Incident CTAs + Collapsed Technical Details
              SizedBox(
                width: 356,
                child: SingleChildScrollView(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      // Hero Device Status Card
                      Card(
                        child: Padding(
                          padding: const EdgeInsets.all(18),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                children: [
                                  Flexible(
                                    child: AegisStatusBadge(
                                      label: _statusLabel(eng),
                                      color: statusColor,
                                      icon: _statusIcon(eng),
                                    ),
                                  ),
                                  const SizedBox(width: 6),
                                  IconButton(
                                    tooltip: isOnline ? 'Đồng bộ ngay' : 'Kết nối lại ngay',
                                    visualDensity: VisualDensity.compact,
                                    onPressed: isOnline ? eng.syncNow : eng.reconnectNow,
                                    icon: Icon(Icons.sync_rounded, size: 19, color: p.muted),
                                  ),
                                ],
                              ),
                              if (eng.isRemoteRelay) ...[
                                const SizedBox(height: 10),
                                Container(
                                  width: double.infinity,
                                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
                                  decoration: BoxDecoration(
                                    color: AegisColors.remoteRelay.withValues(alpha: p.isDark ? 0.18 : 0.09),
                                    borderRadius: BorderRadius.circular(9),
                                    border: Border.all(
                                      color: AegisColors.remoteRelay.withValues(alpha: 0.48),
                                    ),
                                  ),
                                  child: Text(
                                    'Đang ở ngoài mạng LAN công ty — nhận cảnh báo mã hóa AES-256-GCM qua Remote Relay và tự quay lại LAN mỗi 15 giây.',
                                    style: TextStyle(
                                      fontSize: 11.5,
                                      height: 1.35,
                                      fontWeight: FontWeight.w600,
                                      color: p.semanticText(AegisColors.remoteRelay),
                                    ),
                                  ),
                                ),
                              ],
                              const SizedBox(height: 14),
                              Text(
                                eng.deviceProfile?.deviceCode ?? 'Chưa cấu hình',
                                style: TextStyle(
                                  fontSize: 21,
                                  fontWeight: FontWeight.w800,
                                  letterSpacing: -0.2,
                                  color: p.text,
                                ),
                              ),
                              const SizedBox(height: 6),
                              Row(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Padding(
                                    padding: const EdgeInsets.only(top: 2),
                                    child: Icon(Icons.location_on_outlined, size: 15, color: p.brand),
                                  ),
                                  const SizedBox(width: 5),
                                  Expanded(
                                    child: Text(
                                      eng.locationDisplay,
                                      style: TextStyle(
                                        color: p.textSecondary,
                                        fontSize: 13.5,
                                        height: 1.35,
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                            ],
                          ),
                        ),
                      ),
                      const SizedBox(height: 14),

                      // Primary Safety & Incident Actions
                      Card(
                        child: Padding(
                          padding: const EdgeInsets.all(18),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.stretch,
                            children: [
                              Text(
                                'Báo cáo về Trung tâm chỉ huy',
                                style: TextStyle(
                                  fontWeight: FontWeight.w700,
                                  fontSize: 13.5,
                                  color: p.text,
                                ),
                              ),
                              const SizedBox(height: 12),
                              FilledButton.icon(
                                style: FilledButton.styleFrom(
                                  backgroundColor: AegisColors.critical,
                                  foregroundColor: Colors.white,
                                  padding: const EdgeInsets.symmetric(vertical: 16),
                                  textStyle: const TextStyle(fontWeight: FontWeight.w800, fontSize: 15),
                                ),
                                onPressed: widget.onOpenQuickSos,
                                icon: const Icon(Icons.sos, size: 22),
                                label: const Text('BÁO KHẨN SOS'),
                              ),
                              const SizedBox(height: 10),
                              OutlinedButton.icon(
                                style: OutlinedButton.styleFrom(
                                  foregroundColor: p.text,
                                  backgroundColor: AegisColors.warning.withValues(alpha: p.isDark ? 0.14 : 0.08),
                                  side: BorderSide(color: AegisColors.warning.withValues(alpha: 0.5)),
                                  padding: const EdgeInsets.symmetric(vertical: 14, horizontal: 14),
                                  textStyle: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14),
                                ),
                                onPressed: widget.onOpenFacilityReport,
                                icon: Icon(
                                  Icons.build_circle_outlined,
                                  color: p.semanticText(AegisColors.warning),
                                  size: 20,
                                ),
                                label: const Text('Báo sự cố'),
                              ),
                            ],
                          ),
                        ),
                      ),
                      const SizedBox(height: 14),

                      // 1-Click Collapsible Technical Details & Settings (collapsed by default!)
                      _buildTechnicalDetailsDisclosure(context, eng, p),
                    ],
                  ),
                ),
              ),
              const SizedBox(width: 20),

              // Right Main Area: Hero Alert Banner + Clean Alerts & Reports Tabs
              Expanded(
                child: Column(
                  children: [
                    if (heroAlert != null) ...[
                      _HeroAlertBanner(
                        alert: heroAlert,
                        compact: false,
                        onAck: () => widget.onAcknowledge(heroAlert),
                      ),
                      const SizedBox(height: 14),
                    ],
                    Expanded(
                      child: Container(
                        decoration: BoxDecoration(
                          color: p.surface,
                          borderRadius: BorderRadius.circular(14),
                          border: Border.all(color: p.border),
                        ),
                        clipBehavior: Clip.antiAlias,
                        child: Column(
                          children: [
                            TabBar(
                              controller: _tabs,
                              tabs: [
                                Tab(
                                  child: Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      const Icon(Icons.notifications_active_outlined, size: 17),
                                      const SizedBox(width: 8),
                                      Text('Cảnh báo (${eng.alerts.length})'),
                                    ],
                                  ),
                                ),
                                Tab(
                                  child: Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      const Icon(Icons.assignment_outlined, size: 17),
                                      const SizedBox(width: 8),
                                      Text(
                                        'Báo cáo của tôi (${reports.length}'
                                        '${eng.offlineReportQueueCount > 0 ? ' · ${eng.offlineReportQueueCount} chờ' : ''})',
                                      ),
                                    ],
                                  ),
                                ),
                              ],
                            ),
                            Expanded(
                              child: TabBarView(
                                controller: _tabs,
                                children: [
                                  _buildAlertsList(context, eng.alerts, isCompact: false),
                                  _buildMyReportsList(context, reports, eng, isCompact: false),
                                ],
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  // ---- Mobile Clean Layout (< 900px) ---------------------------------------

  Widget _buildMobileLayout(
    BuildContext context,
    WorkstationEngine eng,
    AlertItem? heroAlert,
    List<FieldReport> reports,
  ) {
    final p = AegisPalette.of(context);
    final statusColor = _statusColor(eng);
    final isOnline = eng.isOnline;

    return Column(
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 10, 12, 6),
          child: Card(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(14, 12, 14, 12),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Flexible(
                        child: AegisStatusBadge(
                          label: _statusLabel(eng, compact: true),
                          color: statusColor,
                          icon: _statusIcon(eng),
                          compact: true,
                        ),
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          eng.deviceProfile?.deviceCode ?? 'Chưa cấu hình',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(
                            fontWeight: FontWeight.w800,
                            fontSize: 14.5,
                            color: p.text,
                          ),
                        ),
                      ),
                      IconButton(
                        tooltip: isOnline ? 'Đồng bộ' : 'Nối lại',
                        visualDensity: VisualDensity.compact,
                        constraints: const BoxConstraints(minWidth: 34, minHeight: 34),
                        padding: EdgeInsets.zero,
                        onPressed: isOnline ? eng.syncNow : eng.reconnectNow,
                        icon: Icon(Icons.sync_rounded, size: 19, color: p.muted),
                      ),
                    ],
                  ),
                  if (eng.isRemoteRelay) ...[
                    const SizedBox(height: 6),
                    Text(
                      'NGOÀI LAN · REMOTE RELAY (E2EE) — tự dò lại LAN mỗi 15s',
                      style: TextStyle(
                        fontSize: 11.5,
                        fontWeight: FontWeight.w700,
                        color: p.semanticText(AegisColors.remoteRelay),
                      ),
                    ),
                  ],
                  const SizedBox(height: 4),
                  Row(
                    children: [
                      Icon(Icons.location_on_outlined, size: 14, color: p.muted),
                      const SizedBox(width: 4),
                      Expanded(
                        child: Text(
                          eng.locationDisplay,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(color: p.muted, fontSize: 12.5),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  Row(
                    children: [
                      Expanded(
                        child: FilledButton.icon(
                          style: FilledButton.styleFrom(
                            backgroundColor: AegisColors.critical,
                            foregroundColor: Colors.white,
                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 12),
                          ),
                          onPressed: widget.onOpenQuickSos,
                          icon: const Icon(Icons.sos, size: 19),
                          label: const Text('BÁO KHẨN SOS', maxLines: 1, overflow: TextOverflow.ellipsis),
                        ),
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: OutlinedButton.icon(
                          style: OutlinedButton.styleFrom(
                            foregroundColor: p.text,
                            backgroundColor: AegisColors.warning.withValues(alpha: p.isDark ? 0.14 : 0.08),
                            side: BorderSide(color: AegisColors.warning.withValues(alpha: 0.5)),
                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 12),
                          ),
                          onPressed: widget.onOpenFacilityReport,
                          icon: Icon(
                            Icons.build_circle_outlined,
                            color: p.semanticText(AegisColors.warning),
                            size: 18,
                          ),
                          label: const Text('Báo sự cố', maxLines: 1, overflow: TextOverflow.ellipsis),
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
        ),

        // Compact 1-click collapsible technical details & settings (collapsed by default)
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 0, 12, 4),
          child: _buildTechnicalDetailsDisclosure(context, eng, p, compact: true),
        ),

        if (heroAlert != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 2, 12, 4),
            child: _HeroAlertBanner(
              alert: heroAlert,
              compact: true,
              onAck: () => widget.onAcknowledge(heroAlert),
            ),
          ),

        TabBar(
          controller: _tabs,
          tabs: [
            Tab(
              height: 42,
              child: Text(
                'Cảnh báo (${eng.alerts.length})',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
            ),
            Tab(
              height: 42,
              child: Text(
                'Báo cáo (${reports.length}${eng.offlineReportQueueCount > 0 ? ' · ${eng.offlineReportQueueCount}!' : ''})',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
            ),
          ],
        ),

        Expanded(
          child: TabBarView(
            controller: _tabs,
            children: [
              _buildAlertsList(context, eng.alerts, isCompact: true),
              _buildMyReportsList(context, reports, eng, isCompact: true),
            ],
          ),
        ),
      ],
    );
  }

  Widget _buildTechnicalDetailsDisclosure(
    BuildContext context,
    WorkstationEngine eng,
    AegisPalette p, {
    bool compact = false,
  }) {
    return AegisDisclosureSection(
      title: 'Chi tiết kỹ thuật & Cài đặt',
      icon: Icons.tune_outlined,
      initiallyExpanded: false,
      contentPadding: EdgeInsets.fromLTRB(compact ? 12 : 16, 0, compact ? 12 : 16, compact ? 12 : 14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            width: double.infinity,
            padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 9),
            decoration: BoxDecoration(
              color: p.surfaceHigh,
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: p.border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Icon(Icons.lock_outline, size: 14, color: p.semanticText(AegisColors.ok)),
                    const SizedBox(width: 6),
                    Expanded(
                      child: Text(
                        eng.resolvedHost.isNotEmpty
                            ? 'TLS ${eng.resolvedHost}:${eng.resolvedPort}'
                            : eng.statusMessage,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontSize: 12,
                          fontWeight: FontWeight.w600,
                          color: p.text,
                          fontFeatures: const [FontFeature.tabularFigures()],
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 4),
                Text(
                  'Multicast hint: ok=${eng.multicastValidCount} · SQLite cục bộ (${eng.alerts.length} tin)',
                  style: TextStyle(color: p.muted, fontSize: 11.5),
                ),
                const SizedBox(height: 3),
                Text(
                  eng.hasUsableRemoteRelay
                      ? 'Remote Relay E2EE: Đã đồng bộ (${eng.relayBootstrap!.normalizedBaseUrl}) · nhận=${eng.relayReceivedCount}'
                      : 'Remote Relay E2EE: Chưa đồng bộ khóa (sẽ tự đồng bộ khi kết nối LAN)',
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    color: eng.isRemoteRelay
                        ? p.semanticText(AegisColors.remoteRelay)
                        : p.muted,
                    fontSize: 11.5,
                    fontWeight: eng.isRemoteRelay ? FontWeight.w600 : FontWeight.w400,
                  ),
                ),
                if (eng.serverProfile?.hasWanFallback == true) ...[
                  const SizedBox(height: 2),
                  Text(
                    'WAN TLS dự phòng: ${eng.serverProfile!.wanHost}:${eng.serverProfile!.wanPort}',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(color: p.muted, fontSize: 11.5),
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(height: 10),
          SwitchListTile(
            dense: true,
            contentPadding: EdgeInsets.zero,
            secondary: Icon(
              widget.alarmSound.enabled ? Icons.volume_up_outlined : Icons.volume_off_outlined,
              color: widget.alarmSound.enabled ? p.brand : p.muted,
              size: 19,
            ),
            title: Text(
              'Âm thanh cảnh báo',
              style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600, color: p.text),
            ),
            value: widget.alarmSound.enabled,
            onChanged: (v) {
              widget.alarmSound.enabled = v;
              if (!v) widget.alarmSound.stopLoop();
              setState(() {});
            },
          ),
          if (DesktopIntegration.isDesktop)
            SwitchListTile(
              dense: true,
              contentPadding: EdgeInsets.zero,
              secondary: Icon(
                Icons.power_settings_new,
                color: widget.launchAtLogin ? p.semanticText(AegisColors.ok) : p.muted,
                size: 19,
              ),
              title: Text(
                'Tự chạy khi mở máy',
                style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600, color: p.text),
              ),
              value: widget.launchAtLogin,
              onChanged: widget.onToggleLaunchAtLogin,
            ),
          const SizedBox(height: 8),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              OutlinedButton.icon(
                style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                onPressed: widget.onOpenServerSwitcher,
                icon: const Icon(Icons.router_outlined, size: 15),
                label: const Text('Đổi IP Server'),
              ),
              OutlinedButton.icon(
                style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                onPressed: widget.onAddNewDevice,
                icon: const Icon(Icons.add_circle_outline, size: 15),
                label: const Text('Đổi / Thêm máy'),
              ),
              if (widget.savedDevices.length > 1)
                PopupMenuButton<DeviceProfile>(
                  tooltip: 'Chuyển máy trạm đã lưu',
                  onSelected: widget.onSwitchDevice,
                  itemBuilder: (_) => widget.savedDevices
                      .map((d) => PopupMenuItem(
                            value: d,
                            child: Text(
                              '${d.deviceCode}${d.label.isNotEmpty ? ' · ${d.label}' : ''}',
                            ),
                          ))
                      .toList(),
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
                    decoration: BoxDecoration(
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(color: p.borderStrong),
                    ),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Icon(Icons.swap_horiz, size: 15, color: p.text),
                        const SizedBox(width: 5),
                        Text('Chuyển máy', style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: p.text)),
                      ],
                    ),
                  ),
                ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildAlertsList(BuildContext context, List<AlertItem> alerts, {required bool isCompact}) {
    final p = AegisPalette.of(context);
    if (alerts.isEmpty) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: AegisColors.ok.withValues(alpha: p.isDark ? 0.14 : 0.10),
                  shape: BoxShape.circle,
                ),
                child: Icon(
                  Icons.verified_user_outlined,
                  size: 36,
                  color: p.semanticText(AegisColors.ok),
                ),
              ),
              const SizedBox(height: 12),
              Text(
                'Khu vực đang an toàn',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 15.5, fontWeight: FontWeight.w700, color: p.text),
              ),
              const SizedBox(height: 4),
              Text(
                'Chưa có cảnh báo nào đang hiệu lực. Máy trạm luôn sẵn sàng nhận tín hiệu khẩn cấp.',
                textAlign: TextAlign.center,
                style: TextStyle(color: p.muted, fontSize: 12.5, height: 1.4),
              ),
            ],
          ),
        ),
      );
    }
    return ListView.separated(
      padding: EdgeInsets.all(isCompact ? 12 : 16),
      itemCount: alerts.length,
      separatorBuilder: (_, _) => const SizedBox(height: 10),
      itemBuilder: (context, i) {
        final a = alerts[i];
        final color = AegisColors.forPriority(a.priority, isAllClear: a.isAllClear);
        return Container(
          decoration: BoxDecoration(
            color: isCompact ? p.surface : p.bg,
            borderRadius: BorderRadius.circular(12),
            border: Border.all(
              color: a.isActive ? color.withValues(alpha: 0.65) : p.border,
              width: a.isActive ? 1.4 : 1,
            ),
          ),
          clipBehavior: Clip.antiAlias,
          child: IntrinsicHeight(
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Container(width: 4, color: a.cancelled ? p.muted : color),
                Expanded(
                  child: Padding(
                    padding: EdgeInsets.all(isCompact ? 12 : 14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Wrap(
                          spacing: 6,
                          runSpacing: 6,
                          crossAxisAlignment: WrapCrossAlignment.center,
                          children: [
                            _Pill(
                              text: a.isAllClear ? 'ALL-CLEAR' : a.priority.wire,
                              color: color,
                            ),
                            _Pill(text: 'Rev ${a.revision}', color: p.muted),
                            if (a.cancelled) _Pill(text: 'ĐÃ HỦY', color: p.muted),
                            if (a.isUserAcked)
                              const _Pill(text: '✓ ĐÃ XÁC NHẬN', color: AegisColors.ok)
                            else if (a.ackReceivedSentAt != null)
                              const _Pill(text: 'Đã lưu', color: AegisColors.info),
                            Text(
                              _fmtTime(a.receivedAt),
                              style: TextStyle(
                                color: p.muted,
                                fontSize: 11.5,
                                fontFeatures: const [FontFeature.tabularFigures()],
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 8),
                        Text(
                          a.title,
                          style: TextStyle(
                            fontSize: isCompact ? 14.5 : 15.5,
                            fontWeight: FontWeight.w700,
                            color: p.text,
                            height: 1.3,
                          ),
                        ),
                        const SizedBox(height: 4),
                        Text(
                          a.instruction,
                          style: TextStyle(
                            fontSize: 13,
                            color: p.textSecondary,
                            height: 1.42,
                          ),
                        ),
                        if (a.isActive && !a.isUserAcked && !a.isAllClear) ...[
                          const SizedBox(height: 11),
                          Align(
                            alignment: Alignment.centerRight,
                            child: FilledButton.icon(
                              style: FilledButton.styleFrom(
                                backgroundColor: color,
                                foregroundColor: Colors.white,
                              ),
                              onPressed: () => widget.onAcknowledge(a),
                              icon: const Icon(Icons.check_circle_outline, size: 17),
                              label: const Text('Xác nhận đã đọc (ACK_USER)'),
                            ),
                          ),
                        ],
                      ],
                    ),
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _buildMyReportsList(
    BuildContext context,
    List<FieldReport> reports,
    WorkstationEngine eng, {
    required bool isCompact,
  }) {
    final p = AegisPalette.of(context);
    if (reports.isEmpty) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(Icons.support_agent, size: 40, color: p.muted),
              const SizedBox(height: 10),
              Text(
                'Bạn chưa gửi báo cáo sự cố nào.',
                textAlign: TextAlign.center,
                style: TextStyle(fontWeight: FontWeight.w600, fontSize: 14.5, color: p.text),
              ),
              const SizedBox(height: 10),
              OutlinedButton.icon(
                onPressed: widget.onOpenFacilityReport,
                icon: const Icon(Icons.add),
                label: const Text('Gửi báo cáo sự cố'),
              ),
            ],
          ),
        ),
      );
    }
    final okFg = p.semanticText(AegisColors.ok);
    return RefreshIndicator(
      onRefresh: () => eng.refreshMyReports(),
      child: ListView.separated(
        padding: EdgeInsets.all(isCompact ? 12 : 16),
        itemCount: reports.length,
        separatorBuilder: (_, _) => const SizedBox(height: 10),
        itemBuilder: (context, i) {
          final r = reports[i];
          final stColor = AegisColors.forReportStatus(r.status);
          return Container(
            padding: EdgeInsets.all(isCompact ? 12 : 14),
            decoration: BoxDecoration(
              color: isCompact ? p.surface : p.bg,
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: p.border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    _Pill(
                      text: r.isSos ? 'SOS KHẨN CẤP' : 'SỰ CỐ · ${r.category}',
                      color: r.isSos ? AegisColors.critical : AegisColors.warning,
                    ),
                    _Pill(text: r.status.labelVi, color: stColor),
                    Text(
                      _fmtTime(r.at),
                      style: TextStyle(color: p.muted, fontSize: 11.5),
                    ),
                  ],
                ),
                const SizedBox(height: 8),
                Text(
                  'Tầng ${r.affectedFloor} · ${r.affectedZone}'
                  '${r.affectedZoneLabel.isNotEmpty && r.affectedZoneLabel != r.affectedZone ? ' (${r.affectedZoneLabel})' : ''}'
                  '${r.affectedAsset.isNotEmpty ? ' · ${r.affectedAsset}' : ''}',
                  style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5, color: p.text),
                ),
                if (r.note.isNotEmpty) ...[
                  const SizedBox(height: 4),
                  Text(r.note, style: TextStyle(color: p.textSecondary, fontSize: 13, height: 1.4)),
                ],
                if (r.operatorNote != null && r.operatorNote!.isNotEmpty) ...[
                  const SizedBox(height: 8),
                  Container(
                    width: double.infinity,
                    padding: const EdgeInsets.all(10),
                    decoration: BoxDecoration(
                      color: AegisColors.ok.withValues(alpha: p.isDark ? 0.14 : 0.08),
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(color: AegisColors.ok.withValues(alpha: 0.4)),
                    ),
                    child: Text(
                      'Phản hồi (${r.updatedBy ?? 'Trung tâm'}): ${r.operatorNote}',
                      style: TextStyle(color: okFg, fontSize: 12.5, fontWeight: FontWeight.w600),
                    ),
                  ),
                ],
              ],
            ),
          );
        },
      ),
    );
  }
}

class _HeroAlertBanner extends StatelessWidget {
  const _HeroAlertBanner({
    required this.alert,
    required this.compact,
    required this.onAck,
  });

  final AlertItem alert;
  final bool compact;
  final VoidCallback onAck;

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final color = AegisColors.forPriority(alert.priority, isAllClear: alert.isAllClear);
    final fg = p.semanticText(color);
    return Container(
      width: double.infinity,
      padding: EdgeInsets.symmetric(horizontal: compact ? 12 : 15, vertical: compact ? 10 : 12),
      decoration: BoxDecoration(
        color: color.withValues(alpha: p.isDark ? 0.16 : 0.09),
        borderRadius: BorderRadius.circular(13),
        border: Border.all(color: color.withValues(alpha: 0.65), width: 1.4),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.center,
        children: [
          Icon(
            alert.isAllClear ? Icons.verified_user : Icons.warning_amber_rounded,
            color: fg,
            size: compact ? 22 : 26,
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '[${alert.isAllClear ? 'ALL-CLEAR' : alert.priority.wire}] ${alert.title}',
                  maxLines: compact ? 1 : 2,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontWeight: FontWeight.w800,
                    color: fg,
                    fontSize: compact ? 13 : 14,
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  alert.instruction,
                  maxLines: compact ? 1 : 2,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(fontSize: 12, color: p.textSecondary),
                ),
              ],
            ),
          ),
          if (!alert.isUserAcked && !alert.isAllClear) ...[
            const SizedBox(width: 8),
            FilledButton(
              style: FilledButton.styleFrom(
                backgroundColor: color,
                foregroundColor: Colors.white,
                padding: EdgeInsets.symmetric(horizontal: compact ? 12 : 16, vertical: 10),
              ),
              onPressed: onAck,
              child: const Text('Xác nhận'),
            ),
          ],
        ],
      ),
    );
  }
}

class _Pill extends StatelessWidget {
  const _Pill({required this.text, required this.color});

  final String text;
  final Color color;

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final fg = p.semanticText(color);
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 3),
      decoration: BoxDecoration(
        color: color.withValues(alpha: p.isDark ? 0.16 : 0.10),
        borderRadius: BorderRadius.circular(6),
        border: Border.all(color: color.withValues(alpha: p.isDark ? 0.45 : 0.3)),
      ),
      child: Text(
        text,
        style: TextStyle(fontSize: 10.5, fontWeight: FontWeight.w700, color: fg),
      ),
    );
  }
}
