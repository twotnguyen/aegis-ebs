import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:qr_flutter/qr_flutter.dart';

import '../theme/aegis_theme.dart';

/// Offline QR Code share dialog supporting either a single QR payload or a 2-tab switcher
/// (e.g., Native App JSON QR ↔ Web Client Magic Link QR `http://<host>:9445/client#device=...&secret=...`).
class QrShareDialog extends StatefulWidget {
  const QrShareDialog({
    super.key,
    required this.title,
    required this.subtitle,
    required this.payload,
    this.extraLines = const [],
    this.copyLabel = 'Sao chép chuỗi',
    this.primaryTabLabel = 'App Native (JSON)',
    this.secondaryTabLabel,
    this.secondarySubtitle,
    this.secondaryPayload,
    this.secondaryExtraLines,
    this.secondaryCopyLabel = 'Sao chép liên kết',
    this.initialTabIndex = 0,
  });

  final String title;
  final String subtitle;
  final String payload;
  final List<String> extraLines;
  final String copyLabel;

  final String primaryTabLabel;
  final String? secondaryTabLabel;
  final String? secondarySubtitle;
  final String? secondaryPayload;
  final List<String>? secondaryExtraLines;
  final String secondaryCopyLabel;
  final int initialTabIndex;

  @override
  State<QrShareDialog> createState() => _QrShareDialogState();
}

class _QrShareDialogState extends State<QrShareDialog> {
  late int _tabIndex;

  bool get _hasSecondary =>
      widget.secondaryPayload != null && widget.secondaryPayload!.trim().isNotEmpty;

  @override
  void initState() {
    super.initState();
    _tabIndex = _hasSecondary ? widget.initialTabIndex.clamp(0, 1) : 0;
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final dialogW = math.min(420.0, math.max(270.0, MediaQuery.sizeOf(context).width - 48));

    final isSecondary = _hasSecondary && _tabIndex == 1;
    final activePayload = isSecondary ? widget.secondaryPayload! : widget.payload;
    final activeSubtitle =
        isSecondary ? (widget.secondarySubtitle ?? widget.subtitle) : widget.subtitle;
    final activeExtra =
        isSecondary ? (widget.secondaryExtraLines ?? widget.extraLines) : widget.extraLines;
    final activeCopyLabel = isSecondary ? widget.secondaryCopyLabel : widget.copyLabel;

    return AlertDialog(
      title: Text(
        widget.title,
        style: TextStyle(fontWeight: FontWeight.w800, fontSize: 17, color: p.text),
      ),
      content: SizedBox(
        width: dialogW,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              if (_hasSecondary) ...[
                SizedBox(
                  width: double.infinity,
                  child: SegmentedButton<int>(
                    showSelectedIcon: false,
                    segments: [
                      ButtonSegment<int>(
                        value: 0,
                        icon: const Icon(Icons.qr_code_2, size: 16),
                        label: Text(
                          widget.primaryTabLabel,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                      ButtonSegment<int>(
                        value: 1,
                        icon: const Icon(Icons.language, size: 16),
                        label: Text(
                          widget.secondaryTabLabel ?? 'Web Client',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                    ],
                    selected: {_tabIndex},
                    onSelectionChanged: (s) => setState(() => _tabIndex = s.first),
                  ),
                ),
                const SizedBox(height: 12),
              ],
              Text(
                activeSubtitle,
                textAlign: TextAlign.center,
                style: TextStyle(color: p.muted, fontSize: 13, height: 1.4),
              ),
              const SizedBox(height: 16),
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: Colors.white,
                  borderRadius: BorderRadius.circular(14),
                  border: Border.all(color: p.borderStrong),
                ),
                child: QrImageView(
                  data: activePayload,
                  version: QrVersions.auto,
                  size: 212,
                  backgroundColor: Colors.white,
                  eyeStyle: const QrEyeStyle(
                    eyeShape: QrEyeShape.square,
                    color: Color(0xFF0F172A),
                  ),
                  dataModuleStyle: const QrDataModuleStyle(
                    dataModuleShape: QrDataModuleShape.square,
                    color: Color(0xFF0F172A),
                  ),
                ),
              ),
              if (activeExtra.isNotEmpty) ...[
                const SizedBox(height: 14),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(11),
                  decoration: BoxDecoration(
                    color: p.surfaceHigh,
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(color: p.border),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: activeExtra
                        .map((l) => Padding(
                              padding: const EdgeInsets.symmetric(vertical: 2.5),
                              child: SelectableText(
                                l,
                                style: TextStyle(
                                  fontSize: 12.5,
                                  color: p.text,
                                  height: 1.35,
                                ),
                              ),
                            ))
                        .toList(),
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
      actions: [
        TextButton.icon(
          onPressed: () {
            Clipboard.setData(ClipboardData(text: activePayload));
            ScaffoldMessenger.of(context).showSnackBar(
              SnackBar(content: Text('Đã sao chép: $activeCopyLabel.')),
            );
          },
          icon: const Icon(Icons.copy, size: 16),
          label: Text(activeCopyLabel),
        ),
        FilledButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Đóng'),
        ),
      ],
    );
  }
}
