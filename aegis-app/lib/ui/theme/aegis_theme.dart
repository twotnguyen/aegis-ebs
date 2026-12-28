import 'package:flutter/material.dart';

import '../../core/models/alert_item.dart';
import '../../core/models/field_report.dart';

class AegisColors {
  static const bg = Color(0xFF0B1220);
  static const surface = Color(0xFF111B2E);
  static const surfaceHigh = Color(0xFF1A2740);
  static const border = Color(0xFF263653);
  static const text = Color(0xFFF8FAFC);
  static const muted = Color(0xFF94A3B8);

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

ThemeData buildAegisTheme() {
  final scheme = ColorScheme.dark(
    primary: AegisColors.info,
    secondary: AegisColors.ok,
    error: AegisColors.critical,
    surface: AegisColors.surface,
    onSurface: AegisColors.text,
  );
  return ThemeData(
    useMaterial3: true,
    brightness: Brightness.dark,
    colorScheme: scheme,
    scaffoldBackgroundColor: AegisColors.bg,
    cardTheme: CardThemeData(
      color: AegisColors.surface,
      elevation: 0,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: const BorderSide(color: AegisColors.border),
      ),
    ),
    inputDecorationTheme: InputDecorationTheme(
      filled: true,
      fillColor: AegisColors.bg,
      border: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: const BorderSide(color: AegisColors.border),
      ),
      enabledBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: const BorderSide(color: AegisColors.border),
      ),
      focusedBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: const BorderSide(color: AegisColors.info, width: 1.5),
      ),
      contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 12),
    ),
    dividerColor: AegisColors.border,
  );
}
