import 'dart:async';
import 'dart:io';
import 'dart:math';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

import '../models/alert_item.dart';

/// Synthesizes clean 16-bit mono PCM WAV tones in pure Dart (zero external audio binary
/// dependencies) and drives looping sirens for CRITICAL / EMERGENCY with Mute-30s support.
class AlarmSoundService extends ChangeNotifier {
  static const int _sampleRate = 16000;

  bool enabled = true;
  DateTime? _mutedUntil;
  Timer? _loopTimer;
  Timer? _muteTickTimer;
  Process? _activeProcess;
  AlertPriority? _loopPriority;
  final Map<String, String> _wavPaths = {};

  bool get isTemporarilyMuted =>
      _mutedUntil != null && DateTime.now().isBefore(_mutedUntil!);

  int get muteSecondsRemaining {
    if (_mutedUntil == null) return 0;
    final rem = _mutedUntil!.difference(DateTime.now()).inSeconds;
    return rem > 0 ? rem : 0;
  }

  /// Temporarily silences CRITICAL siren for 30 seconds while keeping the red lock screen open.
  void muteTemporarily([Duration duration = const Duration(seconds: 30)]) {
    _mutedUntil = DateTime.now().add(duration);
    _killActiveProcess();
    _muteTickTimer?.cancel();
    _muteTickTimer = Timer.periodic(const Duration(seconds: 1), (t) {
      if (!isTemporarilyMuted) {
        t.cancel();
        _mutedUntil = null;
        if (_loopPriority != null && enabled) {
          unawaited(_playOnce(_loopPriority!, isAllClear: false));
        }
      }
      notifyListeners();
    });
    notifyListeners();
  }

  void clearMute() {
    _mutedUntil = null;
    _muteTickTimer?.cancel();
    notifyListeners();
  }

  Future<void> playForAlert(AlertItem alert) async {
    if (!enabled) return;
    if (alert.isAllClear) {
      stopLoop();
      await _playOnce(AlertPriority.info, isAllClear: true);
      return;
    }
    if (alert.priority == AlertPriority.critical || alert.priority == AlertPriority.emergency) {
      startLoop(alert.priority);
    } else if (alert.priority == AlertPriority.warning) {
      await _playOnce(AlertPriority.warning, isAllClear: false);
    } else {
      await _playOnce(AlertPriority.info, isAllClear: false);
    }
  }

  void startLoop(AlertPriority priority) {
    if (_loopPriority == priority && _loopTimer != null) return;
    stopLoop();
    _loopPriority = priority;
    if (!isTemporarilyMuted && enabled) {
      unawaited(_playOnce(priority, isAllClear: false));
    }
    final period = priority == AlertPriority.critical
        ? const Duration(milliseconds: 2200)
        : const Duration(milliseconds: 3500);
    _loopTimer = Timer.periodic(period, (_) {
      if (enabled && !isTemporarilyMuted && _loopPriority != null) {
        unawaited(_playOnce(_loopPriority!, isAllClear: false));
      }
    });
    notifyListeners();
  }

  void stopLoop() {
    _loopTimer?.cancel();
    _loopTimer = null;
    _loopPriority = null;
    clearMute();
    _killActiveProcess();
    notifyListeners();
  }

  Future<void> _playOnce(AlertPriority priority, {required bool isAllClear}) async {
    if (!enabled) return;
    if (Platform.isAndroid || Platform.isIOS) {
      if (priority == AlertPriority.critical || priority == AlertPriority.emergency) {
        await HapticFeedback.heavyImpact();
      }
      await SystemSound.play(SystemSoundType.alert);
      return;
    }
    try {
      final wavPath = await _ensureWav(priority, isAllClear: isAllClear);
      _killActiveProcess();
      if (Platform.isMacOS) {
        _activeProcess = await Process.start('afplay', [wavPath]);
      } else if (Platform.isWindows) {
        final escaped = wavPath.replaceAll("'", "''");
        _activeProcess = await Process.start(
          'powershell',
          ['-NoProfile', '-Command', "(New-Object Media.SoundPlayer '$escaped').PlaySync()"],
        );
      } else if (Platform.isLinux) {
        _activeProcess = await Process.start('aplay', ['-q', wavPath]);
      }
    } catch (_) {
      // Best-effort audio; never crash UI if audio device unavailable
    }
  }

  void _killActiveProcess() {
    try {
      _activeProcess?.kill();
    } catch (_) {}
    _activeProcess = null;
  }

  Future<String> _ensureWav(AlertPriority priority, {required bool isAllClear}) async {
    final key = isAllClear ? 'all_clear' : priority.wire.toLowerCase();
    final existing = _wavPaths[key];
    if (existing != null && await File(existing).exists()) return existing;
    final dir = await getTemporaryDirectory();
    final path = p.join(dir.path, 'aegis_alarm_$key.wav');
    final bytes = buildWavBytes(priority, isAllClear: isAllClear);
    await File(path).writeAsBytes(bytes, flush: true);
    _wavPaths[key] = path;
    return path;
  }

  /// Generates a valid RIFF/WAVE 16-bit mono PCM byte array (pure Dart, unit-testable).
  static Uint8List buildWavBytes(AlertPriority priority, {bool isAllClear = false}) {
    final samples = <int>[];
    if (isAllClear) {
      samples.addAll(_tone(587.33, 140, 0.30));
      samples.addAll(_silence(40));
      samples.addAll(_tone(880.00, 220, 0.32));
    } else if (priority == AlertPriority.critical) {
      for (var i = 0; i < 3; i++) {
        samples.addAll(_tone(920.0, 180, 0.45));
        samples.addAll(_silence(50));
        samples.addAll(_tone(1240.0, 200, 0.45));
        samples.addAll(_silence(90));
      }
    } else if (priority == AlertPriority.emergency) {
      for (var i = 0; i < 2; i++) {
        samples.addAll(_tone(840.0, 220, 0.38));
        samples.addAll(_silence(100));
      }
    } else if (priority == AlertPriority.warning) {
      samples.addAll(_tone(660.0, 180, 0.28));
      samples.addAll(_silence(70));
      samples.addAll(_tone(660.0, 180, 0.28));
    } else {
      samples.addAll(_tone(784.0, 140, 0.22));
    }

    final dataBytes = samples.length * 2;
    final out = ByteData(44 + dataBytes);
    void writeAscii(int offset, String s) {
      for (var i = 0; i < s.length; i++) {
        out.setUint8(offset + i, s.codeUnitAt(i));
      }
    }

    writeAscii(0, 'RIFF');
    out.setUint32(4, 36 + dataBytes, Endian.little);
    writeAscii(8, 'WAVE');
    writeAscii(12, 'fmt ');
    out.setUint32(16, 16, Endian.little);
    out.setUint16(20, 1, Endian.little); // PCM
    out.setUint16(22, 1, Endian.little); // mono
    out.setUint32(24, _sampleRate, Endian.little);
    out.setUint32(28, _sampleRate * 2, Endian.little);
    out.setUint16(32, 2, Endian.little);
    out.setUint16(34, 16, Endian.little);
    writeAscii(36, 'data');
    out.setUint32(40, dataBytes, Endian.little);
    for (var i = 0; i < samples.length; i++) {
      out.setInt16(44 + i * 2, samples[i], Endian.little);
    }
    return out.buffer.asUint8List();
  }

  static List<int> _tone(double freqHz, int durationMs, double amp) {
    final count = (_sampleRate * durationMs / 1000).round();
    final fade = min(count ~/ 6, (_sampleRate * 0.015).round());
    return List<int>.generate(count, (i) {
      var env = 1.0;
      if (fade > 0 && i < fade) env = i / fade;
      if (fade > 0 && i > count - fade) env = (count - i) / fade;
      return (sin(2 * pi * freqHz * i / _sampleRate) * amp * env * 32767).round().clamp(-32768, 32767);
    });
  }

  static List<int> _silence(int durationMs) =>
      List<int>.filled((_sampleRate * durationMs / 1000).round(), 0);

  @override
  void dispose() {
    stopLoop();
    super.dispose();
  }
}
