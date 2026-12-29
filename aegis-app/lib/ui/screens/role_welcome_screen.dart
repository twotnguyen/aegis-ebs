import 'package:flutter/material.dart';

import '../../core/storage/app_settings_store.dart';
import '../theme/aegis_theme.dart';

/// Clean first-launch role selection screen turning AEGIS-EBS into a clear multi-role product:
/// - Employee / Workstation Device (receive emergency alerts, 1-tap ACK, send SOS / Facility reports)
/// - Admin NOC & Command Console (2D heatmap, live ESP32 sensor telemetry, 10s countdown, RBAC)
/// - Desktop Host Server & Control Center (macOS/Windows/Linux only)
class RoleWelcomeScreen extends StatelessWidget {
  const RoleWelcomeScreen({
    super.key,
    required this.canHostServer,
    required this.onSelectPersona,
  });

  final bool canHostServer;
  final ValueChanged<AppPersona> onSelectPersona;

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final width = MediaQuery.sizeOf(context).width;
    final isNarrow = width < 640;
    final isWidescreen = width >= 1080;

    final cards = <Widget>[
      _roleCard(
        p,
        icon: Icons.notifications_active_outlined,
        accent: AegisColors.ok,
        badge: 'DÀNH CHO NHÂN VIÊN & THIẾT BỊ',
        title: 'Thiết bị nhận cảnh báo (Máy trạm / Điện thoại)',
        subtitle:
            'Quét mã QR để kết nối trong 5 giây. Nhận còi báo động khẩn cấp kể cả khi tắt màn hình, xác nhận an toàn 1 chạm (ACK) và gửi SOS tức thời.',
        ctaLabel: 'Vào chế độ Nhân viên / Thiết bị',
        stretchButton: isWidescreen,
        onTap: () => onSelectPersona(AppPersona.workstation),
      ),
      _roleCard(
        p,
        icon: Icons.monitor_heart_outlined,
        accent: p.brand,
        badge: 'DÀNH CHO TRỰC BAN & QUẢN TRỊ',
        title: 'Admin Giám sát & Điều hành (NOC)',
        subtitle:
            'Theo dõi bản đồ tòa nhà 2D, chỉ số cảm biến lửa KY-026 & khí gas MQ-2 từ ESP32-S3, xử lý đếm ngược 10 giây, phát lệnh sơ tán và quản lý tài khoản.',
        ctaLabel: 'Đăng nhập Trung tâm Giám sát (NOC)',
        stretchButton: isWidescreen,
        onTap: () => onSelectPersona(AppPersona.admin),
      ),
      if (canHostServer)
        _roleCard(
          p,
          icon: Icons.dns_outlined,
          accent: AegisColors.warning,
          badge: 'MÁY TÍNH CHỦ (DESKTOP)',
          title: 'Máy chủ & Điều khiển toàn hệ thống',
          subtitle:
              'Khởi động server AEGIS-EBS, nạp/điều khiển mạch ESP32-S3 qua USB & Wi-Fi, kiểm tra linh kiện, reset dữ liệu sạch và quản lý ứng dụng Android.',
          ctaLabel: 'Mở Trung tâm Điều khiển Máy chủ',
          stretchButton: isWidescreen,
          onTap: () => onSelectPersona(AppPersona.hostServer),
        ),
    ];

    return Center(
      child: SingleChildScrollView(
        padding: EdgeInsets.all(isNarrow ? 16 : 32),
        child: ConstrainedBox(
          constraints: BoxConstraints(maxWidth: isWidescreen ? 1240 : 780),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  ClipRRect(
                    borderRadius: BorderRadius.circular(14),
                    child: Image.asset(
                      'assets/icons/app_logo_mark.png',
                      width: 52,
                      height: 52,
                      filterQuality: FilterQuality.medium,
                      errorBuilder: (_, _, _) => Container(
                        width: 52,
                        height: 52,
                        decoration: BoxDecoration(
                          color: p.brandSoft,
                          borderRadius: BorderRadius.circular(14),
                          border: Border.all(color: p.brand.withValues(alpha: 0.35)),
                        ),
                        child: Icon(Icons.shield_rounded, color: p.brand, size: 28),
                      ),
                    ),
                  ),
                  const SizedBox(width: 14),
                  Flexible(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'Chào mừng đến AEGIS-EBS',
                          style: TextStyle(
                            fontSize: isNarrow ? 20 : 26,
                            fontWeight: FontWeight.w800,
                            color: p.text,
                          ),
                        ),
                        const SizedBox(height: 2),
                        Text(
                          'Hệ thống Cảnh báo Khẩn cấp & Giám sát IoT PCCC thời gian thực',
                          style: TextStyle(fontSize: 13.5, color: p.muted),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 20),
              Text(
                'Chọn vai trò sử dụng cho thiết bị này (bạn có thể đổi lại bất cứ lúc nào trên thanh công cụ):',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 13.5, color: p.textSecondary, fontWeight: FontWeight.w600),
              ),
              const SizedBox(height: 24),
              if (isWidescreen)
                IntrinsicHeight(
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      for (var i = 0; i < cards.length; i++) ...[
                        if (i > 0) const SizedBox(width: 16),
                        Expanded(child: cards[i]),
                      ],
                    ],
                  ),
                )
              else
                Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    for (var i = 0; i < cards.length; i++) ...[
                      if (i > 0) const SizedBox(height: 12),
                      cards[i],
                    ],
                  ],
                ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _roleCard(
    AegisPalette p, {
    required IconData icon,
    required Color accent,
    required String badge,
    required String title,
    required String subtitle,
    required String ctaLabel,
    required bool stretchButton,
    required VoidCallback onTap,
  }) {
    final fg = p.semanticText(accent);
    final btn = FilledButton.icon(
      style: FilledButton.styleFrom(
        backgroundColor: accent,
        foregroundColor: Colors.white,
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 13),
      ),
      onPressed: onTap,
      icon: const Icon(Icons.arrow_forward_rounded, size: 17),
      label: Text(ctaLabel),
    );

    return Card(
      child: InkWell(
        borderRadius: BorderRadius.circular(14),
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.all(20),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Container(
                    width: 44,
                    height: 44,
                    decoration: BoxDecoration(
                      color: accent.withValues(alpha: p.isDark ? 0.18 : 0.11),
                      borderRadius: BorderRadius.circular(11),
                      border: Border.all(color: accent.withValues(alpha: 0.4)),
                    ),
                    child: Icon(icon, color: fg, size: 23),
                  ),
                  const SizedBox(width: 14),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        AegisStatusBadge(label: badge, color: accent, compact: true),
                        const SizedBox(height: 7),
                        Text(
                          title,
                          style: TextStyle(
                            fontSize: 16,
                            fontWeight: FontWeight.w800,
                            color: p.text,
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              Text(
                subtitle,
                style: TextStyle(fontSize: 13, color: p.muted, height: 1.45),
              ),
              if (stretchButton) const Spacer() else const SizedBox(height: 14),
              const SizedBox(height: 16),
              if (stretchButton)
                SizedBox(width: double.infinity, child: btn)
              else
                Align(alignment: Alignment.centerRight, child: btn),
            ],
          ),
        ),
      ),
    );
  }
}
