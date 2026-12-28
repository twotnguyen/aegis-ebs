import 'dart:async';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../../core/audio/alarm_sound_service.dart';
import '../../core/models/alert_item.dart';
import '../../core/models/server_profile.dart';
import '../../core/services/app_update_service.dart';
import '../../core/services/desktop_integration.dart';
import '../../core/services/host_server_controller.dart';
import '../../core/services/operator_engine.dart';
import '../../core/services/workstation_engine.dart';
import '../../core/storage/app_settings_store.dart';
import '../theme/aegis_theme.dart';
import '../widgets/alert_overlay_manager.dart';
import '../widgets/facility_report_dialog.dart';
import '../widgets/server_switcher_sheet.dart';
import '../widgets/update_dialog.dart';
import 'command_console_screen.dart';
import 'host_server_screen.dart';
import 'onboarding_screen.dart';
import 'workstation_screen.dart';

enum AppMode { workstation, commandConsole, hostServer }

class AppShell extends StatefulWidget {
  const AppShell({
    super.key,
    required this.settings,
    required this.caPemBytes,
  });

  final AppSettingsStore settings;
  final Uint8List caPemBytes;

  @override
  State<AppShell> createState() => _AppShellState();
}

class _AppShellState extends State<AppShell> {
  late final AlarmSoundService _alarmSound;
  late final WorkstationEngine _workstation;
  late final OperatorEngine _operator;
  late final HostServerController _hostServer;
  final AppUpdateService _updater = AppUpdateService();
  DesktopIntegration? _desktop;

  late List<ServerProfile> _serverProfiles;
  late ServerProfile _activeServer;
  List<DeviceProfile> _savedDevices = const [];
  DeviceProfile? _activeDevice;
  bool _launchAtLogin = false;
  bool _showOnboarding = false;
  AppMode _mode = AppMode.workstation;
  UpdateCheckResult? _availableUpdate;
  bool _updateBannerDismissed = false;

  bool get _canHostServer => Platform.isMacOS;

  @override
  void initState() {
    super.initState();
    _serverProfiles = widget.settings.loadServerProfiles();
    _activeServer = widget.settings.loadActiveServerProfile();
    _launchAtLogin = widget.settings.loadLaunchAtLogin();

    _alarmSound = AlarmSoundService()..enabled = widget.settings.loadSoundEnabled();
    _operator = OperatorEngine(caPemBytes: widget.caPemBytes);
    _hostServer = HostServerController();

    _desktop = DesktopIntegration(
      onOpenApp: () => setState(() => _mode = AppMode.workstation),
      onOpenServerSwitcher: _openServerSwitcher,
      onOpenQuickSos: _openSosDialog,
      onOpenFacilityReport: _openFacilityReportDialog,
      onCheckUpdates: _openUpdateDialog,
      onQuitApp: _quitCleanly,
    );

    _workstation = WorkstationEngine(
      caPemBytes: widget.caPemBytes,
      alarmSound: _alarmSound,
      onEmergencyWindowTrigger: (alert) async {
        await _desktop?.bringToFrontForEmergency(alert);
      },
      onNativeInfoNotification: (title, body) async {
        await _desktop?.showNativeCornerNotification(title, body);
      },
      onTrayStateChanged: (state, hasCritical) async {
        await _desktop?.updateTrayState(state, hasCritical);
      },
    );

    unawaited(_bootstrap());
  }

  Future<void> _bootstrap() async {
    await _desktop?.initialize();
    if (_canHostServer) {
      await _hostServer.initialize(savedRepoPath: widget.settings.loadRepoPath());
    }
    final devices = await widget.settings.loadDeviceProfiles();
    final activeCode = widget.settings.loadActiveDeviceCode();
    DeviceProfile? chosen;
    if (devices.isNotEmpty) {
      chosen = devices.firstWhere(
        (d) => d.deviceCode == activeCode,
        orElse: () => devices.first,
      );
    }
    if (!mounted) return;
    setState(() {
      _savedDevices = devices;
      _activeDevice = chosen;
      _showOnboarding = chosen == null;
    });
    if (chosen != null) {
      await _workstation.configureAndConnect(server: _activeServer, device: chosen);
    }
    unawaited(_silentStartupUpdateCheck());
  }

  String? _resolveUpdateServerHost() {
    if (_workstation.resolvedHost.isNotEmpty) return _workstation.resolvedHost;
    final configured = _activeServer.host.trim();
    if (!_activeServer.autoDiscover && configured.isNotEmpty && configured.toLowerCase() != 'auto') {
      return configured;
    }
    if (_canHostServer && _hostServer.running) {
      return '127.0.0.1';
    }
    return null;
  }

  Future<void> _silentStartupUpdateCheck() async {
    await Future<void>.delayed(const Duration(seconds: 3));
    if (!mounted) return;
    final res = await _updater.checkForUpdates(
      lanServerHost: _resolveUpdateServerHost(),
    );
    if (!mounted || !res.hasUpdate) return;
    setState(() {
      _availableUpdate = res;
      _updateBannerDismissed = false;
    });
  }

  Future<void> _openUpdateDialog() async {
    if (!mounted) return;
    await showDialog<void>(
      context: context,
      builder: (_) => UpdateDialog(
        updateService: _updater,
        lanServerHost: _resolveUpdateServerHost(),
        initialResult: (_availableUpdate != null && _availableUpdate!.hasUpdate)
            ? _availableUpdate
            : null,
        onBeforeAppExit: () async {
          await _workstation.stop();
          await _operator.logout();
          if (_canHostServer && _hostServer.running) {
            await _hostServer.stopServer();
          }
        },
      ),
    );
  }

  Future<void> _quitCleanly() async {
    await _workstation.stop();
    await _operator.logout();
    if (_canHostServer && _hostServer.running) {
      await _hostServer.stopServer();
    }
    await _desktop?.quitNow();
  }

  Future<void> _updateServer(List<ServerProfile> profiles, ServerProfile selected) async {
    await widget.settings.saveServerProfiles(profiles);
    await widget.settings.saveActiveServerId(selected.id);
    setState(() {
      _serverProfiles = profiles;
      _activeServer = selected;
    });
    if (_activeDevice != null) {
      await _workstation.configureAndConnect(server: selected, device: _activeDevice!);
    }
  }

  Future<void> _configureDevice(DeviceProfile device) async {
    final next = List<DeviceProfile>.from(_savedDevices);
    next.removeWhere((d) => d.deviceCode == device.deviceCode);
    next.insert(0, device);
    await widget.settings.saveDeviceProfiles(next);
    await widget.settings.saveActiveDeviceCode(device.deviceCode);
    setState(() {
      _savedDevices = next;
      _activeDevice = device;
      _showOnboarding = false;
      _mode = AppMode.workstation;
    });
    await _workstation.configureAndConnect(server: _activeServer, device: device);
  }

  Future<void> _openServerSwitcher() async {
    if (!mounted) return;
    final res = await showDialog<ServerSwitcherResult>(
      context: context,
      builder: (_) => ServerSwitcherDialog(
        profiles: _serverProfiles,
        activeProfile: _activeServer,
        caPemBytes: widget.caPemBytes,
        deviceCode: _activeDevice?.deviceCode,
        deviceSecret: _activeDevice?.secret,
      ),
    );
    if (res != null) {
      await _updateServer(res.profiles, res.selectedProfile);
    }
  }

  Future<void> _openSosDialog() async {
    if (!mounted || _activeDevice == null) return;
    final sub = await showDialog<FieldReportSubmission>(
      context: context,
      builder: (_) => SosReportDialog(
        senderLocation: '${_activeDevice!.deviceCode} (${_workstation.locationDisplay})',
        senderFloor: _workstation.floorNumber,
        senderZone: _workstation.zoneCode,
        isOnline: _workstation.isOnline,
      ),
    );
    if (sub == null) return;
    final msg = await _workstation.submitFieldReport(
      reportType: sub.reportType,
      category: sub.category,
      note: sub.note,
      affectedFloor: sub.affectedFloor,
      affectedZone: sub.affectedZone,
      affectedAsset: sub.affectedAsset,
    );
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg)));
    }
  }

  Future<void> _openFacilityReportDialog() async {
    if (!mounted || _activeDevice == null) return;
    final sub = await showDialog<FieldReportSubmission>(
      context: context,
      builder: (_) => FacilityReportDialog(
        senderLocation: '${_activeDevice!.deviceCode} (${_workstation.locationDisplay})',
        senderFloor: _workstation.floorNumber,
        senderZone: _workstation.zoneCode,
        floors: _workstation.floors,
        zones: _workstation.zones,
        isOnline: _workstation.isOnline,
      ),
    );
    if (sub == null) return;
    final msg = await _workstation.submitFieldReport(
      reportType: sub.reportType,
      category: sub.category,
      note: sub.note,
      affectedFloor: sub.affectedFloor,
      affectedZone: sub.affectedZone,
      affectedAsset: sub.affectedAsset,
    );
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg)));
    }
  }

  Future<void> _handleAcknowledge(AlertItem alert) async {
    await _workstation.acknowledgeAlert(alert);
    if (!_workstation.hasUnackedEmergency) {
      await _desktop?.releaseAlwaysOnTop();
    }
  }

  Future<void> _toggleLaunchAtLogin(bool enabled) async {
    await widget.settings.saveLaunchAtLogin(enabled);
    await _desktop?.setLaunchAtLogin(enabled);
    setState(() => _launchAtLogin = enabled);
  }

  Future<void> _applyHostIpToClient(String ip) async {
    final next = List<ServerProfile>.from(_serverProfiles);
    final prof = ServerProfile(
      id: 'mac-host-ip',
      name: 'Mac Host ($ip)',
      host: ip,
      port: 9443,
    );
    next.removeWhere((p) => p.id == prof.id);
    next.insert(0, prof);
    await _updateServer(next, prof);
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Đã chuyển Client sang kết nối Mac Host ($ip:9443).')),
      );
    }
  }

  @override
  void dispose() {
    _desktop?.dispose();
    _workstation.dispose();
    _operator.dispose();
    _hostServer.dispose();
    _alarmSound.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final screenW = MediaQuery.sizeOf(context).width;
    final isWide = screenW >= 760;
    final isCompactMobile = screenW < 420;
    final serverLabel = _activeServer.autoDiscover
        ? 'AUTO :${_activeServer.port}'
        : '${_activeServer.host}:${_activeServer.port}';

    return Scaffold(
      appBar: AppBar(
        backgroundColor: AegisColors.surface,
        elevation: 0,
        toolbarHeight: isWide ? 58 : 54,
        titleSpacing: isWide ? 16 : 12,
        bottom: const PreferredSize(
          preferredSize: Size.fromHeight(1),
          child: Divider(height: 1, thickness: 1, color: AegisColors.border),
        ),
        title: Row(
          children: [
            ClipRRect(
              borderRadius: BorderRadius.circular(8),
              child: Image.asset(
                'assets/icons/app_logo_mark.png',
                width: 32,
                height: 32,
                filterQuality: FilterQuality.medium,
                errorBuilder: (_, _, _) => Container(
                  width: 32,
                  height: 32,
                  decoration: BoxDecoration(
                    color: AegisColors.info.withValues(alpha: 0.14),
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(color: AegisColors.info.withValues(alpha: 0.4)),
                  ),
                  child: const Icon(Icons.shield_rounded, color: AegisColors.info, size: 18),
                ),
              ),
            ),
            const SizedBox(width: 9),
            Text(
              'AEGIS-EBS',
              style: TextStyle(
                fontWeight: FontWeight.w900,
                fontSize: isCompactMobile ? 16 : 18,
                letterSpacing: 0.4,
              ),
            ),
            if (isWide) ...[
              const SizedBox(width: 18),
              SegmentedButton<AppMode>(
                showSelectedIcon: false,
                segments: [
                  const ButtonSegment(
                    value: AppMode.workstation,
                    icon: Icon(Icons.desktop_mac_outlined, size: 16),
                    label: Text('Máy trạm'),
                  ),
                  const ButtonSegment(
                    value: AppMode.commandConsole,
                    icon: Icon(Icons.admin_panel_settings_outlined, size: 16),
                    label: Text('Điều hành / Admin'),
                  ),
                  if (_canHostServer)
                    const ButtonSegment(
                      value: AppMode.hostServer,
                      icon: Icon(Icons.dns_outlined, size: 16),
                      label: Text('Máy chủ Mac'),
                    ),
                ],
                selected: {_mode},
                onSelectionChanged: (s) => setState(() => _mode = s.first),
              ),
            ],
          ],
        ),
        actions: [
          IconButton(
            tooltip: _availableUpdate != null && _availableUpdate!.hasUpdate
                ? 'Có bản cập nhật mới v${_availableUpdate!.latestVersion} — bấm để xem'
                : 'Kiểm tra cập nhật ứng dụng (${AppVersion.display})',
            visualDensity: isCompactMobile ? VisualDensity.compact : VisualDensity.standard,
            onPressed: _openUpdateDialog,
            icon: Badge(
              isLabelVisible: _availableUpdate != null && _availableUpdate!.hasUpdate,
              backgroundColor: AegisColors.ok,
              smallSize: 8,
              child: Icon(
                Icons.system_update_alt,
                size: 19,
                color: _availableUpdate != null && _availableUpdate!.hasUpdate
                    ? AegisColors.ok
                    : AegisColors.muted,
              ),
            ),
          ),
          ListenableBuilder(
            listenable: Listenable.merge([_workstation, _operator]),
            builder: (_, _) {
              final online = _workstation.isOnline || _operator.connected;
              final dotColor = online ? AegisColors.ok : AegisColors.warning;
              return Padding(
                padding: EdgeInsets.only(right: isWide ? 14 : 10, left: 2),
                child: Tooltip(
                  message: 'Bấm để đổi IP Server (Ở nhà ↔ Hotspot Trường) & Test kết nối 4 bước',
                  child: InkWell(
                    borderRadius: BorderRadius.circular(10),
                    onTap: _openServerSwitcher,
                    child: Container(
                      constraints: BoxConstraints(maxWidth: isCompactMobile ? 168 : 240),
                      padding: EdgeInsets.symmetric(
                        horizontal: isCompactMobile ? 8 : 10,
                        vertical: 6,
                      ),
                      decoration: BoxDecoration(
                        color: AegisColors.bg,
                        borderRadius: BorderRadius.circular(10),
                        border: Border.all(
                          color: online
                              ? AegisColors.ok.withValues(alpha: 0.45)
                              : AegisColors.borderStrong,
                        ),
                      ),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Container(
                            width: 8,
                            height: 8,
                            decoration: BoxDecoration(
                              color: dotColor,
                              shape: BoxShape.circle,
                            ),
                          ),
                          const SizedBox(width: 7),
                          Flexible(
                            child: Text(
                              serverLabel,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(
                                fontSize: isCompactMobile ? 11.5 : 12,
                                fontWeight: FontWeight.w700,
                                fontFeatures: const [FontFeature.tabularFigures()],
                              ),
                            ),
                          ),
                          const SizedBox(width: 4),
                          const Icon(Icons.unfold_more, size: 14, color: AegisColors.muted),
                        ],
                      ),
                    ),
                  ),
                ),
              );
            },
          ),
        ],
      ),
      bottomNavigationBar: isWide
          ? null
          : Container(
              decoration: const BoxDecoration(
                border: Border(top: BorderSide(color: AegisColors.border)),
              ),
              child: NavigationBar(
                selectedIndex: _mode.index,
                onDestinationSelected: (i) => setState(() => _mode = AppMode.values[i]),
                destinations: [
                  const NavigationDestination(
                    icon: Icon(Icons.phone_android_outlined),
                    selectedIcon: Icon(Icons.phone_android),
                    label: 'Máy trạm',
                  ),
                  const NavigationDestination(
                    icon: Icon(Icons.admin_panel_settings_outlined),
                    selectedIcon: Icon(Icons.admin_panel_settings),
                    label: 'Điều hành',
                  ),
                  if (_canHostServer)
                    const NavigationDestination(
                      icon: Icon(Icons.dns_outlined),
                      selectedIcon: Icon(Icons.dns),
                      label: 'Máy chủ',
                    ),
                ],
              ),
            ),
      body: Stack(
        children: [
          Positioned.fill(
            child: Column(
              children: [
                ListenableBuilder(
                  listenable: _workstation,
                  builder: (_, _) {
                    final upd = _availableUpdate;
                    // Never compete with an active CRITICAL/EMERGENCY evacuation alert.
                    if (upd == null ||
                        !upd.hasUpdate ||
                        _updateBannerDismissed ||
                        _workstation.hasUnackedEmergency) {
                      return const SizedBox.shrink();
                    }
                    return Material(
                      color: AegisColors.ok.withValues(alpha: 0.14),
                      child: Container(
                        width: double.infinity,
                        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                        decoration: const BoxDecoration(
                          border: Border(bottom: BorderSide(color: AegisColors.ok)),
                        ),
                        child: Row(
                          children: [
                            const Icon(Icons.system_update_alt, color: AegisColors.ok, size: 18),
                            const SizedBox(width: 8),
                            Expanded(
                              child: Text(
                                'Có bản cập nhật mới v${upd.latestVersion} (${upd.source == UpdateSource.lanServer ? 'LAN :9447' : 'GitHub Releases'}) — hiện tại ${AppVersion.display}',
                                style: const TextStyle(
                                  fontSize: 12.5,
                                  fontWeight: FontWeight.w700,
                                  color: AegisColors.ok,
                                ),
                              ),
                            ),
                            TextButton(
                              onPressed: _openUpdateDialog,
                              child: const Text('Cập nhật ngay'),
                            ),
                            IconButton(
                              tooltip: 'Ẩn thông báo này',
                              visualDensity: VisualDensity.compact,
                              icon: const Icon(Icons.close, size: 16, color: AegisColors.muted),
                              onPressed: () => setState(() => _updateBannerDismissed = true),
                            ),
                          ],
                        ),
                      ),
                    );
                  },
                ),
                Expanded(child: _buildActiveBody()),
              ],
            ),
          ),
          // 4-tier Alert Overlay floats over EVERY screen so CRITICAL always breaks through!
          AlertOverlayLayer(
            engine: _workstation,
            alarmSound: _alarmSound,
            onAcknowledge: _handleAcknowledge,
          ),
        ],
      ),
    );
  }

  Widget _buildActiveBody() {
    switch (_mode) {
      case AppMode.workstation:
        if (_showOnboarding || _activeDevice == null) {
          return OnboardingScreen(
            serverProfiles: _serverProfiles,
            activeServer: _activeServer,
            caPemBytes: widget.caPemBytes,
            onServerUpdated: _updateServer,
            onDeviceConfigured: _configureDevice,
            onJumpToCommandConsole: () => setState(() => _mode = AppMode.commandConsole),
            onJumpToHostServer: _canHostServer ? () => setState(() => _mode = AppMode.hostServer) : null,
          );
        }
        return WorkstationScreen(
          engine: _workstation,
          alarmSound: _alarmSound,
          savedDevices: _savedDevices,
          launchAtLogin: _launchAtLogin,
          onToggleLaunchAtLogin: _toggleLaunchAtLogin,
          onOpenServerSwitcher: _openServerSwitcher,
          onOpenQuickSos: _openSosDialog,
          onOpenFacilityReport: _openFacilityReportDialog,
          onSwitchDevice: _configureDevice,
          onAddNewDevice: () => setState(() => _showOnboarding = true),
          onAcknowledge: _handleAcknowledge,
        );
      case AppMode.commandConsole:
        return CommandConsoleScreen(
          engine: _operator,
          activeServer: _activeServer,
          lastUsername: widget.settings.loadLastOperatorUser(),
          onSaveUsername: widget.settings.saveLastOperatorUser,
          onOpenServerSwitcher: _openServerSwitcher,
          auditHeadHashProvider: () {
            if (_canHostServer && _hostServer.auditHeadHash.isNotEmpty) {
              return _hostServer.auditHeadHash;
            }
            return _operator.latestAuditHeadHash;
          },
        );
      case AppMode.hostServer:
        return HostServerScreen(
          controller: _hostServer,
          onSaveRepoPath: widget.settings.saveRepoPath,
          onApplyLocalIpToClient: _applyHostIpToClient,
        );
    }
  }
}
