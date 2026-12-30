import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:path/path.dart' as p;

import 'host_server_controller.dart';
import 'operator_engine.dart';

/// One detected USB serial port from `scripts/esp32_tool.py ports`.
class SerialPortInfo {
  const SerialPortInfo({
    required this.port,
    required this.label,
    this.description = '',
    this.hwid = '',
    this.likelyEsp32 = false,
  });

  final String port;
  final String label;
  final String description;
  final String hwid;
  final bool likelyEsp32;

  factory SerialPortInfo.fromJson(Map<String, dynamic> j) {
    return SerialPortInfo(
      port: (j['port'] ?? '').toString(),
      label: (j['label'] ?? j['port'] ?? '').toString(),
      description: (j['description'] ?? '').toString(),
      hwid: (j['hwid'] ?? '').toString(),
      likelyEsp32: j['likelyEsp32'] == true,
    );
  }
}

/// Editable `firmware/zone-beacon/include/secrets.h` configuration.
class Esp32SecretsConfig {
  const Esp32SecretsConfig({
    this.exists = false,
    this.path = '',
    this.wifiSsid = '',
    this.wifiPass = '',
    this.deviceCode = 'DEV-A-F05-A-02',
    this.deviceSecret = 'device-demo-secret',
    this.fallbackHost = '',
    this.fallbackPort = 9443,
  });

  final bool exists;
  final String path;
  final String wifiSsid;
  final String wifiPass;
  final String deviceCode;
  final String deviceSecret;
  final String fallbackHost;
  final int fallbackPort;

  factory Esp32SecretsConfig.fromJson(Map<String, dynamic> j) {
    return Esp32SecretsConfig(
      exists: j['exists'] == true,
      path: (j['path'] ?? '').toString(),
      wifiSsid: (j['wifiSsid'] ?? '').toString(),
      wifiPass: (j['wifiPass'] ?? '').toString(),
      deviceCode: (j['deviceCode'] ?? 'DEV-A-F05-A-02').toString(),
      deviceSecret: (j['deviceSecret'] ?? 'device-demo-secret').toString(),
      fallbackHost: (j['fallbackHost'] ?? '').toString(),
      fallbackPort: (j['fallbackPort'] as num?)?.toInt() ?? 9443,
    );
  }

  Map<String, dynamic> toJson() => {
        'wifiSsid': wifiSsid.trim(),
        'wifiPass': wifiPass,
        'deviceCode': deviceCode.trim(),
        'deviceSecret': deviceSecret,
        'fallbackHost': fallbackHost.trim(),
        'fallbackPort': fallbackPort,
      };
}

/// One detected Android device connected over USB (`adb devices -l`).
class AdbDeviceInfo {
  const AdbDeviceInfo({
    required this.serial,
    required this.state,
    this.model = '',
    this.product = '',
  });

  final String serial;
  final String state;
  final String model;
  final String product;

  bool get isReady => state == 'device';

  String get displayLabel =>
      model.isNotEmpty ? '$model ($serial)' : '$serial [$state]';
}

/// Desktop hardware & device control service for ESP32-S3 (both USB Serial and
/// Remote Wi-Fi/TLS), PlatformIO build/flash, `secrets.h` management, live 115200
/// Serial Monitor, and Android USB ADB helpers.
class Esp32ControlService extends ChangeNotifier {
  Esp32ControlService({
    required this.repoPathProvider,
    this.operatorEngine,
    this.caPemBytes,
    this.preferHttpsBridgeProvider,
    this.onGlobalLog,
  });

  final String Function() repoPathProvider;
  final OperatorEngine? operatorEngine;
  final Uint8List? caPemBytes;
  final bool Function()? preferHttpsBridgeProvider;
  final void Function(String line)? onGlobalLog;

  static const Map<String, String> componentToSerialCommand = {
    'ALL': 'test all',
    'LED_RED': 'test red',
    'LED_YELLOW': 'test yellow',
    'LED_GREEN': 'test green',
    'LED_ALL': 'test led',
    'RGB': 'test rgb',
    'BUZZER': 'test buzzer',
    'TFT': 'test tft',
    'TOUCH': 'test touch',
    'CAL': 'test cal',
    'BUTTONS': 'test buttons',
    'SENSORS': 'test sensors',
    'FLASH': 'test flash',
    'MENU': 'test menu',
    'EXIT': 'test exit',
    'STATUS': 'status',
    'CLEAR_INBOX': 'clear-inbox',
    'REBOOT': 'reboot',
  };

  List<SerialPortInfo> _ports = const [];
  String _selectedPort = '';
  String _targetDeviceCode = 'DEV-A-F05-A-02';
  bool _useRemoteTls = false;
  bool _busy = false;
  bool _flashing = false;
  bool _adbBusy = false;
  String _statusMessage = '';
  bool? _statusOk;
  Map<String, dynamic>? _lastRemoteResult;
  Map<String, dynamic>? _lastUsbStatus;
  Esp32SecretsConfig _secrets = const Esp32SecretsConfig();

  Process? _monitorProc;
  bool _monitorConnected = false;
  final List<String> _serialLogs = [];
  final List<String> _flashLogs = [];
  final List<String> _adbLogs = [];
  List<AdbDeviceInfo> _adbDevices = const [];
  String _selectedAdbSerial = '';

  List<SerialPortInfo> get ports => List.unmodifiable(_ports);
  String get selectedPort => _selectedPort;
  String get targetDeviceCode => _targetDeviceCode;
  bool get useRemoteTls => _useRemoteTls;
  bool get busy => _busy;
  bool get flashing => _flashing;
  bool get adbBusy => _adbBusy;
  String get statusMessage => _statusMessage;
  bool? get statusOk => _statusOk;
  Map<String, dynamic>? get lastRemoteResult => _lastRemoteResult;
  Map<String, dynamic>? get lastUsbStatus => _lastUsbStatus;
  Esp32SecretsConfig get secrets => _secrets;
  bool get monitorConnected => _monitorConnected;
  List<String> get serialLogs => List.unmodifiable(_serialLogs);
  List<String> get flashLogs => List.unmodifiable(_flashLogs);
  List<String> get adbLogs => List.unmodifiable(_adbLogs);
  List<AdbDeviceInfo> get adbDevices => List.unmodifiable(_adbDevices);
  String get selectedAdbSerial => _selectedAdbSerial;

  bool get hasUsbPort => _selectedPort.isNotEmpty;

  static String? serialCommandForComponent(String component) =>
      componentToSerialCommand[component.trim().toUpperCase()];

  /// Parses `adb devices -l` stdout into structured [AdbDeviceInfo] entries (pure & unit-testable).
  static List<AdbDeviceInfo> parseAdbDevicesOutput(String stdoutText) {
    final out = <AdbDeviceInfo>[];
    for (final raw in stdoutText.split('\n')) {
      final line = raw.trim();
      if (line.isEmpty ||
          line.startsWith('List of devices') ||
          line.startsWith('*')) {
        continue;
      }
      final parts = line.split(RegExp(r'\s+'));
      if (parts.length < 2) continue;
      final serial = parts[0];
      final state = parts[1];
      String model = '';
      String product = '';
      for (final tok in parts.skip(2)) {
        if (tok.startsWith('model:')) model = tok.substring(6);
        if (tok.startsWith('product:')) product = tok.substring(8);
      }
      out.add(AdbDeviceInfo(
        serial: serial,
        state: state,
        model: model,
        product: product,
      ));
    }
    return out;
  }

  /// Extracts JSON object following `[status] ` in ESP32 Serial output (pure & unit-testable).
  static Map<String, dynamic>? parseEsp32StatusLines(List<String> lines) {
    for (final line in lines.reversed) {
      final idx = line.indexOf('[status]');
      if (idx >= 0) {
        final jsonPart = line.substring(idx + '[status]'.length).trim();
        final parsed = HostServerController.tryExtractJsonObject(jsonPart);
        if (parsed != null) return parsed;
      }
    }
    return null;
  }

  void setSelectedPort(String port) {
    _selectedPort = port.trim();
    notifyListeners();
  }

  void setTargetDeviceCode(String code) {
    final c = code.trim();
    if (c.isNotEmpty) {
      _targetDeviceCode = c;
      notifyListeners();
    }
  }

  void setUseRemoteTls(bool remote) {
    if (_useRemoteTls == remote) return;
    _useRemoteTls = remote;
    notifyListeners();
  }

  void setSelectedAdbSerial(String serial) {
    _selectedAdbSerial = serial.trim();
    notifyListeners();
  }

  void clearSerialLogs() {
    _serialLogs.clear();
    notifyListeners();
  }

  void clearFlashLogs() {
    _flashLogs.clear();
    notifyListeners();
  }

  Future<void> initialize() async {
    await Future.wait([
      scanPorts(),
      loadSecrets(),
      scanAdbDevices(),
    ]);
  }

  String _pythonExe() => Platform.isWindows ? 'python' : 'python3';

  String _toolScriptPath() => p.join(repoPathProvider(), 'scripts', 'esp32_tool.py');

  Map<String, String> _env() => HostServerController.buildHostEnvironment();

  Future<ProcessResult?> _runEspTool(List<String> args, {String? stdinData, Duration? timeout}) async {
    final repo = repoPathProvider();
    if (repo.isEmpty) {
      _setStatus(false, 'Chưa chọn thư mục dự án aegis-ebs.');
      return null;
    }
    final script = _toolScriptPath();
    if (!await File(script).exists()) {
      _setStatus(false, 'Không tìm thấy scripts/esp32_tool.py trong "$repo".');
      return null;
    }
    final exe = _pythonExe();
    if (stdinData == null) {
      final fut = Process.run(
        exe,
        [script, ...args],
        workingDirectory: repo,
        environment: _env(),
      );
      return timeout != null ? fut.timeout(timeout) : fut;
    }
    final proc = await Process.start(
      exe,
      [script, ...args],
      workingDirectory: repo,
      environment: _env(),
    );
    proc.stdin.write(stdinData);
    await proc.stdin.close();
    final outFut = proc.stdout.transform(utf8.decoder).join();
    final errFut = proc.stderr.transform(utf8.decoder).join();
    final code = await (timeout != null ? proc.exitCode.timeout(timeout) : proc.exitCode);
    return ProcessResult(proc.pid, code, await outFut, await errFut);
  }

  // ---- 1. USB Port Discovery -----------------------------------------------

  /// Instant native Dart fallback for macOS/Linux `/dev/cu.*` & `/dev/ttyUSB*` USB serial ports
  /// so port discovery never appears empty even if Python takes long on cold macOS launch.
  static List<SerialPortInfo> _nativePosixUsbFallback() {
    if (Platform.isWindows) return const [];
    try {
      final dev = Directory('/dev');
      if (!dev.existsSync()) return const [];
      final out = <SerialPortInfo>[];
      for (final entity in dev.listSync(followLinks: false)) {
        final name = p.basename(entity.path);
        final low = name.toLowerCase();
        if (Platform.isMacOS) {
          if (!low.startsWith('cu.')) continue;
          if (low.startsWith('cu.bluetooth') || low.contains('debug-console') || low.contains('wlan-debug')) {
            continue;
          }
          final likely = low.contains('usbmodem') ||
              low.contains('usbserial') ||
              low.contains('wchusbserial') ||
              low.contains('slab_usbtouart') ||
              low.contains('ftdi') ||
              low.contains('ch34');
          if (!likely) continue;
          out.add(SerialPortInfo(
            port: entity.path,
            label: '$name (macOS USB Serial)',
            description: 'USB Serial',
            likelyEsp32: true,
          ));
        } else {
          if (!low.startsWith('ttyusb') && !low.startsWith('ttyacm')) continue;
          out.add(SerialPortInfo(
            port: entity.path,
            label: '$name (Linux USB Serial)',
            description: 'USB Serial',
            likelyEsp32: true,
          ));
        }
      }
      out.sort((a, b) => a.port.compareTo(b.port));
      return out;
    } catch (_) {
      return const [];
    }
  }

  void _applyDetectedPorts(List<SerialPortInfo> rawList) {
    _ports = rawList;
    if (_ports.isEmpty) {
      _selectedPort = '';
    } else if (!_ports.any((p) => p.port == _selectedPort)) {
      final preferred = _ports.firstWhere(
        (p) => p.likelyEsp32,
        orElse: () => _ports.first,
      );
      _selectedPort = preferred.port;
    }
    notifyListeners();
  }

  Future<List<SerialPortInfo>> scanPorts() async {
    try {
      final res = await _runEspTool(['ports'], timeout: const Duration(seconds: 10));
      if (res != null) {
        final parsed = HostServerController.tryExtractJsonObject('${res.stdout}');
        if (parsed != null && parsed['ok'] == true) {
          final rawList = (parsed['ports'] as List? ?? const [])
              .whereType<Map>()
              .map((m) => SerialPortInfo.fromJson(Map<String, dynamic>.from(m)))
              .toList();
          _applyDetectedPorts(rawList);
          return _ports;
        }
      }
    } catch (e) {
      _appendSerialLog('[port-scan] python fallback: $e');
    }
    final fallback = _nativePosixUsbFallback();
    if (fallback.isNotEmpty) {
      _applyDetectedPorts(fallback);
    }
    return _ports;
  }

  // ---- 2. USB & Remote ESP32-S3 Actions ------------------------------------

  /// Reboots ESP32-S3 over USB (RTS/EN hardware reset pulse, works even if board is frozen
  /// or on wrong Wi-Fi) OR over Wi-Fi/TLS (`DEVICE_HW_TEST {component:"REBOOT"}`).
  Future<bool> rebootEsp32({bool? viaRemoteTls, bool softUsb = false}) async {
    final remote = viaRemoteTls ?? _useRemoteTls;
    if (remote) {
      final res = await runRemoteHwCommand('REBOOT');
      return res['ok'] == true;
    }
    return rebootViaUsb(soft: softUsb);
  }

  Future<bool> rebootViaUsb({bool soft = false}) async {
    if (_selectedPort.isEmpty) {
      await scanPorts();
      if (_selectedPort.isEmpty) {
        _setStatus(false, 'Chưa phát hiện cổng USB ESP32-S3. Hãy cắm dây USB rồi bấm Quét cổng.');
        return false;
      }
    }
    if (_busy || _flashing) return false;
    final resumeMonitor = _monitorConnected;
    if (resumeMonitor) await stopSerialMonitor();

    _busy = true;
    _setStatus(null, 'Đang khởi động lại ESP32-S3 qua USB ($_selectedPort)...');
    try {
      final res = await _runEspTool(
        ['reset', '--port', _selectedPort, '--wait', '3.0', if (soft) '--soft'],
        timeout: const Duration(seconds: 12),
      );
      if (res == null) return false;
      final parsed = HostServerController.tryExtractJsonObject('${res.stdout}');
      if (res.exitCode == 0 && parsed != null && parsed['ok'] == true) {
        final bootLines = (parsed['bootLines'] as List? ?? const [])
            .map((e) => e.toString())
            .toList();
        _appendSerialLog('=== USB RESET ($_selectedPort · ${parsed['method']}) ===');
        for (final line in bootLines) {
          _appendSerialLog(line);
        }
        final okMsg = 'Đã khởi động lại ESP32-S3 qua USB ($_selectedPort · ${bootLines.length} dòng boot).';
        _setStatus(true, okMsg);
        onGlobalLog?.call('🔄 $okMsg');
        return true;
      }
      final err = parsed?['error']?.toString() ?? '${res.stderr}'.trim();
      _setStatus(false, 'Khởi động lại ESP32 thất bại: $err');
      return false;
    } catch (e) {
      _setStatus(false, 'Lỗi reset USB ESP32: $e');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
      if (resumeMonitor) unawaited(startSerialMonitor());
    }
  }

  /// Clears LittleFS `/inbox.json` and seen history on ESP32-S3 via selected transport.
  Future<bool> clearEsp32Inbox({bool? viaRemoteTls}) async {
    final remote = viaRemoteTls ?? _useRemoteTls;
    if (remote) {
      final res = await runRemoteHwCommand('CLEAR_INBOX');
      return res['ok'] == true;
    }
    return runUsbCliCommand('clear-inbox', label: 'Xóa sạch Inbox ESP32');
  }

  /// Best-effort clear of ESP32 LittleFS inbox (called right after a Clean Demo DB Wipe):
  /// tries Remote TLS first when online, falls back to USB Serial if plugged in,
  /// and retries Remote TLS once after 4s for wireless-only boards reconnecting after FACTORY reset.
  Future<String> clearEsp32InboxBestEffort({String? deviceCode}) async {
    final target = (deviceCode != null && deviceCode.trim().isNotEmpty)
        ? deviceCode.trim()
        : _targetDeviceCode;
    var remoteRes = await runRemoteHwCommand('CLEAR_INBOX', deviceCode: target, silentError: true);
    if (remoteRes['ok'] == true) {
      final summary = (remoteRes['summary'] ?? 'OK').toString();
      return 'ESP32 $target (Wi-Fi/TLS): $summary';
    }
    if (_selectedPort.isEmpty) {
      await scanPorts();
    }
    if (_selectedPort.isNotEmpty) {
      final ok = await runUsbCliCommand('clear-inbox', label: 'Xóa sạch Inbox ESP32 (USB)');
      if (ok) {
        return 'ESP32 qua USB ($_selectedPort): đã xóa sạch LittleFS inbox.';
      }
    }
    if ((remoteRes['code'] ?? '').toString() == 'DEVICE_OFFLINE') {
      await Future<void>.delayed(const Duration(seconds: 4));
      remoteRes = await runRemoteHwCommand('CLEAR_INBOX', deviceCode: target, silentError: true);
      if (remoteRes['ok'] == true) {
        final summary = (remoteRes['summary'] ?? 'OK').toString();
        return 'ESP32 $target (Wi-Fi/TLS sau reconnect): $summary';
      }
    }
    final reason = (remoteRes['code'] ?? remoteRes['summary'] ?? 'OFFLINE').toString();
    return 'Không thể xóa inbox ESP32 ($target chưa online [$reason] và chưa cắm cổng USB).';
  }

  Future<bool> queryStatusViaUsb() async {
    if (_selectedPort.isEmpty) {
      await scanPorts();
      if (_selectedPort.isEmpty) {
        _setStatus(false, 'Chưa phát hiện cổng USB ESP32-S3.');
        return false;
      }
    }
    return runUsbCliCommand('status', label: 'Đọc trạng thái ESP32', parseStatus: true);
  }

  /// Runs any hardware test or CLI command on ESP32 via USB Serial (`scripts/esp32_tool.py cmd`)
  /// OR forwards directly into the active Serial Monitor if already connected!
  Future<bool> runComponentAction(String component) async {
    final comp = component.trim().toUpperCase();
    if (comp == 'REBOOT') {
      return rebootEsp32();
    }
    if (_useRemoteTls) {
      if (comp == 'CAL' || comp == 'MENU' || comp == 'STATUS') {
        _setStatus(false, 'Lệnh $comp chỉ hỗ trợ qua đường USB Serial.');
        return false;
      }
      final res = await runRemoteHwCommand(comp);
      return res['ok'] == true;
    }
    final serialCmd = serialCommandForComponent(comp);
    if (serialCmd == null) {
      _setStatus(false, 'Lệnh không hỗ trợ qua USB: $comp');
      return false;
    }
    return runUsbCliCommand(serialCmd, label: comp, parseStatus: comp == 'STATUS');
  }

  Future<bool> runUsbCliCommand(
    String command, {
    String? label,
    bool parseStatus = false,
  }) async {
    if (_selectedPort.isEmpty) {
      await scanPorts();
      if (_selectedPort.isEmpty) {
        _setStatus(false, 'Chưa phát hiện cổng USB ESP32-S3.');
        return false;
      }
    }
    if (_flashing) return false;

    // If interactive Serial Monitor is already open, send directly over its stdin!
    if (_monitorConnected && _monitorProc != null) {
      await sendSerialLine(command);
      _setStatus(true, 'Đã gửi "$command" qua Serial Monitor đang mở.');
      return true;
    }

    if (_busy) return false;
    _busy = true;
    final desc = label ?? command;
    _setStatus(null, 'Đang gửi "$command" tới $_selectedPort...');
    try {
      final res = await _runEspTool(
        ['cmd', '--port', _selectedPort, '--send', command],
        timeout: const Duration(seconds: 12),
      );
      if (res == null) return false;
      final parsed = HostServerController.tryExtractJsonObject('${res.stdout}');
      if (res.exitCode == 0 && parsed != null && parsed['ok'] == true) {
        final lines = (parsed['lines'] as List? ?? const [])
            .map((e) => e.toString())
            .toList();
        _appendSerialLog('> $command');
        for (final line in lines) {
          _appendSerialLog(line);
        }
        if (parseStatus || command.trim().toLowerCase() == 'status') {
          final st = parseEsp32StatusLines(lines);
          if (st != null) _lastUsbStatus = st;
        }
        final tail = lines.isNotEmpty ? lines.last : 'Đã thực thi.';
        _setStatus(true, '$desc (USB): $tail');
        onGlobalLog?.call('🔌 ESP32 USB [$command]: $tail');
        return true;
      }
      final err = parsed?['error']?.toString() ?? '${res.stderr}'.trim();
      _setStatus(false, 'Lệnh "$command" thất bại: $err');
      return false;
    } catch (e) {
      _setStatus(false, 'Lỗi gửi lệnh USB "$command": $e');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  /// Sends `DEVICE_HW_TEST` over Wi-Fi/TLS using either the active `OperatorEngine`
  /// admin session OR an explicitly authenticated loopback Bridge `:9445` admin session.
  /// Never falls back to a hardcoded default password (mitigates APP-13).
  Future<Map<String, dynamic>> runRemoteHwCommand(
    String component, {
    String? deviceCode,
    int durationMs = 1500,
    String adminUsername = 'admin',
    String? adminPassword,
    bool silentError = false,
  }) async {
    final comp = component.trim().toUpperCase();
    final target = (deviceCode != null && deviceCode.trim().isNotEmpty)
        ? deviceCode.trim()
        : _targetDeviceCode;
    _busy = true;
    if (!silentError) {
      _setStatus(null, 'Đang gửi lệnh từ xa $comp tới $target qua Wi-Fi/TLS...');
    }
    notifyListeners();

    try {
      Map<String, dynamic> result;
      final op = operatorEngine;
      if (op != null && op.connected && op.isAdmin) {
        result = await op.runDeviceHwTest(
          deviceCode: target,
          component: comp,
          durationMs: durationMs,
        );
      } else {
        final resolvedPass = (adminPassword?.isNotEmpty == true)
            ? adminPassword!
            : (Platform.environment['AEGIS_ADMIN_PASSWORD'] ?? '');
        if (resolvedPass.isEmpty) {
          result = <String, dynamic>{
            'ok': false,
            'passed': false,
            'code': 'AUTH_REQUIRED',
            'component': comp,
            'summary':
                'Cần đăng nhập Admin ở tab Điều hành (hoặc cấu hình AEGIS_ADMIN_PASSWORD) trước khi điều khiển từ xa ESP32.',
          };
        } else {
          result = await _runRemoteViaLoopbackBridge(
            deviceCode: target,
            component: comp,
            durationMs: durationMs,
            username: adminUsername,
            password: resolvedPass,
          );
        }
      }
      _lastRemoteResult = result;
      final ok = result['ok'] == true && result['passed'] == true;
      final summary = (result['summary'] ?? result['message'] ?? result['code'] ?? '').toString();
      if (!silentError || ok) {
        _setStatus(ok, 'Từ xa [$target · $comp]: $summary');
      }
      onGlobalLog?.call('📡 ESP32 TLS [$target · $comp]: ${ok ? 'PASS' : 'FAIL'} — $summary');
      return result;
    } catch (e) {
      final err = <String, dynamic>{
        'ok': false,
        'passed': false,
        'code': 'ERROR',
        'component': comp,
        'summary': e.toString(),
      };
      _lastRemoteResult = err;
      if (!silentError) _setStatus(false, 'Lỗi điều khiển từ xa: $e');
      return err;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  Future<Uint8List?> _resolveBridgeCaBytes() async {
    if (caPemBytes != null && caPemBytes!.isNotEmpty) return caPemBytes;
    final repo = repoPathProvider();
    if (repo.isNotEmpty) {
      final f = File(p.join(repo, 'certs', 'aegis-ca.crt'));
      if (await f.exists()) {
        try {
          return await f.readAsBytes();
        } catch (_) {}
      }
    }
    return null;
  }

  HttpClient _createBridgeClient({Uint8List? pinnedCa}) {
    if (pinnedCa != null && pinnedCa.isNotEmpty) {
      final ctx = SecurityContext(withTrustedRoots: false);
      ctx.setTrustedCertificatesBytes(pinnedCa);
      return HttpClient(context: ctx)
        ..connectionTimeout = const Duration(seconds: 3)
        ..badCertificateCallback = (_, _, _) => false;
    }
    return HttpClient()..connectionTimeout = const Duration(seconds: 3);
  }

  Future<Map<String, dynamic>> _runRemoteViaLoopbackBridge({
    required String deviceCode,
    required String component,
    required int durationMs,
    required String username,
    required String password,
  }) async {
    final pinnedCa = await _resolveBridgeCaBytes();
    final preferHttps = preferHttpsBridgeProvider?.call() ?? false;
    final schemes = <bool>[
      if (preferHttps && pinnedCa != null) true,
      false,
      if (!preferHttps && pinnedCa != null) true,
    ];

    HttpClient? client;
    var activeUseHttps = false;
    String? token;
    try {
      Map<String, dynamic>? loginResp;
      Object? lastConnErr;
      for (final useHttps in schemes) {
        final candidate = _createBridgeClient(pinnedCa: useHttps ? pinnedCa : null);
        try {
          loginResp = await _bridgePostJson(
            candidate,
            '/api/admin/login',
            {'username': username, 'password': password},
            useHttps: useHttps,
          );
          client = candidate;
          activeUseHttps = useHttps;
          break;
        } catch (e) {
          candidate.close(force: true);
          lastConnErr = e;
        }
      }
      if (loginResp == null || client == null) {
        throw lastConnErr ?? const SocketException('Bridge :9445 unreachable');
      }
      if (loginResp['ok'] != true || (loginResp['token'] ?? '').toString().isEmpty) {
        return {
          'ok': false,
          'passed': false,
          'code': (loginResp['code'] ?? 'AUTH_FAILED').toString(),
          'component': component,
          'summary': (loginResp['error'] ??
                  loginResp['message'] ??
                  'Không đăng nhập được Admin qua Bridge :9445 (hãy đăng nhập tab Điều hành nếu đã đổi mật khẩu).')
              .toString(),
        };
      }
      token = loginResp['token'].toString();
      final res = await _bridgePostJson(
        client,
        '/api/admin/devices/hw-test',
        {
          'deviceCode': deviceCode,
          'component': component,
          'durationMs': durationMs,
        },
        useHttps: activeUseHttps,
        bearerToken: token,
        timeout: const Duration(seconds: 16),
      );
      return res;
    } on SocketException {
      return {
        'ok': false,
        'passed': false,
        'code': 'SERVER_OFFLINE',
        'component': component,
        'summary': 'Máy chủ Bridge :9445 chưa chạy. Hãy khởi động Server hoặc dùng chế độ USB Serial.',
      };
    } finally {
      if (token != null && client != null) {
        try {
          await _bridgePostJson(
            client,
            '/api/admin/logout',
            const {},
            useHttps: activeUseHttps,
            bearerToken: token,
          );
        } catch (_) {}
      }
      client?.close(force: true);
    }
  }

  Future<Map<String, dynamic>> _bridgePostJson(
    HttpClient client,
    String path,
    Map<String, dynamic> body, {
    required bool useHttps,
    String? bearerToken,
    Duration timeout = const Duration(seconds: 6),
  }) async {
    final base = useHttps ? 'https://127.0.0.1:9445' : 'http://127.0.0.1:9445';
    final req = await client.postUrl(Uri.parse('$base$path')).timeout(timeout);
    req.headers.contentType = ContentType.json;
    if (bearerToken != null && bearerToken.isNotEmpty) {
      req.headers.set(HttpHeaders.authorizationHeader, 'Bearer $bearerToken');
    }
    req.write(jsonEncode(body));
    final resp = await req.close().timeout(timeout);
    final raw = await resp.transform(utf8.decoder).join().timeout(timeout);
    return HostServerController.tryExtractJsonObject(raw) ??
        {'ok': false, 'code': 'HTTP_${resp.statusCode}', 'summary': raw};
  }

  // ---- 3. Interactive Live USB Serial Monitor ------------------------------

  Future<bool> startSerialMonitor() async {
    if (_monitorConnected) return true;
    if (_flashing) {
      _setStatus(false, 'Đang nạp firmware — không thể mở Serial Monitor lúc này.');
      return false;
    }
    if (_selectedPort.isEmpty) {
      await scanPorts();
      if (_selectedPort.isEmpty) {
        _setStatus(false, 'Chưa phát hiện cổng USB ESP32-S3.');
        return false;
      }
    }
    final repo = repoPathProvider();
    final script = _toolScriptPath();
    if (repo.isEmpty || !await File(script).exists()) {
      _setStatus(false, 'Không tìm thấy scripts/esp32_tool.py.');
      return false;
    }
    try {
      final proc = await Process.start(
        _pythonExe(),
        [script, 'monitor', '--port', _selectedPort],
        workingDirectory: repo,
        environment: _env(),
      );
      _monitorProc = proc;
      _monitorConnected = true;
      notifyListeners();

      proc.stdout.transform(utf8.decoder).transform(const LineSplitter()).listen((line) {
        _appendSerialLog(line);
        if (line.contains('[status]')) {
          final st = parseEsp32StatusLines([line]);
          if (st != null) {
            _lastUsbStatus = st;
            notifyListeners();
          }
        }
      });
      proc.stderr.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendSerialLog);
      unawaited(proc.exitCode.then((code) {
        if (_monitorProc == proc) {
          _monitorProc = null;
          _monitorConnected = false;
          _appendSerialLog('[monitor] Đã ngắt kết nối (exit $code).');
          notifyListeners();
        }
      }));
      return true;
    } catch (e) {
      _setStatus(false, 'Không mở được Serial Monitor: $e');
      return false;
    }
  }

  Future<void> stopSerialMonitor() async {
    final proc = _monitorProc;
    if (proc == null) return;
    _monitorProc = null;
    _monitorConnected = false;
    try {
      proc.stdin.close();
    } catch (_) {}
    proc.kill(ProcessSignal.sigterm);
    await Future<void>.delayed(const Duration(milliseconds: 250));
    notifyListeners();
  }

  Future<void> sendSerialLine(String line) async {
    final trimmed = line.trim();
    if (trimmed.isEmpty) return;
    if (_monitorConnected && _monitorProc != null) {
      _appendSerialLog('> $trimmed');
      _monitorProc!.stdin.writeln(trimmed);
      await _monitorProc!.stdin.flush();
      return;
    }
    await runUsbCliCommand(trimmed);
  }

  // ---- 4. ESP32 secrets.h & PlatformIO Build / Flash -----------------------

  Future<Esp32SecretsConfig> loadSecrets() async {
    try {
      final res = await _runEspTool(
        ['secrets-read', '--repo', repoPathProvider()],
        timeout: const Duration(seconds: 6),
      );
      if (res != null && res.exitCode == 0) {
        final parsed = HostServerController.tryExtractJsonObject('${res.stdout}');
        if (parsed != null && parsed['ok'] == true) {
          _secrets = Esp32SecretsConfig.fromJson(parsed);
          if (_secrets.deviceCode.isNotEmpty) {
            _targetDeviceCode = _secrets.deviceCode;
          }
          notifyListeners();
        }
      }
    } catch (_) {}
    return _secrets;
  }

  Future<bool> saveSecrets(Esp32SecretsConfig cfg) async {
    _busy = true;
    _setStatus(null, 'Đang lưu cấu hình firmware/zone-beacon/include/secrets.h...');
    try {
      final res = await _runEspTool(
        ['secrets-write', '--repo', repoPathProvider()],
        stdinData: jsonEncode(cfg.toJson()),
        timeout: const Duration(seconds: 6),
      );
      if (res == null) return false;
      final parsed = HostServerController.tryExtractJsonObject('${res.stdout}');
      if (res.exitCode == 0 && parsed != null && parsed['ok'] == true) {
        _secrets = Esp32SecretsConfig(
          exists: true,
          path: (parsed['path'] ?? cfg.path).toString(),
          wifiSsid: cfg.wifiSsid.trim(),
          wifiPass: cfg.wifiPass,
          deviceCode: cfg.deviceCode.trim(),
          deviceSecret: cfg.deviceSecret,
          fallbackHost: cfg.fallbackHost.trim(),
          fallbackPort: cfg.fallbackPort,
        );
        if (_secrets.deviceCode.isNotEmpty) {
          _targetDeviceCode = _secrets.deviceCode;
        }
        _setStatus(true, 'Đã lưu secrets.h (gitignored, quyền 0600). Bấm "Nạp firmware" để áp dụng xuống ESP32.');
        onGlobalLog?.call('💾 Đã cập nhật firmware/zone-beacon/include/secrets.h (${_secrets.deviceCode}).');
        return true;
      }
      final err = parsed?['error']?.toString() ?? '${res.stderr}'.trim();
      _setStatus(false, 'Lưu secrets.h thất bại: $err');
      return false;
    } catch (e) {
      _setStatus(false, 'Lỗi lưu secrets.h: $e');
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  Future<bool> buildFirmware() => _runPlatformIo(['run'], 'Biên dịch firmware ESP32-S3 (pio run)');

  Future<bool> flashFirmware() async {
    if (_selectedPort.isEmpty) {
      await scanPorts();
      if (_selectedPort.isEmpty) {
        _setStatus(false, 'Chưa phát hiện cổng USB ESP32-S3 để nạp firmware.');
        return false;
      }
    }
    return _runPlatformIo(
      ['run', '-t', 'upload', '--upload-port', _selectedPort],
      'Nạp firmware xuống ESP32-S3 ($_selectedPort)',
    );
  }

  Future<bool> _runPlatformIo(List<String> args, String title) async {
    if (_flashing || _busy) return false;
    final repo = repoPathProvider();
    final fwDir = p.join(repo, 'firmware', 'zone-beacon');
    if (repo.isEmpty || !await Directory(fwDir).exists()) {
      _setStatus(false, 'Không tìm thấy thư mục firmware/zone-beacon.');
      return false;
    }
    final resumeMonitor = _monitorConnected;
    if (resumeMonitor) await stopSerialMonitor();

    _flashing = true;
    _flashLogs.clear();
    _appendFlashLog('▶ $title: pio ${args.join(' ')}');
    _setStatus(null, '$title...');
    notifyListeners();

    try {
      final proc = await Process.start(
        'pio',
        args,
        workingDirectory: fwDir,
        environment: _env(),
      );
      proc.stdout.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendFlashLog);
      proc.stderr.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendFlashLog);
      final code = await proc.exitCode;
      final ok = code == 0;
      _setStatus(
        ok,
        ok ? '$title thành công!' : '$title thất bại (exit $code) — xem log PlatformIO.',
      );
      onGlobalLog?.call('${ok ? '✓' : '✕'} $title (exit $code).');
      return ok;
    } catch (e) {
      _appendFlashLog('✕ Lỗi chạy pio (kiểm tra đã cài PlatformIO CLI chưa): $e');
      _setStatus(false, 'Không chạy được pio: $e');
      return false;
    } finally {
      _flashing = false;
      notifyListeners();
      if (resumeMonitor) unawaited(startSerialMonitor());
    }
  }

  // ---- 5. Android USB ADB Helper -------------------------------------------

  Future<List<AdbDeviceInfo>> scanAdbDevices() async {
    try {
      final res = await Process.run(
        'adb',
        ['devices', '-l'],
        environment: _env(),
      ).timeout(const Duration(seconds: 5));
      if (res.exitCode == 0) {
        _adbDevices = parseAdbDevicesOutput('${res.stdout}');
        if (_adbDevices.isEmpty) {
          _selectedAdbSerial = '';
        } else if (!_adbDevices.any((d) => d.serial == _selectedAdbSerial)) {
          final ready = _adbDevices.firstWhere(
            (d) => d.isReady,
            orElse: () => _adbDevices.first,
          );
          _selectedAdbSerial = ready.serial;
        }
        notifyListeners();
      }
    } catch (_) {
      // adb not installed — keep empty list gracefully
    }
    return _adbDevices;
  }

  Future<String?> _findExistingApkPath() async {
    final repo = repoPathProvider();
    if (repo.isEmpty) return null;
    final candidates = [
      p.join(repo, 'aegis-app', 'build', 'app', 'outputs', 'flutter-apk', 'app-arm64-v8a-release.apk'),
      p.join(repo, 'aegis-app', 'build', 'app', 'outputs', 'flutter-apk', 'app-release.apk'),
      p.join(repo, 'updates', 'AEGIS-EBS-Android.apk'),
    ];
    for (final c in candidates) {
      if (await File(c).exists()) return c;
    }
    return null;
  }

  Future<bool> installExistingApk() async {
    if (_adbBusy) return false;
    if (_selectedAdbSerial.isEmpty) await scanAdbDevices();
    if (_selectedAdbSerial.isEmpty) {
      _setStatus(false, 'Chưa phát hiện điện thoại Android cắm USB (bật USB Debugging).');
      return false;
    }
    final apk = await _findExistingApkPath();
    if (apk == null) {
      _setStatus(false, 'Chưa tìm thấy tệp APK đã build. Hãy bấm "Build & Cài APK mới".');
      return false;
    }
    _adbBusy = true;
    _appendAdbLog('▶ adb -s $_selectedAdbSerial install -r $apk');
    _setStatus(null, 'Đang cài đặt APK lên $_selectedAdbSerial...');
    notifyListeners();
    try {
      final res = await Process.run(
        'adb',
        ['-s', _selectedAdbSerial, 'install', '-r', apk],
        environment: _env(),
      );
      for (final l in '${res.stdout}\n${res.stderr}'.split('\n')) {
        if (l.trim().isNotEmpty) _appendAdbLog(l.trim());
      }
      final ok = res.exitCode == 0;
      _setStatus(
        ok,
        ok ? 'Đã cài APK (${p.basename(apk)}) lên điện thoại $_selectedAdbSerial.' : 'Cài APK thất bại (exit ${res.exitCode}).',
      );
      return ok;
    } catch (e) {
      _setStatus(false, 'Lỗi ADB install: $e');
      return false;
    } finally {
      _adbBusy = false;
      notifyListeners();
    }
  }

  Future<bool> launchAndroidApp() async {
    if (_selectedAdbSerial.isEmpty) await scanAdbDevices();
    if (_selectedAdbSerial.isEmpty) {
      _setStatus(false, 'Chưa phát hiện điện thoại Android cắm USB.');
      return false;
    }
    try {
      final res = await Process.run(
        'adb',
        [
          '-s',
          _selectedAdbSerial,
          'shell',
          'am',
          'start',
          '-n',
          'vn.edu.hutech.aegis.aegis_app/.MainActivity',
        ],
        environment: _env(),
      );
      final ok = res.exitCode == 0;
      _setStatus(ok, ok ? 'Đã mở AEGIS-EBS trên điện thoại $_selectedAdbSerial.' : 'Không mở được app: ${res.stderr}');
      return ok;
    } catch (e) {
      _setStatus(false, 'Lỗi mở app Android: $e');
      return false;
    }
  }

  Future<bool> buildAndInstallApk() async {
    if (_adbBusy) return false;
    final repo = repoPathProvider();
    final appDir = p.join(repo, 'aegis-app');
    if (repo.isEmpty || !await Directory(appDir).exists()) {
      _setStatus(false, 'Không tìm thấy thư mục aegis-app.');
      return false;
    }
    if (_selectedAdbSerial.isEmpty) await scanAdbDevices();
    if (_selectedAdbSerial.isEmpty) {
      _setStatus(false, 'Chưa phát hiện điện thoại Android cắm USB.');
      return false;
    }

    _adbBusy = true;
    _adbLogs.clear();
    _appendAdbLog('▶ flutter build apk --release --split-per-abi --target-platform android-arm64');
    _setStatus(null, 'Đang biên dịch APK arm64 release (mất khoảng 30–90s)...');
    notifyListeners();
    try {
      final env = _env();
      // Gradle 8.14 requires JDK <= 24; prefer JDK 24 when installed alongside JDK 25+ on macOS.
      const macJdk24 = '/Library/Java/JavaVirtualMachines/jdk-24.jdk/Contents/Home';
      if (Platform.isMacOS && await Directory(macJdk24).exists()) {
        env['JAVA_HOME'] = macJdk24;
      }
      final proc = await Process.start(
        'flutter',
        ['build', 'apk', '--release', '--split-per-abi', '--target-platform', 'android-arm64'],
        workingDirectory: appDir,
        environment: env,
      );
      proc.stdout.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendAdbLog);
      proc.stderr.transform(utf8.decoder).transform(const LineSplitter()).listen(_appendAdbLog);
      final buildCode = await proc.exitCode;
      if (buildCode != 0) {
        _setStatus(false, 'Build APK thất bại (exit $buildCode).');
        return false;
      }
      _adbBusy = false;
      final installed = await installExistingApk();
      if (installed) await launchAndroidApp();
      return installed;
    } catch (e) {
      _appendAdbLog('✕ Lỗi build APK: $e');
      _setStatus(false, 'Lỗi build APK: $e');
      return false;
    } finally {
      _adbBusy = false;
      notifyListeners();
    }
  }

  void _setStatus(bool? ok, String msg) {
    _statusOk = ok;
    _statusMessage = msg;
    notifyListeners();
  }

  void _appendSerialLog(String line) {
    _serialLogs.add(line);
    if (_serialLogs.length > 400) {
      _serialLogs.removeRange(0, _serialLogs.length - 400);
    }
    notifyListeners();
  }

  void _appendFlashLog(String line) {
    _flashLogs.add(line);
    if (_flashLogs.length > 300) {
      _flashLogs.removeRange(0, _flashLogs.length - 300);
    }
    notifyListeners();
  }

  void _appendAdbLog(String line) {
    _adbLogs.add(line);
    if (_adbLogs.length > 200) {
      _adbLogs.removeRange(0, _adbLogs.length - 200);
    }
    notifyListeners();
  }

  @override
  void dispose() {
    unawaited(stopSerialMonitor());
    super.dispose();
  }
}
