import 'package:flutter/material.dart';
import 'package:intl/intl.dart';

import '../../core/models/server_profile.dart';
import '../../core/services/app_update_service.dart';
import '../../core/services/host_server_controller.dart';
import '../theme/aegis_theme.dart';
import '../widgets/qr_dialog.dart';

/// macOS Host Server Launcher screen embedded inside `AEGIS-EBS.app`:
/// Starts/stops the local Java 24 `aegis-server` (Edge SQLite WAL) without typing CLI commands,
/// detects network changes (Home Wi-Fi vs School Phone Hotspot), auto-reissues SAN on
/// `aegis-server.p12` while preserving Internal Root CA `aegis-ca.crt`, provides a 6-Green-Lights
/// Pre-Flight Readiness Check + Audit Tamper Sandbox demo button, and displays a QR code
/// for instant Desktop/Mobile client connection.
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

  void _showServerQr() {
    final ip = widget.controller.primaryLanIp;
    final qr = OnboardingQrPayload(
      host: ip,
      port: 9443,
      serverId: 'AEGIS-BLD-A',
      profileName: 'Mac Server ($ip)',
    );
    showDialog<void>(
      context: context,
      builder: (_) => QrShareDialog(
        title: 'Mã QR kết nối tới Mac Server',
        subtitle:
            'Dùng trên điện thoại hoặc laptop Windows cùng Wi-Fi / Hotspot để đổi IP Server ngay trong 1 bước:',
        payload: qr.encode(),
        extraLines: [
          'IP LAN hiện tại: $ip',
          'Cổng TLS EBSP/2.0: 9443',
          'Web 3D Digital Twin: http://localhost:5173',
          'Lưu ý: Root CA aegis-ca.crt đã nhúng sẵn trong app Flutter.',
        ],
      ),
    );
  }

  Future<void> _showPublishLanUpdateDialog(HostServerController ctrl) async {
    final verCtrl = TextEditingController(text: AppVersion.current);
    final notesCtrl = TextEditingController(
      text: 'Cập nhật AEGIS-EBS qua LAN Server (${ctrl.primaryLanIp}:9447).',
    );
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: AegisColors.surface,
        title: const Text('Phát hành bản cập nhật qua LAN (:9447)'),
        content: SizedBox(
          width: 440,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'Tự động nén AEGIS-EBS.app mới nhất (và gom sẵn AEGIS-EBS-Windows-x64.zip / '
                'AEGIS-EBS-Android.apk nếu có trong thư mục updates/ hoặc thư mục gốc), tính SHA-256 '
                'và xuất tệp updates/latest.json để mọi máy trạm LAN tự cập nhật không cần Internet.',
                style: TextStyle(fontSize: 12.5, color: AegisColors.muted),
              ),
              const SizedBox(height: 12),
              TextField(
                controller: verCtrl,
                decoration: const InputDecoration(
                  isDense: true,
                  labelText: 'Số phiên bản (VD: 2.2.0)',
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
            child: const Text('Huỷ'),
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

  Color _colorForPreFlight(PreFlightStatus status) {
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
        return AegisColors.muted;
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
    return AnimatedBuilder(
      animation: widget.controller,
      builder: (context, _) {
        final ctrl = widget.controller;
        if (_repoCtrl.text != ctrl.repoPath && ctrl.repoPath.isNotEmpty) {
          _repoCtrl.text = ctrl.repoPath;
        }
        final sanOk = ctrl.allLanIpsInCertSan;

        return Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 1380),
            child: SingleChildScrollView(
              padding: const EdgeInsets.all(18),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
              // 1. Host Server Launcher & Controls Card
              Card(
                child: Padding(
                  padding: const EdgeInsets.all(16),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Icon(
                            ctrl.running ? Icons.dns : Icons.dns_outlined,
                            color: ctrl.running ? AegisColors.ok : AegisColors.muted,
                            size: 28,
                          ),
                          const SizedBox(width: 12),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  ctrl.running
                                      ? 'AEGIS-EBS Server ĐANG CHẠY (Java 24 · SQLite WAL)'
                                      : 'AEGIS-EBS Host Server Launcher (macOS cục bộ)',
                                  style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w800),
                                ),
                                const SizedBox(height: 2),
                                Text(
                                  'IP LAN máy Mac hiện tại: ${ctrl.lanIps.isEmpty ? '127.0.0.1 (chỉ loopback)' : ctrl.lanIps.join(', ')}  ·  Cổng TLS :9443 · UDP :9999 / :9998',
                                  style: const TextStyle(color: AegisColors.muted, fontSize: 12.5),
                                ),
                              ],
                            ),
                          ),
                          const SizedBox(width: 12),
                          Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            children: [
                              OutlinedButton.icon(
                                onPressed: ctrl.refreshNetworkAndCert,
                                icon: const Icon(Icons.refresh, size: 17),
                                label: const Text('Quét lại IP mạng'),
                              ),
                              OutlinedButton.icon(
                                onPressed: _showServerQr,
                                icon: const Icon(Icons.qr_code_2, size: 18),
                                label: const Text('Hiện QR IP Server'),
                              ),
                            ],
                          ),
                        ],
                      ),
                      const SizedBox(height: 12),

                      // Network & SAN status banner (Home Wi-Fi <-> School Hotspot)
                      Container(
                        width: double.infinity,
                        padding: const EdgeInsets.all(12),
                        decoration: BoxDecoration(
                          color: (sanOk ? AegisColors.ok : AegisColors.warning).withValues(alpha: 0.12),
                          borderRadius: BorderRadius.circular(10),
                          border: Border.all(color: sanOk ? AegisColors.ok : AegisColors.warning),
                        ),
                        child: Row(
                          crossAxisAlignment: CrossAxisAlignment.center,
                          children: [
                            Icon(
                              sanOk ? Icons.verified : Icons.sync_lock,
                              color: sanOk ? AegisColors.ok : AegisColors.warning,
                              size: 20,
                            ),
                            const SizedBox(width: 10),
                            Expanded(
                              child: Text(
                                sanOk
                                    ? 'Chứng chỉ TLS aegis-server.p12 ĐÃ khớp IP mạng hiện tại (SAN: ${ctrl.certSans.join(', ')}) — giữ nguyên Root CA.'
                                    : 'Phát hiện đổi mạng mới! IP ${ctrl.lanIps.join(', ')} chưa có trong SAN (${ctrl.certSans.join(', ')}). Bấm cập nhật hoặc bấm Khởi động Server để tự cấp lại SAN (giữ nguyên Root CA).',
                                style: TextStyle(
                                  fontSize: 12.5,
                                  color: sanOk ? AegisColors.ok : AegisColors.warning,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                            ),
                            const SizedBox(width: 10),
                            FilledButton.tonalIcon(
                              onPressed: ctrl.busy ? null : ctrl.reissueServerCertForCurrentNetwork,
                              icon: const Icon(Icons.security_update_good, size: 17),
                              label: const Text('Cập nhật SAN cho IP mới'),
                            ),
                          ],
                        ),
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
                        runSpacing: 8,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          if (!ctrl.running)
                            FilledButton.icon(
                              style: FilledButton.styleFrom(
                                backgroundColor: AegisColors.ok,
                                foregroundColor: Colors.black,
                                padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 14),
                              ),
                              onPressed: ctrl.busy ? null : ctrl.startServer,
                              icon: const Icon(Icons.play_arrow),
                              label: const Text('Khởi động Server (SQLite WAL)'),
                            )
                          else
                            FilledButton.icon(
                              style: FilledButton.styleFrom(
                                backgroundColor: AegisColors.critical,
                                padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 14),
                              ),
                              onPressed: ctrl.stopServer,
                              icon: const Icon(Icons.stop),
                              label: const Text('Dừng Server'),
                            ),
                          OutlinedButton.icon(
                            onPressed: ctrl.openWeb3dDashboard,
                            icon: const Icon(Icons.view_in_ar, size: 18),
                            label: const Text('Mở Web 3D Digital Twin (:5173)'),
                          ),
                          OutlinedButton.icon(
                            onPressed: ctrl.busy ? null : ctrl.runVerifyAudit,
                            icon: const Icon(Icons.verified_user_outlined, size: 17),
                            label: const Text('Verify Audit SHA-256'),
                          ),
                          FilledButton.tonalIcon(
                            style: FilledButton.styleFrom(
                              backgroundColor: AegisColors.warning.withValues(alpha: 0.18),
                              foregroundColor: AegisColors.warning,
                            ),
                            onPressed: ctrl.busy ? null : ctrl.runAuditTamperDemo,
                            icon: const Icon(Icons.science_outlined, size: 17),
                            label: const Text('Demo sửa 1 byte Audit (Sandbox)'),
                          ),
                          OutlinedButton.icon(
                            onPressed: ctrl.busy ? null : ctrl.runDemoResetTwoDevices,
                            icon: const Icon(Icons.restart_alt, size: 17),
                            label: const Text('Reset Demo 2 thiết bị'),
                          ),
                          OutlinedButton.icon(
                            onPressed: ctrl.busy ? null : () => _showPublishLanUpdateDialog(ctrl),
                            icon: const Icon(Icons.system_update_alt, size: 17),
                            label: const Text('Phát hành cập nhật LAN (:9447)'),
                          ),
                          OutlinedButton.icon(
                            onPressed: () => widget.onApplyLocalIpToClient(ctrl.primaryLanIp),
                            icon: const Icon(Icons.link, size: 17),
                            label: Text('Nối Client tới ${ctrl.primaryLanIp}'),
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      Wrap(
                        spacing: 12,
                        runSpacing: 6,
                        children: [
                          FilterChip(
                            label: const Text('Chạy kèm Web 3D Twin (:5173)'),
                            selected: ctrl.startDashboard,
                            onSelected: ctrl.running ? null : (v) => ctrl.setOptions(startDashboard: v),
                          ),
                          FilterChip(
                            label: const Text('Mở HTTP LAN (:9447 /updates)'),
                            selected: ctrl.lanStatus,
                            onSelected: ctrl.running ? null : (v) => ctrl.setOptions(lanStatus: v),
                          ),
                          FilterChip(
                            label: const Text('Bật wss:// (--ws-tls)'),
                            selected: ctrl.wsTls,
                            onSelected: ctrl.running ? null : (v) => ctrl.setOptions(wsTls: v),
                          ),
                          FilterChip(
                            label: const Text('Bắt buộc mTLS (--require-mtls)'),
                            selected: ctrl.requireMtls,
                            onSelected: ctrl.running ? null : (v) => ctrl.setOptions(requireMtls: v),
                          ),
                        ],
                      ),
                      if (ctrl.auditStatus.isNotEmpty) ...[
                        const SizedBox(height: 8),
                        Text(
                          'Kết quả Audit: ${ctrl.auditStatus}',
                          style: TextStyle(
                            fontSize: 12,
                            color: ctrl.auditStatus.startsWith('VALID')
                                ? AegisColors.ok
                                : AegisColors.critical,
                          ),
                        ),
                      ],
                      if (ctrl.tamperDemoResult.isNotEmpty) ...[
                        const SizedBox(height: 8),
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                          decoration: BoxDecoration(
                            color: (ctrl.tamperDemoOk == true
                                    ? AegisColors.ok
                                    : (ctrl.tamperDemoOk == false
                                        ? AegisColors.critical
                                        : AegisColors.info))
                                .withValues(alpha: 0.12),
                            borderRadius: BorderRadius.circular(8),
                            border: Border.all(
                              color: ctrl.tamperDemoOk == true
                                  ? AegisColors.ok
                                  : (ctrl.tamperDemoOk == false
                                      ? AegisColors.critical
                                      : AegisColors.info),
                            ),
                          ),
                          child: Text(
                            'Sandbox Tamper Check: ${ctrl.tamperDemoResult}',
                            style: TextStyle(
                              fontSize: 12,
                              fontWeight: FontWeight.w600,
                              color: ctrl.tamperDemoOk == true
                                  ? AegisColors.ok
                                  : (ctrl.tamperDemoOk == false
                                      ? AegisColors.critical
                                      : AegisColors.info),
                            ),
                          ),
                        ),
                      ],
                      if (ctrl.lanUpdateStatus.isNotEmpty) ...[
                        const SizedBox(height: 8),
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                          decoration: BoxDecoration(
                            color: (ctrl.lanUpdateOk == true
                                    ? AegisColors.ok
                                    : (ctrl.lanUpdateOk == false
                                        ? AegisColors.critical
                                        : AegisColors.info))
                                .withValues(alpha: 0.12),
                            borderRadius: BorderRadius.circular(8),
                            border: Border.all(
                              color: ctrl.lanUpdateOk == true
                                  ? AegisColors.ok
                                  : (ctrl.lanUpdateOk == false
                                      ? AegisColors.critical
                                      : AegisColors.info),
                            ),
                          ),
                          child: Text(
                            'LAN Auto-Update: ${ctrl.lanUpdateStatus}',
                            style: TextStyle(
                              fontSize: 12,
                              fontWeight: FontWeight.w600,
                              color: ctrl.lanUpdateOk == true
                                  ? AegisColors.ok
                                  : (ctrl.lanUpdateOk == false
                                      ? AegisColors.critical
                                      : AegisColors.info),
                            ),
                          ),
                        ),
                      ],
                    ],
                  ),
                ),
              ),
              const SizedBox(height: 12),

              // 2. Pre-Flight 6-Green-Lights Checklist Card
              _buildPreFlightCard(ctrl),
              const SizedBox(height: 12),

              // 3. Live Server Console
              const Text(
                'Nhật ký máy chủ trực tiếp (Server Console):',
                style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13),
              ),
              const SizedBox(height: 6),
              Container(
                width: double.infinity,
                height: 230,
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: const Color(0xFF060B14),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: AegisColors.border),
                ),
                child: ctrl.logs.isEmpty
                    ? const Text(
                        'Bấm "Khởi động Server (SQLite WAL)" để chạy aegis-server Java 24 cục bộ mà không cần gõ ./run.',
                        style: TextStyle(color: AegisColors.muted, fontSize: 12.5),
                      )
                    : ListView.builder(
                        itemCount: ctrl.logs.length,
                        itemBuilder: (_, i) => SelectableText(
                          ctrl.logs[i],
                          style: const TextStyle(
                            fontFamily: 'monospace',
                            fontSize: 11.5,
                            height: 1.4,
                            color: Color(0xFFCBD5E1),
                          ),
                        ),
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

  Widget _buildPreFlightCard(HostServerController ctrl) {
    final passCount = ctrl.preFlightPassCount;
    final hasRun = ctrl.lastPreFlightAt != null;
    final badgeColor = ctrl.allPreFlightGreen
        ? AegisColors.ok
        : (hasRun ? AegisColors.warning : AegisColors.muted);
    final checkedTime = ctrl.lastPreFlightAt != null
        ? DateFormat('HH:mm:ss').format(ctrl.lastPreFlightAt!.toLocal())
        : null;

    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Wrap(
              spacing: 12,
              runSpacing: 8,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Icon(
                  ctrl.allPreFlightGreen ? Icons.verified_rounded : Icons.fact_check_outlined,
                  color: badgeColor,
                  size: 22,
                ),
                const Text(
                  'Pre-Flight 6 Đèn xanh trước giờ Demo',
                  style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800),
                ),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                  decoration: BoxDecoration(
                    color: badgeColor.withValues(alpha: 0.16),
                    borderRadius: BorderRadius.circular(999),
                    border: Border.all(color: badgeColor),
                  ),
                  child: Text(
                    '$passCount / 6 đèn xanh${checkedTime != null ? ' · lúc $checkedTime' : ''}',
                    style: TextStyle(
                      color: badgeColor,
                      fontWeight: FontWeight.w800,
                      fontSize: 12,
                    ),
                  ),
                ),
                FilledButton.icon(
                  style: FilledButton.styleFrom(
                    backgroundColor: AegisColors.info,
                    foregroundColor: Colors.black,
                  ),
                  onPressed: ctrl.preFlightRunning ? null : ctrl.runPreFlightCheck,
                  icon: ctrl.preFlightRunning
                      ? const SizedBox(
                          width: 15,
                          height: 15,
                          child: CircularProgressIndicator(strokeWidth: 2, color: Colors.black),
                        )
                      : const Icon(Icons.playlist_add_check_circle_outlined, size: 18),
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
                final columns = constraints.maxWidth >= 900
                    ? 3
                    : (constraints.maxWidth >= 560 ? 2 : 1);
                const spacing = 10.0;
                final tileWidth = (constraints.maxWidth - spacing * (columns - 1)) / columns;
                return Wrap(
                  spacing: spacing,
                  runSpacing: spacing,
                  children: ctrl.preFlightItems.map((item) {
                    final color = _colorForPreFlight(item.status);
                    return SizedBox(
                      width: tileWidth,
                      child: Container(
                        padding: const EdgeInsets.all(11),
                        decoration: BoxDecoration(
                          color: color.withValues(alpha: 0.08),
                          borderRadius: BorderRadius.circular(10),
                          border: Border.all(color: color.withValues(alpha: 0.65)),
                        ),
                        child: Row(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Padding(
                              padding: const EdgeInsets.only(top: 1),
                              child: Icon(_iconForPreFlight(item.status), color: color, size: 19),
                            ),
                            const SizedBox(width: 9),
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    item.title,
                                    style: TextStyle(
                                      fontWeight: FontWeight.w800,
                                      fontSize: 12.5,
                                      color: item.status == PreFlightStatus.idle
                                          ? AegisColors.text
                                          : color,
                                    ),
                                  ),
                                  const SizedBox(height: 3),
                                  Text(
                                    item.detail,
                                    style: const TextStyle(
                                      fontSize: 11.5,
                                      color: AegisColors.muted,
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
        ),
      ),
    );
  }
}
