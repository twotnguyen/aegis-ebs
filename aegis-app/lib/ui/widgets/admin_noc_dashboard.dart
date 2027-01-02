import 'dart:io';

import 'package:flutter/material.dart';

import '../../core/models/noc_models.dart';
import '../../core/services/operator_engine.dart';
import '../theme/aegis_theme.dart';
import 'admin_ops_dialogs.dart';

/// Real-time Admin System Monitoring (NOC) Dashboard inside the Desktop & Mobile Flutter App:
/// - KPI strip + LIVE / DRILL System Mode toggle
/// - Interactive 2D Building Heatmap (floors x zones)
/// - Live ESP32-S3 Sensor Telemetry Cards (KY-026, MQ-2, RSSI, Uptime, Health Watchdog, Test/Reboot)
/// - Real-time System Event Timeline with severity filter
class AdminNocDashboard extends StatefulWidget {
  const AdminNocDashboard({
    super.key,
    required this.engine,
    required this.onJumpToBroadcastForZone,
    this.onOpenWeb3dTwin,
  });

  final OperatorEngine engine;
  final void Function(int floorNumber, String zoneCode) onJumpToBroadcastForZone;
  final VoidCallback? onOpenWeb3dTwin;

  @override
  State<AdminNocDashboard> createState() => _AdminNocDashboardState();
}

class _AdminNocDashboardState extends State<AdminNocDashboard> {
  final _eventSearchCtrl = TextEditingController();
  String _eventFilter = 'ALL'; // ALL | CRITICAL | EMERGENCY | WARNING | INFO
  String _eventIncidentFilter = 'ALL';
  String _eventTimeWindow = 'ALL'; // ALL | 15M | 1H | TODAY

  @override
  void dispose() {
    _eventSearchCtrl.dispose();
    super.dispose();
  }

  bool get _hasEventFilters =>
      _eventFilter != 'ALL' ||
      _eventIncidentFilter != 'ALL' ||
      _eventTimeWindow != 'ALL' ||
      _eventSearchCtrl.text.trim().isNotEmpty;

  void _resetEventFilters() {
    setState(() {
      _eventFilter = 'ALL';
      _eventIncidentFilter = 'ALL';
      _eventTimeWindow = 'ALL';
      _eventSearchCtrl.clear();
    });
  }

  String _inferEventIncidentType(LiveSystemEvent ev) {
    final hay = '${ev.kind} ${ev.source} ${ev.message}'.toUpperCase();
    if (hay.contains('OFFSITE') || hay.contains('RELAY') || hay.contains('TELEGRAM') || hay.contains('SMTP')) {
      return 'OFFSITE';
    }
    if (hay.contains('FIRE') || hay.contains('KY-026') || hay.contains('CHÁY')) return 'FIRE';
    if (hay.contains('GAS') || hay.contains('MQ-2') || hay.contains('KHÍ')) return 'GAS_LEAK';
    if (hay.contains('ALL_CLEAR') || hay.contains('ALL-CLEAR') || hay.contains('AN TOÀN') || hay.contains('CANCEL')) {
      return 'ALL_CLEAR';
    }
    if (hay.contains('SOS') || hay.contains('EVAC') || hay.contains('SƠ TÁN')) return 'EVAC_SOS';
    if (hay.contains('SECURITY') || hay.contains('AN NINH') || hay.contains('LOCKDOWN')) {
      return 'SECURITY';
    }
    if (hay.contains('FACILITY') ||
        hay.contains('POWER') ||
        hay.contains('NET_OUTAGE') ||
        hay.contains('WATER') ||
        hay.contains('HVAC') ||
        hay.contains('HARDWARE')) {
      return 'INFRASTRUCTURE';
    }
    return 'ADMIN_SECURITY';
  }

  bool _matchesEventFilters(LiveSystemEvent ev) {
    if (_eventFilter != 'ALL') {
      final lvl = ev.level.toUpperCase();
      if (_eventFilter == 'CRITICAL' && lvl != 'CRITICAL') return false;
      if (_eventFilter == 'EMERGENCY' && lvl != 'EMERGENCY' && lvl != 'CRITICAL') return false;
      if (_eventFilter == 'WARNING' && lvl != 'WARN' && lvl != 'WARNING') return false;
      if (_eventFilter == 'INFO' && lvl != 'INFO' && lvl != 'OK') return false;
    }
    if (_eventIncidentFilter != 'ALL' && _inferEventIncidentType(ev) != _eventIncidentFilter) {
      return false;
    }
    if (_eventTimeWindow != 'ALL') {
      final parsed = DateTime.tryParse(ev.ts)?.toLocal();
      if (parsed != null) {
        final now = DateTime.now();
        if (_eventTimeWindow == '15M' && now.difference(parsed) > const Duration(minutes: 15)) {
          return false;
        }
        if (_eventTimeWindow == '1H' && now.difference(parsed) > const Duration(hours: 1)) {
          return false;
        }
        if (_eventTimeWindow == 'TODAY') {
          final startToday = DateTime(now.year, now.month, now.day);
          if (parsed.isBefore(startToday)) return false;
        }
      }
    }
    final q = _eventSearchCtrl.text.trim().toLowerCase();
    if (q.isNotEmpty) {
      final hay = '${ev.kind} ${ev.level} ${ev.source} ${ev.message}'.toLowerCase();
      if (!hay.contains(q)) return false;
    }
    return true;
  }

  Color _zoneColor(ZoneStatusInfo z, OperatorEngine eng, AegisPalette p) {
    final hasPendingCd = eng.pendingSensorCountdowns.any(
      (c) => c.floorNumber == z.floorNumber && (c.zoneCode.isEmpty || c.zoneCode == z.zoneCode),
    );
    final tel = eng.deviceTelemetry.where((d) => d.zoneCode == z.zoneCode).toList();
    final hasLocalCrit = tel.any((d) => d.sensorStage == 'LOCAL_CRITICAL');
    final hasVerifying = tel.any((d) => d.sensorStage == 'VERIFYING');
    final hasCritAlert = eng.activeAlerts.any((a) {
      final pri = a.priority.toUpperCase();
      if (pri != 'CRITICAL' && pri != 'EMERGENCY') return false;
      final scopeFloor = a.scopeFloorNumber;
      return scopeFloor == null || scopeFloor == 0 || scopeFloor == z.floorNumber;
    });
    final hasWarnAlert = eng.activeAlerts.any((a) {
      final scopeFloor = a.scopeFloorNumber;
      return a.priority.toUpperCase() == 'WARNING' &&
          (scopeFloor == null || scopeFloor == 0 || scopeFloor == z.floorNumber);
    });

    if ((hasCritAlert && z.online > 0) || hasLocalCrit) return AegisColors.critical;
    if (hasPendingCd) return AegisColors.emergency;
    if (hasVerifying || (hasWarnAlert && z.online > 0)) return AegisColors.warning;
    if (z.online > 0) return AegisColors.ok;
    return p.muted;
  }

  String _zoneStateLabel(ZoneStatusInfo z, OperatorEngine eng) {
    final hasPendingCd = eng.pendingSensorCountdowns.any(
      (c) => c.floorNumber == z.floorNumber && (c.zoneCode.isEmpty || c.zoneCode == z.zoneCode),
    );
    if (hasPendingCd) return 'Chờ 10s';
    final tel = eng.deviceTelemetry.where((d) => d.zoneCode == z.zoneCode).toList();
    if (tel.any((d) => d.sensorStage == 'LOCAL_CRITICAL')) return 'CRITICAL';
    if (tel.any((d) => d.sensorStage == 'VERIFYING')) return 'Xác minh 5s';
    final hasCrit = z.online > 0 &&
        eng.activeAlerts.any((a) {
          final pri = a.priority.toUpperCase();
          return (pri == 'CRITICAL' || pri == 'EMERGENCY') &&
              (a.scopeFloorNumber == null || a.scopeFloorNumber == 0 || a.scopeFloorNumber == z.floorNumber);
        });
    if (hasCrit) return 'BÁO ĐỘNG';
    return z.online > 0 ? '● ${z.online} online' : '—';
  }

  Future<void> _showZoneInspectSheet(ZoneStatusInfo z, OperatorEngine eng) async {
    final p = AegisPalette.of(context);
    final zoneTel = eng.deviceTelemetry.where((d) => d.zoneCode == z.zoneCode).toList();
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Row(
          children: [
            Icon(Icons.apartment_outlined, color: p.brand, size: 22),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                'Tầng ${z.floorNumber} · ${z.zoneLabel} (${z.zoneCode})',
                style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w800),
              ),
            ),
          ],
        ),
        content: SizedBox(
          width: 440,
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Wrap(
                  spacing: 8,
                  runSpacing: 6,
                  children: [
                    AegisStatusBadge(
                      label: 'Trực tuyến: ${z.online} / ${z.devicesTotal}',
                      color: z.online > 0 ? AegisColors.ok : p.muted,
                      compact: true,
                    ),
                    AegisStatusBadge(
                      label: 'Đã xác nhận ACK: ${z.userAcknowledged}',
                      color: AegisColors.info,
                      compact: true,
                    ),
                    if (z.failed > 0)
                      AegisStatusBadge(
                        label: 'Lỗi giao tin: ${z.failed}',
                        color: AegisColors.critical,
                        compact: true,
                      ),
                  ],
                ),
                const SizedBox(height: 12),
                if (zoneTel.isEmpty)
                  Text(
                    'Chưa có cảm biến phần cứng ESP32 gửi Telemetry tại khu vực này.',
                    style: TextStyle(fontSize: 12.5, color: p.muted),
                  )
                else ...[
                  Text(
                    'Cảm biến phần cứng tại khu vực:',
                    style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: p.text),
                  ),
                  const SizedBox(height: 6),
                  ...zoneTel.map((d) => Padding(
                        padding: const EdgeInsets.only(bottom: 6),
                        child: Text(
                          '• ${d.deviceCode}: ${d.sensorStage} · KY-026=${d.ky026Do ?? '—'} (${d.ky026AoMv ?? '—'}mV) · MQ-2=${d.mq2AoMv ?? '—'}mV · RSSI=${d.rssiDbm ?? '—'}dBm',
                          style: TextStyle(fontSize: 12, color: p.textSecondary),
                        ),
                      )),
                ],
              ],
            ),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('Đóng'),
          ),
          FilledButton.icon(
            onPressed: () {
              Navigator.of(ctx).pop();
              widget.onJumpToBroadcastForZone(z.floorNumber, z.zoneCode);
            },
            icon: const Icon(Icons.campaign_outlined, size: 17),
            label: const Text('Phát cảnh báo khu vực này'),
          ),
        ],
      ),
    );
  }

  Future<void> _openDeviceHwTest(DeviceTelemetryInfo d) async {
    await showDialog<void>(
      context: context,
      builder: (_) => DeviceHwTestDialog(
        deviceCode: d.deviceCode,
        locationLabel: 'Tầng ${d.floorNumber} · ${d.zoneLabel}',
        onRunTest: (comp) => widget.engine.runDeviceHwTest(
          deviceCode: d.deviceCode,
          component: comp,
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final eng = widget.engine;
    final width = MediaQuery.sizeOf(context).width;
    final isNarrow = width < 680;
    final isWideNoc = width >= 1160;

    final onlineDevices = eng.metrics.connected > 0
        ? eng.metrics.connected
        : eng.floorStatuses.fold(0, (s, f) => s + f.onlineTotal);
    final anomalyCount = eng.healthAnomaliesCount;
    final isLive = eng.isLiveMode;

    final filteredEvents = eng.liveEvents.where(_matchesEventFilters).toList();

    final kpiCard = Card(
      child: Padding(
        padding: EdgeInsets.all(isNarrow ? 14 : 18),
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
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(Icons.monitor_heart_outlined, color: p.brand, size: 22),
                      const SizedBox(width: 8),
                      Flexible(
                        child: Text(
                          'Trung tâm Giám sát Toàn Hệ thống (NOC)',
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(
                            fontSize: isNarrow ? 15.5 : 18,
                            fontWeight: FontWeight.w800,
                            color: p.text,
                          ),
                        ),
                      ),
                    ],
                  ),
                  Wrap(
                    spacing: 8,
                    runSpacing: 6,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      SegmentedButton<String>(
                        showSelectedIcon: false,
                        style: const ButtonStyle(
                          visualDensity: VisualDensity.compact,
                        ),
                        segments: const [
                          ButtonSegment(
                            value: 'LIVE',
                            icon: Icon(Icons.shield_outlined, size: 15),
                            label: Text('LIVE'),
                          ),
                          ButtonSegment(
                            value: 'DRILL',
                            icon: Icon(Icons.science_outlined, size: 15),
                            label: Text('DRILL'),
                          ),
                        ],
                        selected: {eng.systemMode},
                        onSelectionChanged: (s) async {
                          final messenger = ScaffoldMessenger.of(context);
                          final msg = await eng.setSystemMode(s.first);
                          if (mounted) messenger.showSnackBar(SnackBar(content: Text(msg)));
                        },
                      ),
                      if ((Platform.isMacOS || Platform.isWindows || Platform.isLinux) &&
                          widget.onOpenWeb3dTwin != null)
                        OutlinedButton.icon(
                          style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                          onPressed: widget.onOpenWeb3dTwin,
                          icon: const Icon(Icons.view_in_ar_outlined, size: 16),
                          label: const Text('3D Twin'),
                        ),
                      IconButton(
                        tooltip: 'Làm mới dữ liệu giám sát',
                        visualDensity: VisualDensity.compact,
                        onPressed: eng.refreshLiveStatus,
                        icon: Icon(Icons.refresh, size: 19, color: p.muted),
                      ),
                    ],
                  ),
                ],
              ),
            ),
            const SizedBox(height: 8),
            Container(
              width: double.infinity,
              padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 7),
              decoration: BoxDecoration(
                color: (isLive ? AegisColors.critical : AegisColors.info)
                    .withValues(alpha: p.isDark ? 0.14 : 0.08),
                borderRadius: BorderRadius.circular(9),
                border: Border.all(
                  color: (isLive ? AegisColors.critical : AegisColors.info)
                      .withValues(alpha: 0.45),
                ),
              ),
              child: Text(
                isLive
                    ? 'CHẾ ĐỘ VẬN HÀNH THẬT (LIVE): Cảnh báo tự động từ cảm biến Lửa/Gas phát trực tiếp không gắn nhãn mô phỏng.'
                    : 'CHẾ ĐỘ DIỄN TẬP (DRILL): Cảnh báo tự động gắn nhãn [SIMULATION] để kiểm thử & huấn luyện an toàn.',
                style: TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.w700,
                  color: p.semanticText(isLive ? AegisColors.critical : AegisColors.info),
                ),
              ),
            ),
            const SizedBox(height: 14),
            LayoutBuilder(
              builder: (_, c) {
                final cols = c.maxWidth >= 760 ? 4 : 2;
                const gap = 10.0;
                final cardW = (c.maxWidth - gap * (cols - 1)) / cols;
                return Wrap(
                  spacing: gap,
                  runSpacing: gap,
                  children: [
                    _kpiTile(
                      p,
                      width: cardW,
                      title: 'Thiết bị trực tuyến',
                      value: '$onlineDevices',
                      sub: 'Đang kết nối · TLS :9443',
                      accent: onlineDevices > 0 ? AegisColors.ok : p.muted,
                      icon: Icons.devices_outlined,
                    ),
                    _kpiTile(
                      p,
                      width: cardW,
                      title: 'Cảnh báo đang phát',
                      value: '${eng.activeAlerts.length}',
                      sub: eng.pendingSensorCountdowns.isNotEmpty
                          ? '${eng.pendingSensorCountdowns.length} cảm biến đang đếm 10s!'
                          : (eng.activeAlerts.isNotEmpty
                              ? 'Đang có cảnh báo hiệu lực'
                              : 'Tất cả ổn định'),
                      accent: eng.activeAlerts.isNotEmpty || eng.pendingSensorCountdowns.isNotEmpty
                          ? AegisColors.critical
                          : AegisColors.ok,
                      icon: Icons.campaign_outlined,
                    ),
                    _kpiTile(
                      p,
                      width: cardW,
                      title: 'Cảm biến ESP32-S3',
                      value: '${eng.deviceTelemetry.length}',
                      sub: anomalyCount > 0 ? '$anomalyCount cảnh báo sức khỏe' : 'Tín hiệu khỏe mạnh',
                      accent: anomalyCount > 0 ? AegisColors.warning : AegisColors.ok,
                      icon: Icons.sensors,
                    ),
                    _kpiTile(
                      p,
                      width: cardW,
                      title: 'Độ trễ giao tin',
                      value: '${eng.metrics.p50.toStringAsFixed(0)} / ${eng.metrics.p95.toStringAsFixed(0)} ms',
                      sub: 'p50 / p95 · Retry: ${eng.metrics.retryCount}',
                      accent: AegisColors.info,
                      icon: Icons.speed_outlined,
                    ),
                  ],
                );
              },
            ),
          ],
        ),
      ),
    );

    final telemetryCard = Card(
      child: Padding(
        padding: EdgeInsets.all(isNarrow ? 14 : 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            SizedBox(
              width: double.infinity,
              child: Wrap(
                spacing: 10,
                runSpacing: 6,
                crossAxisAlignment: WrapCrossAlignment.center,
                alignment: WrapAlignment.spaceBetween,
                children: [
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(Icons.memory_outlined, color: p.brand, size: 20),
                      const SizedBox(width: 8),
                      Flexible(
                        child: Text(
                          'Giám sát cảm biến ESP32-S3 thời gian thực',
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(fontSize: 15.5, fontWeight: FontWeight.w800, color: p.text),
                        ),
                      ),
                    ],
                  ),
                  AegisStatusBadge(
                    label: '${eng.deviceTelemetry.length} mạch đang báo cáo',
                    color: eng.deviceTelemetry.isNotEmpty ? AegisColors.ok : p.muted,
                    compact: true,
                  ),
                ],
              ),
            ),
            const SizedBox(height: 10),
            if (eng.deviceTelemetry.isEmpty)
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: p.surfaceHigh,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: p.border),
                ),
                child: Text(
                  'Chưa nhận được gói Telemetry cảm biến nào. Ngay khi mạch ESP32-S3 kết nối TLS và gửi HEARTBEAT (mỗi 10 giây), chỉ số Lửa KY-026, Khí gas MQ-2, Wi-Fi RSSI và sức khỏe mạch sẽ hiện trực tiếp tại đây.',
                  style: TextStyle(fontSize: 12.5, color: p.muted, height: 1.4),
                ),
              )
            else
              Wrap(
                spacing: 10,
                runSpacing: 10,
                children: eng.deviceTelemetry
                    .map((d) => _buildTelemetryCard(p, d, eng, isNarrow || isWideNoc))
                    .toList(),
              ),
          ],
        ),
      ),
    );

    final heatmapCard = Card(
      child: Padding(
        padding: EdgeInsets.all(isNarrow ? 14 : 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            SizedBox(
              width: double.infinity,
              child: Wrap(
                spacing: 10,
                runSpacing: 6,
                crossAxisAlignment: WrapCrossAlignment.center,
                alignment: WrapAlignment.spaceBetween,
                children: [
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(Icons.grid_view_rounded, color: p.brand, size: 20),
                      const SizedBox(width: 8),
                      Flexible(
                        child: Text(
                          'Bản đồ Tòa nhà 2D thời gian thực',
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(fontSize: 15.5, fontWeight: FontWeight.w800, color: p.text),
                        ),
                      ),
                    ],
                  ),
                  Wrap(
                    spacing: 6,
                    runSpacing: 4,
                    children: [
                      const AegisStatusBadge(label: 'Bình thường', color: AegisColors.ok, compact: true),
                      const AegisStatusBadge(label: 'Xác minh 5s', color: AegisColors.warning, compact: true),
                      const AegisStatusBadge(label: 'Chờ Admin 10s', color: AegisColors.emergency, compact: true),
                      const AegisStatusBadge(label: 'CRITICAL', color: AegisColors.critical, compact: true),
                    ],
                  ),
                ],
              ),
            ),
            const SizedBox(height: 12),
            if (eng.floorStatuses.isEmpty)
              Text(
                'Đang chờ dữ liệu sơ đồ tầng từ máy chủ...',
                style: TextStyle(fontSize: 12.5, color: p.muted),
              )
            else
              Column(
                children: eng.floorStatuses.reversed.map((floor) {
                  return Padding(
                    padding: const EdgeInsets.only(bottom: 6),
                    child: Row(
                      children: [
                        SizedBox(
                          width: 54,
                          child: Text(
                            'Tầng ${floor.floorNumber}',
                            style: TextStyle(
                              fontSize: 12,
                              fontWeight: FontWeight.w800,
                              color: p.textSecondary,
                              fontFeatures: const [FontFeature.tabularFigures()],
                            ),
                          ),
                        ),
                        Expanded(
                          child: Row(
                            children: floor.zones.map((z) {
                              final color = _zoneColor(z, eng, p);
                              final fg = p.semanticText(color);
                              final stateLbl = _zoneStateLabel(z, eng);
                              return Expanded(
                                child: Padding(
                                  padding: const EdgeInsets.symmetric(horizontal: 3),
                                  child: InkWell(
                                    borderRadius: BorderRadius.circular(8),
                                    onTap: () => _showZoneInspectSheet(z, eng),
                                    child: Container(
                                      padding: EdgeInsets.symmetric(
                                        horizontal: isNarrow ? 4 : 8,
                                        vertical: 8,
                                      ),
                                      decoration: BoxDecoration(
                                        color: color.withValues(alpha: p.isDark ? 0.16 : 0.10),
                                        borderRadius: BorderRadius.circular(8),
                                        border: Border.all(
                                          color: color.withValues(alpha: 0.55),
                                        ),
                                      ),
                                      child: Column(
                                        crossAxisAlignment: CrossAxisAlignment.start,
                                        children: [
                                          Text(
                                            z.zoneCode,
                                            maxLines: 1,
                                            overflow: TextOverflow.ellipsis,
                                            style: TextStyle(
                                              fontSize: isNarrow ? 10.5 : 11.5,
                                              fontWeight: FontWeight.w800,
                                              color: p.text,
                                            ),
                                          ),
                                          const SizedBox(height: 2),
                                          Text(
                                            stateLbl,
                                            maxLines: 1,
                                            overflow: TextOverflow.ellipsis,
                                            style: TextStyle(
                                              fontSize: 10.5,
                                              fontWeight: FontWeight.w700,
                                              color: fg,
                                              fontFeatures: const [FontFeature.tabularFigures()],
                                            ),
                                          ),
                                        ],
                                      ),
                                    ),
                                  ),
                                ),
                              );
                            }).toList(),
                          ),
                        ),
                      ],
                    ),
                  );
                }).toList(),
              ),
          ],
        ),
      ),
    );

    final timelineCard = Card(
      child: Padding(
        padding: EdgeInsets.all(isNarrow ? 14 : 18),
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
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(Icons.timeline_rounded, color: p.brand, size: 20),
                      const SizedBox(width: 8),
                      Flexible(
                        child: Text(
                          'Dòng sự kiện trực tiếp (${filteredEvents.length}/${eng.liveEvents.length})',
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(fontSize: 15.5, fontWeight: FontWeight.w800, color: p.text),
                        ),
                      ),
                    ],
                  ),
                  if (_hasEventFilters)
                    OutlinedButton.icon(
                      key: const ValueKey('noc_timeline_reset_btn'),
                      style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                      onPressed: _resetEventFilters,
                      icon: const Icon(Icons.filter_alt_off_outlined, size: 15),
                      label: const Text('Đặt lại', style: TextStyle(fontSize: 11.5)),
                    ),
                ],
              ),
            ),
            const SizedBox(height: 10),
            // Search + Incident type + Time window filter row
            LayoutBuilder(
              builder: (_, c) {
                final narrowBar = c.maxWidth < 460;
                final searchBox = TextField(
                  key: const ValueKey('noc_timeline_search'),
                  controller: _eventSearchCtrl,
                  decoration: InputDecoration(
                    isDense: true,
                    hintText: 'Tìm nguồn, thiết bị, nội dung sự kiện...',
                    prefixIcon: const Icon(Icons.search_rounded, size: 17),
                    suffixIcon: _eventSearchCtrl.text.isNotEmpty
                        ? IconButton(
                            icon: const Icon(Icons.close_rounded, size: 15),
                            onPressed: () => setState(() => _eventSearchCtrl.clear()),
                          )
                        : null,
                  ),
                  onChanged: (_) => setState(() {}),
                );
                final incDrop = DropdownButtonFormField<String>(
                  key: ValueKey('noc_inc_$_eventIncidentFilter'),
                  isExpanded: true,
                  initialValue: _eventIncidentFilter,
                  decoration: const InputDecoration(isDense: true, labelText: 'Loại sự cố'),
                  items: const [
                    DropdownMenuItem(value: 'ALL', child: Text('Tất cả loại', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'FIRE', child: Text('Cháy / Lửa', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'GAS_LEAK', child: Text('Khí gas', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'EVAC_SOS', child: Text('Sơ tán / SOS', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'SECURITY', child: Text('An ninh', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'INFRASTRUCTURE', child: Text('Hạ tầng', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'ALL_CLEAR', child: Text('Báo an toàn', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'OFFSITE', child: Text('Ngoài LAN', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'ADMIN_SECURITY', child: Text('Quản trị', style: TextStyle(fontSize: 12))),
                  ],
                  onChanged: (v) => setState(() => _eventIncidentFilter = v ?? 'ALL'),
                );
                final timeDrop = DropdownButtonFormField<String>(
                  key: ValueKey('noc_win_$_eventTimeWindow'),
                  isExpanded: true,
                  initialValue: _eventTimeWindow,
                  decoration: const InputDecoration(isDense: true, labelText: 'Cửa sổ'),
                  items: const [
                    DropdownMenuItem(value: 'ALL', child: Text('Tất cả', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: '15M', child: Text('15 phút', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: '1H', child: Text('1 giờ', style: TextStyle(fontSize: 12))),
                    DropdownMenuItem(value: 'TODAY', child: Text('Hôm nay', style: TextStyle(fontSize: 12))),
                  ],
                  onChanged: (v) => setState(() => _eventTimeWindow = v ?? 'ALL'),
                );

                if (narrowBar) {
                  return Column(
                    children: [
                      searchBox,
                      const SizedBox(height: 8),
                      Row(
                        children: [
                          Expanded(child: incDrop),
                          const SizedBox(width: 8),
                          Expanded(child: timeDrop),
                        ],
                      ),
                    ],
                  );
                }
                return Row(
                  children: [
                    Expanded(flex: 4, child: searchBox),
                    const SizedBox(width: 8),
                    Expanded(flex: 3, child: incDrop),
                    const SizedBox(width: 8),
                    Expanded(flex: 2, child: timeDrop),
                  ],
                );
              },
            ),
            const SizedBox(height: 8),
            // Severity chips
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                for (final f in const [
                  ('ALL', 'Tất cả'),
                  ('CRITICAL', 'CRITICAL'),
                  ('EMERGENCY', 'EMERGENCY'),
                  ('WARNING', 'WARNING'),
                  ('INFO', 'INFO'),
                ])
                  ChoiceChip(
                    key: ValueKey('noc_sev_${f.$1}'),
                    label: Text(f.$2, style: const TextStyle(fontSize: 11.5)),
                    selected: _eventFilter == f.$1,
                    visualDensity: VisualDensity.compact,
                    onSelected: (_) => setState(() => _eventFilter = f.$1),
                  ),
              ],
            ),
            const SizedBox(height: 10),
            if (filteredEvents.isEmpty)
              Text(
                _hasEventFilters
                    ? 'Không có sự kiện trực tiếp nào khớp bộ lọc hiện tại.'
                    : 'Chưa có sự kiện mới trong phiên làm việc.',
                style: TextStyle(fontSize: 12.5, color: p.muted),
              )
            else
              Container(
                constraints: BoxConstraints(maxHeight: isWideNoc ? 310 : 260),
                decoration: BoxDecoration(
                  color: p.surfaceHigh,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: p.border),
                ),
                child: ListView.separated(
                  shrinkWrap: true,
                  itemCount: filteredEvents.length,
                  separatorBuilder: (_, _) => Divider(height: 1, color: p.border),
                  itemBuilder: (_, i) {
                    final ev = filteredEvents[i];
                    final evColor = switch (ev.level) {
                      'CRITICAL' => AegisColors.critical,
                      'EMERGENCY' => AegisColors.emergency,
                      'WARN' || 'WARNING' => AegisColors.warning,
                      'OK' => AegisColors.ok,
                      _ => AegisColors.info,
                    };
                    final parsedLocal = DateTime.tryParse(ev.ts)?.toLocal();
                    final timeShort = parsedLocal != null
                        ? '${parsedLocal.hour.toString().padLeft(2, '0')}:'
                            '${parsedLocal.minute.toString().padLeft(2, '0')}:'
                            '${parsedLocal.second.toString().padLeft(2, '0')}'
                        : (ev.ts.length >= 19 ? ev.ts.substring(11, 19) : ev.ts);
                    return Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                      child: Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            timeShort,
                            style: TextStyle(
                              fontFamily: 'monospace',
                              fontSize: 11.5,
                              color: p.muted,
                              fontFeatures: const [FontFeature.tabularFigures()],
                            ),
                          ),
                          const SizedBox(width: 8),
                          AegisStatusBadge(label: ev.level, color: evColor, compact: true),
                          const SizedBox(width: 8),
                          Expanded(
                            child: Text(
                              '${ev.source.isNotEmpty ? '[${ev.source}] ' : ''}${ev.message}',
                              style: TextStyle(fontSize: 12.5, color: p.text),
                            ),
                          ),
                        ],
                      ),
                    );
                  },
                ),
              ),
          ],
        ),
      ),
    );

    return SingleChildScrollView(
      padding: EdgeInsets.all(isNarrow ? 12 : 18),
      child: Align(
        alignment: Alignment.topCenter,
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 1640),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              kpiCard,
              const SizedBox(height: 12),
              if (isWideNoc)
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(flex: 12, child: heatmapCard),
                    const SizedBox(width: 14),
                    Expanded(
                      flex: 9,
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          telemetryCard,
                          const SizedBox(height: 12),
                          timelineCard,
                        ],
                      ),
                    ),
                  ],
                )
              else ...[
                telemetryCard,
                const SizedBox(height: 12),
                heatmapCard,
                const SizedBox(height: 12),
                timelineCard,
              ],
            ],
          ),
        ),
      ),
    );
  }

  Widget _kpiTile(
    AegisPalette p, {
    required double width,
    required String title,
    required String value,
    required String sub,
    required Color accent,
    required IconData icon,
  }) {
    final fg = p.semanticText(accent);
    return SizedBox(
      width: width,
      child: Container(
        padding: const EdgeInsets.all(12),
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
                Icon(icon, size: 16, color: fg),
                const SizedBox(width: 6),
                Expanded(
                  child: Text(
                    title,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(fontSize: 11.5, fontWeight: FontWeight.w700, color: p.muted),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 6),
            Text(
              value,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                fontSize: 18,
                fontWeight: FontWeight.w800,
                color: p.text,
                fontFeatures: const [FontFeature.tabularFigures()],
              ),
            ),
            const SizedBox(height: 2),
            Text(
              sub,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(fontSize: 11, color: fg, fontWeight: FontWeight.w600),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildTelemetryCard(
    AegisPalette p,
    DeviceTelemetryInfo d,
    OperatorEngine eng,
    bool isNarrow,
  ) {
    final stageColor = switch (d.sensorStage) {
      'LOCAL_CRITICAL' => AegisColors.critical,
      'WAITING_ADMIN' => AegisColors.emergency,
      'VERIFYING' => AegisColors.warning,
      _ => d.online ? AegisColors.ok : p.muted,
    };
    final stageText = switch (d.sensorStage) {
      'LOCAL_CRITICAL' => 'BÁO ĐỘNG CỤC BỘ',
      'WAITING_ADMIN' => 'CHỜ ADMIN 10s',
      'VERIFYING' => 'ĐANG XÁC MINH 5s',
      'DISMISSED' => 'ĐÃ HỦY BÁO GIẢ',
      _ => d.online ? 'BÌNH THƯỜNG' : 'MẤT KẾT NỐI',
    };
    final mq2Summary = d.mq2Calibrated == false
        ? 'Đang hiệu chuẩn'
        : (d.mq2Available == false
            ? 'Chưa nối'
            : '${d.mq2AoMv ?? '—'} mV (nền ${d.mq2BaselineMv ?? '—'})');

    return Container(
      width: isNarrow ? double.infinity : 365,
      padding: const EdgeInsets.all(13),
      decoration: BoxDecoration(
        color: stageColor.withValues(alpha: p.isDark ? 0.10 : 0.05),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: stageColor.withValues(alpha: 0.48)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      d.deviceCode,
                      style: TextStyle(fontWeight: FontWeight.w800, fontSize: 14, color: p.text),
                    ),
                    Text(
                      'Tầng ${d.floorNumber} · ${d.zoneLabel}${d.firmwareVersion.isNotEmpty ? ' · v${d.firmwareVersion}' : ''}',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(fontSize: 11.5, color: p.muted),
                    ),
                  ],
                ),
              ),
              AegisStatusBadge(label: stageText, color: stageColor, compact: true),
            ],
          ),
          const SizedBox(height: 8),
          Wrap(
            spacing: 6,
            runSpacing: 6,
            children: [
              _miniChip(p, 'Lửa KY-026: ${d.ky026Do ?? '—'} (${d.ky026AoMv ?? '—'} mV)'),
              _miniChip(p, 'Khí MQ-2: $mq2Summary'),
              if (d.rssiDbm != null) _miniChip(p, 'Wi-Fi: ${d.rssiDbm} dBm'),
              if (d.uptimeSec != null) _miniChip(p, 'Uptime: ${d.uptimeSec}s'),
              if (d.inboxCount != null) _miniChip(p, 'Inbox: ${d.inboxCount}'),
            ],
          ),
          if (d.healthFlags.isNotEmpty) ...[
            const SizedBox(height: 8),
            Wrap(
              spacing: 6,
              runSpacing: 4,
              children: d.healthFlags.map((flag) {
                final c = flag == 'OFFLINE' || flag == 'SENSOR_LOCAL_CRITICAL'
                    ? AegisColors.critical
                    : AegisColors.warning;
                return AegisStatusBadge(label: flag, color: c, compact: true);
              }).toList(),
            ),
          ],
          if (eng.isAdmin && d.online) ...[
            const SizedBox(height: 10),
            Row(
              children: [
                OutlinedButton.icon(
                  style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                  onPressed: () => _openDeviceHwTest(d),
                  icon: const Icon(Icons.memory_outlined, size: 15),
                  label: const Text('Test mạch / Reboot'),
                ),
              ],
            ),
          ],
        ],
      ),
    );
  }

  Widget _miniChip(AegisPalette p, String label) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 3),
      decoration: BoxDecoration(
        color: p.surface,
        borderRadius: BorderRadius.circular(6),
        border: Border.all(color: p.border),
      ),
      child: Text(
        label,
        style: TextStyle(
          fontSize: 11,
          fontWeight: FontWeight.w600,
          color: p.textSecondary,
          fontFeatures: const [FontFeature.tabularFigures()],
        ),
      ),
    );
  }
}
