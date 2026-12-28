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
    if (eng.state == WorkstationLinkState.authRejected) return AegisColors.critical;
    return AegisColors.warning;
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

  // ---- Desktop 2-Column Mission-Control Cockpit (>= 900px) -----------------

  Widget _buildDesktopSplit(
    BuildContext context,
    WorkstationEngine eng,
    AlertItem? heroAlert,
    List<FieldReport> reports,
  ) {
    final statusColor = _statusColor(eng);
    final isOnline = eng.isOnline;

    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 1440),
        child: Padding(
          padding: const EdgeInsets.all(20),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              // Left Sidebar: Station identity, SOS / Facility actions, Link & Preferences
              SizedBox(
                width: 356,
                child: SingleChildScrollView(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      // Station Identity Card
                      Card(
                        child: Padding(
                          padding: const EdgeInsets.all(16),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                children: [
                                  AegisStatusBadge(
                                    label: isOnline ? 'TRỰC TUYẾN' : 'ĐANG KẾT NỐI LẠI',
                                    color: statusColor,
                                    icon: isOnline ? Icons.verified_user : Icons.sync_problem,
                                  ),
                                  const Spacer(),
                                  if (widget.savedDevices.length > 1)
                                    PopupMenuButton<DeviceProfile>(
                                      tooltip: 'Đổi nhanh máy trạm',
                                      onSelected: widget.onSwitchDevice,
                                      itemBuilder: (_) => widget.savedDevices
                                          .map((d) => PopupMenuItem(
                                                value: d,
                                                child: Text(
                                                  '${d.deviceCode}${d.label.isNotEmpty ? ' · ${d.label}' : ''}',
                                                ),
                                              ))
                                          .toList(),
                                      child: const Padding(
                                        padding: EdgeInsets.all(6),
                                        child: Icon(Icons.swap_horiz, size: 19, color: AegisColors.muted),
                                      ),
                                    ),
                                  IconButton(
                                    tooltip: 'Thêm / Đổi máy trạm',
                                    visualDensity: VisualDensity.compact,
                                    onPressed: widget.onAddNewDevice,
                                    icon: const Icon(Icons.add_circle_outline, size: 19, color: AegisColors.muted),
                                  ),
                                ],
                              ),
                              const SizedBox(height: 14),
                              Text(
                                eng.deviceProfile?.deviceCode ?? 'Chưa cấu hình',
                                style: const TextStyle(
                                  fontSize: 19,
                                  fontWeight: FontWeight.w900,
                                  letterSpacing: 0.2,
                                ),
                              ),
                              const SizedBox(height: 4),
                              Row(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  const Padding(
                                    padding: EdgeInsets.only(top: 2),
                                    child: Icon(Icons.location_on_outlined, size: 15, color: AegisColors.info),
                                  ),
                                  const SizedBox(width: 5),
                                  Expanded(
                                    child: Text(
                                      eng.locationDisplay,
                                      style: const TextStyle(
                                        color: AegisColors.textSecondary,
                                        fontSize: 13,
                                        height: 1.35,
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                              const SizedBox(height: 12),
                              Container(
                                width: double.infinity,
                                padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 9),
                                decoration: BoxDecoration(
                                  color: AegisColors.bg,
                                  borderRadius: BorderRadius.circular(10),
                                  border: Border.all(color: AegisColors.border),
                                ),
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Row(
                                      children: [
                                        const Icon(Icons.lock_outline, size: 13, color: AegisColors.ok),
                                        const SizedBox(width: 6),
                                        Expanded(
                                          child: Text(
                                            eng.resolvedHost.isNotEmpty
                                                ? 'TLS ${eng.resolvedHost}:${eng.resolvedPort}'
                                                : eng.statusMessage,
                                            maxLines: 1,
                                            overflow: TextOverflow.ellipsis,
                                            style: const TextStyle(
                                              fontSize: 12,
                                              fontWeight: FontWeight.w600,
                                              fontFeatures: [FontFeature.tabularFigures()],
                                            ),
                                          ),
                                        ),
                                      ],
                                    ),
                                    const SizedBox(height: 4),
                                    Text(
                                      'Multicast hint: ok=${eng.multicastValidCount}  ·  Hộp thư SQLite cục bộ',
                                      style: const TextStyle(color: AegisColors.muted, fontSize: 11.5),
                                    ),
                                  ],
                                ),
                              ),
                              const SizedBox(height: 12),
                              Row(
                                children: [
                                  Expanded(
                                    child: OutlinedButton.icon(
                                      onPressed: isOnline ? eng.syncNow : eng.reconnectNow,
                                      icon: const Icon(Icons.sync, size: 16),
                                      label: Text(
                                        isOnline ? 'Đồng bộ' : 'Nối lại',
                                        overflow: TextOverflow.ellipsis,
                                      ),
                                    ),
                                  ),
                                  const SizedBox(width: 8),
                                  Expanded(
                                    child: OutlinedButton.icon(
                                      onPressed: widget.onOpenServerSwitcher,
                                      icon: const Icon(Icons.router, size: 16),
                                      label: const Text('Đổi IP', overflow: TextOverflow.ellipsis),
                                    ),
                                  ),
                                ],
                              ),
                            ],
                          ),
                        ),
                      ),
                      const SizedBox(height: 14),

                      // Emergency & Incident Action Panel
                      Card(
                        child: Padding(
                          padding: const EdgeInsets.all(16),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.stretch,
                            children: [
                              const Text(
                                'Báo cáo về Trung tâm chỉ huy',
                                style: TextStyle(fontWeight: FontWeight.w800, fontSize: 13.5),
                              ),
                              const SizedBox(height: 12),
                              FilledButton.icon(
                                style: FilledButton.styleFrom(
                                  backgroundColor: AegisColors.critical,
                                  foregroundColor: Colors.white,
                                  padding: const EdgeInsets.symmetric(vertical: 14),
                                ),
                                onPressed: widget.onOpenQuickSos,
                                icon: const Icon(Icons.sos, size: 20),
                                label: const Text('BÁO KHẨN SOS'),
                              ),
                              const SizedBox(height: 10),
                              FilledButton.tonalIcon(
                                style: FilledButton.styleFrom(
                                  backgroundColor: AegisColors.warning.withValues(alpha: 0.14),
                                  foregroundColor: AegisColors.text,
                                  padding: const EdgeInsets.symmetric(vertical: 13, horizontal: 14),
                                  side: BorderSide(color: AegisColors.warning.withValues(alpha: 0.45)),
                                ),
                                onPressed: widget.onOpenFacilityReport,
                                icon: const Icon(Icons.build_circle_outlined, color: AegisColors.warning, size: 19),
                                label: const Text('Báo sự cố (Mất mạng / Điện / Nước...)'),
                              ),
                            ],
                          ),
                        ),
                      ),
                      const SizedBox(height: 14),

                      // Station Preferences Card
                      Card(
                        child: Padding(
                          padding: const EdgeInsets.symmetric(vertical: 6),
                          child: Column(
                            children: [
                              SwitchListTile(
                                dense: true,
                                secondary: Icon(
                                  widget.alarmSound.enabled ? Icons.volume_up_outlined : Icons.volume_off_outlined,
                                  color: widget.alarmSound.enabled ? AegisColors.info : AegisColors.muted,
                                  size: 20,
                                ),
                                title: const Text('Âm thanh cảnh báo', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                                value: widget.alarmSound.enabled,
                                onChanged: (v) {
                                  widget.alarmSound.enabled = v;
                                  if (!v) widget.alarmSound.stopLoop();
                                  setState(() {});
                                },
                              ),
                              if (DesktopIntegration.isDesktop) ...[
                                const Divider(height: 1, indent: 16, endIndent: 16),
                                SwitchListTile(
                                  dense: true,
                                  secondary: Icon(
                                    Icons.power_settings_new,
                                    color: widget.launchAtLogin ? AegisColors.ok : AegisColors.muted,
                                    size: 20,
                                  ),
                                  title: const Text('Tự chạy khi mở máy', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                                  value: widget.launchAtLogin,
                                  onChanged: widget.onToggleLaunchAtLogin,
                                ),
                              ],
                            ],
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
              const SizedBox(width: 20),

              // Right Main Workspace: Hero Alert Banner + Spacious Inbox/Reports Card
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
                          color: AegisColors.surface,
                          borderRadius: BorderRadius.circular(16),
                          border: Border.all(color: AegisColors.border),
                        ),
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
                                      Text('Hộp thư cảnh báo (${eng.alerts.length})'),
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
                                        'Báo cáo đã gửi (${reports.length}'
                                        '${eng.offlineReportQueueCount > 0 ? ' · ${eng.offlineReportQueueCount} chờ mạng' : ''})',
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
                                  _buildAlertsList(eng.alerts, isCompact: false),
                                  _buildMyReportsList(reports, eng, isCompact: false),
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

  // ---- Mobile Compact Layout (< 900px) — Inbox gets ~60%+ of viewport! -----

  Widget _buildMobileLayout(
    BuildContext context,
    WorkstationEngine eng,
    AlertItem? heroAlert,
    List<FieldReport> reports,
  ) {
    final statusColor = _statusColor(eng);
    final isOnline = eng.isOnline;

    return Column(
      children: [
        // Compact Station Header Card
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 10, 12, 6),
          child: Card(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(12, 10, 12, 11),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      AegisStatusBadge(
                        label: isOnline ? 'TRỰC TUYẾN' : 'KẾT NỐI LẠI',
                        color: statusColor,
                        icon: isOnline ? Icons.verified_user : Icons.sync_problem,
                        compact: true,
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          eng.deviceProfile?.deviceCode ?? '',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13.5),
                        ),
                      ),
                      IconButton(
                        tooltip: widget.alarmSound.enabled ? 'Tắt âm thanh còi' : 'Bật âm thanh còi',
                        visualDensity: VisualDensity.compact,
                        constraints: const BoxConstraints(minWidth: 34, minHeight: 34),
                        padding: EdgeInsets.zero,
                        onPressed: () {
                          final next = !widget.alarmSound.enabled;
                          widget.alarmSound.enabled = next;
                          if (!next) widget.alarmSound.stopLoop();
                          setState(() {});
                        },
                        icon: Icon(
                          widget.alarmSound.enabled ? Icons.volume_up_rounded : Icons.volume_off_rounded,
                          size: 19,
                          color: widget.alarmSound.enabled ? AegisColors.info : AegisColors.muted,
                        ),
                      ),
                      IconButton(
                        tooltip: isOnline ? 'Đồng bộ SYNC' : 'Nối lại ngay',
                        visualDensity: VisualDensity.compact,
                        constraints: const BoxConstraints(minWidth: 34, minHeight: 34),
                        padding: EdgeInsets.zero,
                        onPressed: isOnline ? eng.syncNow : eng.reconnectNow,
                        icon: const Icon(Icons.sync_rounded, size: 19, color: AegisColors.textSecondary),
                      ),
                      PopupMenuButton<String>(
                        tooltip: 'Tùy chọn máy trạm',
                        padding: EdgeInsets.zero,
                        icon: const Icon(Icons.more_vert, size: 19, color: AegisColors.muted),
                        onSelected: (v) {
                          if (v == 'add') {
                            widget.onAddNewDevice();
                          } else if (v == 'server') {
                            widget.onOpenServerSwitcher();
                          } else if (v.startsWith('dev:')) {
                            final code = v.substring(4);
                            final dev = widget.savedDevices.where((d) => d.deviceCode == code).firstOrNull;
                            if (dev != null) widget.onSwitchDevice(dev);
                          }
                        },
                        itemBuilder: (_) => [
                          const PopupMenuItem(
                            value: 'server',
                            child: ListTile(
                              dense: true,
                              contentPadding: EdgeInsets.zero,
                              leading: Icon(Icons.router, size: 18),
                              title: Text('Đổi IP Server & Test'),
                            ),
                          ),
                          const PopupMenuItem(
                            value: 'add',
                            child: ListTile(
                              dense: true,
                              contentPadding: EdgeInsets.zero,
                              leading: Icon(Icons.add_circle_outline, size: 18),
                              title: Text('Thêm máy trạm mới'),
                            ),
                          ),
                          if (widget.savedDevices.length > 1) ...[
                            const PopupMenuDivider(),
                            for (final d in widget.savedDevices)
                              PopupMenuItem(
                                value: 'dev:${d.deviceCode}',
                                child: Text(
                                  'Chuyển sang: ${d.deviceCode}',
                                  style: const TextStyle(fontSize: 13),
                                ),
                              ),
                          ],
                        ],
                      ),
                    ],
                  ),
                  const SizedBox(height: 3),
                  Row(
                    children: [
                      const Icon(Icons.location_on_outlined, size: 13.5, color: AegisColors.muted),
                      const SizedBox(width: 4),
                      Expanded(
                        child: Text(
                          eng.locationDisplay,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(color: AegisColors.muted, fontSize: 12),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  // Clean equal-width 2-button action row
                  Row(
                    children: [
                      Expanded(
                        child: FilledButton.icon(
                          style: FilledButton.styleFrom(
                            backgroundColor: AegisColors.critical,
                            foregroundColor: Colors.white,
                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 10),
                          ),
                          onPressed: widget.onOpenQuickSos,
                          icon: const Icon(Icons.sos, size: 18),
                          label: const Text('BÁO KHẨN SOS', maxLines: 1, overflow: TextOverflow.ellipsis),
                        ),
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: FilledButton.tonalIcon(
                          style: FilledButton.styleFrom(
                            backgroundColor: AegisColors.warning.withValues(alpha: 0.16),
                            foregroundColor: AegisColors.text,
                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 10),
                            side: BorderSide(color: AegisColors.warning.withValues(alpha: 0.45)),
                          ),
                          onPressed: widget.onOpenFacilityReport,
                          icon: const Icon(Icons.build_circle_outlined, color: AegisColors.warning, size: 17),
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

        if (heroAlert != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 2, 12, 4),
            child: _HeroAlertBanner(
              alert: heroAlert,
              compact: true,
              onAck: () => widget.onAcknowledge(heroAlert),
            ),
          ),

        // Single-line compact TabBar so inbox starts immediately
        TabBar(
          controller: _tabs,
          tabs: [
            Tab(
              height: 42,
              child: Text(
                'Hộp thư (${eng.alerts.length})',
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
              _buildAlertsList(eng.alerts, isCompact: true),
              _buildMyReportsList(reports, eng, isCompact: true),
            ],
          ),
        ),
      ],
    );
  }

  Widget _buildAlertsList(List<AlertItem> alerts, {required bool isCompact}) {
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
                  color: AegisColors.ok.withValues(alpha: 0.12),
                  shape: BoxShape.circle,
                ),
                child: const Icon(Icons.verified_user_outlined, size: 38, color: AegisColors.ok),
              ),
              const SizedBox(height: 12),
              const Text(
                'Khu vực đang an toàn',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 15.5, fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 4),
              const Text(
                'Chưa có cảnh báo nào. Ứng dụng đang kết nối nền TLS và lưu hộp thư SQLite cục bộ.',
                textAlign: TextAlign.center,
                style: TextStyle(color: AegisColors.muted, fontSize: 12.5, height: 1.4),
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
            color: isCompact ? AegisColors.surface : AegisColors.bg,
            borderRadius: BorderRadius.circular(13),
            border: Border.all(
              color: a.isActive ? color.withValues(alpha: 0.7) : AegisColors.border,
              width: a.isActive ? 1.4 : 1,
            ),
          ),
          clipBehavior: Clip.antiAlias,
          child: IntrinsicHeight(
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Container(width: 4, color: a.cancelled ? AegisColors.muted : color),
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
                            _Pill(text: 'Rev ${a.revision}', color: AegisColors.muted),
                            if (a.cancelled) const _Pill(text: 'ĐÃ HỦY', color: AegisColors.muted),
                            if (a.isUserAcked)
                              const _Pill(text: '✓ ĐÃ XÁC NHẬN', color: AegisColors.ok)
                            else if (a.ackReceivedSentAt != null)
                              const _Pill(text: 'Đã lưu', color: AegisColors.info),
                            Text(
                              _fmtTime(a.receivedAt),
                              style: const TextStyle(
                                color: AegisColors.muted,
                                fontSize: 11.5,
                                fontFeatures: [FontFeature.tabularFigures()],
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
                            height: 1.3,
                          ),
                        ),
                        const SizedBox(height: 4),
                        Text(
                          a.instruction,
                          style: const TextStyle(
                            fontSize: 13,
                            color: AegisColors.textSecondary,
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

  Widget _buildMyReportsList(List<FieldReport> reports, WorkstationEngine eng, {required bool isCompact}) {
    if (reports.isEmpty) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(Icons.support_agent, size: 42, color: AegisColors.muted),
              const SizedBox(height: 10),
              const Text(
                'Bạn chưa gửi báo cáo sự cố nào.',
                textAlign: TextAlign.center,
                style: TextStyle(fontWeight: FontWeight.w600, fontSize: 14.5),
              ),
              const SizedBox(height: 10),
              FilledButton.tonalIcon(
                onPressed: widget.onOpenFacilityReport,
                icon: const Icon(Icons.add),
                label: const Text('Gửi báo cáo sự cố đầu tiên'),
              ),
            ],
          ),
        ),
      );
    }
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
              color: isCompact ? AegisColors.surface : AegisColors.bg,
              borderRadius: BorderRadius.circular(13),
              border: Border.all(color: AegisColors.border),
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
                      style: const TextStyle(color: AegisColors.muted, fontSize: 11.5),
                    ),
                  ],
                ),
                const SizedBox(height: 8),
                Text(
                  'Tầng ${r.affectedFloor} · ${r.affectedZone}'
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
                    padding: const EdgeInsets.all(10),
                    decoration: BoxDecoration(
                      color: AegisColors.ok.withValues(alpha: 0.12),
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(color: AegisColors.ok.withValues(alpha: 0.45)),
                    ),
                    child: Text(
                      'Phản hồi (${r.updatedBy ?? 'Trung tâm'}): ${r.operatorNote}',
                      style: const TextStyle(color: AegisColors.ok, fontSize: 12.5, fontWeight: FontWeight.w600),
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
    final color = AegisColors.forPriority(alert.priority, isAllClear: alert.isAllClear);
    return Container(
      width: double.infinity,
      padding: EdgeInsets.symmetric(horizontal: compact ? 12 : 15, vertical: compact ? 10 : 12),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(13),
        border: Border.all(color: color.withValues(alpha: 0.75), width: 1.4),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.center,
        children: [
          Icon(
            alert.isAllClear ? Icons.verified_user : Icons.warning_amber_rounded,
            color: color,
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
                    color: color,
                    fontSize: compact ? 13 : 14,
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  alert.instruction,
                  maxLines: compact ? 1 : 2,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontSize: 12, color: AegisColors.textSecondary),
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
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 3),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(6),
        border: Border.all(color: color.withValues(alpha: 0.5)),
      ),
      child: Text(
        text,
        style: TextStyle(fontSize: 10.5, fontWeight: FontWeight.w800, color: color),
      ),
    );
  }
}
