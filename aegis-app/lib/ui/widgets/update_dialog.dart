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
    final res = _result;
    final hasUpdate = res != null && res.hasUpdate;
    final dialogW = math.min(520.0, math.max(280.0, MediaQuery.sizeOf(context).width - 48));

    return AlertDialog(
      title: Row(
        children: [
          Icon(
            hasUpdate ? Icons.system_update_alt : Icons.verified_outlined,
            color: hasUpdate ? AegisColors.ok : AegisColors.info,
          ),
          const SizedBox(width: 10),
          const Expanded(
            child: Text(
              'Cập nhật ứng dụng AEGIS-EBS',
              style: TextStyle(fontWeight: FontWeight.w800, fontSize: 16.5),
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
              // Current version + channel info
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: AegisColors.surfaceHigh,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: AegisColors.border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'Phiên bản đang cài: ${AppVersion.display}  ·  ${_platformDisplayName()}',
                      style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      widget.lanServerHost != null && widget.lanServerHost!.isNotEmpty
                          ? 'Kênh ưu tiên: LAN Server (http://${widget.lanServerHost}:9447/updates/) → Dự phòng: GitHub Releases'
                          : 'Kênh kiểm tra: GitHub Releases (${AppVersion.githubRepo})',
                      style: const TextStyle(color: AegisColors.muted, fontSize: 12),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 12),

              if (_checking)
                const Padding(
                  padding: EdgeInsets.symmetric(vertical: 18),
                  child: Row(
                    children: [
                      SizedBox(
                        width: 20,
                        height: 20,
                        child: CircularProgressIndicator(strokeWidth: 2.2),
                      ),
                      SizedBox(width: 12),
                      Expanded(
                        child: Text(
                          'Đang kiểm tra bản mới từ LAN Server (:9447) và GitHub Releases...',
                          style: TextStyle(fontSize: 13),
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
                      color: AegisColors.ok.withValues(alpha: 0.12),
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(color: AegisColors.ok),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Wrap(
                          spacing: 8,
                          runSpacing: 6,
                          crossAxisAlignment: WrapCrossAlignment.center,
                          children: [
                            const Icon(Icons.new_releases, color: AegisColors.ok, size: 19),
                            Text(
                              'Có phiên bản mới: v${res.latestVersion}'
                              '${res.latestBuild > 0 ? '+${res.latestBuild}' : ''}',
                              style: const TextStyle(
                                fontWeight: FontWeight.w800,
                                fontSize: 14,
                                color: AegisColors.ok,
                              ),
                            ),
                            Container(
                              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                              decoration: BoxDecoration(
                                color: (res.source == UpdateSource.lanServer
                                        ? AegisColors.ok
                                        : AegisColors.info)
                                    .withValues(alpha: 0.18),
                                borderRadius: BorderRadius.circular(999),
                              ),
                              child: Text(
                                res.source == UpdateSource.lanServer
                                    ? 'LAN Offline :9447'
                                    : 'GitHub Releases',
                                style: TextStyle(
                                  fontSize: 11,
                                  fontWeight: FontWeight.w700,
                                  color: res.source == UpdateSource.lanServer
                                      ? AegisColors.ok
                                      : AegisColors.info,
                                ),
                              ),
                            ),
                          ],
                        ),
                        if (res.asset != null) ...[
                          const SizedBox(height: 8),
                          Text(
                            'Gói cài đặt: ${res.asset!.fileName} (${_formatSize(res.asset!.sizeBytes)})',
                            style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600),
                          ),
                          if (res.asset!.sha256 != null)
                            Padding(
                              padding: const EdgeInsets.only(top: 3),
                              child: Text(
                                'SHA-256: ${res.asset!.sha256!.substring(0, 24)}… (tự động đối chiếu trước khi cài)',
                                style: const TextStyle(
                                  fontFamily: 'monospace',
                                  fontSize: 11,
                                  color: AegisColors.muted,
                                ),
                              ),
                            ),
                        ],
                      ],
                    ),
                  ),
                  if (res.notes.isNotEmpty) ...[
                    const SizedBox(height: 10),
                    const Text(
                      'Ghi chú thay đổi:',
                      style: TextStyle(fontWeight: FontWeight.w700, fontSize: 12.5),
                    ),
                    const SizedBox(height: 4),
                    Container(
                      width: double.infinity,
                      constraints: const BoxConstraints(maxHeight: 140),
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: const Color(0xFF060B14),
                        borderRadius: BorderRadius.circular(8),
                        border: Border.all(color: AegisColors.border),
                      ),
                      child: SingleChildScrollView(
                        child: SelectableText(
                          res.notes,
                          style: const TextStyle(fontSize: 12, height: 1.45),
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
                          .withValues(alpha: 0.12),
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(
                        color: res.error == null ? AegisColors.info : AegisColors.warning,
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
                            color: res.error == null ? AegisColors.info : AegisColors.warning,
                          ),
                        ),
                        const SizedBox(height: 4),
                        Text(
                          res.error ??
                              'Nguồn kiểm tra: ${res.sourceLabel} (bản mới nhất: v${res.latestVersion}).',
                          style: const TextStyle(fontSize: 12, color: AegisColors.muted),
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
                  style: const TextStyle(fontSize: 12, color: AegisColors.info),
                ),
              ],

              if (_statusMessage != null) ...[
                const SizedBox(height: 12),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: AegisColors.ok.withValues(alpha: 0.12),
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(color: AegisColors.ok),
                  ),
                  child: Text(
                    _statusMessage!,
                    style: const TextStyle(fontSize: 12.5, color: AegisColors.ok),
                  ),
                ),
              ],

              if (_errorMessage != null) ...[
                const SizedBox(height: 12),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: AegisColors.critical.withValues(alpha: 0.12),
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(color: AegisColors.critical),
                  ),
                  child: Text(
                    _errorMessage!,
                    style: const TextStyle(fontSize: 12, color: AegisColors.critical),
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
              foregroundColor: Colors.black,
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
