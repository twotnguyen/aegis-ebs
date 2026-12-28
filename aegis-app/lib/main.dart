import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:path/path.dart' as p;

import 'core/storage/app_settings_store.dart';
import 'core/storage/local_inbox_db.dart';
import 'ui/screens/app_shell.dart';
import 'ui/theme/aegis_theme.dart';

Future<Uint8List> _loadPinnedCaPemBytes() async {
  // Desktop convenience (especially Windows Release ZIP): if a sidecar `aegis-ca.crt`
  // sits right next to the executable, pin to it so teammates can drop in their Mac's Root CA
  // without rebuilding. Otherwise load the bundled `assets/certs/aegis-ca.crt`.
  if (Platform.isWindows || Platform.isLinux) {
    try {
      final sidecar = File(p.join(p.dirname(Platform.resolvedExecutable), 'aegis-ca.crt'));
      if (await sidecar.exists()) {
        final bytes = await sidecar.readAsBytes();
        if (utf8.decode(bytes, allowMalformed: true).contains('BEGIN CERTIFICATE')) {
          return bytes;
        }
      }
    } catch (_) {}
  }
  final caData = await rootBundle.load('assets/certs/aegis-ca.crt');
  return caData.buffer.asUint8List(caData.offsetInBytes, caData.lengthInBytes);
}

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  LocalInboxDb.ensureFactory();

  final settings = await AppSettingsStore.open();
  final caPemBytes = await _loadPinnedCaPemBytes();

  runApp(AegisEbsApp(settings: settings, caPemBytes: caPemBytes));
}

class AegisEbsApp extends StatelessWidget {
  const AegisEbsApp({
    super.key,
    required this.settings,
    required this.caPemBytes,
  });

  final AppSettingsStore settings;
  final Uint8List caPemBytes;

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'AEGIS-EBS',
      debugShowCheckedModeBanner: false,
      theme: buildAegisTheme(),
      home: AppShell(settings: settings, caPemBytes: caPemBytes),
    );
  }
}
