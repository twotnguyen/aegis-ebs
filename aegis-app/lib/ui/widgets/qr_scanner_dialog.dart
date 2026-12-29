import 'dart:io';
import 'dart:math' as math;

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:mobile_scanner/mobile_scanner.dart';

import '../../core/models/server_profile.dart';
import '../theme/aegis_theme.dart';

/// Camera QR Scanner dialog with automatic JSON & Web Client Magic Link decoding,
/// flashlight toggle, and built-in manual paste fallback for desktop/no-camera environments.
class QrScannerDialog extends StatefulWidget {
  const QrScannerDialog({
    super.key,
    this.title = 'Quét mã QR kết nối',
    this.enableCameraOverride,
  });

  final String title;
  final bool? enableCameraOverride;

  static Future<OnboardingQrPayload?> show(
    BuildContext context, {
    String title = 'Quét mã QR kết nối',
  }) {
    return showDialog<OnboardingQrPayload>(
      context: context,
      builder: (_) => QrScannerDialog(title: title),
    );
  }

  @override
  State<QrScannerDialog> createState() => _QrScannerDialogState();
}

class _QrScannerDialogState extends State<QrScannerDialog> {
  final TextEditingController _pasteCtrl = TextEditingController();
  MobileScannerController? _scanner;
  bool _torchOn = false;
  bool _handled = false;
  String? _error;

  bool get _cameraSupported {
    if (widget.enableCameraOverride != null) return widget.enableCameraOverride!;
    if (kIsWeb) return false;
    return Platform.isAndroid || Platform.isIOS || Platform.isMacOS;
  }

  @override
  void initState() {
    super.initState();
    if (_cameraSupported) {
      _scanner = MobileScannerController(
        detectionSpeed: DetectionSpeed.noDuplicates,
        formats: const [BarcodeFormat.qrCode],
      );
    }
  }

  @override
  void dispose() {
    _scanner?.dispose();
    _pasteCtrl.dispose();
    super.dispose();
  }

  void _tryAcceptRaw(String raw) {
    if (_handled) return;
    final parsed = OnboardingQrPayload.tryParse(raw);
    if (parsed == null) {
      setState(() {
        _error = 'Mã QR chưa đúng định dạng AEGIS (JSON, Magic Link hoặc IP:Port).';
      });
      return;
    }
    _handled = true;
    Navigator.of(context).pop(parsed);
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final screenW = MediaQuery.sizeOf(context).width;
    final dialogW = math.min(460.0, math.max(280.0, screenW - 40));

    return AlertDialog(
      titlePadding: const EdgeInsets.fromLTRB(18, 16, 12, 8),
      contentPadding: const EdgeInsets.fromLTRB(18, 8, 18, 12),
      title: Row(
        children: [
          Icon(Icons.qr_code_scanner, color: p.brand, size: 22),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              widget.title,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(fontSize: 16.5, fontWeight: FontWeight.w800, color: p.text),
            ),
          ),
          if (_scanner != null && (Platform.isAndroid || Platform.isIOS))
            IconButton(
              tooltip: _torchOn ? 'Tắt đèn flash' : 'Bật đèn flash',
              onPressed: () async {
                try {
                  await _scanner?.toggleTorch();
                  if (mounted) setState(() => _torchOn = !_torchOn);
                } catch (_) {}
              },
              icon: Icon(
                _torchOn ? Icons.flash_on : Icons.flash_off,
                color: _torchOn ? AegisColors.warning : p.muted,
                size: 20,
              ),
            ),
          IconButton(
            tooltip: 'Đóng',
            onPressed: () => Navigator.of(context).pop(),
            icon: Icon(Icons.close, color: p.muted, size: 20),
          ),
        ],
      ),
      content: SizedBox(
        width: dialogW,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (_scanner != null) ...[
                ClipRRect(
                  borderRadius: BorderRadius.circular(12),
                  child: AspectRatio(
                    aspectRatio: 1.25,
                    child: Stack(
                      fit: StackFit.expand,
                      children: [
                        MobileScanner(
                          controller: _scanner!,
                          onDetect: (capture) {
                            for (final b in capture.barcodes) {
                              final raw = b.rawValue;
                              if (raw != null && raw.trim().isNotEmpty) {
                                _tryAcceptRaw(raw);
                                break;
                              }
                            }
                          },
                          errorBuilder: (_, error) => Container(
                            color: p.surfaceHigh,
                            padding: const EdgeInsets.all(16),
                            alignment: Alignment.center,
                            child: Column(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Icon(Icons.videocam_off_outlined, color: p.muted, size: 32),
                                const SizedBox(height: 8),
                                Text(
                                  'Không thể mở camera (${error.errorCode.name}). Bạn có thể dán chuỗi QR hoặc Magic Link bên dưới.',
                                  textAlign: TextAlign.center,
                                  style: TextStyle(fontSize: 12.5, color: p.muted),
                                ),
                              ],
                            ),
                          ),
                        ),
                        IgnorePointer(
                          child: Center(
                            child: Container(
                              width: 170,
                              height: 170,
                              decoration: BoxDecoration(
                                borderRadius: BorderRadius.circular(16),
                                border: Border.all(
                                  color: Colors.white.withValues(alpha: 0.85),
                                  width: 2.5,
                                ),
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 10),
                Text(
                  'Đưa mã QR thiết bị hoặc QR Web Client vào khung hình để tự động điền máy chủ & mã bí mật.',
                  textAlign: TextAlign.center,
                  style: TextStyle(fontSize: 12, color: p.muted),
                ),
                const SizedBox(height: 12),
              ],
              TextField(
                controller: _pasteCtrl,
                maxLines: 2,
                decoration: const InputDecoration(
                  labelText: 'Dán QR / Magic Link / IP:Port',
                  hintText: 'JSON QR, Magic Link hoặc 192.168.1.50:9443',
                  prefixIcon: Icon(Icons.paste_outlined, size: 19),
                ),
              ),
              if (_error != null) ...[
                const SizedBox(height: 8),
                Text(
                  _error!,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                    color: p.semanticText(AegisColors.critical),
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Hủy'),
        ),
        FilledButton.icon(
          onPressed: () => _tryAcceptRaw(_pasteCtrl.text),
          icon: const Icon(Icons.check, size: 17),
          label: const Text('Áp dụng chuỗi'),
        ),
      ],
    );
  }
}
