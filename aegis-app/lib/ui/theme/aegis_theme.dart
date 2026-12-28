import 'package:flutter/material.dart';

import '../../core/models/alert_item.dart';
import '../../core/models/field_report.dart';

/// Shared responsive breakpoints across Desktop (macOS/Windows) and Mobile (Android/iOS).
class AegisBreakpoints {
  static const double mobile = 640;
  static const double tablet = 900;
  static const double desktopWide = 1120;

  static bool isMobile(BuildContext context) => MediaQuery.sizeOf(context).width < mobile;
  static bool isWide(BuildContext context) => MediaQuery.sizeOf(context).width >= 760;
  static bool isDesktopSplit(BuildContext context) => MediaQuery.sizeOf(context).width >= tablet;
}

class AegisColors {
  // Deep mission-control slate-obsidian palette
  static const bg = Color(0xFF080E1A);
  static const surface = Color(0xFF0F172A);
  static const surfaceHigh = Color(0xFF162238);
  static const surfaceElevated = Color(0xFF1B2A44);
  static const border = Color(0xFF1E2E4A);
  static const borderStrong = Color(0xFF2D4163);
  static const text = Color(0xFFF8FAFC);
  static const textSecondary = Color(0xFFCBD5E1);
  static const muted = Color(0xFF8B9BB4);

  // Semantic safety signal accents (strictly reserved for operational meaning)
  static const critical = Color(0xFFEF4444);
  static const criticalDark = Color(0xFF7F1D1D);
  static const emergency = Color(0xFFF97316);
  static const warning = Color(0xFFF59E0B);
  static const info = Color(0xFF38BDF8);
  static const ok = Color(0xFF10B981);

  static Color forPriority(AlertPriority p, {bool isAllClear = false}) {
    if (isAllClear) return ok;
    switch (p) {
      case AlertPriority.critical:
        return critical;
      case AlertPriority.emergency:
        return emergency;
      case AlertPriority.warning:
        return warning;
      case AlertPriority.info:
        return info;
    }
  }

  static Color forReportStatus(FieldReportStatus s) {
    switch (s) {
      case FieldReportStatus.queuedOffline:
        return const Color(0xFFA855F7);
      case FieldReportStatus.open:
        return warning;
      case FieldReportStatus.acknowledged:
        return info;
      case FieldReportStatus.inProgress:
        return const Color(0xFF6366F1);
      case FieldReportStatus.resolved:
        return ok;
      case FieldReportStatus.escalated:
        return critical;
    }
  }
}

/// Reusable semantic status pill with strict overflow safety.
class AegisStatusBadge extends StatelessWidget {
  const AegisStatusBadge({
    super.key,
    required this.label,
    required this.color,
    this.icon,
    this.compact = false,
  });

  final String label;
  final Color color;
  final IconData? icon;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: EdgeInsets.symmetric(
        horizontal: compact ? 8 : 10,
        vertical: compact ? 3 : 5,
      ),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(compact ? 6 : 999),
        border: Border.all(color: color.withValues(alpha: 0.55)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (icon != null) ...[
            Icon(icon, size: compact ? 13 : 14, color: color),
            const SizedBox(width: 5),
          ],
          Flexible(
            child: Text(
              label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                color: color,
                fontWeight: FontWeight.w700,
                fontSize: compact ? 11 : 12,
                letterSpacing: 0.15,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

ThemeData buildAegisTheme() {
  final scheme = ColorScheme.dark(
    primary: AegisColors.info,
    onPrimary: const Color(0xFF041320),
    secondary: AegisColors.ok,
    onSecondary: const Color(0xFF031B12),
    error: AegisColors.critical,
    onError: Colors.white,
    surface: AegisColors.surface,
    onSurface: AegisColors.text,
    surfaceContainerHighest: AegisColors.surfaceHigh,
    outline: AegisColors.borderStrong,
  );
  return ThemeData(
    useMaterial3: true,
    brightness: Brightness.dark,
    colorScheme: scheme,
    scaffoldBackgroundColor: AegisColors.bg,
    appBarTheme: const AppBarTheme(
      backgroundColor: AegisColors.surface,
      foregroundColor: AegisColors.text,
      elevation: 0,
      scrolledUnderElevation: 0,
      surfaceTintColor: Colors.transparent,
    ),
    cardTheme: CardThemeData(
      color: AegisColors.surface,
      elevation: 0,
      margin: EdgeInsets.zero,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: const BorderSide(color: AegisColors.border),
      ),
    ),
    dialogTheme: DialogThemeData(
      backgroundColor: AegisColors.surface,
      surfaceTintColor: Colors.transparent,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(18),
        side: const BorderSide(color: AegisColors.borderStrong),
      ),
      insetPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 20),
    ),
    filledButtonTheme: FilledButtonThemeData(
      style: FilledButton.styleFrom(
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
        textStyle: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5),
      ),
    ),
    outlinedButtonTheme: OutlinedButtonThemeData(
      style: OutlinedButton.styleFrom(
        foregroundColor: AegisColors.text,
        side: const BorderSide(color: AegisColors.borderStrong),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
        textStyle: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13),
      ),
    ),
    textButtonTheme: TextButtonThemeData(
      style: TextButton.styleFrom(
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
        textStyle: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13),
      ),
    ),
    segmentedButtonTheme: SegmentedButtonThemeData(
      style: ButtonStyle(
        visualDensity: VisualDensity.compact,
        shape: WidgetStatePropertyAll(
          RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
        ),
        side: const WidgetStatePropertyAll(BorderSide(color: AegisColors.borderStrong)),
        backgroundColor: WidgetStateProperty.resolveWith((states) {
          if (states.contains(WidgetState.selected)) {
            return AegisColors.info.withValues(alpha: 0.18);
          }
          return AegisColors.bg.withValues(alpha: 0.65);
        }),
        foregroundColor: WidgetStateProperty.resolveWith((states) {
          if (states.contains(WidgetState.selected)) {
            return AegisColors.info;
          }
          return AegisColors.textSecondary;
        }),
        textStyle: const WidgetStatePropertyAll(
          TextStyle(fontWeight: FontWeight.w700, fontSize: 13),
        ),
      ),
    ),
    tabBarTheme: const TabBarThemeData(
      labelColor: AegisColors.info,
      unselectedLabelColor: AegisColors.muted,
      indicatorColor: AegisColors.info,
      indicatorSize: TabBarIndicatorSize.tab,
      dividerColor: AegisColors.border,
      labelStyle: TextStyle(fontWeight: FontWeight.w700, fontSize: 13),
      unselectedLabelStyle: TextStyle(fontWeight: FontWeight.w600, fontSize: 13),
    ),
    navigationBarTheme: NavigationBarThemeData(
      backgroundColor: AegisColors.surface,
      surfaceTintColor: Colors.transparent,
      indicatorColor: AegisColors.info.withValues(alpha: 0.16),
      height: 64,
      labelTextStyle: WidgetStateProperty.resolveWith((states) {
        final selected = states.contains(WidgetState.selected);
        return TextStyle(
          fontSize: 12,
          fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
          color: selected ? AegisColors.info : AegisColors.muted,
        );
      }),
      iconTheme: WidgetStateProperty.resolveWith((states) {
        final selected = states.contains(WidgetState.selected);
        return IconThemeData(
          size: 22,
          color: selected ? AegisColors.info : AegisColors.muted,
        );
      }),
    ),
    chipTheme: ChipThemeData(
      backgroundColor: AegisColors.surfaceHigh,
      selectedColor: AegisColors.info.withValues(alpha: 0.22),
      side: const BorderSide(color: AegisColors.borderStrong),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
      labelStyle: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: AegisColors.text),
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
    ),
    inputDecorationTheme: InputDecorationTheme(
      filled: true,
      fillColor: AegisColors.bg,
      labelStyle: const TextStyle(color: AegisColors.muted, fontSize: 13),
      hintStyle: const TextStyle(color: Color(0xFF64748B), fontSize: 13),
      border: OutlineInputBorder(
        borderRadius: BorderRadius.circular(11),
        borderSide: const BorderSide(color: AegisColors.border),
      ),
      enabledBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(11),
        borderSide: const BorderSide(color: AegisColors.borderStrong),
      ),
      focusedBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(11),
        borderSide: const BorderSide(color: AegisColors.info, width: 1.5),
      ),
      contentPadding: const EdgeInsets.symmetric(horizontal: 13, vertical: 12),
    ),
    snackBarTheme: SnackBarThemeData(
      backgroundColor: AegisColors.surfaceElevated,
      contentTextStyle: const TextStyle(color: AegisColors.text, fontSize: 13, fontWeight: FontWeight.w500),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(10),
        side: const BorderSide(color: AegisColors.borderStrong),
      ),
      behavior: SnackBarBehavior.floating,
    ),
    dividerColor: AegisColors.border,
  );
}
