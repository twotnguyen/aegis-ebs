import 'dart:async';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:launch_at_startup/launch_at_startup.dart';
import 'package:local_notifier/local_notifier.dart';
import 'package:tray_manager/tray_manager.dart';
import 'package:window_manager/window_manager.dart';

import '../models/alert_item.dart';
import 'workstation_engine.dart';

/// Desktop-only integration (macOS Menu Bar / Windows System Tray, Launch at Login,
/// hide-on-close background daemon behavior, OS corner notifications, and emergency
/// always-on-top window activation). Safe no-op on Android / iOS.
class DesktopIntegration with WindowListener, TrayListener {
  DesktopIntegration({
    required this.onOpenApp,
    required this.onOpenServerSwitcher,
    required this.onOpenQuickSos,
    required this.onOpenFacilityReport,
    required this.onQuitApp,
    this.onOpenControlCenter,
    this.onCheckUpdates,
  });

  final VoidCallback onOpenApp;
  final VoidCallback onOpenServerSwitcher;
  final VoidCallback onOpenQuickSos;
  final VoidCallback onOpenFacilityReport;
  final Future<void> Function() onQuitApp;
  final VoidCallback? onOpenControlCenter;
  final VoidCallback? onCheckUpdates;

  static bool get isDesktop => Platform.isMacOS || Platform.isWindows || Platform.isLinux;

  bool _initialized = false;
  bool _allowQuit = false;
  String _currentIconAsset = '';

  Future<void> initialize() async {
    if (!isDesktop || _initialized) return;
    _initialized = true;

    try {
      await windowManager.ensureInitialized();
      const opts = WindowOptions(
        size: Size(1180, 780),
        minimumSize: Size(860, 620),
        center: true,
        title: 'AEGIS-EBS — Emergency Broadcast & Workstation Client',
      );
      await windowManager.waitUntilReadyToShow(opts, () async {
        await windowManager.show();
        await windowManager.focus();
      });
      await windowManager.setPreventClose(true);
      windowManager.addListener(this);
    } catch (_) {}

    try {
      launchAtStartup.setup(
        appName: 'AEGIS-EBS',
        appPath: Platform.resolvedExecutable,
      );
    } catch (_) {}

    try {
      await localNotifier.setup(appName: 'AEGIS-EBS');
    } catch (_) {}

    try {
      trayManager.addListener(this);
      await updateTrayState(WorkstationLinkState.connecting, false);
    } catch (_) {}
  }

  Future<void> setLaunchAtLogin(bool enabled) async {
    if (!isDesktop) return;
    try {
      if (enabled) {
        await launchAtStartup.enable();
      } else {
        await launchAtStartup.disable();
      }
    } catch (_) {}
  }

  Future<bool> isLaunchAtLoginEnabled() async {
    if (!isDesktop) return false;
    try {
      return await launchAtStartup.isEnabled();
    } catch (_) {
      return false;
    }
  }

  Future<void> updateTrayState(WorkstationLinkState state, bool hasActiveCritical) async {
    if (!isDesktop || !_initialized) return;
    final asset = hasActiveCritical
        ? 'assets/icons/tray_alert.png'
        : (state == WorkstationLinkState.online || state == WorkstationLinkState.remoteRelay)
            ? 'assets/icons/tray_online.png'
            : 'assets/icons/tray_offline.png';
    final statusLabel = hasActiveCritical
        ? 'CẢNH BÁO KHẨN CẤP!'
        : state == WorkstationLinkState.online
            ? 'Trực tuyến (Đang bảo vệ)'
            : state == WorkstationLinkState.remoteRelay
                ? 'Ngoài LAN · Remote Relay (E2EE)'
                : 'Đang kết nối lại...';
    try {
      if (_currentIconAsset != asset) {
        await trayManager.setIcon(asset);
        _currentIconAsset = asset;
      }
      if (!Platform.isLinux) {
        await trayManager.setToolTip('AEGIS-EBS · $statusLabel');
      }
      await trayManager.setContextMenu(Menu(items: [
        MenuItem(key: 'status', label: 'AEGIS-EBS: $statusLabel', disabled: true),
        MenuItem.separator(),
        MenuItem(key: 'open', label: 'Mở cửa sổ AEGIS-EBS'),
        if (onOpenControlCenter != null)
          MenuItem(key: 'control_center', label: 'Mở Trung tâm Điều khiển (Server & ESP32)'),
        MenuItem(key: 'switch_ip', label: 'Đổi IP Server / Kiểm tra mạng...'),
        MenuItem(key: 'check_update', label: 'Kiểm tra cập nhật ứng dụng...'),
        MenuItem.separator(),
        MenuItem(key: 'sos', label: 'Gửi báo khẩn SOS ngay'),
        MenuItem(key: 'facility', label: 'Báo sự cố vận hành (Mất mạng/Điện/Nước)...'),
        MenuItem.separator(),
        MenuItem(key: 'quit', label: 'Thoát hoàn toàn'),
      ]));
    } catch (_) {}
  }

  Future<void> showNativeCornerNotification(String title, String body) async {
    if (!isDesktop || !_initialized) return;
    try {
      final n = LocalNotification(title: title, body: body);
      await n.show();
    } catch (_) {}
  }

  Future<void> bringToFrontForEmergency(AlertItem alert) async {
    if (!isDesktop || !_initialized) return;
    try {
      await windowManager.show();
      await windowManager.restore();
      await windowManager.setAlwaysOnTop(true);
      if (alert.presentationMode == AlertPresentationMode.fullscreenCritical) {
        await windowManager.maximize();
      }
      await windowManager.focus();
    } catch (_) {}
  }

  Future<void> releaseAlwaysOnTop() async {
    if (!isDesktop || !_initialized) return;
    try {
      await windowManager.setAlwaysOnTop(false);
    } catch (_) {}
  }

  Future<void> showWindow() async {
    if (!isDesktop || !_initialized) return;
    try {
      await windowManager.show();
      await windowManager.focus();
    } catch (_) {}
  }

  Future<void> quitNow() async {
    _allowQuit = true;
    if (isDesktop && _initialized) {
      try {
        await windowManager.setPreventClose(false);
        await trayManager.destroy();
        await windowManager.close();
      } catch (_) {}
    }
    exit(0);
  }

  @override
  void onWindowClose() async {
    if (!isDesktop) return;
    if (_allowQuit) {
      await windowManager.destroy();
      return;
    }
    // Hide to Menu Bar / System Tray so the workstation stays connected in the background!
    await windowManager.hide();
    await showNativeCornerNotification(
      'AEGIS-EBS đang chạy nền',
      'Ứng dụng vẫn kết nối máy chủ và sẽ bật lên ngay khi có cảnh báo khẩn cấp.',
    );
  }

  @override
  void onTrayIconMouseDown() {
    if (Platform.isMacOS) {
      trayManager.popUpContextMenu();
    } else {
      unawaited(showWindow());
      onOpenApp();
    }
  }

  @override
  void onTrayIconRightMouseDown() {
    trayManager.popUpContextMenu();
  }

  @override
  void onTrayMenuItemClick(MenuItem menuItem) {
    switch (menuItem.key) {
      case 'open':
        unawaited(showWindow());
        onOpenApp();
        break;
      case 'control_center':
        unawaited(showWindow());
        onOpenControlCenter?.call();
        break;
      case 'switch_ip':
        unawaited(showWindow());
        onOpenServerSwitcher();
        break;
      case 'check_update':
        unawaited(showWindow());
        onCheckUpdates?.call();
        break;
      case 'sos':
        unawaited(showWindow());
        onOpenQuickSos();
        break;
      case 'facility':
        unawaited(showWindow());
        onOpenFacilityReport();
        break;
      case 'quit':
        unawaited(onQuitApp());
        break;
    }
  }

  void dispose() {
    if (!isDesktop || !_initialized) return;
    windowManager.removeListener(this);
    trayManager.removeListener(this);
  }
}
