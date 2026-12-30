import 'dart:io';
import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../core/services/app_update_service.dart';
import '../theme/aegis_theme.dart';

/// Cross-platform Auto-Update dialog:
/// - Checks local LAN `aegis-server :9447/updates/latest.json` first (100% offline capable).
/// - Falls back to GitHub Releases (`twotnguyen/aegis-ebs`).
/// - Downloads with live progress, verifies SHA-256, and triggers OS-native installation.
class UpdateDialog extends StatefulWidget {
  const UpdateDialog({
    super.key,
    required this.updateService,
    required this.lanServerHost,
    this.initialResult,
    this.onBeforeAppExit,
  });

  final AppUpdateService updateService;
  final String? lanServerHost;
  final UpdateCheckResult? initialResult;
  final Future<void> Function()? onBeforeAppExit;

  @override
  State<UpdateDialog> createState() => _UpdateDialogState();
}

class _UpdateDialogState extends State<UpdateDialog> {
  UpdateCheckResult? _result;
  bool _checking = false;
  bool _applying = false;
  double _progress = 0;
  String _stage = '';
  String? _statusMessage;
  String? _errorMessage;

  @override
  void initState() {
    super.initState();
    _result = widget.initialResult;
    if (_result == null) {
      _runCheck();
    }
  }

  Future<void> _runCheck() async {
    setState(() {
      _checking = true;
      _errorMessage = null;
      _statusMessage = null;
    });
    final res = await widget.updateService.checkForUpdates(
      lanServerHost: widget.lanServerHost,
    );
    if (!mounted) return;
    setState(() {
      _result = res;
      _checking = false;
    });
  }

  Future<void> _applyNow() async {
    final res = _result;
    if (res == null || _applying) return;
    setState(() {
      _applying = true;
      _progress = 0.02;
      _stage = 'Đang chuẩn bị tải bản cập nhật...';
      _errorMessage = null;
      _statusMessage = null;
    });
    try {
      final applied = await widget.updateService.applyUpdate(
        res,
        onProgress: (p, stage) {
          if (!mounted) return;
          setState(() {
            _progress = p;
            _stage = stage;
          });
        },
        onBeforeExit: widget.onBeforeAppExit,
      );
      if (!mounted) return;
      setState(() {
        _applying = false;
        _statusMessage = applied.message;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _applying = false;
        _errorMessage = e.toString();
      });
    }
  }

  String _formatSize(int? bytes) {
    if (bytes == null || bytes <= 0) return 'Không rõ dung lượng';
    if (bytes < 1024 * 1024) {
      return '${(bytes / 1024).toStringAsFixed(0)} KB';
    }
    return '${(bytes / (1024 * 1024)).toStringAsFixed(1)} MB';
  }

  String _platformDisplayName() {
    if (Platform.isMacOS) return 'macOS (.app / .zip)';
    if (Platform.isWindows) return 'Windows x64 (.zip)';
    if (Platform.isAndroid) return 'Android (.apk)';
    if (Platform.isIOS) return 'iOS (TestFlight / Release Link)';
    return Platform.operatingSystem;
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final okFg = p.semanticText(AegisColors.ok);
    final critFg = p.semanticText(AegisColors.critical);
    final res = _result;
    final hasUpdate = res != null && res.hasUpdate;
    final dialogW = math.min(520.0, math.max(280.0, MediaQuery.sizeOf(context).width - 48));

    return AlertDialog(
      title: Row(
        children: [
          Icon(
            hasUpdate ? Icons.system_update_alt : Icons.verified_outlined,
            color: hasUpdate ? okFg : p.brand,
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Text(
              'Cập nhật ứng dụng AEGIS-EBS',
              style: TextStyle(fontWeight: FontWeight.w800, fontSize: 16.5, color: p.text),
            ),
          ),
        ],
      ),
      content: SizedBox(
        width: dialogW,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: p.surfaceHigh,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: p.border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'Phiên bản đang cài: ${AppVersion.display}  ·  ${_platformDisplayName()}',
                      style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13, color: p.text),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      widget.lanServerHost != null && widget.lanServerHost!.isNotEmpty
                          ? 'Kênh ưu tiên: LAN Server (${(widget.updateService.caPemBytes != null && widget.updateService.caPemBytes!.isNotEmpty) ? 'https' : 'http'}://${widget.lanServerHost}:9447/updates/) → Dự phòng: GitHub Releases'
                          : 'Kênh kiểm tra: GitHub Releases (${AppVersion.githubRepo})',
                      style: TextStyle(color: p.muted, fontSize: 12),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 12),

              if (_checking)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 18),
                  child: Row(
                    children: [
                      const SizedBox(
                        width: 20,
                        height: 20,
                        child: CircularProgressIndicator(strokeWidth: 2.2),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Text(
                          'Đang kiểm tra bản mới từ LAN Server (:9447) và GitHub Releases...',
                          style: TextStyle(fontSize: 13, color: p.textSecondary),
                        ),
                      ),
                    ],
                  ),
                )
              else if (res != null) ...[
                if (res.hasUpdate) ...[
                  Container(
                    width: double.infinity,
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(
                      color: AegisColors.ok.withValues(alpha: p.isDark ? 0.14 : 0.08),
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(color: AegisColors.ok.withValues(alpha: 0.55)),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Wrap(
                          spacing: 8,
                          runSpacing: 6,
                          crossAxisAlignment: WrapCrossAlignment.center,
                          children: [
                            Icon(Icons.new_releases, color: okFg, size: 19),
                            Text(
                              'Có phiên bản mới: v${res.latestVersion}'
                              '${res.latestBuild > 0 ? '+${res.latestBuild}' : ''}',
                              style: TextStyle(
                                fontWeight: FontWeight.w800,
                                fontSize: 14,
                                color: okFg,
                              ),
                            ),
                            AegisStatusBadge(
                              label: res.source == UpdateSource.lanServer
                                  ? 'LAN Offline :9447'
                                  : 'GitHub Releases',
                              color: res.source == UpdateSource.lanServer
                                  ? AegisColors.ok
                                  : AegisColors.info,
                              compact: true,
                            ),
                          ],
                        ),
                        if (res.asset != null) ...[
                          const SizedBox(height: 8),
                          Text(
                            'Gói cài đặt: ${res.asset!.fileName} (${_formatSize(res.asset!.sizeBytes)})',
                            style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: p.text),
                          ),
                          if (res.asset!.sha256 != null)
                            Padding(
                              padding: const EdgeInsets.only(top: 3),
                              child: Text(
                                'SHA-256: ${res.asset!.sha256!.substring(0, 24)}… (tự động đối chiếu trước khi cài)',
                                style: TextStyle(
                                  fontFamily: 'monospace',
                                  fontSize: 11,
                                  color: p.muted,
                                ),
                              ),
                            ),
                        ],
                      ],
                    ),
                  ),
                  if (res.notes.isNotEmpty) ...[
                    const SizedBox(height: 10),
                    Text(
                      'Ghi chú thay đổi:',
                      style: TextStyle(fontWeight: FontWeight.w700, fontSize: 12.5, color: p.text),
                    ),
                    const SizedBox(height: 4),
                    Container(
                      width: double.infinity,
                      constraints: const BoxConstraints(maxHeight: 140),
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: p.codeBg,
                        borderRadius: BorderRadius.circular(8),
                        border: Border.all(color: p.border),
                      ),
                      child: SingleChildScrollView(
                        child: SelectableText(
                          res.notes,
                          style: TextStyle(fontSize: 12, height: 1.45, color: p.codeText),
                        ),
                      ),
                    ),
                  ],
                ] else ...[
                  Container(
                    width: double.infinity,
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(
                      color: (res.error == null ? AegisColors.info : AegisColors.warning)
                          .withValues(alpha: p.isDark ? 0.14 : 0.08),
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(
                        color: (res.error == null ? AegisColors.info : AegisColors.warning)
                            .withValues(alpha: 0.5),
                      ),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          res.error == null
                              ? 'Bạn đang sử dụng phiên bản mới nhất (${AppVersion.display}).'
                              : 'Chưa phát hiện bản cập nhật mới.',
                          style: TextStyle(
                            fontWeight: FontWeight.w700,
                            color: p.semanticText(res.error == null ? AegisColors.info : AegisColors.warning),
                          ),
                        ),
                        const SizedBox(height: 4),
                        Text(
                          res.error ??
                              'Nguồn kiểm tra: ${res.sourceLabel} (bản mới nhất: v${res.latestVersion}).',
                          style: TextStyle(fontSize: 12, color: p.muted),
                        ),
                      ],
                    ),
                  ),
                ],
              ],

              if (_applying) ...[
                const SizedBox(height: 14),
                LinearProgressIndicator(value: _progress > 0 ? _progress : null),
                const SizedBox(height: 6),
                Text(
                  _stage,
                  style: TextStyle(fontSize: 12, color: p.brand),
                ),
              ],

              if (_statusMessage != null) ...[
                const SizedBox(height: 12),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: AegisColors.ok.withValues(alpha: p.isDark ? 0.14 : 0.08),
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(color: AegisColors.ok.withValues(alpha: 0.5)),
                  ),
                  child: Text(
                    _statusMessage!,
                    style: TextStyle(fontSize: 12.5, color: okFg),
                  ),
                ),
              ],

              if (_errorMessage != null) ...[
                const SizedBox(height: 12),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: AegisColors.critical.withValues(alpha: p.isDark ? 0.14 : 0.08),
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(color: AegisColors.critical.withValues(alpha: 0.5)),
                  ),
                  child: Text(
                    _errorMessage!,
                    style: TextStyle(fontSize: 12, color: critFg),
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
      actions: [
        TextButton.icon(
          onPressed: (_checking || _applying) ? null : _runCheck,
          icon: const Icon(Icons.refresh, size: 17),
          label: const Text('Kiểm tra lại'),
        ),
        if (hasUpdate)
          FilledButton.icon(
            style: FilledButton.styleFrom(
              backgroundColor: AegisColors.ok,
              foregroundColor: Colors.white,
            ),
            onPressed: _applying ? null : _applyNow,
            icon: Icon(
              res.canDirectInstall ? Icons.download_for_offline : Icons.open_in_new,
              size: 18,
            ),
            label: Text(
              res.canDirectInstall
                  ? 'Tải & Cập nhật ngay (v${res.latestVersion})'
                  : 'Mở trang phát hành',
            ),
          ),
        TextButton(
          onPressed: _applying ? null : () => Navigator.of(context).pop(),
          child: const Text('Đóng'),
        ),
      ],
    );
  }
}
