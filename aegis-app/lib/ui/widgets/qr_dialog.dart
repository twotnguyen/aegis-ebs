import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:qr_flutter/qr_flutter.dart';

import '../theme/aegis_theme.dart';

class QrShareDialog extends StatelessWidget {
  const QrShareDialog({
    super.key,
    required this.title,
    required this.subtitle,
    required this.payload,
    this.extraLines = const [],
  });

  final String title;
  final String subtitle;
  final String payload;
  final List<String> extraLines;

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      backgroundColor: AegisColors.surface,
      title: Text(title, style: const TextStyle(fontWeight: FontWeight.w700)),
      content: SizedBox(
        width: 380,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(subtitle, style: const TextStyle(color: AegisColors.muted, fontSize: 13)),
              const SizedBox(height: 16),
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: Colors.white,
                  borderRadius: BorderRadius.circular(12),
                ),
                child: QrImageView(
                  data: payload,
                  version: QrVersions.auto,
                  size: 210,
                ),
              ),
              if (extraLines.isNotEmpty) ...[
                const SizedBox(height: 14),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: AegisColors.bg,
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(color: AegisColors.border),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: extraLines
                        .map((l) => Padding(
                              padding: const EdgeInsets.symmetric(vertical: 2),
                              child: SelectableText(l, style: const TextStyle(fontSize: 12.5)),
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
            Clipboard.setData(ClipboardData(text: payload));
            ScaffoldMessenger.of(context).showSnackBar(
              const SnackBar(content: Text('Đã sao chép chuỗi cấu hình kết nối (QR JSON).')),
            );
          },
          icon: const Icon(Icons.copy, size: 16),
          label: const Text('Sao chép JSON'),
        ),
        FilledButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Đóng'),
        ),
      ],
    );
  }
}
