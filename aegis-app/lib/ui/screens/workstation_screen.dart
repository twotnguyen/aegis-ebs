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
    return dt == null ? iso : DateFormat('HH:mm:ss dd/MM').format(dt);
  }

  @override
  Widget build(BuildContext context) {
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
        final isOnline = eng.isOnline;
        final statusColor = isOnline
            ? AegisColors.ok
            : eng.state == WorkstationLinkState.authRejected
                ? AegisColors.critical
                : AegisColors.warning;

        return Column(
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 12, 16, 8),
              child: Card(
                child: Padding(
                  padding: const EdgeInsets.all(14),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Wrap(
                        spacing: 12,
                        runSpacing: 8,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          Container(
                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                            decoration: BoxDecoration(
                              color: statusColor.withValues(alpha: 0.16),
                              borderRadius: BorderRadius.circular(999),
                              border: Border.all(color: statusColor),
                            ),
                            child: Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Icon(
                                  isOnline ? Icons.verified_user : Icons.sync_problem,
                                  size: 15,
                                  color: statusColor,
                                ),
                                const SizedBox(width: 6),
                                Text(
                                  isOnline ? 'TRỰC TUYẾN' : 'ĐANG KẾT NỐI LẠI',
                                  style: TextStyle(
                                    color: statusColor,
                                    fontWeight: FontWeight.w800,
                                    fontSize: 12,
                                  ),
                                ),
                              ],
                            ),
                          ),
                          Text(
                            '${eng.deviceProfile?.deviceCode ?? ''} · ${eng.locationDisplay}',
                            style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14.5),
                          ),
                          if (eng.resolvedHost.isNotEmpty)
                            Text(
                              'TLS ${eng.resolvedHost}:${eng.resolvedPort} · Multicast ok=${eng.multicastValidCount}',
                              style: const TextStyle(color: AegisColors.muted, fontSize: 12),
                            ),
                          if (widget.savedDevices.length > 1)
                            PopupMenuButton<DeviceProfile>(
                              tooltip: 'Đổi nhanh máy trạm (Multi-Profile Demo)',
                              onSelected: widget.onSwitchDevice,
                              itemBuilder: (_) => widget.savedDevices
                                  .map((d) => PopupMenuItem(
                                        value: d,
                                        child: Text(
                                          '${d.deviceCode}${d.label.isNotEmpty ? ' · ${d.label}' : ''}',
                                        ),
                                      ))
                                  .toList(),
                              child: const Chip(
                                avatar: Icon(Icons.swap_horiz, size: 16),
                                label: Text('Đổi máy trạm'),
                              ),
                            ),
                          ActionChip(
                            avatar: const Icon(Icons.add_circle_outline, size: 16),
                            label: const Text('Thêm máy'),
                            onPressed: widget.onAddNewDevice,
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      Text(
                        eng.statusMessage,
                        style: const TextStyle(color: AegisColors.muted, fontSize: 12),
                      ),
                      const SizedBox(height: 12),
                      Wrap(
                        spacing: 10,
                        runSpacing: 8,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          FilledButton.icon(
                            style: FilledButton.styleFrom(backgroundColor: AegisColors.critical),
                            onPressed: widget.onOpenQuickSos,
                            icon: const Icon(Icons.sos),
                            label: const Text('BÁO KHẨN SOS'),
                          ),
                          FilledButton.tonalIcon(
                            onPressed: widget.onOpenFacilityReport,
                            icon: const Icon(Icons.build_circle_outlined, color: AegisColors.warning),
                            label: const Text('Báo sự cố (Mất mạng / Điện / Nước...)'),
                          ),
                          OutlinedButton.icon(
                            onPressed: widget.onOpenServerSwitcher,
                            icon: const Icon(Icons.router, size: 17),
                            label: const Text('Đổi IP Server & Test'),
                          ),
                          OutlinedButton.icon(
                            onPressed: isOnline ? eng.syncNow : eng.reconnectNow,
                            icon: const Icon(Icons.sync, size: 17),
                            label: Text(isOnline ? 'Đồng bộ SYNC' : 'Nối lại ngay'),
                          ),
                          Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Switch(
                                value: widget.alarmSound.enabled,
                                onChanged: (v) {
                                  widget.alarmSound.enabled = v;
                                  if (!v) widget.alarmSound.stopLoop();
                                  setState(() {});
                                },
                              ),
                              const Text('Âm thanh', style: TextStyle(fontSize: 12.5)),
                            ],
                          ),
                          if (DesktopIntegration.isDesktop)
                            Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Switch(
                                  value: widget.launchAtLogin,
                                  onChanged: widget.onToggleLaunchAtLogin,
                                ),
                                const Text('Tự chạy khi mở máy', style: TextStyle(fontSize: 12.5)),
                              ],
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
                padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
                child: _HeroAlertBanner(
                  alert: heroAlert,
                  onAck: () => widget.onAcknowledge(heroAlert),
                ),
              ),

            TabBar(
              controller: _tabs,
              tabs: [
                Tab(
                  icon: const Icon(Icons.notifications_active_outlined, size: 18),
                  text: 'Hộp thư cảnh báo (${eng.alerts.length})',
                ),
                Tab(
                  icon: const Icon(Icons.assignment_outlined, size: 18),
                  text: 'Báo cáo đã gửi (${reports.length}${eng.offlineReportQueueCount > 0 ? ' · ${eng.offlineReportQueueCount} chờ mạng' : ''})',
                ),
              ],
            ),

            Expanded(
              child: TabBarView(
                controller: _tabs,
                children: [
                  _buildAlertsList(eng.alerts),
                  _buildMyReportsList(reports, eng),
                ],
              ),
            ),
          ],
        );
      },
    );
  }

  Widget _buildAlertsList(List<AlertItem> alerts) {
    if (alerts.isEmpty) {
      return const Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.verified_user_outlined, size: 52, color: AegisColors.ok),
            SizedBox(height: 12),
            Text(
              'Khu vực đang an toàn — Chưa có cảnh báo nào.',
              style: TextStyle(fontSize: 15, fontWeight: FontWeight.w600),
            ),
            SizedBox(height: 4),
            Text(
              'Ứng dụng đang kết nối nền TLS và lưu hộp thư cục bộ SQLite.',
              style: TextStyle(color: AegisColors.muted, fontSize: 12.5),
            ),
          ],
        ),
      );
    }
    return ListView.separated(
      padding: const EdgeInsets.all(16),
      itemCount: alerts.length,
      separatorBuilder: (_, _) => const SizedBox(height: 10),
      itemBuilder: (context, i) {
        final a = alerts[i];
        final color = AegisColors.forPriority(a.priority, isAllClear: a.isAllClear);
        return Card(
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(12),
            side: BorderSide(color: a.isActive ? color : AegisColors.border, width: a.isActive ? 1.5 : 1),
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
                    _Pill(
                      text: a.isAllClear ? 'ALL-CLEAR' : a.priority.wire,
                      color: color,
                    ),
                    _Pill(text: 'Rev ${a.revision}', color: AegisColors.muted),
                    if (a.cancelled) const _Pill(text: 'ĐÃ HỦY', color: AegisColors.muted),
                    if (a.isUserAcked)
                      const _Pill(text: '✓ ĐÃ XÁC NHẬN (ACK_USER)', color: AegisColors.ok)
                    else if (a.ackReceivedSentAt != null)
                      const _Pill(text: 'Máy đã lưu (ACK_RECEIVED)', color: AegisColors.info),
                    Text(
                      _fmtTime(a.receivedAt),
                      style: const TextStyle(color: AegisColors.muted, fontSize: 12),
                    ),
                  ],
                ),
                const SizedBox(height: 8),
                Text(a.title, style: const TextStyle(fontSize: 15.5, fontWeight: FontWeight.w700)),
                const SizedBox(height: 4),
                Text(a.instruction, style: const TextStyle(fontSize: 13.5, height: 1.4)),
                if (a.isActive && !a.isUserAcked && !a.isAllClear) ...[
                  const SizedBox(height: 12),
                  Align(
                    alignment: Alignment.centerRight,
                    child: FilledButton.icon(
                      style: FilledButton.styleFrom(backgroundColor: color),
                      onPressed: () => widget.onAcknowledge(a),
                      icon: const Icon(Icons.check_circle_outline, size: 18),
                      label: const Text('Xác nhận đã đọc (ACK_USER)'),
                    ),
                  ),
                ],
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _buildMyReportsList(List<FieldReport> reports, WorkstationEngine eng) {
    if (reports.isEmpty) {
      return Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            const Icon(Icons.support_agent, size: 52, color: AegisColors.muted),
            const SizedBox(height: 12),
            const Text('Bạn chưa gửi báo cáo sự cố nào.', style: TextStyle(fontWeight: FontWeight.w600)),
            const SizedBox(height: 8),
            FilledButton.tonalIcon(
              onPressed: widget.onOpenFacilityReport,
              icon: const Icon(Icons.add),
              label: const Text('Gửi báo cáo sự cố vận hành đầu tiên'),
            ),
          ],
        ),
      );
    }
    return RefreshIndicator(
      onRefresh: () => eng.refreshMyReports(),
      child: ListView.separated(
        padding: const EdgeInsets.all(16),
        itemCount: reports.length,
        separatorBuilder: (_, _) => const SizedBox(height: 10),
        itemBuilder: (context, i) {
          final r = reports[i];
          final stColor = AegisColors.forReportStatus(r.status);
          return Card(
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
                      _Pill(
                        text: r.isSos ? 'SOS KHẨN CẤP' : 'FACILITY · ${r.category}',
                        color: r.isSos ? AegisColors.critical : AegisColors.warning,
                      ),
                      _Pill(text: r.status.labelVi, color: stColor),
                      Text(_fmtTime(r.at), style: const TextStyle(color: AegisColors.muted, fontSize: 12)),
                    ],
                  ),
                  const SizedBox(height: 8),
                  Text(
                    'Khu vực ảnh hưởng: Tầng ${r.affectedFloor} · ${r.affectedZone}'
                    '${r.affectedZoneLabel.isNotEmpty && r.affectedZoneLabel != r.affectedZone ? ' (${r.affectedZoneLabel})' : ''}'
                    '${r.affectedAsset.isNotEmpty ? ' · Thiết bị: ${r.affectedAsset}' : ''}',
                    style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13.5),
                  ),
                  if (r.note.isNotEmpty) ...[
                    const SizedBox(height: 4),
                    Text(r.note, style: const TextStyle(color: Color(0xFFE2E8F0), fontSize: 13)),
                  ],
                  if (r.operatorNote != null && r.operatorNote!.isNotEmpty) ...[
                    const SizedBox(height: 8),
                    Container(
                      width: double.infinity,
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: AegisColors.ok.withValues(alpha: 0.12),
                        borderRadius: BorderRadius.circular(8),
                        border: Border.all(color: AegisColors.ok.withValues(alpha: 0.5)),
                      ),
                      child: Text(
                        'Phản hồi từ ${r.updatedBy ?? 'Trung tâm chỉ huy'}: ${r.operatorNote}',
                        style: const TextStyle(color: AegisColors.ok, fontSize: 12.5, fontWeight: FontWeight.w600),
                      ),
                    ),
                  ],
                ],
              ),
            ),
          );
        },
      ),
    );
  }
}

class _HeroAlertBanner extends StatelessWidget {
  const _HeroAlertBanner({required this.alert, required this.onAck});

  final AlertItem alert;
  final VoidCallback onAck;

  @override
  Widget build(BuildContext context) {
    final color = AegisColors.forPriority(alert.priority, isAllClear: alert.isAllClear);
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.16),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: color, width: 1.5),
      ),
      child: Row(
        children: [
          Icon(
            alert.isAllClear ? Icons.verified_user : Icons.warning_amber_rounded,
            color: color,
            size: 28,
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '[${alert.isAllClear ? 'ALL-CLEAR' : alert.priority.wire}] ${alert.title}',
                  style: TextStyle(fontWeight: FontWeight.w800, color: color, fontSize: 14.5),
                ),
                const SizedBox(height: 2),
                Text(
                  alert.instruction,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontSize: 12.5),
                ),
              ],
            ),
          ),
          if (!alert.isUserAcked && !alert.isAllClear) ...[
            const SizedBox(width: 10),
            FilledButton(
              style: FilledButton.styleFrom(backgroundColor: color),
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
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.16),
        borderRadius: BorderRadius.circular(6),
        border: Border.all(color: color.withValues(alpha: 0.6)),
      ),
      child: Text(
        text,
        style: TextStyle(fontSize: 11, fontWeight: FontWeight.w700, color: color),
      ),
    );
  }
}
