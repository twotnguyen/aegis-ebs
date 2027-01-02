import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../models/offsite_models.dart';
import '../models/server_profile.dart';

/// Selected product role on this device (clean separation between End-User Workstation,
/// Admin NOC Operator, and Desktop Host Server). Can be switched anytime from AppBar.
enum AppPersona { unselected, workstation, admin, hostServer }

/// Persists server network profiles (Home / School Hotspot / Custom), active endpoint,
/// saved device credentials (stored in an owner-only 0600 file on Desktop to avoid unsigned
/// macOS Keychain -34018 errors), and desktop preferences.
class AppSettingsStore {
  AppSettingsStore._(this._prefs, this._credFile, this._relayFile);

  final SharedPreferences _prefs;
  final File? _credFile;
  final File? _relayFile;

  static const _kServerProfiles = 'aegis_server_profiles_v1';
  static const _kActiveServerId = 'aegis_active_server_id_v1';
  static const _kActiveDeviceCode = 'aegis_active_device_code_v1';
  static const _kDeviceProfilesFallback = 'aegis_device_profiles_v1';
  static const _kRemoteRelayFallback = 'aegis_remote_relay_v1';
  static const _kLaunchAtLogin = 'aegis_launch_at_login_v1';
  static const _kSoundEnabled = 'aegis_sound_enabled_v1';
  static const _kRepoPath = 'aegis_repo_path_v1';
  static const _kOperatorUser = 'aegis_last_operator_user_v1';
  static const _kThemeMode = 'aegis_theme_mode_v1';
  static const _kAppPersona = 'aegis_app_persona_v1';

  static Future<AppSettingsStore> open() async {
    final prefs = await SharedPreferences.getInstance();
    File? credFile;
    File? relayFile;
    try {
      final dir = await getApplicationSupportDirectory();
      final secretsDir = Directory(p.join(dir.path, 'secrets'));
      if (!await secretsDir.exists()) {
        await secretsDir.create(recursive: true);
      }
      if (Platform.isMacOS || Platform.isLinux) {
        await Process.run('chmod', ['700', secretsDir.path]);
      }
      credFile = File(p.join(secretsDir.path, 'device_profiles.json'));
      relayFile = File(p.join(secretsDir.path, 'remote_relay.json'));
      // One-time migration from legacy top-level device_profiles.json into 0700 secrets/
      final legacy = File(p.join(dir.path, 'device_profiles.json'));
      if (!await credFile.exists() && await legacy.exists()) {
        final raw = await legacy.readAsString();
        await _writeFileAtomicOwnerOnly(credFile, raw);
        try {
          await legacy.delete();
        } catch (_) {}
      }
    } catch (_) {}
    return AppSettingsStore._(prefs, credFile, relayFile);
  }

  /// Pure SharedPreferences-backed store for fast deterministic widget/unit tests (no filesystem I/O).
  @visibleForTesting
  factory AppSettingsStore.fromPreferences(SharedPreferences prefs) =>
      AppSettingsStore._(prefs, null, null);

  /// File-backed store for security tests verifying atomic 0600 credential & remote relay storage.
  @visibleForTesting
  factory AppSettingsStore.forTestingFile(
    SharedPreferences prefs,
    File credFile, {
    File? relayFile,
  }) =>
      AppSettingsStore._(
        prefs,
        credFile,
        relayFile ?? File(p.join(credFile.parent.path, 'remote_relay.json')),
      );

  static Future<void> _writeFileAtomicOwnerOnly(File target, String content) async {
    final parent = target.parent;
    if (!await parent.exists()) {
      await parent.create(recursive: true);
    }
    if (Platform.isMacOS || Platform.isLinux) {
      await Process.run('chmod', ['700', parent.path]);
    }
    final tmp = File('${target.path}.tmp.$pid');
    // Create empty temp file and restrict permissions BEFORE writing secret bytes (prevents 0644 TOCTOU).
    await tmp.create(recursive: false);
    if (Platform.isMacOS || Platform.isLinux) {
      await Process.run('chmod', ['600', tmp.path]);
    }
    await tmp.writeAsString(content, flush: true);
    if (Platform.isMacOS || Platform.isLinux) {
      await Process.run('chmod', ['600', tmp.path]);
    }
    await tmp.rename(target.path);
  }

  // ---- Server Network Profiles --------------------------------------------

  List<ServerProfile> loadServerProfiles() {
    final raw = _prefs.getString(_kServerProfiles);
    if (raw == null || raw.isEmpty) {
      return ServerProfile.defaultPresets();
    }
    try {
      final decoded = jsonDecode(raw);
      if (decoded is List) {
        final list = decoded
            .whereType<Map<String, dynamic>>()
            .map(ServerProfile.fromJson)
            .toList();
        if (list.isNotEmpty) return list;
      }
    } catch (_) {}
    return ServerProfile.defaultPresets();
  }

  Future<void> saveServerProfiles(List<ServerProfile> profiles) async {
    await _prefs.setString(
      _kServerProfiles,
      jsonEncode(profiles.map((e) => e.toJson()).toList()),
    );
  }

  static String defaultActiveServerId({required bool isMobile}) =>
      isMobile ? 'auto-lan' : 'localhost';

  String loadActiveServerId() {
    return _prefs.getString(_kActiveServerId) ??
        defaultActiveServerId(isMobile: Platform.isAndroid || Platform.isIOS);
  }

  Future<void> saveActiveServerId(String id) async {
    await _prefs.setString(_kActiveServerId, id);
  }

  ServerProfile loadActiveServerProfile() {
    final list = loadServerProfiles();
    final id = loadActiveServerId();
    return list.firstWhere((e) => e.id == id, orElse: () => list.first);
  }

  // ---- Device Profiles (Multi-Profile + Demo Switching) -------------------

  Future<List<DeviceProfile>> loadDeviceProfiles() async {
    String? raw;
    if (_credFile != null && await _credFile.exists()) {
      try {
        raw = await _credFile.readAsString();
      } catch (_) {}
    }
    raw ??= _prefs.getString(_kDeviceProfilesFallback);
    if (raw == null || raw.isEmpty) return [];
    try {
      final decoded = jsonDecode(raw);
      if (decoded is List) {
        return decoded
            .whereType<Map<String, dynamic>>()
            .map(DeviceProfile.fromJson)
            .where((d) => d.deviceCode.isNotEmpty)
            .toList();
      }
    } catch (_) {}
    return [];
  }

  Future<void> saveDeviceProfiles(List<DeviceProfile> devices) async {
    final encoded = jsonEncode(devices.map((e) => e.toJson()).toList());
    if (_credFile != null) {
      await _writeFileAtomicOwnerOnly(_credFile, encoded);
      // Scrub any legacy SharedPreferences copy so secrets never linger in plaintext XML/plist.
      if (_prefs.containsKey(_kDeviceProfilesFallback)) {
        await _prefs.remove(_kDeviceProfilesFallback);
      }
      return;
    }
    // Only used in fromPreferences() unit tests where _credFile is intentionally null.
    await _prefs.setString(_kDeviceProfilesFallback, encoded);
  }

  String? loadActiveDeviceCode() => _prefs.getString(_kActiveDeviceCode);

  Future<void> saveActiveDeviceCode(String? code) async {
    if (code == null || code.isEmpty) {
      await _prefs.remove(_kActiveDeviceCode);
    } else {
      await _prefs.setString(_kActiveDeviceCode, code);
    }
  }

  // ---- Off-LAN Encrypted Remote Relay Bootstrap (0600 secrets/) -----------

  Future<RemoteRelayBootstrap?> loadRemoteRelayBootstrap() async {
    String? raw;
    if (_relayFile != null && await _relayFile.exists()) {
      try {
        raw = await _relayFile.readAsString();
      } catch (_) {}
    }
    raw ??= _prefs.getString(_kRemoteRelayFallback);
    if (raw == null || raw.isEmpty) return null;
    try {
      final decoded = jsonDecode(raw);
      if (decoded is Map<String, dynamic>) {
        return RemoteRelayBootstrap.fromJson(decoded);
      }
    } catch (_) {}
    return null;
  }

  Future<void> saveRemoteRelayBootstrap(RemoteRelayBootstrap? bootstrap) async {
    if (bootstrap == null) {
      if (_relayFile != null) {
        try {
          if (await _relayFile.exists()) await _relayFile.delete();
        } catch (_) {}
      }
      if (_prefs.containsKey(_kRemoteRelayFallback)) {
        await _prefs.remove(_kRemoteRelayFallback);
      }
      return;
    }

    final payload = bootstrap.enabled
        ? bootstrap.copyWith(savedAt: bootstrap.savedAt ?? DateTime.now().toUtc().toIso8601String())
        : RemoteRelayBootstrap(
            enabled: false,
            relayBaseUrl: bootstrap.normalizedBaseUrl,
            topic: '',
            keyB64: '',
            buildingId: bootstrap.buildingId,
            audience: bootstrap.audience,
            savedAt: DateTime.now().toUtc().toIso8601String(),
          );
    final encoded = jsonEncode(payload.toJson());
    if (_relayFile != null) {
      await _writeFileAtomicOwnerOnly(_relayFile, encoded);
      if (_prefs.containsKey(_kRemoteRelayFallback)) {
        await _prefs.remove(_kRemoteRelayFallback);
      }
      return;
    }
    await _prefs.setString(_kRemoteRelayFallback, encoded);
  }

  // ---- Desktop & Misc Preferences -----------------------------------------

  bool loadLaunchAtLogin() => _prefs.getBool(_kLaunchAtLogin) ?? false;
  Future<void> saveLaunchAtLogin(bool value) => _prefs.setBool(_kLaunchAtLogin, value);

  bool loadSoundEnabled() => _prefs.getBool(_kSoundEnabled) ?? true;
  Future<void> saveSoundEnabled(bool value) => _prefs.setBool(_kSoundEnabled, value);

  String? loadRepoPath() => _prefs.getString(_kRepoPath);
  Future<void> saveRepoPath(String value) => _prefs.setString(_kRepoPath, value);

  String loadLastOperatorUser() => _prefs.getString(_kOperatorUser) ?? 'admin';
  Future<void> saveLastOperatorUser(String user) => _prefs.setString(_kOperatorUser, user);

  /// Clean Light is the default for projector & mobile legibility; users can toggle Dark in 1 click.
  ThemeMode loadThemeMode() {
    switch (_prefs.getString(_kThemeMode)) {
      case 'dark':
        return ThemeMode.dark;
      case 'system':
        return ThemeMode.system;
      case 'light':
      default:
        return ThemeMode.light;
    }
  }

  Future<void> saveThemeMode(ThemeMode mode) {
    final wire = switch (mode) {
      ThemeMode.dark => 'dark',
      ThemeMode.system => 'system',
      ThemeMode.light => 'light',
    };
    return _prefs.setString(_kThemeMode, wire);
  }

  AppPersona loadAppPersona() {
    switch (_prefs.getString(_kAppPersona)) {
      case 'workstation':
        return AppPersona.workstation;
      case 'admin':
        return AppPersona.admin;
      case 'hostServer':
        return AppPersona.hostServer;
      default:
        return AppPersona.unselected;
    }
  }

  Future<void> saveAppPersona(AppPersona persona) {
    final wire = switch (persona) {
      AppPersona.workstation => 'workstation',
      AppPersona.admin => 'admin',
      AppPersona.hostServer => 'hostServer',
      AppPersona.unselected => 'unselected',
    };
    return _prefs.setString(_kAppPersona, wire);
  }
}
