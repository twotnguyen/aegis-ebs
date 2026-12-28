import 'dart:async';
import 'dart:io';
import 'dart:typed_data';

import 'ebsp_tls_client.dart';
import 'udp_discovery.dart';

enum StepStatus { pending, running, passed, failed, skipped }

class ConnectionCheckStep {
  const ConnectionCheckStep({
    required this.key,
    required this.title,
    required this.status,
    required this.detail,
    this.durationMs,
  });

  final String key;
  final String title;
  final StepStatus status;
  final String detail;
  final int? durationMs;
}

class ConnectionTestResult {
  const ConnectionTestResult({
    required this.ok,
    required this.resolvedHost,
    required this.port,
    required this.steps,
    this.serverId,
    this.serverTime,
    this.rttMs,
    this.locationSummary,
    this.roleSummary,
  });

  final bool ok;
  final String resolvedHost;
  final int port;
  final List<ConnectionCheckStep> steps;
  final String? serverId;
  final String? serverTime;
  final int? rttMs;
  final String? locationSummary;
  final String? roleSummary;
}

/// 4-step live Connection Tester for switching between Home Wi-Fi, School Hotspot, or LAN IPs:
/// 1. TCP Reachability (`host:port`)
/// 2. TLS 1.3 + Internal Root CA (`aegis-ca.crt`) + SAN verification
/// 3. EBSP/2.0 `HELLO → SERVER_HELLO` (`nonce` + `serverId` + RTT ms)
/// 4. Optional identity verification (`AUTH_DEVICE` or `AUTH_OPERATOR`)
class ConnectionTester {
  static Future<ConnectionTestResult> run({
    required String host,
    required int port,
    required Uint8List caPemBytes,
    bool autoDiscover = false,
    String? deviceCode,
    String? deviceSecret,
    String? operatorUser,
    String? operatorPassword,
    void Function(List<ConnectionCheckStep> progress)? onProgress,
  }) async {
    final steps = <ConnectionCheckStep>[
      const ConnectionCheckStep(
        key: 'tcp',
        title: '1. Kiểm tra kết nối TCP',
        status: StepStatus.pending,
        detail: 'Chờ kiểm tra...',
      ),
      const ConnectionCheckStep(
        key: 'tls',
        title: '2. Xác thực TLS & Internal Root CA',
        status: StepStatus.pending,
        detail: 'Chờ kiểm tra...',
      ),
      const ConnectionCheckStep(
        key: 'hello',
        title: '3. Bắt tay EBSP/2.0 (HELLO / nonce)',
        status: StepStatus.pending,
        detail: 'Chờ kiểm tra...',
      ),
      const ConnectionCheckStep(
        key: 'auth',
        title: '4. Kiểm tra xác thực thiết bị / tài khoản',
        status: StepStatus.pending,
        detail: 'Chờ kiểm tra...',
      ),
    ];

    void emit() => onProgress?.call(List<ConnectionCheckStep>.unmodifiable(steps));

    var targetHost = host.trim();
    var targetPort = port;
    String? expectedServerId;
    String? discoveryNonce;

    // Optional Stage 0: UDP LAN auto-discovery when host == 'auto' or autoDiscover == true
    if (autoDiscover || targetHost.toLowerCase() == 'auto' || targetHost.isEmpty) {
      steps[0] = const ConnectionCheckStep(
        key: 'tcp',
        title: '1. Quét UDP :9999 & kiểm tra TCP',
        status: StepStatus.running,
        detail: 'Đang quét tìm AEGIS-EBS Server trên mạng LAN...',
      );
      emit();
      final discovered = await UdpDiscoveryService.scanLan();
      if (discovered.isEmpty) {
        steps[0] = const ConnectionCheckStep(
          key: 'tcp',
          title: '1. Quét UDP :9999 & kiểm tra TCP',
          status: StepStatus.failed,
          detail: 'Không tìm thấy server qua UDP :9999. Hãy nhập trực tiếp IP của máy Mac Server hoặc đảm bảo đang chung Wi-Fi/Hotspot.',
        );
        emit();
        return ConnectionTestResult(ok: false, resolvedHost: targetHost, port: targetPort, steps: steps);
      }
      targetHost = discovered.first.serverHost;
      targetPort = discovered.first.tlsPort;
      expectedServerId = discovered.first.serverId;
      discoveryNonce = discovered.first.nonce;
    }

    // Step 1: Raw TCP connect test
    steps[0] = ConnectionCheckStep(
      key: 'tcp',
      title: '1. Kiểm tra kết nối TCP',
      status: StepStatus.running,
      detail: 'Đang kết nối tới $targetHost:$targetPort...',
    );
    emit();
    final tcpSw = Stopwatch()..start();
    try {
      final raw = await Socket.connect(targetHost, targetPort, timeout: const Duration(seconds: 4));
      tcpSw.stop();
      raw.destroy();
      steps[0] = ConnectionCheckStep(
        key: 'tcp',
        title: '1. Kiểm tra kết nối TCP',
        status: StepStatus.passed,
        detail: 'Thông mạng tới $targetHost:$targetPort (${tcpSw.elapsedMilliseconds} ms).',
        durationMs: tcpSw.elapsedMilliseconds,
      );
      emit();
    } catch (e) {
      tcpSw.stop();
      steps[0] = ConnectionCheckStep(
        key: 'tcp',
        title: '1. Kiểm tra kết nối TCP',
        status: StepStatus.failed,
        detail: 'Không tới được $targetHost:$targetPort. Kiểm tra server đã chạy chưa, firewall Mac, hoặc hai máy có chung Wi-Fi/Hotspot không ($e).',
        durationMs: tcpSw.elapsedMilliseconds,
      );
      emit();
      return ConnectionTestResult(ok: false, resolvedHost: targetHost, port: targetPort, steps: steps);
    }

    // Step 2: TLS 1.3 + Internal Root CA + SAN verification
    steps[1] = const ConnectionCheckStep(
      key: 'tls',
      title: '2. Xác thực TLS & Internal Root CA',
      status: StepStatus.running,
      detail: 'Đang kiểm tra chứng chỉ aegis-ca.crt và SAN IP...',
    );
    emit();
    final tlsSw = Stopwatch()..start();
    EbspTlsClient? client;
    try {
      client = await EbspTlsClient.connect(
        host: targetHost,
        port: targetPort,
        caPemBytes: caPemBytes,
        timeout: const Duration(seconds: 5),
      );
      tlsSw.stop();
      final subj = client.peerCertificate?.subject ?? 'CN=AEGIS-BLD-A';
      steps[1] = ConnectionCheckStep(
        key: 'tls',
        title: '2. Xác thực TLS & Internal Root CA',
        status: StepStatus.passed,
        detail: 'Hợp lệ với Internal Root CA ($subj, ${tlsSw.elapsedMilliseconds} ms).',
        durationMs: tlsSw.elapsedMilliseconds,
      );
      emit();
    } on EbspTlsException catch (e) {
      tlsSw.stop();
      final hint = e.code == 'TLS_CERT_REJECTED'
          ? '${e.message} Hãy mở tab "Máy chủ Mac" bấm "Cập nhật SAN cho IP mới" (giữ nguyên Root CA).'
          : e.message;
      steps[1] = ConnectionCheckStep(
        key: 'tls',
        title: '2. Xác thực TLS & Internal Root CA',
        status: StepStatus.failed,
        detail: hint,
        durationMs: tlsSw.elapsedMilliseconds,
      );
      emit();
      return ConnectionTestResult(ok: false, resolvedHost: targetHost, port: targetPort, steps: steps);
    }

    // Step 3: EBSP/2.0 HELLO -> SERVER_HELLO (nonce + serverId + RTT)
    steps[2] = const ConnectionCheckStep(
      key: 'hello',
      title: '3. Bắt tay EBSP/2.0 (HELLO / nonce)',
      status: StepStatus.running,
      detail: 'Đang xác minh SERVER_HELLO, nonce và serverId...',
    );
    emit();
    String? serverId;
    String? serverTime;
    int? rttMs;
    final helloSw = Stopwatch()..start();
    try {
      final hello = await client.hello(
        clientType: (operatorUser != null && operatorUser.isNotEmpty) ? 'OPERATOR' : 'DEVICE',
        deviceId: deviceCode,
        nonce: discoveryNonce,
        expectedServerId: expectedServerId,
      );
      helloSw.stop();
      rttMs = helloSw.elapsedMilliseconds;
      serverId = hello.payload['serverId']?.toString();
      serverTime = hello.payload['serverTime']?.toString();
      steps[2] = ConnectionCheckStep(
        key: 'hello',
        title: '3. Bắt tay EBSP/2.0 (HELLO / nonce)',
        status: StepStatus.passed,
        detail: 'Khớp serverId=$serverId · nonce OK · RTT $rttMs ms.',
        durationMs: rttMs,
      );
      emit();
    } catch (e) {
      helloSw.stop();
      steps[2] = ConnectionCheckStep(
        key: 'hello',
        title: '3. Bắt tay EBSP/2.0 (HELLO / nonce)',
        status: StepStatus.failed,
        detail: 'Bắt tay EBSP/2.0 thất bại: $e',
        durationMs: helloSw.elapsedMilliseconds,
      );
      await client.close();
      emit();
      return ConnectionTestResult(ok: false, resolvedHost: targetHost, port: targetPort, steps: steps);
    }

    // Step 4: Optional AUTH_DEVICE / AUTH_OPERATOR check
    String? locationSummary;
    String? roleSummary;
    final hasDeviceCreds = deviceCode != null &&
        deviceCode.trim().isNotEmpty &&
        deviceSecret != null &&
        deviceSecret.isNotEmpty;
    final hasOpCreds = operatorUser != null &&
        operatorUser.trim().isNotEmpty &&
        operatorPassword != null &&
        operatorPassword.isNotEmpty;

    if (!hasDeviceCreds && !hasOpCreds) {
      steps[3] = const ConnectionCheckStep(
        key: 'auth',
        title: '4. Kiểm tra xác thực thiết bị / tài khoản',
        status: StepStatus.skipped,
        detail: 'Bỏ qua (chưa nhập mã thiết bị / tài khoản — kênh TLS + EBSP/2.0 đã sẵn sàng).',
      );
      await client.close();
      emit();
      return ConnectionTestResult(
        ok: true,
        resolvedHost: targetHost,
        port: targetPort,
        steps: steps,
        serverId: serverId,
        serverTime: serverTime,
        rttMs: rttMs,
      );
    }

    steps[3] = const ConnectionCheckStep(
      key: 'auth',
      title: '4. Kiểm tra xác thực thiết bị / tài khoản',
      status: StepStatus.running,
      detail: 'Đang xác thực thử phiên làm việc...',
    );
    emit();
    final authSw = Stopwatch()..start();
    try {
      if (hasOpCreds) {
        final auth = await client.request('AUTH_OPERATOR', {
          'username': operatorUser.trim(),
          'password': operatorPassword,
        });
        authSw.stop();
        if (auth.payload['ok'] == true) {
          roleSummary = auth.payload['role']?.toString();
          steps[3] = ConnectionCheckStep(
            key: 'auth',
            title: '4. Kiểm tra xác thực thiết bị / tài khoản',
            status: StepStatus.passed,
            detail: 'Đăng nhập Operator "$operatorUser" hợp lệ (vai trò: $roleSummary, ${authSw.elapsedMilliseconds} ms).',
            durationMs: authSw.elapsedMilliseconds,
          );
        } else {
          final code = auth.payload['code'] ?? 'AUTH_FAILED';
          steps[3] = ConnectionCheckStep(
            key: 'auth',
            title: '4. Kiểm tra xác thực thiết bị / tài khoản',
            status: StepStatus.failed,
            detail: 'Từ chối đăng nhập Operator ($code).',
            durationMs: authSw.elapsedMilliseconds,
          );
          await client.close();
          emit();
          return ConnectionTestResult(
            ok: false,
            resolvedHost: targetHost,
            port: targetPort,
            steps: steps,
            serverId: serverId,
            serverTime: serverTime,
            rttMs: rttMs,
          );
        }
      } else {
        final auth = await client.request('AUTH_DEVICE', {
          'deviceCode': deviceCode!.trim(),
          'credential': deviceSecret!,
          'deviceId': deviceCode.trim(),
          'secret': deviceSecret,
        });
        authSw.stop();
        if (auth.payload['ok'] == true) {
          final fl = auth.payload['floorNumber'] ?? 0;
          final zc = auth.payload['zoneCode'] ?? '';
          final zl = auth.payload['zoneLabel'] ?? zc;
          locationSummary = 'Tầng $fl · $zc ($zl)';
          steps[3] = ConnectionCheckStep(
            key: 'auth',
            title: '4. Kiểm tra xác thực thiết bị / tài khoản',
            status: StepStatus.passed,
            detail: 'Thiết bị ${deviceCode.trim()} hợp lệ — $locationSummary (${authSw.elapsedMilliseconds} ms).',
            durationMs: authSw.elapsedMilliseconds,
          );
        } else {
          final code = auth.payload['code'] ?? 'AUTH_FAILED';
          steps[3] = ConnectionCheckStep(
            key: 'auth',
            title: '4. Kiểm tra xác thực thiết bị / tài khoản',
            status: StepStatus.failed,
            detail: 'Từ chối thiết bị ${deviceCode.trim()} ($code). Kiểm tra lại Device Code / Secret.',
            durationMs: authSw.elapsedMilliseconds,
          );
          await client.close();
          emit();
          return ConnectionTestResult(
            ok: false,
            resolvedHost: targetHost,
            port: targetPort,
            steps: steps,
            serverId: serverId,
            serverTime: serverTime,
            rttMs: rttMs,
          );
        }
      }
      await client.close(sendLogout: true);
      emit();
      return ConnectionTestResult(
        ok: true,
        resolvedHost: targetHost,
        port: targetPort,
        steps: steps,
        serverId: serverId,
        serverTime: serverTime,
        rttMs: rttMs,
        locationSummary: locationSummary,
        roleSummary: roleSummary,
      );
    } catch (e) {
      authSw.stop();
      steps[3] = ConnectionCheckStep(
        key: 'auth',
        title: '4. Kiểm tra xác thực thiết bị / tài khoản',
        status: StepStatus.failed,
        detail: 'Lỗi xác thực: $e',
        durationMs: authSw.elapsedMilliseconds,
      );
      await client.close();
      emit();
      return ConnectionTestResult(
        ok: false,
        resolvedHost: targetHost,
        port: targetPort,
        steps: steps,
        serverId: serverId,
        serverTime: serverTime,
        rttMs: rttMs,
      );
    }
  }
}
