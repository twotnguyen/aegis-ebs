import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:intl/intl.dart';

import '../../core/models/server_profile.dart';
import '../../core/services/app_update_service.dart';
import '../../core/services/host_server_controller.dart';
import '../theme/aegis_theme.dart';
import '../widgets/admin_ops_dialogs.dart';
import '../widgets/qr_dialog.dart';

/// macOS Host Server Launcher screen embedded inside `AEGIS-EBS.app`:
/// Clean demo-first hero (Start/Stop CTA, LAN IP, Web Client URL & QR) with
/// 1-click collapsible Pre-Flight 6-Green-Lights, SAN, LAN OTA, and raw Server Logs.
class HostServerScreen extends StatefulWidget {
  const HostServerScreen({
    super.key,
    required this.controller,
    required this.onSaveRepoPath,
    required this.onApplyLocalIpToClient,
  });

  final HostServerController controller;
  final Future<void> Function(String path) onSaveRepoPath;
  final Future<void> Function(String ip) onApplyLocalIpToClient;

  @override
  State<HostServerScreen> createState() => _HostServerScreenState();
}

class _HostServerScreenState extends State<HostServerScreen> {
  late final TextEditingController _repoCtrl;

  @override
  void initState() {
    super.initState();
    _repoCtrl = TextEditingController(text: widget.controller.repoPath);
  }

  @override
  void dispose() {
    _repoCtrl.dispose();
    super.dispose();
  }

  void _showQrDialog({required int initialTab}) {
    final ip = widget.controller.primaryLanIp;
    final webUrl = widget.controller.webClientUrl;
    final nativeQr = OnboardingQrPayload(
      host: ip,
      port: 9443,
      serverId: 'AEGIS-BLD-A',
      profileName: 'Mac Server ($ip)',
    );
    showDialog<void>(
      context: context,
      builder: (_) => QrShareDialog(
        title: 'Kết nối máy khách tới Mac Server',
        primaryTabLabel: 'Web Client (Trình duyệt)',
        subtitle:
            'Quét bằng camera điện thoại (iPhone / Android) cùng Wi-Fi hoặc Hotspot để mở ngay trên trình duyệt mà không cần cài app:',
        payload: webUrl,
        copyLabel: 'Sao chép URL Web',
        extraLines: [
          'Web Client LAN: $webUrl',
          'IP LAN máy Mac: $ip',
          'Hỗ trợ nhiều tab đồng thời · Tự động đồng bộ 3D Twin',
        ],
        secondaryTabLabel: 'App Native (JSON)',
        secondarySubtitle:
            'Quét hoặc sao chép chuỗi JSON này vào ứng dụng AEGIS-EBS trên Windows / Android / iOS:',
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
      ),
    );
    if (selection == null) return;
    await ctrl.runFullDatabaseWipe(historyOnly: selection.isHistoryOnly);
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
    final isNarrow = MediaQuery.sizeOf(context).width < 640;

    return AnimatedBuilder(
      animation: widget.controller,
      builder: (context, _) {
        final ctrl = widget.controller;
        if (_repoCtrl.text != ctrl.repoPath && ctrl.repoPath.isNotEmpty) {
          _repoCtrl.text = ctrl.repoPath;
        }
        final sanOk = ctrl.allLanIpsInCertSan;
        final passCount = ctrl.preFlightPassCount;
        final hasPreFlightRun = ctrl.lastPreFlightAt != null;
        final preFlightBadgeColor = ctrl.allPreFlightGreen
            ? AegisColors.ok
            : (hasPreFlightRun ? AegisColors.warning : p.muted);

        return Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 1120),
            child: SingleChildScrollView(
              padding: EdgeInsets.all(isNarrow ? 12 : 20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  // 1. Clean Launcher Hero Card
                  Card(
                    child: Padding(
                      padding: EdgeInsets.all(isNarrow ? 16 : 22),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Row(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Container(
                                padding: const EdgeInsets.all(10),
                                decoration: BoxDecoration(
                                  color: (ctrl.running ? AegisColors.ok : p.brand)
                                      .withValues(alpha: p.isDark ? 0.16 : 0.10),
                                  borderRadius: BorderRadius.circular(12),
                                ),
                                child: Icon(
                                  ctrl.running ? Icons.dns : Icons.dns_outlined,
                                  color: ctrl.running ? p.semanticText(AegisColors.ok) : p.brand,
                                  size: 24,
                                ),
                              ),
                              const SizedBox(width: 12),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Wrap(
                                      spacing: 8,
                                      runSpacing: 6,
                                      crossAxisAlignment: WrapCrossAlignment.center,
                                      children: [
                                        Text(
                                          'Máy chủ AEGIS-EBS cục bộ',
                                          style: TextStyle(
                                            fontSize: isNarrow ? 17 : 19,
                                            fontWeight: FontWeight.w800,
                                            color: p.text,
                                          ),
                                        ),
                                        AegisStatusBadge(
                                          label: ctrl.running ? 'ĐANG CHẠY' : 'ĐÃ DỪNG',
                                          color: ctrl.running ? AegisColors.ok : p.muted,
                                          icon: ctrl.running
                                              ? Icons.check_circle_outline
                                              : Icons.pause_circle_outline,
                                          compact: true,
                                        ),
                                      ],
                                    ),
                                    const SizedBox(height: 4),
                                    Text(
                                      'IP LAN máy Mac: ${ctrl.lanIps.isEmpty ? '127.0.0.1 (loopback)' : ctrl.lanIps.join(', ')} · TLS :9443',
                                      style: TextStyle(
                                        color: p.muted,
                                        fontSize: 12.5,
                                        fontFeatures: const [FontFeature.tabularFigures()],
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                              IconButton(
                                tooltip: 'Quét lại IP mạng & SAN',
                                onPressed: ctrl.refreshNetworkAndCert,
                                icon: Icon(Icons.refresh, size: 20, color: p.muted),
                              ),
                            ],
                          ),
                          const SizedBox(height: 18),

                          // Primary Launch CTA + Key Quick Actions
                          Wrap(
                            spacing: 10,
                            runSpacing: 10,
                            crossAxisAlignment: WrapCrossAlignment.center,
                            children: [
                              if (!ctrl.running)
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
                              else
                                FilledButton.icon(
                                  style: FilledButton.styleFrom(
                                    backgroundColor: AegisColors.critical,
                                    foregroundColor: Colors.white,
                                    padding: const EdgeInsets.symmetric(horizontal: 22, vertical: 15),
                                    textStyle: const TextStyle(fontWeight: FontWeight.w800, fontSize: 14.5),
                                  ),
                                  onPressed: ctrl.stopServer,
                                  icon: const Icon(Icons.stop_rounded, size: 22),
                                  label: const Text('Dừng Server'),
                                ),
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

                          // Web Client LAN URL Banner (Instant browser access for phones & laptops)
                          Container(
                            width: double.infinity,
                            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
                            decoration: BoxDecoration(
                              color: p.surfaceHigh,
                              borderRadius: BorderRadius.circular(11),
                              border: Border.all(color: p.border),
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
                                    Icon(Icons.language, color: p.brand, size: 19),
                                    const SizedBox(width: 9),
                                    Flexible(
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
                                Wrap(
                                  spacing: 6,
                                  runSpacing: 6,
                                  children: [
                                    OutlinedButton.icon(
                                      style: OutlinedButton.styleFrom(
                                        visualDensity: VisualDensity.compact,
                                      ),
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
                                      style: OutlinedButton.styleFrom(
                                        visualDensity: VisualDensity.compact,
                                      ),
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

                          // Compact live health summary pills
                          Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            crossAxisAlignment: WrapCrossAlignment.center,
                            children: [
                              AegisStatusBadge(
                                label: sanOk ? 'TLS SAN khớp IP' : 'Cần cập nhật SAN',
                                color: sanOk ? AegisColors.ok : AegisColors.warning,
                                icon: sanOk ? Icons.verified_outlined : Icons.sync_lock,
                                compact: true,
                              ),
                              AegisStatusBadge(
                                label: 'Pre-Flight: $passCount / 6 đèn xanh',
                                color: preFlightBadgeColor,
                                icon: ctrl.allPreFlightGreen
                                    ? Icons.verified_rounded
                                    : Icons.fact_check_outlined,
                                compact: true,
                              ),
                              TextButton.icon(
                                style: TextButton.styleFrom(visualDensity: VisualDensity.compact),
                                onPressed: ctrl.preFlightRunning ? null : ctrl.runPreFlightCheck,
                                icon: ctrl.preFlightRunning
                                    ? const SizedBox(
                                        width: 14,
                                        height: 14,
                                        child: CircularProgressIndicator(strokeWidth: 2),
                                      )
                                    : const Icon(Icons.playlist_add_check_circle_outlined, size: 17),
                                label: Text(
                                  ctrl.preFlightRunning
                                      ? 'Đang kiểm tra 6 đèn...'
                                      : 'Kiểm tra sẵn sàng',
                                ),
                              ),
                            ],
                          ),
                        ],
                      ),
                    ),
                  ),
                  const SizedBox(height: 12),

                  // 2. Collapsible Technical Details: Pre-Flight 6-Point, SAN, LAN OTA, Demo Tools
                  AegisDisclosureSection(
                    title: 'Chi tiết kỹ thuật & Nhật ký',
                    subtitle: 'Pre-Flight 6 đèn xanh · Chứng chỉ SAN · LAN OTA · Tùy chọn khởi chạy',
                    icon: Icons.tune_outlined,
                    initiallyExpanded: false,
                    trailingBadge: AegisStatusBadge(
                      label: '$passCount/6',
                      color: preFlightBadgeColor,
                      compact: true,
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        // Pre-Flight 6-Green-Lights section
                        _buildPreFlightSection(ctrl, p),
                        const Divider(height: 24),

                        // SAN status banner + Reissue
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.all(12),
                          decoration: BoxDecoration(
                            color: (sanOk ? AegisColors.ok : AegisColors.warning)
                                .withValues(alpha: p.isDark ? 0.14 : 0.08),
                            borderRadius: BorderRadius.circular(10),
                            border: Border.all(
                              color: (sanOk ? AegisColors.ok : AegisColors.warning)
                                  .withValues(alpha: 0.5),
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
                                        color: p.semanticText(
                                            sanOk ? AegisColors.ok : AegisColors.warning),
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

                        // Repo path + Server options
                        Row(
                          children: [
                            Expanded(
                              child: TextField(
                                controller: _repoCtrl,
                                decoration: const InputDecoration(
                                  isDense: true,
                                  labelText: 'Thư mục dự án AEGIS-EBS (chứa ./run và pom.xml)',
                                ),
                                onSubmitted: (v) async {
                                  await ctrl.setRepoPath(v);
                                  await widget.onSaveRepoPath(v);
                                },
                              ),
                            ),
                            const SizedBox(width: 8),
                            OutlinedButton(
                              onPressed: () async {
                                await ctrl.setRepoPath(_repoCtrl.text);
                                await widget.onSaveRepoPath(_repoCtrl.text);
                              },
                              child: const Text('Áp dụng'),
                            ),
                          ],
                        ),
                        const SizedBox(height: 10),

                        Wrap(
                          spacing: 10,
                          runSpacing: 6,
                          children: [
                            FilterChip(
                              label: const Text('Chạy kèm Web 3D Twin (:5173)'),
                              selected: ctrl.startDashboard,
                              onSelected: ctrl.running
                                  ? null
                                  : (v) => ctrl.setOptions(startDashboard: v),
                            ),
                            FilterChip(
                              label: const Text('Mở LAN Web Client & OTA (:9445 / :9447)'),
                              selected: ctrl.lanStatus,
                              onSelected:
                                  ctrl.running ? null : (v) => ctrl.setOptions(lanStatus: v),
                            ),
                            FilterChip(
                              label: const Text('Bật wss:// (--ws-tls)'),
                              selected: ctrl.wsTls,
                              onSelected: ctrl.running ? null : (v) => ctrl.setOptions(wsTls: v),
                            ),
                            FilterChip(
                              label: const Text('Bắt buộc mTLS (--require-mtls)'),
                              selected: ctrl.requireMtls,
                              onSelected:
                                  ctrl.running ? null : (v) => ctrl.setOptions(requireMtls: v),
                            ),
                          ],
                        ),
                        const SizedBox(height: 12),

                        // Maintenance, Audit & LAN OTA actions
                        Wrap(
                          spacing: 8,
                          runSpacing: 8,
                          children: [
                            OutlinedButton.icon(
                              onPressed: ctrl.busy ? null : ctrl.runVerifyAudit,
                              icon: const Icon(Icons.verified_user_outlined, size: 16),
                              label: const Text('Verify Audit SHA-256'),
                            ),
                            OutlinedButton.icon(
                              style: OutlinedButton.styleFrom(
                                foregroundColor: p.semanticText(AegisColors.warning),
                                side: BorderSide(color: AegisColors.warning.withValues(alpha: 0.5)),
                              ),
                              onPressed: ctrl.busy ? null : ctrl.runAuditTamperDemo,
                              icon: const Icon(Icons.science_outlined, size: 16),
                              label: const Text('Demo sửa 1 byte Audit (Sandbox)'),
                            ),
                            OutlinedButton.icon(
                              onPressed: ctrl.busy ? null : ctrl.runDemoResetTwoDevices,
                              icon: const Icon(Icons.restart_alt, size: 16),
                              label: const Text('Reset Demo 2 thiết bị'),
                            ),
                            OutlinedButton.icon(
                              style: OutlinedButton.styleFrom(
                                foregroundColor: p.semanticText(AegisColors.critical),
                                side: BorderSide(color: AegisColors.critical.withValues(alpha: 0.55)),
                              ),
                              onPressed: ctrl.busy ? null : () => _showFullDatabaseWipeDialog(ctrl),
                              icon: const Icon(Icons.delete_sweep_outlined, size: 16),
                              label: const Text('Xóa sạch Database (Demo mới)'),
                            ),
                            OutlinedButton.icon(
                              onPressed: ctrl.busy ? null : () => _showPublishLanUpdateDialog(ctrl),
                              icon: const Icon(Icons.system_update_alt, size: 16),
                              label: const Text('Phát hành cập nhật LAN (:9447)'),
                            ),
                            OutlinedButton.icon(
                              onPressed: () => widget.onApplyLocalIpToClient(ctrl.primaryLanIp),
                              icon: const Icon(Icons.link, size: 16),
                              label: Text('Nối Client tới ${ctrl.primaryLanIp}'),
                            ),
                          ],
                        ),

                        if (ctrl.auditStatus.isNotEmpty) ...[
                          const SizedBox(height: 10),
                          Text(
                            'Kết quả Audit: ${ctrl.auditStatus}',
                            style: TextStyle(
                              fontSize: 12,
                              fontWeight: FontWeight.w600,
                              color: p.semanticText(
                                ctrl.auditStatus.startsWith('VALID')
                                    ? AegisColors.ok
                                    : AegisColors.critical,
                              ),
                            ),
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
                        if (ctrl.lanUpdateStatus.isNotEmpty) ...[
                          const SizedBox(height: 8),
                          _buildResultBanner(
                            p,
                            'LAN Auto-Update: ${ctrl.lanUpdateStatus}',
                            ctrl.lanUpdateOk,
                          ),
                        ],
                        if (ctrl.dbWipeStatus.isNotEmpty) ...[
                          const SizedBox(height: 8),
                          _buildResultBanner(
                            p,
                            'Database Wipe: ${ctrl.dbWipeStatus}',
                            ctrl.dbWipeOk,
                          ),
                        ],
                        const Divider(height: 24),

                        // Raw Server Logs Console
                        Row(
                          children: [
                            Text(
                              'Nhật ký máy chủ trực tiếp (${ctrl.logs.length} dòng)',
                              style: TextStyle(
                                fontWeight: FontWeight.w700,
                                fontSize: 13,
                                color: p.text,
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 8),
                        Container(
                          width: double.infinity,
                          height: 220,
                          padding: const EdgeInsets.all(12),
                          decoration: BoxDecoration(
                            color: p.codeBg,
                            borderRadius: BorderRadius.circular(10),
                            border: Border.all(color: p.border),
                          ),
                          child: ctrl.logs.isEmpty
                              ? Text(
                                  'Bấm "Khởi động Server" để chạy aegis-server Java 24 cục bộ.',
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
                ],
              ),
            ),
          ),
        );
      },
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
        Wrap(
          spacing: 10,
          runSpacing: 8,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            Text(
              'Pre-Flight 6 Đèn xanh trước giờ Demo',
              style: TextStyle(fontSize: 14, fontWeight: FontWeight.w800, color: p.text),
            ),
            AegisStatusBadge(
              label: '$passCount / 6 đèn xanh${checkedTime != null ? ' · $checkedTime' : ''}',
              color: badgeColor,
              compact: true,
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
                    : 'Kiểm tra sẵn sàng (Pre-Flight 6 đèn xanh)',
              ),
            ),
          ],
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
