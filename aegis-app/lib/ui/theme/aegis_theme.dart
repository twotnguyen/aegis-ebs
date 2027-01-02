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

/// Semantic safety signal accents (strictly reserved for real alerts & live operational status).
class AegisColors {
  static const critical = Color(0xFFDC2626);
  static const criticalDark = Color(0xFF7F1D1D);
  static const emergency = Color(0xFFEA580C);
  static const warning = Color(0xFFD97706);
  static const info = Color(0xFF0284C7);
  static const ok = Color(0xFF059669);
  static const remoteRelay = Color(0xFF6366F1);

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
        return const Color(0xFF9333EA);
      case FieldReportStatus.open:
        return warning;
      case FieldReportStatus.acknowledged:
        return info;
      case FieldReportStatus.inProgress:
        return const Color(0xFF4F46E5);
      case FieldReportStatus.resolved:
        return ok;
      case FieldReportStatus.escalated:
        return critical;
    }
  }
}

/// Theme-aware surface, border, typography, and brand tokens for Clean Light & Refined Dark modes.
@immutable
class AegisPalette extends ThemeExtension<AegisPalette> {
  const AegisPalette({
    required this.bg,
    required this.surface,
    required this.surfaceHigh,
    required this.border,
    required this.borderStrong,
    required this.text,
    required this.textSecondary,
    required this.muted,
    required this.brand,
    required this.brandSoft,
    required this.codeBg,
    required this.codeText,
    required this.isDark,
  });

  final Color bg;
  final Color surface;
  final Color surfaceHigh;
  final Color border;
  final Color borderStrong;
  final Color text;
  final Color textSecondary;
  final Color muted;
  final Color brand;
  final Color brandSoft;
  final Color codeBg;
  final Color codeText;
  final bool isDark;

  /// Clean Light (default — ultra-crisp for lecture-hall projectors & bright mobile screens).
  static const light = AegisPalette(
    bg: Color(0xFFF6F8FB),
    surface: Color(0xFFFFFFFF),
    surfaceHigh: Color(0xFFEEF2F7),
    border: Color(0xFFE2E8F0),
    borderStrong: Color(0xFFCBD5E1),
    text: Color(0xFF0F172A),
    textSecondary: Color(0xFF475569),
    muted: Color(0xFF64748B),
    brand: Color(0xFF0284C7),
    brandSoft: Color(0xFFE0F2FE),
    codeBg: Color(0xFFF1F5F9),
    codeText: Color(0xFF1E293B),
    isDark: false,
  );

  /// Refined low-glare Dark palette for control-room viewing.
  static const dark = AegisPalette(
    bg: Color(0xFF0B1120),
    surface: Color(0xFF111827),
    surfaceHigh: Color(0xFF182235),
    border: Color(0xFF1F2D45),
    borderStrong: Color(0xFF2F4263),
    text: Color(0xFFF8FAFC),
    textSecondary: Color(0xFFCBD5E1),
    muted: Color(0xFF94A3B8),
    brand: Color(0xFF38BDF8),
    brandSoft: Color(0x2438BDF8),
    codeBg: Color(0xFF070C17),
    codeText: Color(0xFFCBD5E1),
    isDark: true,
  );

  static AegisPalette of(BuildContext context) {
    final ext = Theme.of(context).extension<AegisPalette>();
    if (ext != null) return ext;
    return Theme.of(context).brightness == Brightness.dark ? dark : light;
  }

  /// Readable foreground tint for semantic status text on both Light & Dark surfaces.
  Color semanticText(Color base) {
    if (!isDark) return base;
    if (base == AegisColors.info) return const Color(0xFF38BDF8);
    if (base == AegisColors.ok) return const Color(0xFF34D399);
    if (base == AegisColors.warning) return const Color(0xFFFBBF24);
    if (base == AegisColors.emergency) return const Color(0xFFFB923C);
    if (base == AegisColors.critical) return const Color(0xFFF87171);
    if (base == AegisColors.remoteRelay) return const Color(0xFFA5B4FC);
    return base;
  }

  @override
  AegisPalette copyWith({
    Color? bg,
    Color? surface,
    Color? surfaceHigh,
    Color? border,
    Color? borderStrong,
    Color? text,
    Color? textSecondary,
    Color? muted,
    Color? brand,
    Color? brandSoft,
    Color? codeBg,
    Color? codeText,
    bool? isDark,
  }) {
    return AegisPalette(
      bg: bg ?? this.bg,
      surface: surface ?? this.surface,
      surfaceHigh: surfaceHigh ?? this.surfaceHigh,
      border: border ?? this.border,
      borderStrong: borderStrong ?? this.borderStrong,
      text: text ?? this.text,
      textSecondary: textSecondary ?? this.textSecondary,
      muted: muted ?? this.muted,
      brand: brand ?? this.brand,
      brandSoft: brandSoft ?? this.brandSoft,
      codeBg: codeBg ?? this.codeBg,
      codeText: codeText ?? this.codeText,
      isDark: isDark ?? this.isDark,
    );
  }

  @override
  AegisPalette lerp(ThemeExtension<AegisPalette>? other, double t) {
    if (other is! AegisPalette) return this;
    return AegisPalette(
      bg: Color.lerp(bg, other.bg, t)!,
      surface: Color.lerp(surface, other.surface, t)!,
      surfaceHigh: Color.lerp(surfaceHigh, other.surfaceHigh, t)!,
      border: Color.lerp(border, other.border, t)!,
      borderStrong: Color.lerp(borderStrong, other.borderStrong, t)!,
      text: Color.lerp(text, other.text, t)!,
      textSecondary: Color.lerp(textSecondary, other.textSecondary, t)!,
      muted: Color.lerp(muted, other.muted, t)!,
      brand: Color.lerp(brand, other.brand, t)!,
      brandSoft: Color.lerp(brandSoft, other.brandSoft, t)!,
      codeBg: Color.lerp(codeBg, other.codeBg, t)!,
      codeText: Color.lerp(codeText, other.codeText, t)!,
      isDark: t < 0.5 ? isDark : other.isDark,
    );
  }
}

/// Reusable semantic status pill with strict overflow safety and theme-aware contrast.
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
    final p = AegisPalette.of(context);
    final fg = p.semanticText(color);
    return Container(
      padding: EdgeInsets.symmetric(
        horizontal: compact ? 8 : 10,
        vertical: compact ? 3 : 5,
      ),
      decoration: BoxDecoration(
        color: color.withValues(alpha: p.isDark ? 0.16 : 0.10),
        borderRadius: BorderRadius.circular(compact ? 6 : 999),
        border: Border.all(color: color.withValues(alpha: p.isDark ? 0.48 : 0.32)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (icon != null) ...[
            Icon(icon, size: compact ? 13 : 14, color: fg),
            const SizedBox(width: 5),
          ],
          Flexible(
            child: Text(
              label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                color: fg,
                fontWeight: FontWeight.w700,
                fontSize: compact ? 11 : 12,
                letterSpacing: 0.1,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// Clean 1-click progressive disclosure panel (collapsed by default to keep main surfaces calm).
class AegisDisclosureSection extends StatelessWidget {
  const AegisDisclosureSection({
    super.key,
    required this.title,
    required this.child,
    this.subtitle,
    this.icon,
    this.trailingBadge,
    this.initiallyExpanded = false,
    this.contentPadding = const EdgeInsets.fromLTRB(16, 0, 16, 16),
  });

  final String title;
  final String? subtitle;
  final IconData? icon;
  final Widget? trailingBadge;
  final Widget child;
  final bool initiallyExpanded;
  final EdgeInsetsGeometry contentPadding;

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    return Card(
      clipBehavior: Clip.antiAlias,
      child: Theme(
        data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
        child: ExpansionTile(
          initiallyExpanded: initiallyExpanded,
          tilePadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
          childrenPadding: contentPadding,
          iconColor: p.muted,
          collapsedIconColor: p.muted,
          leading: icon == null ? null : Icon(icon, size: 19, color: p.muted),
          title: Row(
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      title,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 13.5,
                        fontWeight: FontWeight.w700,
                        color: p.text,
                      ),
                    ),
                    if (subtitle != null && subtitle!.isNotEmpty) ...[
                      const SizedBox(height: 2),
                      Text(
                        subtitle!,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(fontSize: 11.5, color: p.muted),
                      ),
                    ],
                  ],
                ),
              ),
              if (trailingBadge != null) ...[
                const SizedBox(width: 8),
                trailingBadge!,
              ],
            ],
          ),
          children: [
            Divider(height: 1, thickness: 1, color: p.border),
            const SizedBox(height: 12),
            child,
          ],
        ),
      ),
    );
  }
}

ThemeData buildAegisLightTheme() => _buildTheme(AegisPalette.light);

ThemeData buildAegisDarkTheme() => _buildTheme(AegisPalette.dark);

/// Builds the AEGIS-EBS Material 3 theme. Defaults to Clean Light for projector & mobile crispness.
ThemeData buildAegisTheme({Brightness brightness = Brightness.light}) =>
    brightness == Brightness.dark ? buildAegisDarkTheme() : buildAegisLightTheme();

ThemeData _buildTheme(AegisPalette p) {
  final scheme = p.isDark
      ? ColorScheme.dark(
          primary: p.brand,
          onPrimary: const Color(0xFF041320),
          secondary: AegisColors.ok,
          onSecondary: Colors.white,
          error: AegisColors.critical,
          onError: Colors.white,
          surface: p.surface,
          onSurface: p.text,
          surfaceContainerHighest: p.surfaceHigh,
          outline: p.borderStrong,
        )
      : ColorScheme.light(
          primary: p.brand,
          onPrimary: Colors.white,
          secondary: AegisColors.ok,
          onSecondary: Colors.white,
          error: AegisColors.critical,
          onError: Colors.white,
          surface: p.surface,
          onSurface: p.text,
          surfaceContainerHighest: p.surfaceHigh,
          outline: p.borderStrong,
        );

  return ThemeData(
    useMaterial3: true,
    brightness: p.isDark ? Brightness.dark : Brightness.light,
    colorScheme: scheme,
    scaffoldBackgroundColor: p.bg,
    extensions: [p],
    appBarTheme: AppBarTheme(
      backgroundColor: p.surface,
      foregroundColor: p.text,
      elevation: 0,
      scrolledUnderElevation: 0,
      surfaceTintColor: Colors.transparent,
    ),
    cardTheme: CardThemeData(
      color: p.surface,
      elevation: 0,
      margin: EdgeInsets.zero,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: BorderSide(color: p.border),
      ),
    ),
    dialogTheme: DialogThemeData(
      backgroundColor: p.surface,
      surfaceTintColor: Colors.transparent,
      titleTextStyle: TextStyle(
        color: p.text,
        fontSize: 17,
        fontWeight: FontWeight.w800,
      ),
      contentTextStyle: TextStyle(
        color: p.textSecondary,
        fontSize: 13.5,
      ),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: BorderSide(color: p.borderStrong),
      ),
      insetPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 20),
    ),
    popupMenuTheme: PopupMenuThemeData(
      color: p.surface,
      surfaceTintColor: Colors.transparent,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(12),
        side: BorderSide(color: p.borderStrong),
      ),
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
        foregroundColor: p.text,
        side: BorderSide(color: p.borderStrong),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
        textStyle: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13),
      ),
    ),
    textButtonTheme: TextButtonThemeData(
      style: TextButton.styleFrom(
        foregroundColor: p.brand,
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
        side: WidgetStatePropertyAll(BorderSide(color: p.borderStrong)),
        backgroundColor: WidgetStateProperty.resolveWith((states) {
          if (states.contains(WidgetState.selected)) {
            return p.brandSoft;
          }
          return p.bg;
        }),
        foregroundColor: WidgetStateProperty.resolveWith((states) {
          if (states.contains(WidgetState.selected)) {
            return p.brand;
          }
          return p.textSecondary;
        }),
        textStyle: const WidgetStatePropertyAll(
          TextStyle(fontWeight: FontWeight.w700, fontSize: 13),
        ),
      ),
    ),
    tabBarTheme: TabBarThemeData(
      labelColor: p.brand,
      unselectedLabelColor: p.muted,
      indicatorColor: p.brand,
      indicatorSize: TabBarIndicatorSize.tab,
      dividerColor: p.border,
      labelStyle: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13),
      unselectedLabelStyle: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13),
    ),
    navigationBarTheme: NavigationBarThemeData(
      backgroundColor: p.surface,
      surfaceTintColor: Colors.transparent,
      indicatorColor: p.brandSoft,
      height: 62,
      labelTextStyle: WidgetStateProperty.resolveWith((states) {
        final selected = states.contains(WidgetState.selected);
        return TextStyle(
          fontSize: 12,
          fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
          color: selected ? p.brand : p.muted,
        );
      }),
      iconTheme: WidgetStateProperty.resolveWith((states) {
        final selected = states.contains(WidgetState.selected);
        return IconThemeData(
          size: 22,
          color: selected ? p.brand : p.muted,
        );
      }),
    ),
    chipTheme: ChipThemeData(
      backgroundColor: p.surfaceHigh,
      selectedColor: p.brandSoft,
      checkmarkColor: p.brand,
      side: BorderSide(color: p.borderStrong),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
      labelStyle: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: p.text),
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
    ),
    inputDecorationTheme: InputDecorationTheme(
      filled: true,
      fillColor: p.isDark ? p.bg : p.surfaceHigh.withValues(alpha: 0.6),
      labelStyle: TextStyle(color: p.muted, fontSize: 13),
      hintStyle: TextStyle(color: p.muted.withValues(alpha: 0.8), fontSize: 13),
      border: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: BorderSide(color: p.border),
      ),
      enabledBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: BorderSide(color: p.borderStrong),
      ),
      focusedBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: BorderSide(color: p.brand, width: 1.5),
      ),
      contentPadding: const EdgeInsets.symmetric(horizontal: 13, vertical: 12),
    ),
    snackBarTheme: SnackBarThemeData(
      backgroundColor: p.isDark ? p.surfaceHigh : const Color(0xFF0F172A),
      contentTextStyle: const TextStyle(color: Colors.white, fontSize: 13, fontWeight: FontWeight.w500),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(10),
        side: BorderSide(color: p.isDark ? p.borderStrong : Colors.transparent),
      ),
      behavior: SnackBarBehavior.floating,
    ),
    dividerTheme: DividerThemeData(color: p.border, thickness: 1, space: 1),
    dividerColor: p.border,
  );
}
