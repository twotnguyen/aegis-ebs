import 'package:flutter/material.dart';

import '../../core/audio/alarm_sound_service.dart';
import '../../core/models/alert_item.dart';
import '../../core/services/workstation_engine.dart';
import '../theme/aegis_theme.dart';

/// 4-tier visual alert overlay layered on top of the active screen:
/// - CRITICAL: Full-screen pulsing red takeover + Mute 30s + mandatory ACK_USER (cannot close!)
/// - EMERGENCY: Prominent center modal card + ACK_USER + minimize option
/// - WARNING: Floating amber corner card (bottom-right) with ACK_USER button
/// - INFO / ALL_CLEAR / REPORT_UPDATE: Compact top-right corner toast banner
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
      duration: const Duration(milliseconds: 900),
    )..repeat(reverse: true);
  }

  @override
  void dispose() {
    _pulse.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: Listenable.merge([widget.engine, widget.alarmSound]),
      builder: (context, _) {
        final overlay = widget.engine.activeOverlayAlert;
        final toast = widget.engine.cornerToast;
        return Stack(
          children: [
            if (overlay != null) _buildTierOverlay(context, overlay),
            if (toast != null)
              Positioned(
                top: 16,
                right: 16,
                child: _CornerToastCard(
                  toast: toast,
                  onDismiss: widget.engine.dismissToast,
                ),
              ),
          ],
        );
      },
    );
  }

  Widget _buildTierOverlay(BuildContext context, AlertItem alert) {
    switch (alert.presentationMode) {
      case AlertPresentationMode.fullscreenCritical:
        return _buildCriticalFullscreen(context, alert);
      case AlertPresentationMode.centerEmergency:
        return _buildEmergencyCenter(context, alert);
      case AlertPresentationMode.cornerWarning:
        return Positioned(
          bottom: 20,
          right: 20,
          child: _buildWarningCorner(context, alert),
        );
      case AlertPresentationMode.cornerInfo:
        return const SizedBox.shrink();
    }
  }

  Widget _buildCriticalFullscreen(BuildContext context, AlertItem alert) {
    final muted = widget.alarmSound.isTemporarilyMuted;
    final muteRem = widget.alarmSound.muteSecondsRemaining;
    return Positioned.fill(
      child: AnimatedBuilder(
        animation: _pulse,
        builder: (context, child) {
          final bg = Color.lerp(
            const Color(0xFF450A0A),
            const Color(0xFF991B1B),
            _pulse.value,
          )!;
          return Material(
            color: bg.withValues(alpha: 0.97),
            child: child,
          );
        },
        child: SafeArea(
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 760),
              child: Padding(
                padding: const EdgeInsets.all(28),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Container(
                      padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 8),
                      decoration: BoxDecoration(
                        color: Colors.white,
                        borderRadius: BorderRadius.circular(999),
                      ),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          const Icon(Icons.warning_amber_rounded, color: AegisColors.critical, size: 22),
                          const SizedBox(width: 8),
                          Text(
                            'CẢNH BÁO KHẨN CẤP TỐI ĐA · CRITICAL${alert.simulation ? ' (MÔ PHỎNG)' : ''}',
                            style: const TextStyle(
                              color: AegisColors.criticalDark,
                              fontWeight: FontWeight.w900,
                              letterSpacing: 0.8,
                            ),
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(height: 20),
                    Text(
                      alert.title,
                      textAlign: TextAlign.center,
                      style: const TextStyle(
                        fontSize: 32,
                        fontWeight: FontWeight.w900,
                        color: Colors.white,
                        height: 1.2,
                      ),
                    ),
                    const SizedBox(height: 12),
                    Text(
                      'Vị trí máy trạm: ${widget.engine.locationDisplay}  ·  Rev ${alert.revision}  ·  ${alert.category}',
                      textAlign: TextAlign.center,
                      style: const TextStyle(color: Color(0xFFFECACA), fontSize: 14, fontWeight: FontWeight.w600),
                    ),
                    const SizedBox(height: 22),
                    Container(
                      width: double.infinity,
                      padding: const EdgeInsets.all(22),
                      decoration: BoxDecoration(
                        color: Colors.black.withValues(alpha: 0.35),
                        borderRadius: BorderRadius.circular(16),
                        border: Border.all(color: Colors.white.withValues(alpha: 0.4), width: 1.5),
                      ),
                      child: Text(
                        alert.instruction,
                        textAlign: TextAlign.center,
                        style: const TextStyle(
                          fontSize: 20,
                          color: Colors.white,
                          height: 1.45,
                          fontWeight: FontWeight.w500,
                        ),
                      ),
                    ),
                    const SizedBox(height: 28),
                    Wrap(
                      spacing: 14,
                      runSpacing: 12,
                      alignment: WrapAlignment.center,
                      children: [
                        FilledButton.icon(
                          style: FilledButton.styleFrom(
                            backgroundColor: Colors.white,
                            foregroundColor: AegisColors.criticalDark,
                            padding: const EdgeInsets.symmetric(horizontal: 28, vertical: 18),
                            textStyle: const TextStyle(fontSize: 17, fontWeight: FontWeight.w800),
                          ),
                          onPressed: () => widget.onAcknowledge(alert),
                          icon: const Icon(Icons.verified_user, size: 24),
                          label: const Text('XÁC NHẬN ĐÃ ĐỌC & SƠ TÁN (ACK_USER)'),
                        ),
                        OutlinedButton.icon(
                          style: OutlinedButton.styleFrom(
                            foregroundColor: Colors.white,
                            side: const BorderSide(color: Colors.white70, width: 1.5),
                            padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 18),
                          ),
                          onPressed: muted ? null : () => widget.alarmSound.muteTemporarily(),
                          icon: Icon(muted ? Icons.volume_off : Icons.notifications_paused),
                          label: Text(
                            muted
                                ? 'Đang tắt còi (${muteRem}s)...'
                                : 'Tắt tiếng còi tạm thời (30s)',
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 16),
                    const Text(
                      'Màn hình khẩn cấp giữ khóa cho tới khi bạn bấm Xác nhận (ACK_USER) hoặc Trung tâm chỉ huy phát Báo an toàn (ALL-CLEAR).',
                      textAlign: TextAlign.center,
                      style: TextStyle(color: Color(0xFFFECACA), fontSize: 12),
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

  Widget _buildEmergencyCenter(BuildContext context, AlertItem alert) {
    return Positioned.fill(
      child: Material(
        color: Colors.black.withValues(alpha: 0.72),
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 560),
            child: Container(
              margin: const EdgeInsets.all(20),
              padding: const EdgeInsets.all(24),
              decoration: BoxDecoration(
                color: AegisColors.surface,
                borderRadius: BorderRadius.circular(18),
                border: Border.all(color: AegisColors.emergency, width: 2.5),
                boxShadow: [
                  BoxShadow(
                    color: AegisColors.emergency.withValues(alpha: 0.35),
                    blurRadius: 30,
                  ),
                ],
              ),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      const Icon(Icons.emergency_share, color: AegisColors.emergency, size: 28),
                      const SizedBox(width: 10),
                      Expanded(
                        child: Text(
                          'KHẨN CẤP · EMERGENCY (Rev ${alert.revision})',
                          style: const TextStyle(
                            color: AegisColors.emergency,
                            fontWeight: FontWeight.w800,
                            fontSize: 15,
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  Text(
                    alert.title,
                    style: const TextStyle(fontSize: 22, fontWeight: FontWeight.w800),
                  ),
                  const SizedBox(height: 10),
                  Text(
                    alert.instruction,
                    style: const TextStyle(fontSize: 15, height: 1.45, color: Color(0xFFE2E8F0)),
                  ),
                  const SizedBox(height: 20),
                  Row(
                    mainAxisAlignment: MainAxisAlignment.end,
                    children: [
                      TextButton(
                        onPressed: widget.engine.deferNonCriticalOverlay,
                        child: const Text('Thu gọn'),
                      ),
                      const SizedBox(width: 10),
                      FilledButton.icon(
                        style: FilledButton.styleFrom(
                          backgroundColor: AegisColors.emergency,
                          foregroundColor: Colors.white,
                          padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 14),
                        ),
                        onPressed: () => widget.onAcknowledge(alert),
                        icon: const Icon(Icons.check_circle),
                        label: const Text('Xác nhận đã đọc (ACK_USER)'),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildWarningCorner(BuildContext context, AlertItem alert) {
    return Material(
      color: Colors.transparent,
      child: Container(
        width: 380,
        padding: const EdgeInsets.all(16),
        decoration: BoxDecoration(
          color: AegisColors.surfaceHigh,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: AegisColors.warning, width: 2),
          boxShadow: const [BoxShadow(color: Colors.black54, blurRadius: 18, offset: Offset(0, 6))],
        ),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Icon(Icons.warning_rounded, color: AegisColors.warning, size: 20),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    'CẢNH BÁO VẬN HÀNH · WARNING',
                    style: const TextStyle(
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
            const SizedBox(height: 6),
            Text(alert.title, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14.5)),
            const SizedBox(height: 4),
            Text(
              alert.instruction,
              maxLines: 4,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(color: AegisColors.muted, fontSize: 12.5, height: 1.35),
            ),
            const SizedBox(height: 12),
            Align(
              alignment: Alignment.centerRight,
              child: FilledButton.tonalIcon(
                onPressed: () => widget.onAcknowledge(alert),
                icon: const Icon(Icons.done_all, size: 16),
                label: const Text('Đã đọc (ACK_USER)'),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _CornerToastCard extends StatelessWidget {
  const _CornerToastCard({required this.toast, required this.onDismiss});

  final IncomingToast toast;
  final VoidCallback onDismiss;

  @override
  Widget build(BuildContext context) {
    final accent = toast.isAllClear || toast.isSuccess ? AegisColors.ok : AegisColors.info;
    return Material(
      color: Colors.transparent,
      child: Container(
        width: 360,
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: AegisColors.surfaceHigh,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(color: accent, width: 1.5),
          boxShadow: const [BoxShadow(color: Colors.black45, blurRadius: 16)],
        ),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Icon(
              toast.isAllClear ? Icons.verified_user : Icons.notifications_active,
              color: accent,
              size: 20,
            ),
            const SizedBox(width: 10),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(toast.title, style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13, color: accent)),
                  const SizedBox(height: 3),
                  Text(
                    toast.body,
                    maxLines: 3,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(fontSize: 12, color: AegisColors.text),
                  ),
                ],
              ),
            ),
            IconButton(
              padding: EdgeInsets.zero,
              constraints: const BoxConstraints(),
              onPressed: onDismiss,
              icon: const Icon(Icons.close, size: 16, color: AegisColors.muted),
            ),
          ],
        ),
      ),
    );
  }
}
