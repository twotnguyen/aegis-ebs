import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import '../models/alert_item.dart';

/// Native Android ForegroundService + High-Priority Full-Screen Intent Emergency Wakeup bridge.
/// Safely becomes a no-op on desktop/web or unit tests without native plugin bindings.
class MobileBackgroundService {
  MobileBackgroundService({
    MethodChannel? channel,
    bool? isAndroidOverride,
  })  : _channel = channel ?? const MethodChannel('vn.edu.hutech.aegis/alerts'),
        _isAndroidOverride = isAndroidOverride;

  final MethodChannel _channel;
  final bool? _isAndroidOverride;
  bool _running = false;

  bool get isSupported {
    if (_isAndroidOverride != null) return _isAndroidOverride;
    if (kIsWeb) return false;
    return Platform.isAndroid;
  }

  bool get isRunning => _running;

  Future<void> requestNotificationPermission() async {
    if (!isSupported) return;
    try {
      await _channel.invokeMethod<bool>('requestNotificationPermission');
    } catch (_) {}
  }

  Future<bool> startOrUpdateService({
    required String title,
    required String body,
  }) async {
    if (!isSupported) return false;
    try {
      final ok = await _channel.invokeMethod<bool>(
        _running ? 'updateServiceStatus' : 'startForegroundService',
        {'title': title, 'body': body},
      );
      _running = ok == true;
      return _running;
    } catch (_) {
      return false;
    }
  }

  Future<void> stopService() async {
    if (!isSupported) return;
    _running = false;
    try {
      await _channel.invokeMethod<bool>('stopForegroundService');
    } catch (_) {}
  }

  Future<void> triggerUrgentAlert(AlertItem alert) async {
    if (!isSupported) return;
    try {
      await _channel.invokeMethod<bool>('triggerUrgentNotification', {
        'alertId': alert.alertId,
        'priority': alert.priority.wire,
        'title': alert.title,
        'body': alert.instruction,
      });
    } catch (_) {}
  }

  Future<void> cancelUrgentAlert() async {
    if (!isSupported) return;
    try {
      await _channel.invokeMethod<bool>('cancelUrgentNotification');
    } catch (_) {}
  }
}
