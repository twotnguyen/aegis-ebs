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
    );
    widget.engine.addListener(_syncPulseAnimation);
    _syncPulseAnimation();
  }

  @override
  void didUpdateWidget(covariant AlertOverlayLayer oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.engine != widget.engine) {
      oldWidget.engine.removeListener(_syncPulseAnimation);
      widget.engine.addListener(_syncPulseAnimation);
      _syncPulseAnimation();
    }
  }

  void _syncPulseAnimation() {
    final needsPulse =
        widget.engine.activeOverlayAlert?.presentationMode == AlertPresentationMode.fullscreenCritical;
    if (needsPulse && !_pulse.isAnimating) {
      _pulse.repeat(reverse: true);
    } else if (!needsPulse && _pulse.isAnimating) {
      _pulse.stop();
      _pulse.value = 0;
    }
  }

  @override
  void dispose() {
    widget.engine.removeListener(_syncPulseAnimation);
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
      label: const Text(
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
            const Color(0xFF7F1D1D),
            const Color(0xFFB91C1C),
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
                        color: Colors.black.withValues(alpha: 0.34),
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
    final p = AegisPalette.of(context);
    final emergencyFg = p.semanticText(AegisColors.emergency);
    return Positioned.fill(
      child: Material(
        color: Colors.black.withValues(alpha: p.isDark ? 0.74 : 0.52),
        child: SafeArea(
          child: Center(
            child: SingleChildScrollView(
              padding: EdgeInsets.all(isNarrow ? 16 : 24),
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 560),
                child: Container(
                  padding: EdgeInsets.all(isNarrow ? 18 : 24),
                  decoration: BoxDecoration(
                    color: p.surface,
                    borderRadius: BorderRadius.circular(18),
                    border: Border.all(color: AegisColors.emergency, width: 2),
                    boxShadow: [
                      BoxShadow(
                        color: AegisColors.emergency.withValues(alpha: p.isDark ? 0.30 : 0.22),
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
                              color: AegisColors.emergency.withValues(alpha: 0.14),
                              borderRadius: BorderRadius.circular(10),
                            ),
                            child: Icon(Icons.emergency_share, color: emergencyFg, size: 22),
                          ),
                          const SizedBox(width: 10),
                          Expanded(
                            child: Text(
                              'KHẨN CẤP · EMERGENCY (Rev ${alert.revision})',
                              style: TextStyle(
                                color: emergencyFg,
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
                          color: p.text,
                          height: 1.25,
                        ),
                      ),
                      const SizedBox(height: 10),
                      Container(
                        width: double.infinity,
                        padding: const EdgeInsets.all(14),
                        decoration: BoxDecoration(
                          color: p.surfaceHigh,
                          borderRadius: BorderRadius.circular(12),
                          border: Border.all(color: p.border),
                        ),
                        child: Text(
                          alert.instruction,
                          style: TextStyle(
                            fontSize: 14.5,
                            height: 1.48,
                            color: p.textSecondary,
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
    final p = AegisPalette.of(context);
    final warnFg = p.semanticText(AegisColors.warning);
    return Material(
      color: Colors.transparent,
      child: ConstrainedBox(
        constraints: BoxConstraints(maxWidth: maxWidth),
        child: Container(
          padding: const EdgeInsets.all(15),
          decoration: BoxDecoration(
            color: p.surface,
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: AegisColors.warning, width: 1.6),
            boxShadow: [
              BoxShadow(
                color: Colors.black.withValues(alpha: p.isDark ? 0.45 : 0.14),
                blurRadius: 20,
                offset: const Offset(0, 8),
              ),
            ],
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Icon(Icons.warning_rounded, color: warnFg, size: 19),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      'CẢNH BÁO VẬN HÀNH · WARNING',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        color: warnFg,
                        fontWeight: FontWeight.w800,
                        fontSize: 12,
                      ),
                    ),
                  ),
                  IconButton(
                    padding: EdgeInsets.zero,
                    constraints: const BoxConstraints(),
                    icon: Icon(Icons.close, size: 18, color: p.muted),
                    onPressed: widget.engine.deferNonCriticalOverlay,
                  ),
                ],
              ),
              const SizedBox(height: 7),
              Text(
                alert.title,
                style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14.5, color: p.text),
              ),
              const SizedBox(height: 4),
              Text(
                alert.instruction,
                maxLines: 4,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(color: p.textSecondary, fontSize: 12.5, height: 1.4),
              ),
              const SizedBox(height: 12),
              Align(
                alignment: Alignment.centerRight,
                child: FilledButton.icon(
                  style: FilledButton.styleFrom(
                    backgroundColor: AegisColors.warning,
                    foregroundColor: Colors.white,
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
    final p = AegisPalette.of(context);
    final accentBase = toast.isAllClear || toast.isSuccess ? AegisColors.ok : AegisColors.info;
    final accentFg = p.semanticText(accentBase);
    return Material(
      color: Colors.transparent,
      child: ConstrainedBox(
        constraints: BoxConstraints(maxWidth: maxWidth),
        child: Container(
          padding: const EdgeInsets.all(13),
          decoration: BoxDecoration(
            color: p.surface,
            borderRadius: BorderRadius.circular(12),
            border: Border.all(color: accentBase.withValues(alpha: 0.7), width: 1.4),
            boxShadow: [
              BoxShadow(
                color: Colors.black.withValues(alpha: p.isDark ? 0.42 : 0.12),
                blurRadius: 18,
                offset: const Offset(0, 6),
              ),
            ],
          ),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Icon(
                toast.isAllClear ? Icons.verified_user : Icons.notifications_active,
                color: accentFg,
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
                      style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13, color: accentFg),
                    ),
                    const SizedBox(height: 3),
                    Text(
                      toast.body,
                      maxLines: 3,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(fontSize: 12, color: p.textSecondary, height: 1.35),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 6),
              IconButton(
                padding: EdgeInsets.zero,
                constraints: const BoxConstraints(),
                onPressed: onDismiss,
                icon: Icon(Icons.close, size: 16, color: p.muted),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
