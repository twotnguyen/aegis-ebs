import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../core/audio/alarm_sound_service.dart';
import '../../core/models/alert_item.dart';
import '../../core/services/workstation_engine.dart';
import '../theme/aegis_theme.dart';

/// 4-tier visual alert overlay layered on top of the active screen:
/// - CRITICAL: Full-screen pulsing red takeover + Mute 30s + mandatory ACK_USER (cannot close!)
/// - EMERGENCY: Prominent center modal card + ACK_USER + minimize option
/// - WARNING: Floating amber corner card (bottom-right on desktop, bottom inset on mobile)
/// - INFO / ALL_CLEAR / REPORT_UPDATE: Compact corner toast banner (top-right on desktop, top inset on mobile)
class AlertOverlayLayer extends StatefulWidget {
  const AlertOverlayLayer({
    super.key,
    required this.engine,
    required this.alarmSound,
    required this.onAcknowledge,
  });

  final WorkstationEngine engine;
  final AlarmSoundService alarmSound;
  final Future<void> Function(AlertItem alert) onAcknowledge;

  @override
  State<AlertOverlayLayer> createState() => _AlertOverlayLayerState();
}

class _AlertOverlayLayerState extends State<AlertOverlayLayer> with SingleTickerProviderStateMixin {
  late final AnimationController _pulse;

  @override
  void initState() {
    super.initState();
    _pulse = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 950),
    )..repeat(reverse: true);
  }

  @override
  void dispose() {
    _pulse.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final screenW = MediaQuery.sizeOf(context).width;
    final isNarrow = screenW < 520;

    return AnimatedBuilder(
      animation: Listenable.merge([widget.engine, widget.alarmSound]),
      builder: (context, _) {
        final overlay = widget.engine.activeOverlayAlert;
        final toast = widget.engine.cornerToast;
        return Stack(
          children: [
            if (overlay != null) _buildTierOverlay(context, overlay, screenW, isNarrow),
            if (toast != null)
              Positioned(
                top: 12,
                right: isNarrow ? 12 : 16,
                left: isNarrow ? 12 : null,
                child: _CornerToastCard(
                  toast: toast,
                  maxWidth: isNarrow ? screenW - 24 : 368,
                  onDismiss: widget.engine.dismissToast,
                ),
              ),
          ],
        );
      },
    );
  }

  Widget _buildTierOverlay(BuildContext context, AlertItem alert, double screenW, bool isNarrow) {
    switch (alert.presentationMode) {
      case AlertPresentationMode.fullscreenCritical:
        return _buildCriticalFullscreen(context, alert, isNarrow);
      case AlertPresentationMode.centerEmergency:
        return _buildEmergencyCenter(context, alert, isNarrow);
      case AlertPresentationMode.cornerWarning:
        return Positioned(
          bottom: isNarrow ? 12 : 20,
          right: isNarrow ? 12 : 20,
          left: isNarrow ? 12 : null,
          child: _buildWarningCorner(context, alert, math.min(390, screenW - 24)),
        );
      case AlertPresentationMode.cornerInfo:
        return const SizedBox.shrink();
    }
  }

  Widget _buildCriticalFullscreen(BuildContext context, AlertItem alert, bool isNarrow) {
    final muted = widget.alarmSound.isTemporarilyMuted;
    final muteRem = widget.alarmSound.muteSecondsRemaining;

    final ackButton = FilledButton.icon(
      style: FilledButton.styleFrom(
        backgroundColor: Colors.white,
        foregroundColor: AegisColors.criticalDark,
        minimumSize: Size(isNarrow ? double.infinity : 0, 54),
        padding: EdgeInsets.symmetric(horizontal: isNarrow ? 18 : 28, vertical: 15),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
        textStyle: TextStyle(fontSize: isNarrow ? 15 : 16.5, fontWeight: FontWeight.w900),
      ),
      onPressed: () => widget.onAcknowledge(alert),
      icon: const Icon(Icons.verified_user, size: 22),
      label: Text(
        'XÁC NHẬN ĐÃ ĐỌC & SƠ TÁN (ACK_USER)',
        textAlign: TextAlign.center,
      ),
    );

    final muteButton = OutlinedButton.icon(
      style: OutlinedButton.styleFrom(
        foregroundColor: Colors.white,
        side: const BorderSide(color: Colors.white70, width: 1.5),
        minimumSize: Size(isNarrow ? double.infinity : 0, 50),
        padding: EdgeInsets.symmetric(horizontal: isNarrow ? 16 : 20, vertical: 14),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
      ),
      onPressed: muted ? null : () => widget.alarmSound.muteTemporarily(),
      icon: Icon(muted ? Icons.volume_off : Icons.notifications_paused, size: 20),
      label: Text(
        muted ? 'Đang tắt còi (${muteRem}s)...' : 'Tắt tiếng còi tạm thời (30s)',
        textAlign: TextAlign.center,
      ),
    );

    return Positioned.fill(
      child: AnimatedBuilder(
        animation: _pulse,
        builder: (context, child) {
          final bg = Color.lerp(
            const Color(0xFF4C0A0A),
            const Color(0xFF991B1B),
            _pulse.value,
          )!;
          return Material(
            color: bg.withValues(alpha: 0.98),
            child: child,
          );
        },
        child: SafeArea(
          child: Center(
            child: SingleChildScrollView(
              padding: EdgeInsets.symmetric(
                horizontal: isNarrow ? 18 : 32,
                vertical: isNarrow ? 20 : 28,
              ),
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 740),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    // Severity pill — strictly overflow-safe on 360dp phones
                    Container(
                      constraints: const BoxConstraints(maxWidth: 640),
                      padding: EdgeInsets.symmetric(
                        horizontal: isNarrow ? 14 : 18,
                        vertical: isNarrow ? 7 : 8,
                      ),
                      decoration: BoxDecoration(
                        color: Colors.white,
                        borderRadius: BorderRadius.circular(999),
                        boxShadow: [
                          BoxShadow(
                            color: Colors.black.withValues(alpha: 0.25),
                            blurRadius: 12,
                            offset: const Offset(0, 4),
                          ),
                        ],
                      ),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(
                            Icons.warning_amber_rounded,
                            color: AegisColors.critical,
                            size: isNarrow ? 18 : 22,
                          ),
                          const SizedBox(width: 7),
                          Flexible(
                            child: Text(
                              'KHẨN CẤP TỐI ĐA · CRITICAL${alert.simulation ? ' (MÔ PHỎNG)' : ''}',
                              textAlign: TextAlign.center,
                              maxLines: 2,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(
                                color: AegisColors.criticalDark,
                                fontWeight: FontWeight.w900,
                                fontSize: isNarrow ? 11.5 : 13.5,
                                letterSpacing: 0.4,
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                    SizedBox(height: isNarrow ? 18 : 24),
                    Text(
                      alert.title,
                      textAlign: TextAlign.center,
                      style: TextStyle(
                        fontSize: isNarrow ? 25 : 34,
                        fontWeight: FontWeight.w900,
                        color: Colors.white,
                        height: 1.2,
                        letterSpacing: -0.3,
                      ),
                    ),
                    const SizedBox(height: 10),
                    Container(
                      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                      decoration: BoxDecoration(
                        color: Colors.black.withValues(alpha: 0.24),
                        borderRadius: BorderRadius.circular(8),
                      ),
                      child: Text(
                        'Vị trí: ${widget.engine.locationDisplay}  ·  Rev ${alert.revision}  ·  ${alert.category}',
                        textAlign: TextAlign.center,
                        style: TextStyle(
                          color: const Color(0xFFFECACA),
                          fontSize: isNarrow ? 12.5 : 13.5,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                    SizedBox(height: isNarrow ? 16 : 22),
                    Container(
                      width: double.infinity,
                      padding: EdgeInsets.all(isNarrow ? 18 : 24),
                      decoration: BoxDecoration(
                        color: Colors.black.withValues(alpha: 0.36),
                        borderRadius: BorderRadius.circular(16),
                        border: Border.all(color: Colors.white.withValues(alpha: 0.38), width: 1.5),
                      ),
                      child: Text(
                        alert.instruction,
                        textAlign: TextAlign.center,
                        style: TextStyle(
                          fontSize: isNarrow ? 16.5 : 20,
                          color: Colors.white,
                          height: 1.48,
                          fontWeight: FontWeight.w500,
                        ),
                      ),
                    ),
                    SizedBox(height: isNarrow ? 22 : 28),
                    if (isNarrow) ...[
                      ackButton,
                      const SizedBox(height: 12),
                      muteButton,
                    ] else
                      Wrap(
                        spacing: 14,
                        runSpacing: 12,
                        alignment: WrapAlignment.center,
                        children: [ackButton, muteButton],
                      ),
                    const SizedBox(height: 16),
                    Text(
                      'Màn hình khẩn cấp giữ khóa cho tới khi bạn bấm Xác nhận (ACK_USER) hoặc Trung tâm chỉ huy phát Báo an toàn (ALL-CLEAR).',
                      textAlign: TextAlign.center,
                      style: TextStyle(
                        color: const Color(0xFFFECACA),
                        fontSize: isNarrow ? 11.5 : 12.5,
                        height: 1.4,
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildEmergencyCenter(BuildContext context, AlertItem alert, bool isNarrow) {
    return Positioned.fill(
      child: Material(
        color: Colors.black.withValues(alpha: 0.76),
        child: SafeArea(
          child: Center(
            child: SingleChildScrollView(
              padding: EdgeInsets.all(isNarrow ? 16 : 24),
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 560),
                child: Container(
                  padding: EdgeInsets.all(isNarrow ? 18 : 24),
                  decoration: BoxDecoration(
                    color: AegisColors.surface,
                    borderRadius: BorderRadius.circular(18),
                    border: Border.all(color: AegisColors.emergency, width: 2),
                    boxShadow: [
                      BoxShadow(
                        color: AegisColors.emergency.withValues(alpha: 0.32),
                        blurRadius: 28,
                      ),
                    ],
                  ),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Container(
                            padding: const EdgeInsets.all(8),
                            decoration: BoxDecoration(
                              color: AegisColors.emergency.withValues(alpha: 0.16),
                              borderRadius: BorderRadius.circular(10),
                            ),
                            child: const Icon(Icons.emergency_share, color: AegisColors.emergency, size: 22),
                          ),
                          const SizedBox(width: 10),
                          Expanded(
                            child: Text(
                              'KHẨN CẤP · EMERGENCY (Rev ${alert.revision})',
                              style: const TextStyle(
                                color: AegisColors.emergency,
                                fontWeight: FontWeight.w800,
                                fontSize: 13.5,
                              ),
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 14),
                      Text(
                        alert.title,
                        style: TextStyle(
                          fontSize: isNarrow ? 19 : 22,
                          fontWeight: FontWeight.w800,
                          height: 1.25,
                        ),
                      ),
                      const SizedBox(height: 10),
                      Container(
                        width: double.infinity,
                        padding: const EdgeInsets.all(14),
                        decoration: BoxDecoration(
                          color: AegisColors.bg,
                          borderRadius: BorderRadius.circular(12),
                          border: Border.all(color: AegisColors.border),
                        ),
                        child: Text(
                          alert.instruction,
                          style: const TextStyle(
                            fontSize: 14.5,
                            height: 1.48,
                            color: AegisColors.textSecondary,
                          ),
                        ),
                      ),
                      const SizedBox(height: 18),
                      Align(
                        alignment: Alignment.centerRight,
                        child: Wrap(
                          spacing: 10,
                          runSpacing: 8,
                          alignment: WrapAlignment.end,
                          children: [
                            TextButton(
                              onPressed: widget.engine.deferNonCriticalOverlay,
                              child: const Text('Thu gọn'),
                            ),
                            FilledButton.icon(
                              style: FilledButton.styleFrom(
                                backgroundColor: AegisColors.emergency,
                                foregroundColor: Colors.white,
                                padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 13),
                              ),
                              onPressed: () => widget.onAcknowledge(alert),
                              icon: const Icon(Icons.check_circle, size: 19),
                              label: const Text('Xác nhận đã đọc (ACK_USER)'),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildWarningCorner(BuildContext context, AlertItem alert, double maxWidth) {
    return Material(
      color: Colors.transparent,
      child: ConstrainedBox(
        constraints: BoxConstraints(maxWidth: maxWidth),
        child: Container(
          padding: const EdgeInsets.all(15),
          decoration: BoxDecoration(
            color: AegisColors.surfaceElevated,
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: AegisColors.warning, width: 1.8),
            boxShadow: const [BoxShadow(color: Colors.black54, blurRadius: 20, offset: Offset(0, 8))],
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  const Icon(Icons.warning_rounded, color: AegisColors.warning, size: 19),
                  const SizedBox(width: 8),
                  const Expanded(
                    child: Text(
                      'CẢNH BÁO VẬN HÀNH · WARNING',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        color: AegisColors.warning,
                        fontWeight: FontWeight.w800,
                        fontSize: 12,
                      ),
                    ),
                  ),
                  IconButton(
                    padding: EdgeInsets.zero,
                    constraints: const BoxConstraints(),
                    icon: const Icon(Icons.close, size: 18, color: AegisColors.muted),
                    onPressed: widget.engine.deferNonCriticalOverlay,
                  ),
                ],
              ),
              const SizedBox(height: 7),
              Text(alert.title, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14.5)),
              const SizedBox(height: 4),
              Text(
                alert.instruction,
                maxLines: 4,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(color: AegisColors.textSecondary, fontSize: 12.5, height: 1.4),
              ),
              const SizedBox(height: 12),
              Align(
                alignment: Alignment.centerRight,
                child: FilledButton.tonalIcon(
                  style: FilledButton.styleFrom(
                    backgroundColor: AegisColors.warning.withValues(alpha: 0.2),
                    foregroundColor: AegisColors.warning,
                  ),
                  onPressed: () => widget.onAcknowledge(alert),
                  icon: const Icon(Icons.done_all, size: 16),
                  label: const Text('Đã đọc (ACK_USER)'),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _CornerToastCard extends StatelessWidget {
  const _CornerToastCard({
    required this.toast,
    required this.maxWidth,
    required this.onDismiss,
  });

  final IncomingToast toast;
  final double maxWidth;
  final VoidCallback onDismiss;

  @override
  Widget build(BuildContext context) {
    final accent = toast.isAllClear || toast.isSuccess ? AegisColors.ok : AegisColors.info;
    return Material(
      color: Colors.transparent,
      child: ConstrainedBox(
        constraints: BoxConstraints(maxWidth: maxWidth),
        child: Container(
          padding: const EdgeInsets.all(13),
          decoration: BoxDecoration(
            color: AegisColors.surfaceElevated,
            borderRadius: BorderRadius.circular(12),
            border: Border.all(color: accent.withValues(alpha: 0.8), width: 1.4),
            boxShadow: const [BoxShadow(color: Colors.black45, blurRadius: 18, offset: Offset(0, 6))],
          ),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Icon(
                toast.isAllClear ? Icons.verified_user : Icons.notifications_active,
                color: accent,
                size: 19,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      toast.title,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13, color: accent),
                    ),
                    const SizedBox(height: 3),
                    Text(
                      toast.body,
                      maxLines: 3,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(fontSize: 12, color: AegisColors.text, height: 1.35),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 6),
              IconButton(
                padding: EdgeInsets.zero,
                constraints: const BoxConstraints(),
                onPressed: onDismiss,
                icon: const Icon(Icons.close, size: 16, color: AegisColors.muted),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
