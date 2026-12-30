import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:intl/intl.dart';

import '../../core/models/server_profile.dart';
import '../../core/services/app_update_service.dart';
import '../../core/services/esp32_control_service.dart';
import '../../core/services/host_server_controller.dart';
import '../theme/aegis_theme.dart';
import '../widgets/admin_ops_dialogs.dart';
import '../widgets/esp32_control_tab.dart';
import '../widgets/qr_dialog.dart';

enum ControlCenterSection { server, dataDemo, esp32Hardware, systemLogs }

/// Cross-platform Desktop All-in-One Control Center embedded inside `AEGIS-EBS`
/// (macOS, Windows, Linux):
/// 1. Tổng quan & Server (Start/Restart/Stop, modes SQLite/Postgres/HA, Quick Launchers, Pre-Flight)
/// 2. Dữ liệu & Demo (Clean DB Wipe + ESP32 Inbox Wipe, Virtual Fleet Simulator, Audit/RMI/Archive)
/// 3. ESP32-S3 & Thiết bị (USB & Remote TLS Reboot, Clear Inbox, 9-component test, Serial, Flash, ADB)
/// 4. Hệ thống & Log (Repo workspace, Toolchain Doctor, TLS SAN, Maven/Vite Build, LAN OTA, Logs)
class HostServerScreen extends StatefulWidget {
  const HostServerScreen({
    super.key,
    required this.controller,
    required this.onSaveRepoPath,
    required this.onApplyLocalIpToClient,
    this.esp32Controller,
  });

  final HostServerController controller;
  final Esp32ControlService? esp32Controller;
  final Future<void> Function(String path) onSaveRepoPath;
  final Future<void> Function(String ip) onApplyLocalIpToClient;

  @override
  State<HostServerScreen> createState() => _HostServerScreenState();
}

class _HostServerScreenState extends State<HostServerScreen> {
  ControlCenterSection _section = ControlCenterSection.server;
  late final TextEditingController _repoCtrl;
  late final TextEditingController _haPrimaryCtrl;
  late final TextEditingController _pgUrlCtrl;
  late final TextEditingController _pgUserCtrl;
  late final TextEditingController _pgPassCtrl;
  late final TextEditingController _fleetCountCtrl;
  late final TextEditingController _fleetUserCtrl;
  late final TextEditingController _fleetPassCtrl;

  Esp32ControlService? _ownedEsp32;
  int _fleetSilentFloor = 0;
  String _esp32WipeNote = '';

  Esp32ControlService get _esp32 => widget.esp32Controller ?? _ownedEsp32!;

  @override
  void initState() {
    super.initState();
    final ctrl = widget.controller;
    _repoCtrl = TextEditingController(text: ctrl.repoPath);
    _haPrimaryCtrl = TextEditingController(text: ctrl.haPrimaryHost);
    _pgUrlCtrl = TextEditingController(text: ctrl.pgUrl);
    _pgUserCtrl = TextEditingController(text: ctrl.pgUser);
    _pgPassCtrl = TextEditingController(text: ctrl.pgPass);
    _fleetCountCtrl = TextEditingController(text: '24');
    _fleetUserCtrl = TextEditingController(text: 'admin');
    _fleetPassCtrl = TextEditingController();
    if (widget.esp32Controller == null) {
      _ownedEsp32 = Esp32ControlService(
        repoPathProvider: () => widget.controller.repoPath,
        onGlobalLog: widget.controller.appendExternalLog,
      );
    }
  }

  @override
  void dispose() {
    _repoCtrl.dispose();
    _haPrimaryCtrl.dispose();
    _pgUrlCtrl.dispose();
    _pgUserCtrl.dispose();
    _pgPassCtrl.dispose();
    _fleetCountCtrl.dispose();
    _fleetUserCtrl.dispose();
    _fleetPassCtrl.dispose();
    _ownedEsp32?.dispose();
    super.dispose();
  }

  void _showQrDialog({required int initialTab}) {
    final ip = widget.controller.primaryLanIp;
    final webUrl = widget.controller.webClientUrl;
    final nativeQr = OnboardingQrPayload(
      host: ip,
      port: 9443,
      serverId: 'AEGIS-BLD-A',
      profileName: 'Host Server ($ip)',
    );
    showDialog<void>(
      context: context,
      builder: (_) => QrShareDialog(
        title: 'Kết nối máy khách tới AEGIS-EBS Server',
        primaryTabLabel: 'Web Client (Trình duyệt)',
        subtitle:
            'Quét bằng camera điện thoại (iPhone / Android) cùng Wi-Fi hoặc Hotspot để mở ngay trên trình duyệt mà không cần cài app:',
        payload: webUrl,
        copyLabel: 'Sao chép URL Web',
        extraLines: [
          'Web Client LAN: $webUrl',
          'IP LAN máy chủ: $ip',
          'Hỗ trợ nhiều tab đồng thời · Tự động đồng bộ 3D Twin',
        ],
        secondaryTabLabel: 'App Native (JSON)',
        secondarySubtitle:
            'Quét hoặc sao chép chuỗi JSON này vào ứng dụng AEGIS-EBS trên Windows / macOS / Android / iOS:',
        secondaryPayload: nativeQr.encode(),
        secondaryCopyLabel: 'Sao chép JSON',
        secondaryExtraLines: [
          'IP LAN hiện tại: $ip',
          'Cổng TLS EBSP/2.0: 9443',
          'Web 3D Digital Twin: http://localhost:5173',
          'Root CA aegis-ca.crt đã nhúng sẵn trong app Flutter.',
        ],
        initialTabIndex: initialTab,
      ),
    );
  }

  Future<void> _showFullDatabaseWipeDialog(HostServerController ctrl) async {
    final selection = await showDialog<ResetDatabaseSelection>(
      context: context,
      builder: (_) => const ResetDatabaseDialog(
        title: 'Xóa sạch Database (Demo mới)',
        subtitle:
            'Chạy ./run demo wipe — hoạt động cả khi Server đang chạy (gửi ADMIN_DB_RESET qua TLS) lẫn khi Server đã dừng (tạo mới DB sạch 26 bảng).',
        showClearEsp32Option: true,
        initialClearEsp32Inbox: true,
      ),
    );
    if (selection == null) return;
    setState(() => _esp32WipeNote = '');
    final ok = await ctrl.runFullDatabaseWipe(historyOnly: selection.isHistoryOnly);
    if (ok && selection.alsoClearEsp32Inbox) {
      final note = await _esp32.clearEsp32InboxBestEffort();
      if (mounted) {
        setState(() => _esp32WipeNote = note);
      }
    }
  }

  Future<void> _showPublishLanUpdateDialog(HostServerController ctrl) async {
    final p = AegisPalette.of(context);
    final verCtrl = TextEditingController(text: AppVersion.current);
    final notesCtrl = TextEditingController(
      text: 'Cập nhật AEGIS-EBS qua LAN Server (${ctrl.primaryLanIp}:9447).',
    );
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Phát hành bản cập nhật qua LAN (:9447)'),
        content: SizedBox(
          width: 440,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'Tự động nén AEGIS-EBS.app mới nhất (và gom sẵn Windows .zip / Android .apk nếu có), '
                'tính SHA-256 và xuất tệp updates/latest.json để các máy trạm LAN tự cập nhật không cần Internet.',
                style: TextStyle(fontSize: 12.5, color: p.muted, height: 1.4),
              ),
              const SizedBox(height: 12),
              TextField(
                controller: verCtrl,
                decoration: const InputDecoration(
                  isDense: true,
                  labelText: 'Số phiên bản (VD: 2.2.1)',
                ),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: notesCtrl,
                maxLines: 3,
                decoration: const InputDecoration(
                  isDense: true,
                  labelText: 'Ghi chú phiên bản (Release Notes)',
                ),
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: const Text('Hủy'),
          ),
          FilledButton.icon(
            onPressed: () => Navigator.of(ctx).pop(true),
            icon: const Icon(Icons.publish, size: 17),
            label: const Text('Đóng gói & Phát hành LAN'),
          ),
        ],
      ),
    );
    final ver = verCtrl.text.trim();
    final notes = notesCtrl.text.trim();
    verCtrl.dispose();
    notesCtrl.dispose();
    if (confirmed == true) {
      await ctrl.publishLanUpdate(version: ver, notes: notes);
    }
  }

  Color _colorForPreFlight(PreFlightStatus status, AegisPalette p) {
    switch (status) {
      case PreFlightStatus.pass:
        return AegisColors.ok;
      case PreFlightStatus.warn:
        return AegisColors.warning;
      case PreFlightStatus.fail:
        return AegisColors.critical;
      case PreFlightStatus.checking:
        return AegisColors.info;
      case PreFlightStatus.idle:
        return p.muted;
    }
  }

  IconData _iconForPreFlight(PreFlightStatus status) {
    switch (status) {
      case PreFlightStatus.pass:
        return Icons.check_circle;
      case PreFlightStatus.warn:
        return Icons.warning_amber_rounded;
      case PreFlightStatus.fail:
        return Icons.cancel;
      case PreFlightStatus.checking:
        return Icons.hourglass_top;
      case PreFlightStatus.idle:
        return Icons.radio_button_unchecked;
    }
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final screenW = MediaQuery.sizeOf(context).width;
    final isNarrow = screenW < 700;

    return ListenableBuilder(
      listenable: Listenable.merge([widget.controller, _esp32]),
      builder: (context, _) {
        final ctrl = widget.controller;
        if (_repoCtrl.text != ctrl.repoPath && ctrl.repoPath.isNotEmpty) {
          _repoCtrl.text = ctrl.repoPath;
        }
        final serverActive = ctrl.isServerActive;
        final serverLabel = ctrl.running
            ? 'ĐANG CHẠY'
            : (ctrl.externalServerRunning ? 'ĐANG CHẠY (NGOÀI APP)' : 'ĐÃ DỪNG');
        final serverColor = serverActive ? AegisColors.ok : p.muted;

        return SingleChildScrollView(
          padding: EdgeInsets.all(isNarrow ? 12 : 20),
          child: Align(
            alignment: Alignment.topCenter,
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 1440),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  // Persistent Top Control Center Bar + 4 Sub-tabs
                  Container(
                    padding: EdgeInsets.symmetric(
                      horizontal: isNarrow ? 12 : 16,
                      vertical: 12,
                    ),
                    decoration: BoxDecoration(
                      color: p.surface,
                      borderRadius: BorderRadius.circular(14),
                      border: Border.all(color: p.border),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Icon(Icons.dashboard_customize_outlined, color: p.brand, size: 20),
                            const SizedBox(width: 8),
                            Expanded(
                              child: Text(
                                'Trung tâm Điều khiển AEGIS-EBS',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  fontSize: isNarrow ? 15.5 : 17,
                                  fontWeight: FontWeight.w800,
                                  color: p.text,
                                ),
                              ),
                            ),
                            IconButton(
                              tooltip: 'Làm mới trạng thái Server, LAN & USB',
                              visualDensity: VisualDensity.compact,
                              onPressed: () async {
                                await Future.wait([
                                  ctrl.refreshNetworkAndCert(),
                                  ctrl.refreshLiveStatus(),
                                  _esp32.scanPorts(),
                                ]);
                              },
                              icon: Icon(Icons.refresh, size: 19, color: p.muted),
                            ),
                          ],
                        ),
                        const SizedBox(height: 8),
                        Wrap(
                          spacing: 8,
                          runSpacing: 6,
                          crossAxisAlignment: WrapCrossAlignment.center,
                          children: [
                            AegisStatusBadge(
                              label: serverLabel,
                              color: serverColor,
                              icon: serverActive
                                  ? Icons.check_circle_outline
                                  : Icons.pause_circle_outline,
                              compact: true,
                            ),
                            AegisStatusBadge(
                              label: 'LAN: ${ctrl.primaryLanIp}',
                              color: ctrl.lanIps.isNotEmpty ? AegisColors.info : p.muted,
                              compact: true,
                            ),
                            AegisStatusBadge(
                              label: _esp32.hasUsbPort ? 'ESP32 USB OK' : 'ESP32: Không USB',
                              color: _esp32.hasUsbPort ? AegisColors.ok : p.muted,
                              icon: _esp32.hasUsbPort ? Icons.usb : Icons.usb_off,
                              compact: true,
                            ),
                          ],
                        ),
                        const SizedBox(height: 12),
                        SingleChildScrollView(
                          scrollDirection: Axis.horizontal,
                          child: SegmentedButton<ControlCenterSection>(
                            showSelectedIcon: false,
                            segments: const [
                              ButtonSegment(
                                value: ControlCenterSection.server,
                                icon: Icon(Icons.dns_outlined, size: 16),
                                label: Text('Tổng quan & Server'),
                              ),
                              ButtonSegment(
                                value: ControlCenterSection.dataDemo,
                                icon: Icon(Icons.cleaning_services_outlined, size: 16),
                                label: Text('Dữ liệu & Demo'),
                              ),
                              ButtonSegment(
                                value: ControlCenterSection.esp32Hardware,
                                icon: Icon(Icons.memory_outlined, size: 16),
                                label: Text('ESP32-S3 & Thiết bị'),
                              ),
                              ButtonSegment(
                                value: ControlCenterSection.systemLogs,
                                icon: Icon(Icons.tune_outlined, size: 16),
                                label: Text('Hệ thống & Log'),
                              ),
                            ],
                            selected: {_section},
                            onSelectionChanged: (s) => setState(() => _section = s.first),
                          ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 14),

                  // Active Sub-tab Content
                  switch (_section) {
                    ControlCenterSection.server => _buildServerOverviewTab(ctrl, p, isNarrow),
                    ControlCenterSection.dataDemo => _buildDataDemoTab(ctrl, p, isNarrow),
                    ControlCenterSection.esp32Hardware => Esp32ControlTab(
                        esp32: _esp32,
                        primaryLanIp: ctrl.primaryLanIp,
                      ),
                    ControlCenterSection.systemLogs => _buildSystemLogsTab(ctrl, p, isNarrow),
                  },
                ],
              ),
            ),
          ),
        );
      },
    );
  }

  // ===========================================================================
  // TAB 1: Tổng quan & Server
  // ===========================================================================

  Widget _buildServerOverviewTab(HostServerController ctrl, AegisPalette p, bool isNarrow) {
    final serverActive = ctrl.isServerActive;
    final sanOk = ctrl.allLanIpsInCertSan;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // 1. Server Launch & Mode Control Card
        Card(
          child: Padding(
            padding: EdgeInsets.all(isNarrow ? 16 : 20),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Container(
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: (serverActive ? AegisColors.ok : p.brand)
                            .withValues(alpha: p.isDark ? 0.16 : 0.10),
                        borderRadius: BorderRadius.circular(12),
                      ),
                      child: Icon(
                        serverActive ? Icons.dns : Icons.dns_outlined,
                        color: serverActive ? p.semanticText(AegisColors.ok) : p.brand,
                        size: 24,
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            'Máy chủ AEGIS-EBS cục bộ',
                            style: TextStyle(
                              fontSize: isNarrow ? 17 : 19,
                              fontWeight: FontWeight.w800,
                              color: p.text,
                            ),
                          ),
                          const SizedBox(height: 4),
                          Text(
                            'IP LAN: ${ctrl.lanIps.isEmpty ? '127.0.0.1 (loopback)' : ctrl.lanIps.join(', ')} · TLS :9443 · Bridge :9445'
                            '${ctrl.liveDbDialect.isNotEmpty ? ' · ${ctrl.liveDbDialect}' : ''}'
                            '${ctrl.liveHaRole.isNotEmpty ? ' · ${ctrl.liveHaRole}${ctrl.liveHaEpoch != null ? ' (epoch ${ctrl.liveHaEpoch})' : ''}' : ''}',
                            style: TextStyle(
                              color: p.muted,
                              fontSize: 12.5,
                              fontFeatures: const [FontFeature.tabularFigures()],
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 16),

                // Primary Server Lifecycle CTAs
                Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    if (!serverActive)
                      FilledButton.icon(
                        style: FilledButton.styleFrom(
                          backgroundColor: AegisColors.ok,
                          foregroundColor: Colors.white,
                          padding: const EdgeInsets.symmetric(horizontal: 22, vertical: 15),
                          textStyle: const TextStyle(fontWeight: FontWeight.w800, fontSize: 14.5),
                        ),
                        onPressed: ctrl.busy ? null : ctrl.startServer,
                        icon: const Icon(Icons.play_arrow_rounded, size: 22),
                        label: const Text('Khởi động Server'),
                      )
                    else ...[
                      FilledButton.icon(
                        style: FilledButton.styleFrom(
                          backgroundColor: AegisColors.critical,
                          foregroundColor: Colors.white,
                          padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 15),
                          textStyle: const TextStyle(fontWeight: FontWeight.w800, fontSize: 14),
                        ),
                        onPressed: ctrl.busy ? null : () => ctrl.stopServer(includeExternal: true),
                        icon: const Icon(Icons.stop_rounded, size: 21),
                        label: const Text('Dừng Server'),
                      ),
                      FilledButton.tonalIcon(
                        style: FilledButton.styleFrom(
                          padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 15),
                        ),
                        onPressed: ctrl.busy ? null : ctrl.restartServer,
                        icon: const Icon(Icons.restart_alt_rounded, size: 20),
                        label: const Text('Khởi động lại Server'),
                      ),
                    ],
                    FilledButton.tonalIcon(
                      style: FilledButton.styleFrom(
                        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
                      ),
                      onPressed: () => _showQrDialog(initialTab: 0),
                      icon: const Icon(Icons.qr_code_2, size: 19),
                      label: const Text('Hiện QR Web Client (Trình duyệt)'),
                    ),
                    OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(
                        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 14),
                      ),
                      onPressed: () => _showQrDialog(initialTab: 1),
                      icon: const Icon(Icons.devices_outlined, size: 18),
                      label: const Text('QR App Native'),
                    ),
                    OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(
                        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 14),
                      ),
                      onPressed: ctrl.openWeb3dDashboard,
                      icon: const Icon(Icons.view_in_ar_outlined, size: 18),
                      label: const Text('Mở Web 3D Twin'),
                    ),
                  ],
                ),
                const SizedBox(height: 16),

                // Server Topology Selector (SQLite / PostgreSQL / HA Primary / HA Standby)
                Text(
                  'Chế độ chạy máy chủ:',
                  style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: p.muted),
                ),
                const SizedBox(height: 8),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    ChoiceChip(
                      label: const Text('SQLite WAL (Edge)'),
                      selected: ctrl.serverMode == ServerRunMode.sqliteEdge,
                      onSelected: serverActive
                          ? null
                          : (_) => ctrl.setOptions(serverMode: ServerRunMode.sqliteEdge),
                    ),
                    ChoiceChip(
                      label: const Text('PostgreSQL 18.3'),
                      selected: ctrl.serverMode == ServerRunMode.postgres,
                      onSelected: serverActive
                          ? null
                          : (_) => ctrl.setOptions(serverMode: ServerRunMode.postgres),
                    ),
                    ChoiceChip(
                      label: const Text('HA Primary (:9448)'),
                      selected: ctrl.serverMode == ServerRunMode.haPrimary,
                      onSelected: serverActive
                          ? null
                          : (_) => ctrl.setOptions(serverMode: ServerRunMode.haPrimary),
                    ),
                    ChoiceChip(
                      label: const Text('HA Standby'),
                      selected: ctrl.serverMode == ServerRunMode.haStandby,
                      onSelected: serverActive
                          ? null
                          : (_) => ctrl.setOptions(serverMode: ServerRunMode.haStandby),
                    ),
                  ],
                ),
                if (ctrl.serverMode == ServerRunMode.haStandby) ...[
                  const SizedBox(height: 10),
                  SizedBox(
                    width: 340,
                    child: TextField(
                      controller: _haPrimaryCtrl,
                      enabled: !serverActive,
                      decoration: const InputDecoration(
                        isDense: true,
                        labelText: 'Địa chỉ HA Primary (host:9448)',
                        hintText: '192.168.1.45:9448',
                      ),
                      onChanged: (v) => ctrl.setOptions(haPrimaryHost: v),
                    ),
                  ),
                ],
                if (ctrl.serverMode == ServerRunMode.postgres) ...[
                  const SizedBox(height: 10),
                  Wrap(
                    spacing: 10,
                    runSpacing: 8,
                    children: [
                      SizedBox(
                        width: 320,
                        child: TextField(
                          controller: _pgUrlCtrl,
                          enabled: !serverActive,
                          decoration: const InputDecoration(isDense: true, labelText: 'JDBC URL'),
                          onChanged: (v) => ctrl.setOptions(pgUrl: v),
                        ),
                      ),
                      SizedBox(
                        width: 140,
                        child: TextField(
                          controller: _pgUserCtrl,
                          enabled: !serverActive,
                          decoration: const InputDecoration(isDense: true, labelText: 'PG User'),
                          onChanged: (v) => ctrl.setOptions(pgUser: v),
                        ),
                      ),
                      SizedBox(
                        width: 140,
                        child: TextField(
                          controller: _pgPassCtrl,
                          enabled: !serverActive,
                          obscureText: true,
                          decoration: const InputDecoration(isDense: true, labelText: 'PG Pass'),
                          onChanged: (v) => ctrl.setOptions(pgPass: v),
                        ),
                      ),
                    ],
                  ),
                ],
                const SizedBox(height: 10),

                // Compact Launch Options
                Wrap(
                  spacing: 8,
                  runSpacing: 6,
                  children: [
                    FilterChip(
                      label: const Text('Chạy kèm Web 3D Twin (:5173)'),
                      selected: ctrl.startDashboard,
                      onSelected: serverActive
                          ? null
                          : (v) => ctrl.setOptions(startDashboard: v),
                    ),
                    FilterChip(
                      label: const Text('LAN Web Client & OTA (:9445/:9447)'),
                      selected: ctrl.lanStatus,
                      onSelected: serverActive ? null : (v) => ctrl.setOptions(lanStatus: v),
                    ),
                    FilterChip(
                      label: const Text('Bật wss://'),
                      selected: ctrl.wsTls,
                      onSelected: serverActive ? null : (v) => ctrl.setOptions(wsTls: v),
                    ),
                    FilterChip(
                      label: const Text('Bắt buộc mTLS'),
                      selected: ctrl.requireMtls,
                      onSelected: serverActive ? null : (v) => ctrl.setOptions(requireMtls: v),
                    ),
                    FilterChip(
                      label: const Text('Build JARs (--build)'),
                      selected: ctrl.forceBuild,
                      onSelected: serverActive ? null : (v) => ctrl.setOptions(forceBuild: v),
                    ),
                  ],
                ),
                const SizedBox(height: 14),

                  // Web Client LAN URL Banner
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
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
                          Icon(Icons.language, color: p.brand, size: 19),
                          const SizedBox(width: 9),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  'Địa chỉ Web Client cho điện thoại & máy khách LAN',
                                  style: TextStyle(
                                    fontSize: 11.5,
                                    color: p.muted,
                                    fontWeight: FontWeight.w600,
                                  ),
                                ),
                                const SizedBox(height: 2),
                                SelectableText(
                                  ctrl.webClientUrl,
                                  style: TextStyle(
                                    fontSize: 14,
                                    fontWeight: FontWeight.w800,
                                    color: p.brand,
                                    fontFeatures: const [FontFeature.tabularFigures()],
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      Wrap(
                        spacing: 6,
                        runSpacing: 6,
                        children: [
                          OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                            onPressed: () {
                              Clipboard.setData(ClipboardData(text: ctrl.webClientUrl));
                              ScaffoldMessenger.of(context).showSnackBar(
                                SnackBar(content: Text('Đã sao chép ${ctrl.webClientUrl}')),
                              );
                            },
                            icon: const Icon(Icons.copy, size: 15),
                            label: const Text('Sao chép'),
                          ),
                          OutlinedButton.icon(
                            style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                            onPressed: ctrl.openWebClient,
                            icon: const Icon(Icons.open_in_new, size: 15),
                            label: const Text('Mở trình duyệt'),
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 12),

                // Quick Project Launchers & Shortcuts
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    OutlinedButton.icon(
                      onPressed: () => widget.onApplyLocalIpToClient(ctrl.primaryLanIp),
                      icon: const Icon(Icons.link, size: 16),
                      label: Text('Nối Client tới ${ctrl.primaryLanIp}'),
                    ),
                    OutlinedButton.icon(
                      onPressed: ctrl.launchJavaFxClient,
                      icon: const Icon(Icons.desktop_windows_outlined, size: 16),
                      label: const Text('Mở JavaFX Client'),
                    ),
                    OutlinedButton.icon(
                      onPressed: ctrl.launchJavaFxOperatorUi,
                      icon: const Icon(Icons.admin_panel_settings_outlined, size: 16),
                      label: const Text('Mở JavaFX Operator UI'),
                    ),
                    OutlinedButton.icon(
                      onPressed: ctrl.openRepoFolder,
                      icon: const Icon(Icons.folder_open_outlined, size: 16),
                      label: const Text('Mở thư mục dự án'),
                    ),
                    OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(
                        foregroundColor: p.semanticText(AegisColors.critical),
                        side: BorderSide(color: AegisColors.critical.withValues(alpha: 0.45)),
                      ),
                      onPressed: ctrl.busy ? null : () => _showFullDatabaseWipeDialog(ctrl),
                      icon: const Icon(Icons.delete_sweep_outlined, size: 16),
                      label: const Text('Xóa sạch DB Demo'),
                    ),
                    OutlinedButton.icon(
                      onPressed: () => setState(() => _section = ControlCenterSection.esp32Hardware),
                      icon: const Icon(Icons.memory_outlined, size: 16),
                      label: const Text('Điều khiển ESP32-S3 →'),
                    ),
                  ],
                ),

                if (!sanOk) ...[
                  const SizedBox(height: 12),
                  Container(
                    padding: const EdgeInsets.all(10),
                    decoration: BoxDecoration(
                      color: AegisColors.warning.withValues(alpha: p.isDark ? 0.14 : 0.08),
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(color: AegisColors.warning.withValues(alpha: 0.5)),
                    ),
                    child: Row(
                      children: [
                        Icon(Icons.sync_lock, color: p.semanticText(AegisColors.warning), size: 18),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Text(
                            'IP LAN mới (${ctrl.lanIps.join(', ')}) chưa có trong TLS SAN — Server sẽ tự cập nhật khi khởi động hoặc bấm cập nhật ngay.',
                            style: TextStyle(fontSize: 12, color: p.semanticText(AegisColors.warning)),
                          ),
                        ),
                        FilledButton.tonal(
                          onPressed: ctrl.busy ? null : ctrl.reissueServerCertForCurrentNetwork,
                          child: const Text('Cập nhật SAN'),
                        ),
                      ],
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
        const SizedBox(height: 12),

        // 2. Pre-Flight 6-Green-Lights Card (Directly visible on Tab 1!)
        Card(
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: _buildPreFlightSection(ctrl, p),
          ),
        ),
      ],
    );
  }

  // ===========================================================================
  // TAB 2: Dữ liệu & Demo
  // ===========================================================================

  Widget _buildDataDemoTab(HostServerController ctrl, AegisPalette p, bool isNarrow) {
    final critFg = p.semanticText(AegisColors.critical);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // 1. Clean Database & Demo Reset Hero Card
        Card(
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Container(
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: AegisColors.critical.withValues(alpha: p.isDark ? 0.16 : 0.10),
                        borderRadius: BorderRadius.circular(11),
                      ),
                      child: Icon(Icons.delete_sweep_outlined, color: critFg, size: 22),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            'Xóa sạch dữ liệu cho lượt Demo mới',
                            style: TextStyle(fontSize: 17, fontWeight: FontWeight.w800, color: p.text),
                          ),
                          const SizedBox(height: 3),
                          Text(
                            'Hoạt động cả khi Server đang chạy (ADMIN_DB_RESET qua TLS + đẩy STATUS_SNAPSHOT sạch) lẫn khi Server đã dừng. Có thể chọn xóa đồng thời bộ nhớ cảnh báo LittleFS trên ESP32-S3.',
                            style: TextStyle(fontSize: 12.5, color: p.muted),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 14),
                Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  children: [
                    FilledButton.icon(
                      style: FilledButton.styleFrom(
                        backgroundColor: AegisColors.critical,
                        foregroundColor: Colors.white,
                        padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 14),
                      ),
                      onPressed: ctrl.busy ? null : () => _showFullDatabaseWipeDialog(ctrl),
                      icon: const Icon(Icons.delete_sweep_outlined, size: 20),
                      label: const Text('Xóa sạch Database (Demo mới)'),
                    ),
                    OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(
                        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
                      ),
                      onPressed: ctrl.busy ? null : ctrl.runDemoResetTwoDevices,
                      icon: const Icon(Icons.restart_alt, size: 18),
                      label: const Text('Chỉ bật 3 máy Tầng 5'),
                    ),
                    OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(
                        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
                      ),
                      onPressed: _esp32.busy
                          ? null
                          : () async {
                              final note = await _esp32.clearEsp32InboxBestEffort();
                              if (mounted) setState(() => _esp32WipeNote = note);
                            },
                      icon: const Icon(Icons.cleaning_services_outlined, size: 18),
                      label: const Text('Chỉ xóa Inbox ESP32-S3'),
                    ),
                  ],
                ),
                if (ctrl.dbWipeStatus.isNotEmpty) ...[
                  const SizedBox(height: 12),
                  _buildResultBanner(p, 'Database Wipe: ${ctrl.dbWipeStatus}', ctrl.dbWipeOk),
                ],
                if (_esp32WipeNote.isNotEmpty) ...[
                  const SizedBox(height: 8),
                  _buildResultBanner(
                    p,
                    'Đồng bộ ESP32-S3: $_esp32WipeNote',
                    !_esp32WipeNote.startsWith('Không thể'),
                  ),
                ],
              ],
            ),
          ),
        ),
        const SizedBox(height: 12),

        // 2. Virtual Fleet Simulator Card
        Card(
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Wrap(
                  spacing: 10,
                  runSpacing: 8,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Icon(Icons.smart_toy_outlined, color: p.brand, size: 21),
                    Text(
                      'Đội máy ảo mô phỏng (Fleet Simulator)',
                      style: TextStyle(fontSize: 16, fontWeight: FontWeight.w800, color: p.text),
                    ),
                    AegisStatusBadge(
                      label: ctrl.liveFleetCount > 0
                          ? 'ĐANG CHẠY ${ctrl.liveFleetCount} MÁY'
                          : 'ĐÃ DỪNG',
                      color: ctrl.liveFleetCount > 0 ? AegisColors.ok : p.muted,
                      compact: true,
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                Text(
                  'Kết nối đồng thời hàng chục thiết bị giả lập vào 3D Digital Twin (:5173) để trình diễn điểm danh & nhận diện tầng im lặng.',
                  style: TextStyle(fontSize: 12.5, color: p.muted),
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    SizedBox(
                      width: 130,
                      child: TextField(
                        controller: _fleetCountCtrl,
                        keyboardType: TextInputType.number,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Số máy (1–200)',
                        ),
                      ),
                    ),
                    for (final preset in const [12, 40, 100])
                      ActionChip(
                        label: Text('$preset máy'),
                        onPressed: () => _fleetCountCtrl.text = '$preset',
                      ),
                    ConstrainedBox(
                      constraints: const BoxConstraints(maxWidth: 220),
                      child: DropdownButtonFormField<int>(
                        initialValue: _fleetSilentFloor,
                        isExpanded: true,
                        isDense: true,
                        decoration: const InputDecoration(
                          labelText: 'Tầng im lặng (tùy chọn)',
                        ),
                        items: [
                          const DropdownMenuItem(
                            value: 0,
                            child: Text('0 — Không mô phỏng lỗi', overflow: TextOverflow.ellipsis),
                          ),
                          for (var f = 1; f <= 10; f++)
                            DropdownMenuItem(
                              value: f,
                              child: Text('Tầng $f (không ACK)', overflow: TextOverflow.ellipsis),
                            ),
                        ],
                        onChanged: (v) {
                          if (v != null) setState(() => _fleetSilentFloor = v);
                        },
                      ),
                    ),
                    SizedBox(
                      width: 140,
                      child: TextField(
                        controller: _fleetUserCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Tài khoản Admin',
                        ),
                      ),
                    ),
                    SizedBox(
                      width: 170,
                      child: TextField(
                        controller: _fleetPassCtrl,
                        obscureText: true,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Mật khẩu Admin',
                        ),
                      ),
                    ),
                    FilledButton.icon(
                      onPressed: ctrl.busy
                          ? null
                          : () {
                              final cnt = int.tryParse(_fleetCountCtrl.text.trim()) ?? 24;
                              ctrl.startFleet(
                                count: cnt,
                                silentFloor: _fleetSilentFloor,
                                username: _fleetUserCtrl.text.trim(),
                                password: _fleetPassCtrl.text,
                              );
                            },
                      icon: const Icon(Icons.play_arrow_rounded, size: 19),
                      label: const Text('Bật Fleet ảo'),
                    ),
                    OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(
                        foregroundColor: critFg,
                        side: BorderSide(color: AegisColors.critical.withValues(alpha: 0.45)),
                      ),
                      onPressed: ctrl.busy
                          ? null
                          : () => ctrl.stopFleet(
                                username: _fleetUserCtrl.text.trim(),
                                password: _fleetPassCtrl.text,
                              ),
                      icon: const Icon(Icons.stop_rounded, size: 18),
                      label: const Text('Dừng Fleet ảo'),
                    ),
                  ],
                ),
                if (ctrl.fleetStatus.isNotEmpty) ...[
                  const SizedBox(height: 10),
                  _buildResultBanner(p, ctrl.fleetStatus, ctrl.fleetOk),
                ],
              ],
            ),
          ),
        ),
        const SizedBox(height: 12),

        // 3. Audit, Security & Protocol Verification Tools
        Card(
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'Kiểm chứng Bảo mật & Giao thức mạng',
                  style: TextStyle(fontSize: 16, fontWeight: FontWeight.w800, color: p.text),
                ),
                const SizedBox(height: 4),
                Text(
                  'Kiểm tra chuỗi băm Audit SHA-256, chạy demo sửa 1 byte trên sandbox an toàn, đọc thống kê RMI TLS và kho lưu trữ JEP 290.',
                  style: TextStyle(fontSize: 12.5, color: p.muted),
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    FilledButton.tonalIcon(
                      onPressed: ctrl.busy ? null : ctrl.runVerifyAudit,
                      icon: const Icon(Icons.verified_user_outlined, size: 17),
                      label: const Text('Verify Audit SHA-256'),
                    ),
                    OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(
                        foregroundColor: p.semanticText(AegisColors.warning),
                        side: BorderSide(color: AegisColors.warning.withValues(alpha: 0.5)),
                      ),
                      onPressed: ctrl.busy ? null : ctrl.runAuditTamperDemo,
                      icon: const Icon(Icons.science_outlined, size: 17),
                      label: const Text('Demo sửa 1 byte Audit (Sandbox)'),
                    ),
                    OutlinedButton.icon(
                      onPressed: ctrl.busy ? null : ctrl.runRmiStats,
                      icon: const Icon(Icons.query_stats_outlined, size: 17),
                      label: const Text('Thống kê RMI TLS (:9446)'),
                    ),
                    OutlinedButton.icon(
                      onPressed: ctrl.busy ? null : ctrl.runAlertArchiveInspect,
                      icon: const Icon(Icons.inventory_2_outlined, size: 17),
                      label: const Text('Kiểm tra Alert Archive (:9449)'),
                    ),
                  ],
                ),
                if (ctrl.auditStatus.isNotEmpty) ...[
                  const SizedBox(height: 10),
                  _buildResultBanner(
                    p,
                    'Audit SHA-256: ${ctrl.auditStatus}',
                    ctrl.auditStatus.startsWith('VALID'),
                  ),
                ],
                if (ctrl.tamperDemoResult.isNotEmpty) ...[
                  const SizedBox(height: 8),
                  _buildResultBanner(
                    p,
                    'Sandbox Tamper Check: ${ctrl.tamperDemoResult}',
                    ctrl.tamperDemoOk,
                  ),
                ],
                if (ctrl.diagnosticOutput.isNotEmpty) ...[
                  const SizedBox(height: 10),
                  Container(
                    width: double.infinity,
                    constraints: const BoxConstraints(maxHeight: 180),
                    padding: const EdgeInsets.all(11),
                    decoration: BoxDecoration(
                      color: p.codeBg,
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(color: p.border),
                    ),
                    child: SingleChildScrollView(
                      child: SelectableText(
                        ctrl.diagnosticOutput,
                        style: TextStyle(
                          fontFamily: 'monospace',
                          fontSize: 11.5,
                          color: p.codeText,
                        ),
                      ),
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
      ],
    );
  }

  // ===========================================================================
  // TAB 4: Hệ thống & Log
  // ===========================================================================

  Widget _buildSystemLogsTab(HostServerController ctrl, AegisPalette p, bool isNarrow) {
    final sanOk = ctrl.allLanIpsInCertSan;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // 1. Workspace Repo Path + Toolchain Doctor (for teammates cloning repo!)
        Card(
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'Thư mục dự án & Kiểm tra công cụ máy (Toolchain Doctor)',
                  style: TextStyle(fontSize: 16, fontWeight: FontWeight.w800, color: p.text),
                ),
                const SizedBox(height: 4),
                Text(
                  'Thành viên nhóm chỉ cần clone mã nguồn aegis-ebs về máy (macOS / Windows / Linux), trỏ đúng thư mục bên dưới và bấm kiểm tra môi trường.',
                  style: TextStyle(fontSize: 12.5, color: p.muted),
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: _repoCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Thư mục dự án AEGIS-EBS (chứa ./run và pom.xml)',
                          prefixIcon: Icon(Icons.folder_outlined, size: 18),
                        ),
                        onSubmitted: (v) async {
                          await ctrl.setRepoPath(v);
                          await widget.onSaveRepoPath(v);
                        },
                      ),
                    ),
                    const SizedBox(width: 8),
                    FilledButton.tonal(
                      onPressed: () async {
                        await ctrl.setRepoPath(_repoCtrl.text);
                        await widget.onSaveRepoPath(_repoCtrl.text);
                      },
                      child: const Text('Áp dụng'),
                    ),
                    const SizedBox(width: 6),
                    OutlinedButton.icon(
                      onPressed: ctrl.openRepoFolder,
                      icon: const Icon(Icons.open_in_new, size: 15),
                      label: const Text('Mở'),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 10,
                  runSpacing: 8,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    FilledButton.icon(
                      onPressed: ctrl.toolchainRunning ? null : ctrl.runToolchainDoctor,
                      icon: ctrl.toolchainRunning
                          ? const SizedBox(
                              width: 14,
                              height: 14,
                              child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white),
                            )
                          : const Icon(Icons.medical_services_outlined, size: 17),
                      label: Text(
                        ctrl.toolchainRunning
                            ? 'Đang quét công cụ...'
                            : 'Kiểm tra môi trường máy (Toolchain Doctor)',
                      ),
                    ),
                    OutlinedButton.icon(
                      onPressed: ctrl.busy ? null : ctrl.rebuildServerJars,
                      icon: const Icon(Icons.build_outlined, size: 16),
                      label: const Text('Build lại Server JARs (Maven)'),
                    ),
                    OutlinedButton.icon(
                      onPressed: ctrl.busy ? null : ctrl.buildWebDashboard,
                      icon: const Icon(Icons.web_outlined, size: 16),
                      label: const Text('Build Web 3D Dashboard'),
                    ),
                  ],
                ),
                if (ctrl.toolchainItems.isNotEmpty) ...[
                  const SizedBox(height: 12),
                  LayoutBuilder(
                    builder: (_, c) {
                      final cols = c.maxWidth >= 820 ? 4 : (c.maxWidth >= 460 ? 2 : 1);
                      const gap = 8.0;
                      final itemW = (c.maxWidth - gap * (cols - 1)) / cols;
                      return Wrap(
                        spacing: gap,
                        runSpacing: gap,
                        children: ctrl.toolchainItems.map((item) {
                          final color = item.available
                              ? AegisColors.ok
                              : (item.required ? AegisColors.critical : AegisColors.warning);
                          return SizedBox(
                            width: itemW,
                            child: Container(
                              padding: const EdgeInsets.all(10),
                              decoration: BoxDecoration(
                                color: color.withValues(alpha: p.isDark ? 0.11 : 0.06),
                                borderRadius: BorderRadius.circular(10),
                                border: Border.all(color: color.withValues(alpha: 0.45)),
                              ),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Row(
                                    children: [
                                      Icon(
                                        item.available ? Icons.check_circle : Icons.warning_amber_rounded,
                                        size: 16,
                                        color: p.semanticText(color),
                                      ),
                                      const SizedBox(width: 6),
                                      Expanded(
                                        child: Text(
                                          item.name,
                                          style: TextStyle(
                                            fontWeight: FontWeight.w800,
                                            fontSize: 12.5,
                                            color: p.text,
                                          ),
                                        ),
                                      ),
                                    ],
                                  ),
                                  const SizedBox(height: 4),
                                  Text(
                                    item.available
                                        ? (item.version.isNotEmpty ? item.version : 'Sẵn sàng')
                                        : 'Chưa cài (${item.required ? 'Bắt buộc' : 'Tùy chọn'}) — ${item.hint}',
                                    maxLines: 2,
                                    overflow: TextOverflow.ellipsis,
                                    style: TextStyle(fontSize: 11, color: p.muted, height: 1.3),
                                  ),
                                ],
                              ),
                            ),
                          );
                        }).toList(),
                      );
                    },
                  ),
                ],
              ],
            ),
          ),
        ),
        const SizedBox(height: 12),

        // 2. TLS SAN Certificate & LAN OTA Distribution Card
        Card(
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'Chứng chỉ TLS SAN & Phát hành cập nhật LAN (:9447)',
                  style: TextStyle(fontSize: 16, fontWeight: FontWeight.w800, color: p.text),
                ),
                const SizedBox(height: 10),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(12),
                  decoration: BoxDecoration(
                    color: (sanOk ? AegisColors.ok : AegisColors.warning)
                        .withValues(alpha: p.isDark ? 0.14 : 0.08),
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(
                      color: (sanOk ? AegisColors.ok : AegisColors.warning).withValues(alpha: 0.5),
                    ),
                  ),
                  child: Wrap(
                    spacing: 10,
                    runSpacing: 8,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    alignment: WrapAlignment.spaceBetween,
                    children: [
                      Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(
                            sanOk ? Icons.verified : Icons.sync_lock,
                            color: p.semanticText(sanOk ? AegisColors.ok : AegisColors.warning),
                            size: 19,
                          ),
                          const SizedBox(width: 9),
                          Flexible(
                            child: Text(
                              sanOk
                                  ? 'TLS SAN khớp IP hiện tại (${ctrl.certSans.join(', ')}) · Root CA giữ nguyên.'
                                  : 'IP ${ctrl.lanIps.join(', ')} chưa có trong SAN (${ctrl.certSans.join(', ')}).',
                              style: TextStyle(
                                fontSize: 12.5,
                                color: p.semanticText(sanOk ? AegisColors.ok : AegisColors.warning),
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ),
                        ],
                      ),
                      FilledButton.tonalIcon(
                        onPressed: ctrl.busy ? null : ctrl.reissueServerCertForCurrentNetwork,
                        icon: const Icon(Icons.security_update_good, size: 16),
                        label: const Text('Cập nhật SAN cho IP mới'),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    FilledButton.tonalIcon(
                      onPressed: ctrl.busy ? null : () => _showPublishLanUpdateDialog(ctrl),
                      icon: const Icon(Icons.system_update_alt, size: 17),
                      label: const Text('Phát hành cập nhật LAN (:9447)'),
                    ),
                  ],
                ),
                if (ctrl.lanUpdateStatus.isNotEmpty) ...[
                  const SizedBox(height: 10),
                  _buildResultBanner(p, 'LAN Auto-Update: ${ctrl.lanUpdateStatus}', ctrl.lanUpdateOk),
                ],
              ],
            ),
          ),
        ),
        const SizedBox(height: 12),

        // 3. Raw Server & Operations Logs Console
        Card(
          child: Padding(
            padding: const EdgeInsets.all(18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Wrap(
                  spacing: 10,
                  runSpacing: 6,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  alignment: WrapAlignment.spaceBetween,
                  children: [
                    Text(
                      'Nhật ký máy chủ & thao tác trực tiếp (${ctrl.logs.length} dòng)',
                      style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15, color: p.text),
                    ),
                    Wrap(
                      spacing: 6,
                      children: [
                        OutlinedButton.icon(
                          style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                          onPressed: ctrl.logs.isEmpty
                              ? null
                              : () {
                                  Clipboard.setData(ClipboardData(text: ctrl.allLogsText));
                                  ScaffoldMessenger.of(context).showSnackBar(
                                    const SnackBar(content: Text('Đã sao chép toàn bộ nhật ký.')),
                                  );
                                },
                          icon: const Icon(Icons.copy, size: 15),
                          label: const Text('Sao chép'),
                        ),
                        OutlinedButton.icon(
                          style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                          onPressed: ctrl.logs.isEmpty ? null : ctrl.clearLogs,
                          icon: const Icon(Icons.clear_all, size: 15),
                          label: const Text('Xóa log'),
                        ),
                      ],
                    ),
                  ],
                ),
                const SizedBox(height: 10),
                Container(
                  width: double.infinity,
                  height: 300,
                  padding: const EdgeInsets.all(12),
                  decoration: BoxDecoration(
                    color: p.codeBg,
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(color: p.border),
                  ),
                  child: ctrl.logs.isEmpty
                      ? Text(
                          'Bấm "Khởi động Server" hoặc chạy bất kỳ công cụ nào để xem nhật ký trực tiếp tại đây.',
                          style: TextStyle(color: p.muted, fontSize: 12.5),
                        )
                      : ListView.builder(
                          itemCount: ctrl.logs.length,
                          itemBuilder: (_, i) => SelectableText(
                            ctrl.logs[i],
                            style: TextStyle(
                              fontFamily: 'monospace',
                              fontSize: 11.5,
                              height: 1.4,
                              color: p.codeText,
                            ),
                          ),
                        ),
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildResultBanner(AegisPalette p, String text, bool? ok) {
    final base = ok == true ? AegisColors.ok : (ok == false ? AegisColors.critical : AegisColors.info);
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: base.withValues(alpha: p.isDark ? 0.14 : 0.08),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: base.withValues(alpha: 0.45)),
      ),
      child: Text(
        text,
        style: TextStyle(fontSize: 12, fontWeight: FontWeight.w600, color: p.semanticText(base)),
      ),
    );
  }

  Widget _buildPreFlightSection(HostServerController ctrl, AegisPalette p) {
    final passCount = ctrl.preFlightPassCount;
    final hasRun = ctrl.lastPreFlightAt != null;
    final badgeColor =
        ctrl.allPreFlightGreen ? AegisColors.ok : (hasRun ? AegisColors.warning : p.muted);
    final checkedTime = ctrl.lastPreFlightAt != null
        ? DateFormat('HH:mm:ss').format(ctrl.lastPreFlightAt!.toLocal())
        : null;

    return Column(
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
              Wrap(
                spacing: 8,
                runSpacing: 6,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Text(
                    'Pre-Flight 6 Đèn xanh trước giờ Demo',
                    style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800, color: p.text),
                  ),
                  AegisStatusBadge(
                    label: '$passCount / 6 đèn xanh${checkedTime != null ? ' · $checkedTime' : ''}',
                    color: badgeColor,
                    compact: true,
                  ),
                ],
              ),
              FilledButton.icon(
              onPressed: ctrl.preFlightRunning ? null : ctrl.runPreFlightCheck,
              icon: ctrl.preFlightRunning
                  ? const SizedBox(
                      width: 14,
                      height: 14,
                      child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white),
                    )
                  : const Icon(Icons.playlist_add_check_circle_outlined, size: 17),
              label: Text(
                ctrl.preFlightRunning
                    ? 'Đang quét 6 chỉ tiêu...'
                    : (MediaQuery.sizeOf(context).width < 520
                        ? 'Kiểm tra 6 đèn xanh'
                        : 'Kiểm tra sẵn sàng (Pre-Flight 6 đèn xanh)'),
              ),
            ),
          ],
          ),
        ),
        const SizedBox(height: 12),
        LayoutBuilder(
          builder: (context, constraints) {
            final columns = constraints.maxWidth >= 860
                ? 3
                : (constraints.maxWidth >= 520 ? 2 : 1);
            const spacing = 10.0;
            final tileWidth = (constraints.maxWidth - spacing * (columns - 1)) / columns;
            return Wrap(
              spacing: spacing,
              runSpacing: spacing,
              children: ctrl.preFlightItems.map((item) {
                final color = _colorForPreFlight(item.status, p);
                final fg = p.semanticText(color);
                return SizedBox(
                  width: tileWidth,
                  child: Container(
                    padding: const EdgeInsets.all(11),
                    decoration: BoxDecoration(
                      color: color.withValues(alpha: p.isDark ? 0.10 : 0.06),
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(color: color.withValues(alpha: p.isDark ? 0.45 : 0.3)),
                    ),
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Padding(
                          padding: const EdgeInsets.only(top: 1),
                          child: Icon(_iconForPreFlight(item.status), color: fg, size: 18),
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                item.title,
                                style: TextStyle(
                                  fontWeight: FontWeight.w700,
                                  fontSize: 12.5,
                                  color: item.status == PreFlightStatus.idle ? p.text : fg,
                                ),
                              ),
                              const SizedBox(height: 2),
                              Text(
                                item.detail,
                                style: TextStyle(
                                  fontSize: 11.5,
                                  color: p.muted,
                                  height: 1.35,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ],
                    ),
                  ),
                );
              }).toList(),
            );
          },
        ),
      ],
    );
  }
}
