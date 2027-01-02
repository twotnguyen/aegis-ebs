import 'dart:async';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../../core/audio/alarm_sound_service.dart';
import '../../core/models/alert_item.dart';
import '../../core/models/server_profile.dart';
import '../../core/protocol/net_validators.dart';
import '../../core/services/app_update_service.dart';
import '../../core/services/desktop_integration.dart';
import '../../core/services/esp32_control_service.dart';
import '../../core/services/host_server_controller.dart';
import '../../core/services/mobile_background_service.dart';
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
import 'role_welcome_screen.dart';
import 'workstation_screen.dart';

enum AppMode { workstation, commandConsole, hostServer }

class AppShell extends StatefulWidget {
  const AppShell({
    super.key,
    required this.settings,
    required this.caPemBytes,
    this.themeMode = ThemeMode.light,
    this.onToggleThemeMode,
    this.enablePlatformBootstrap = true,
  });

  final AppSettingsStore settings;
  final Uint8List caPemBytes;
  final ThemeMode themeMode;
  final VoidCallback? onToggleThemeMode;
  final bool enablePlatformBootstrap;

  @override
  State<AppShell> createState() => _AppShellState();
}

class _AppShellState extends State<AppShell> {
  late final AlarmSoundService _alarmSound;
  late final WorkstationEngine _workstation;
  late final OperatorEngine _operator;
  late final HostServerController _hostServer;
  late final Esp32ControlService _esp32;
  final MobileBackgroundService _mobileBg = MobileBackgroundService();
  late final AppUpdateService _updater = AppUpdateService(caPemBytes: widget.caPemBytes);
  DesktopIntegration? _desktop;

  late List<ServerProfile> _serverProfiles;
  late ServerProfile _activeServer;
  List<DeviceProfile> _savedDevices = const [];
  DeviceProfile? _activeDevice;
  bool _launchAtLogin = false;
  bool _showOnboarding = false;
  AppPersona _persona = AppPersona.unselected;
  bool _showWelcome = false;
  AppMode _mode = AppMode.workstation;
  UpdateCheckResult? _availableUpdate;
  bool _updateBannerDismissed = false;

  bool get _canHostServer => Platform.isMacOS || Platform.isWindows || Platform.isLinux;

  @override
  void initState() {
    super.initState();
    _serverProfiles = widget.settings.loadServerProfiles();
    _activeServer = widget.settings.loadActiveServerProfile();
    _launchAtLogin = widget.settings.loadLaunchAtLogin();
    _persona = widget.settings.loadAppPersona();
    if (_persona == AppPersona.admin) {
      _mode = AppMode.commandConsole;
    } else if (_persona == AppPersona.hostServer && _canHostServer) {
      _mode = AppMode.hostServer;
    }

    _alarmSound = AlarmSoundService()..enabled = widget.settings.loadSoundEnabled();
    _operator = OperatorEngine(
      caPemBytes: widget.caPemBytes,
      settingsStore: widget.settings,
      onRemoteEmergencyAlert: (event) async {
        final alert = event.toAlertItem();
        unawaited(_alarmSound.playForAlert(alert));
        await _desktop?.bringToFrontForEmergency(alert);
        await _desktop?.showNativeCornerNotification(
          'AEGIS-EBS [${event.priority.wire} · Ngoài LAN]',
          '${event.title}${event.body.isNotEmpty ? ' — ${event.body}' : ''}',
        );
        await _mobileBg.triggerUrgentAlert(alert);
      },
      onRemoteInfoNotification: (title, body) async {
        await _desktop?.showNativeCornerNotification(title, body);
      },
    );
    _hostServer = HostServerController(caPemBytes: widget.caPemBytes);
    _esp32 = Esp32ControlService(
      repoPathProvider: () => _hostServer.repoPath,
      operatorEngine: _operator,
      caPemBytes: widget.caPemBytes,
      preferHttpsBridgeProvider: () => _hostServer.wsTls || _hostServer.liveBridgeHttps,
      onGlobalLog: _hostServer.appendExternalLog,
    );

    _desktop = DesktopIntegration(
      onOpenApp: () => setState(() => _mode = AppMode.workstation),
      onOpenControlCenter: _canHostServer ? () => setState(() => _mode = AppMode.hostServer) : null,
      onOpenServerSwitcher: _openServerSwitcher,
      onOpenQuickSos: _openSosDialog,
      onOpenFacilityReport: _openFacilityReportDialog,
      onCheckUpdates: _openUpdateDialog,
      onQuitApp: _quitCleanly,
    );

    _workstation = WorkstationEngine(
      caPemBytes: widget.caPemBytes,
      alarmSound: _alarmSound,
      settingsStore: widget.settings,
      onEmergencyWindowTrigger: (alert) async {
        // Dismiss any open modal dialogs/sheets so life-safety CRITICAL/EMERGENCY overlays
        // always render visibly above every dialog route.
        if (mounted) {
          Navigator.of(context, rootNavigator: true).popUntil((route) => route.isFirst);
        }
        await _desktop?.bringToFrontForEmergency(alert);
        await _mobileBg.triggerUrgentAlert(alert);
      },
      onNativeInfoNotification: (title, body) async {
        await _desktop?.showNativeCornerNotification(title, body);
      },
      onTrayStateChanged: (state, hasCritical) async {
        await _desktop?.updateTrayState(state, hasCritical);
        if (_mobileBg.isSupported) {
          if (state == WorkstationLinkState.online ||
              state == WorkstationLinkState.remoteRelay ||
              state == WorkstationLinkState.reconnecting) {
            final dev = _activeDevice?.deviceCode ?? 'Thiết bị';
            final body = state == WorkstationLinkState.online
                ? 'Trực tuyến · $dev (${_workstation.locationDisplay})'
                : (state == WorkstationLinkState.remoteRelay
                    ? 'NGOÀI LAN · REMOTE RELAY (E2EE) · $dev'
                    : 'Đang tự kết nối lại máy chủ cảnh báo...');
            await _mobileBg.startOrUpdateService(
              title: hasCritical ? 'AEGIS-EBS · CÓ CẢNH BÁO KHẨN!' : 'AEGIS-EBS đang trực cảnh báo',
              body: body,
            );
          } else if (state == WorkstationLinkState.stopped ||
              state == WorkstationLinkState.unconfigured) {
            await _mobileBg.stopService();
          }
          if (!hasCritical) {
            await _mobileBg.cancelUrgentAlert();
          }
        }
      },
    );

    if (widget.enablePlatformBootstrap) {
      unawaited(_bootstrap());
    } else {
      _showOnboarding = true;
    }
  }

  Future<void> _bootstrap() async {
    await _desktop?.initialize();
    if (_canHostServer) {
      await _hostServer.initialize(savedRepoPath: widget.settings.loadRepoPath());
      unawaited(_esp32.initialize());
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
      _showWelcome = _persona == AppPersona.unselected && chosen == null;
    });
    if (chosen != null &&
        (_persona == AppPersona.workstation || _persona == AppPersona.unselected)) {
      await _mobileBg.requestNotificationPermission();
      await _workstation.configureAndConnect(server: _activeServer, device: chosen);
    }
    if (_persona == AppPersona.admin) {
      await _mobileBg.requestNotificationPermission();
      unawaited(_operator.startBackgroundRemoteRelayIfAvailable());
    }
    unawaited(_silentStartupUpdateCheck());
  }

  String? _resolveUpdateServerHost() {
    // Only trust a host that completed pinned-CA TLS + SERVER_HELLO (never unverified UDP replies).
    if (_workstation.verifiedTlsHost.isNotEmpty) return _workstation.verifiedTlsHost;
    final configured = _activeServer.host.trim();
    if (!_activeServer.autoDiscover &&
        configured.isNotEmpty &&
        configured.toLowerCase() != 'auto' &&
        isValidNetworkHost(configured)) {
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
    await _mobileBg.stopService();
    await _workstation.stop();
    await _operator.logout();
    if (_canHostServer && _hostServer.running) {
      await _hostServer.stopServer();
    }
    await _desktop?.quitNow();
  }

  Future<void> _selectPersona(AppPersona persona) async {
    await widget.settings.saveAppPersona(persona);
    setState(() {
      _persona = persona;
      _showWelcome = false;
      switch (persona) {
        case AppPersona.workstation:
          _mode = AppMode.workstation;
          break;
        case AppPersona.admin:
          _mode = AppMode.commandConsole;
          break;
        case AppPersona.hostServer:
          _mode = _canHostServer ? AppMode.hostServer : AppMode.workstation;
          break;
        case AppPersona.unselected:
          break;
      }
    });
  }

  Future<void> _openRoleSwitcherSheet() async {
    if (!mounted) return;
    final p = AegisPalette.of(context);
    await showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder: (ctx) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 18),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'Đổi vai trò ứng dụng trên thiết bị này',
                style: TextStyle(fontSize: 16, fontWeight: FontWeight.w800, color: p.text),
              ),
              const SizedBox(height: 4),
              Text(
                'Chế độ Nhân viên sẽ ẩn bảng điều hành Admin để giao diện gọn nhẹ và tập trung nhận báo động.',
                style: TextStyle(fontSize: 12.5, color: p.muted),
              ),
              const SizedBox(height: 12),
              ListTile(
                leading: const Icon(Icons.notifications_active_outlined, color: AegisColors.ok),
                title: const Text('Nhân viên / Thiết bị nhận cảnh báo', style: TextStyle(fontWeight: FontWeight.w700)),
                subtitle: const Text('Nhận còi báo động khẩn cấp, xác nhận ACK và gửi SOS'),
                trailing: _persona == AppPersona.workstation ? const Icon(Icons.check_circle, color: AegisColors.ok) : null,
                onTap: () {
                  Navigator.pop(ctx);
                  unawaited(_selectPersona(AppPersona.workstation));
                },
              ),
              ListTile(
                leading: Icon(Icons.monitor_heart_outlined, color: p.brand),
                title: const Text('Admin Giám sát & Điều hành (NOC)', style: TextStyle(fontWeight: FontWeight.w700)),
                subtitle: const Text('Bản đồ tòa nhà 2D, Telemetry ESP32, đếm ngược 10s, RBAC'),
                trailing: _persona == AppPersona.admin ? Icon(Icons.check_circle, color: p.brand) : null,
                onTap: () {
                  Navigator.pop(ctx);
                  unawaited(_selectPersona(AppPersona.admin));
                },
              ),
              if (_canHostServer)
                ListTile(
                  leading: const Icon(Icons.dns_outlined, color: AegisColors.warning),
                  title: const Text('Máy chủ & Điều khiển dự án (Desktop)', style: TextStyle(fontWeight: FontWeight.w700)),
                  subtitle: const Text('Khởi động server, nạp/test mạch ESP32, reset dữ liệu'),
                  trailing: _persona == AppPersona.hostServer ? const Icon(Icons.check_circle, color: AegisColors.warning) : null,
                  onTap: () {
                    Navigator.pop(ctx);
                    unawaited(_selectPersona(AppPersona.hostServer));
                  },
                ),
            ],
          ),
        ),
      ),
    );
  }

  Future<void> _openWeb3dTwin() async {
    final host = _operator.host.trim().isNotEmpty
        ? _operator.host.trim()
        : (_activeServer.host.trim().isNotEmpty && _activeServer.host.toLowerCase() != 'auto'
            ? _activeServer.host.trim()
            : '127.0.0.1');
    if (!isValidNetworkHost(host)) return;
    final formattedHost = host.contains(':') && !host.startsWith('[') ? '[$host]' : host;
    final scheme = (_hostServer.wsTls || _hostServer.liveBridgeHttps) ? 'https' : 'http';
    await AppUpdateService.openExternalUrl('$scheme://$formattedHost:9445/');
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
      _showWelcome = false;
      _mode = AppMode.workstation;
    });
    await _mobileBg.requestNotificationPermission();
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
      await _mobileBg.cancelUrgentAlert();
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
    _esp32.dispose();
    _hostServer.dispose();
    _alarmSound.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final p = AegisPalette.of(context);
    final screenW = MediaQuery.sizeOf(context).width;
    final isWide = screenW >= 760;
    final isCompactMobile = screenW < 420;
    final isDark = p.isDark || widget.themeMode == ThemeMode.dark;
    final serverLabel = _activeServer.autoDiscover
        ? (isCompactMobile ? 'AUTO' : 'AUTO :${_activeServer.port}')
        : (isCompactMobile && _activeServer.port == 9443
            ? _activeServer.host
            : '${_activeServer.host}:${_activeServer.port}');

    return Scaffold(
      appBar: AppBar(
        backgroundColor: p.surface,
        elevation: 0,
        toolbarHeight: isWide ? 58 : 54,
        titleSpacing: isWide ? 16 : 10,
        bottom: PreferredSize(
          preferredSize: const Size.fromHeight(1),
          child: Divider(height: 1, thickness: 1, color: p.border),
        ),
        title: Row(
          children: [
            ClipRRect(
              borderRadius: BorderRadius.circular(8),
              child: Image.asset(
                'assets/icons/app_logo_mark.png',
                width: isCompactMobile ? 28 : 30,
                height: isCompactMobile ? 28 : 30,
                filterQuality: FilterQuality.medium,
                errorBuilder: (_, _, _) => Container(
                  width: isCompactMobile ? 28 : 30,
                  height: isCompactMobile ? 28 : 30,
                  decoration: BoxDecoration(
                    color: p.brandSoft,
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(color: p.brand.withValues(alpha: 0.35)),
                  ),
                  child: Icon(Icons.shield_rounded, color: p.brand, size: 17),
                ),
              ),
            ),
            SizedBox(width: isCompactMobile ? 7 : 9),
            Flexible(
              child: Text(
                'AEGIS-EBS',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(
                  fontWeight: FontWeight.w800,
                  fontSize: isCompactMobile ? 14.5 : 17,
                  letterSpacing: 0.15,
                  color: p.text,
                ),
              ),
            ),
            if (isWide && !_showWelcome && _persona != AppPersona.workstation) ...[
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
                    label: Text('Điều hành'),
                  ),
                  if (_canHostServer)
                    const ButtonSegment(
                      value: AppMode.hostServer,
                      icon: Icon(Icons.dns_outlined, size: 16),
                      label: Text('Máy chủ'),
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
            key: const ValueKey('role_switcher_btn'),
            tooltip: 'Đổi vai trò ứng dụng (Nhân viên / Admin / Máy chủ)',
            visualDensity: isCompactMobile ? VisualDensity.compact : VisualDensity.standard,
            constraints: isCompactMobile ? const BoxConstraints(minWidth: 34, minHeight: 34) : null,
            padding: isCompactMobile ? EdgeInsets.zero : null,
            onPressed: _openRoleSwitcherSheet,
            icon: Icon(Icons.switch_account_outlined, size: 19, color: p.muted),
          ),
          IconButton(
            key: const ValueKey('theme_toggle_btn'),
            tooltip: isDark ? 'Chuyển sang giao diện Sáng' : 'Chuyển sang giao diện Tối',
            visualDensity: isCompactMobile ? VisualDensity.compact : VisualDensity.standard,
            constraints: isCompactMobile ? const BoxConstraints(minWidth: 34, minHeight: 34) : null,
            padding: isCompactMobile ? EdgeInsets.zero : null,
            onPressed: widget.onToggleThemeMode,
            icon: Icon(
              isDark ? Icons.light_mode_outlined : Icons.dark_mode_outlined,
              size: 19,
              color: p.muted,
            ),
          ),
          IconButton(
            tooltip: _availableUpdate != null && _availableUpdate!.hasUpdate
                ? 'Có bản cập nhật mới v${_availableUpdate!.latestVersion} — bấm để xem'
                : 'Kiểm tra cập nhật (${AppVersion.display})',
            visualDensity: isCompactMobile ? VisualDensity.compact : VisualDensity.standard,
            constraints: isCompactMobile ? const BoxConstraints(minWidth: 34, minHeight: 34) : null,
            padding: isCompactMobile ? EdgeInsets.zero : null,
            onPressed: _openUpdateDialog,
            icon: Badge(
              isLabelVisible: _availableUpdate != null && _availableUpdate!.hasUpdate,
              backgroundColor: AegisColors.ok,
              smallSize: 8,
              child: Icon(
                Icons.system_update_alt,
                size: 19,
                color: _availableUpdate != null && _availableUpdate!.hasUpdate
                    ? p.semanticText(AegisColors.ok)
                    : p.muted,
              ),
            ),
          ),
          ListenableBuilder(
            listenable: Listenable.merge([_workstation, _operator]),
            builder: (_, _) {
              final online = _workstation.isOnline || _operator.connected;
              final isRelay = !online && (_workstation.isRemoteRelay || _operator.remoteRelayActive);
              final dotColor = online
                  ? AegisColors.ok
                  : (isRelay ? AegisColors.remoteRelay : AegisColors.warning);
              return Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  if (isRelay)
                    Padding(
                      padding: const EdgeInsets.only(right: 6),
                      child: Tooltip(
                        message: 'Đang nhận cảnh báo ngoài LAN qua Encrypted Remote Relay (AES-256-GCM)',
                        child: AegisStatusBadge(
                          key: const ValueKey('appbar_remote_relay_badge'),
                          label: isCompactMobile ? 'RELAY E2EE' : 'NGOÀI LAN · REMOTE RELAY (E2EE)',
                          color: AegisColors.remoteRelay,
                          icon: Icons.cloud_sync_outlined,
                          compact: true,
                        ),
                      ),
                    ),
                  Padding(
                    padding: EdgeInsets.only(right: isWide ? 14 : 8, left: 2),
                    child: Tooltip(
                      message: 'Đổi IP Server & Kiểm tra kết nối 4 bước',
                      child: InkWell(
                        borderRadius: BorderRadius.circular(10),
                        onTap: _openServerSwitcher,
                        child: Container(
                          constraints: BoxConstraints(maxWidth: isCompactMobile ? 116 : 220),
                          padding: EdgeInsets.symmetric(
                            horizontal: isCompactMobile ? 7 : 10,
                            vertical: 5,
                          ),
                          decoration: BoxDecoration(
                            color: p.surfaceHigh,
                            borderRadius: BorderRadius.circular(10),
                            border: Border.all(
                              color: online
                                  ? AegisColors.ok.withValues(alpha: 0.45)
                                  : (isRelay
                                      ? AegisColors.remoteRelay.withValues(alpha: 0.55)
                                      : p.borderStrong),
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
                              const SizedBox(width: 6),
                              Flexible(
                                child: Text(
                                  serverLabel,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    fontSize: isCompactMobile ? 11.5 : 12,
                                    fontWeight: FontWeight.w700,
                                    color: p.text,
                                    fontFeatures: const [FontFeature.tabularFigures()],
                                  ),
                                ),
                              ),
                              const SizedBox(width: 3),
                              Icon(Icons.unfold_more, size: 14, color: p.muted),
                            ],
                          ),
                        ),
                      ),
                    ),
                  ),
                ],
              );
            },
          ),
        ],
      ),
      bottomNavigationBar: (isWide || _showWelcome || _persona == AppPersona.workstation)
          ? null
          : Container(
              decoration: BoxDecoration(
                border: Border(top: BorderSide(color: p.border)),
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
                    if (upd == null ||
                        !upd.hasUpdate ||
                        _updateBannerDismissed ||
                        _workstation.hasUnackedEmergency) {
                      return const SizedBox.shrink();
                    }
                    final okFg = p.semanticText(AegisColors.ok);
                    return Material(
                      color: AegisColors.ok.withValues(alpha: p.isDark ? 0.14 : 0.10),
                      child: Container(
                        width: double.infinity,
                        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                        decoration: BoxDecoration(
                          border: Border(
                            bottom: BorderSide(color: AegisColors.ok.withValues(alpha: 0.45)),
                          ),
                        ),
                        child: Row(
                          children: [
                            Icon(Icons.system_update_alt, color: okFg, size: 18),
                            const SizedBox(width: 8),
                            Expanded(
                              child: Text(
                                'Có bản cập nhật mới v${upd.latestVersion} (${upd.source == UpdateSource.lanServer ? 'LAN :9447' : 'GitHub'}) — hiện tại ${AppVersion.display}',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  fontSize: 12.5,
                                  fontWeight: FontWeight.w700,
                                  color: okFg,
                                ),
                              ),
                            ),
                            TextButton(
                              onPressed: _openUpdateDialog,
                              child: const Text('Cập nhật'),
                            ),
                            IconButton(
                              tooltip: 'Ẩn thông báo này',
                              visualDensity: VisualDensity.compact,
                              icon: Icon(Icons.close, size: 16, color: p.muted),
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
    if (_showWelcome) {
      return RoleWelcomeScreen(
        canHostServer: _canHostServer,
        onSelectPersona: _selectPersona,
      );
    }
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
          onOpenWeb3dTwin: _canHostServer ? _openWeb3dTwin : null,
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
          esp32Controller: _esp32,
          onSaveRepoPath: widget.settings.saveRepoPath,
          onApplyLocalIpToClient: _applyHostIpToClient,
        );
    }
  }
}
