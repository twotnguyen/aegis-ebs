import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'core/storage/app_settings_store.dart';
import 'core/storage/local_inbox_db.dart';
import 'ui/screens/app_shell.dart';
import 'ui/theme/aegis_theme.dart';

/// Loads the pinned Root CA PEM bytes.
/// Always pins to the bundled `assets/certs/aegis-ca.crt` unless an operator explicitly
/// opts into a custom CA file via `AEGIS_EXTERNAL_CA_PATH` (mitigates APP-09 sidecar hijack).
@visibleForTesting
Future<Uint8List> loadPinnedCaPemBytes({
  String? externalCaPath,
  required Future<Uint8List> Function() loadBundled,
}) async {
  final customPath = externalCaPath?.trim() ?? '';
  if (customPath.isNotEmpty) {
    try {
      final customFile = File(customPath);
      if (await customFile.exists()) {
        final bytes = await customFile.readAsBytes();
        if (utf8.decode(bytes, allowMalformed: true).contains('BEGIN CERTIFICATE')) {
          return bytes;
        }
      }
    } catch (_) {}
  }
  return loadBundled();
}

Future<Uint8List> _loadDefaultPinnedCaPemBytes() => loadPinnedCaPemBytes(
      externalCaPath: Platform.environment['AEGIS_EXTERNAL_CA_PATH'],
      loadBundled: () async {
        final caData = await rootBundle.load('assets/certs/aegis-ca.crt');
        return caData.buffer.asUint8List(caData.offsetInBytes, caData.lengthInBytes);
      },
    );

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  LocalInboxDb.ensureFactory();

  final settings = await AppSettingsStore.open();
  final caPemBytes = await _loadDefaultPinnedCaPemBytes();

  runApp(AegisEbsApp(settings: settings, caPemBytes: caPemBytes));
}

class AegisEbsApp extends StatefulWidget {
  const AegisEbsApp({
    super.key,
    required this.settings,
    required this.caPemBytes,
    this.enablePlatformBootstrap = true,
  });

  final AppSettingsStore settings;
  final Uint8List caPemBytes;
  final bool enablePlatformBootstrap;

  @override
  State<AegisEbsApp> createState() => _AegisEbsAppState();
}

class _AegisEbsAppState extends State<AegisEbsApp> {
  late ThemeMode _themeMode;

  @override
  void initState() {
    super.initState();
    _themeMode = widget.settings.loadThemeMode();
  }

  Future<void> _toggleThemeMode() async {
    final next = _themeMode == ThemeMode.dark ? ThemeMode.light : ThemeMode.dark;
    setState(() => _themeMode = next);
    await widget.settings.saveThemeMode(next);
  }

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'AEGIS-EBS',
      debugShowCheckedModeBanner: false,
      theme: buildAegisLightTheme(),
      darkTheme: buildAegisDarkTheme(),
      themeMode: _themeMode,
      home: AppShell(
        settings: widget.settings,
        caPemBytes: widget.caPemBytes,
        themeMode: _themeMode,
        onToggleThemeMode: _toggleThemeMode,
        enablePlatformBootstrap: widget.enablePlatformBootstrap,
      ),
    );
  }
}
