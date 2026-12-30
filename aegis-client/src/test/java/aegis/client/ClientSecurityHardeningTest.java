package aegis.client;

import aegis.networklab.DiscoveryClient;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static aegis.client.TestUtil.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * TDD security hardening tests for aegis-client (CLI-01, CLI-04, CLI-06, CLI-07, CLI-10, CLI-11).
 */
@Timeout(60)
class ClientSecurityHardeningTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @TempDir Path tmp;

  // ---- CLI-04: RuntimeException in EndpointSupplier must not kill controller thread ----

  @Test
  void cli04RuntimeExceptionInEndpointSupplierDoesNotKillControllerThread() throws Exception {
    try (TestServer srv = new TestServer(TestServer.pushScript(List.of(), List.of(), false))) {
      AtomicInteger calls = new AtomicInteger();
      ClientConfig cfg = new ClientConfig("auto", srv.port(), "DEV-RT-1", "USER-1", "simulation-secret",
          tmp.resolve("unused.p12"), "changeit", tmp.resolve("inbox-rt.db"), false, 5, 10, 10_000);
      try (InboxStore inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId())) {
        ClientEngineTest.RecordingListener listener = new ClientEngineTest.RecordingListener();
        try (AlertClientEngine engine = new AlertClientEngine(
            cfg, inbox, Socket::new,
            () -> {
              if (calls.incrementAndGet() == 1) {
                throw new NullPointerException("simulated runtime failure from peer cert parsing");
              }
              return new AlertClientEngine.Endpoint("127.0.0.1", srv.port());
            },
            Thread::sleep, Clock.systemUTC(), new Random(1), listener)) {
          engine.start();
          await("controller survives RuntimeException and connects on retry", 10_000, engine::isOnline);
          assertTrue(calls.get() >= 2);
          assertTrue(listener.errors.stream().anyMatch(e -> e.contains("simulated runtime failure")),
              "runtime error should be reported: " + listener.errors);
        }
      }
    }
  }

  // ---- CLI-11: AUTH_RESULT fails closed when 'ok' is missing or non-boolean ----

  @Test
  void cli11AlertClientEngineFailsClosedWhenAuthResultOmitsOk() throws Exception {
    try (TestServer srv = new TestServer((idx, s) -> {
      Envelope hello = s.read();
      ObjectNode sh = MAPPER.createObjectNode()
          .put("version", Protocol.VERSION).put("serverId", "SRV-1");
      sh.putArray("supportedVersions").add(Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);
      Envelope auth = s.read();
      // Malformed AUTH_RESULT: omits boolean "ok"
      s.write("AUTH_RESULT", auth.messageId(), MAPPER.createObjectNode().put("note", "no ok field"));
    })) {
      ClientConfig cfg = new ClientConfig("127.0.0.1", srv.port(), "DEV-NO-OK", "USER-1", "secret",
          tmp.resolve("unused.p12"), "changeit", tmp.resolve("inbox-no-ok.db"), false, 4, 10, 10_000);
      try (InboxStore inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId())) {
        ClientEngineTest.RecordingListener listener = new ClientEngineTest.RecordingListener();
        try (AlertClientEngine engine = new AlertClientEngine(
            cfg, inbox, Socket::new, Thread::sleep, Clock.systemUTC(), new Random(1), listener)) {
          engine.start();
          await("missing ok must fail closed immediately", 10_000,
              () -> engine.state() == AlertClientEngine.State.FAILED);
          assertFalse(listener.states.contains(AlertClientEngine.State.ONLINE));
          assertEquals(1, srv.connections.get(), "fail-closed auth rejection must not retry");
        }
      }
    }
  }

  // ---- CLI-11: Stage-2 operational socket enforces peer certificate CN == serverId ----

  @Test
  void cli11Stage2SocketsEnforcePeerCertCnMatchesDiscoveredServerId() throws Exception {
    String san = "dns:AEGIS-BLD-A,dns:localhost,ip:127.0.0.1";
    TestUtil.CaPki pki = TestUtil.generateCaPki(tmp.resolve("cn-stage2"), "AEGIS-BLD-A", san, "dev01");
    Path wrongCnKs = TestUtil.signLeafKeystore(
        tmp.resolve("cn-stage2"), "wrong-cn",
        pki.caKeystore(), pki.caCert(), pki.password(),
        "OTHER-SERVER", "serverAuth", san);
    SSLContext wrongCnCtx = TlsSupport.serverContext(wrongCnKs, pki.password());
    SSLContext clientCtx = TlsSupport.clientContext(pki.truststore(), pki.password());

    // Server presents cert with CN=OTHER-SERVER, valid SAN=127.0.0.1, but lies serverId=AEGIS-BLD-A in SERVER_HELLO
    try (TestServer lyingSrv = new TestServer(TestServer.pushScript(List.of(), List.of(), false), wrongCnCtx)) {
      lyingSrv.serverId = "AEGIS-BLD-A";

      // 1. AlertClientEngine rejects Stage-2 CN mismatch
      ClientConfig cfg = new ClientConfig("auto", lyingSrv.port(), "DEV-CN-1", "USER-1", "secret",
          pki.truststore(), pki.password(), tmp.resolve("inbox-cn.db"), false, 2, 10, 10_000);
      try (InboxStore inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId())) {
        ClientEngineTest.RecordingListener listener = new ClientEngineTest.RecordingListener();
        try (AlertClientEngine engine = new AlertClientEngine(
            cfg, inbox,
            (h, p) -> TlsSupport.createVerifiedSocket(clientCtx, h, p, 5000),
            () -> new AlertClientEngine.Endpoint("127.0.0.1", lyingSrv.port(), "AEGIS-BLD-A", "nonce-cn-1"),
            Thread::sleep, Clock.systemUTC(), new Random(1), listener)) {
          engine.start();
          await("engine fails on Stage-2 CN mismatch", 10_000,
              () -> engine.state() == AlertClientEngine.State.FAILED);
          assertFalse(listener.states.contains(AlertClientEngine.State.ONLINE));
          assertTrue(listener.errors.stream().anyMatch(e -> e.contains("CN")),
              "expected CN mismatch error: " + listener.errors);
        }
      }

      // 2. OperatorSession rejects Stage-2 CN mismatch
      TrustedDiscovery.EndpointResolver spoofedStage2 = ctx ->
          new DiscoveryClient.TrustedServer("127.0.0.1", lyingSrv.port(), "AEGIS-BLD-A", "nonce-cn-2");
      IOException opEx = assertThrows(IOException.class, () -> {
        try (OperatorSession ignored = OperatorSession.connect(
            "auto", 1, pki.truststore(), pki.password(), null, null, "admin", "secret", spoofedStage2)) {
          // must fail Stage-2 CN check
        }
      });
      assertTrue(opEx.getMessage().contains("CN"), opEx.getMessage());
    }
  }

  // ---- CLI-11: OperatorSession & OperatorCli validate SERVER_HELLO before sending AUTH_OPERATOR ----

  @Test
  void cli11OperatorSessionAndCliRejectNonServerHelloBeforeSendingPassword() throws Exception {
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp.resolve("bad-hello"));
    SSLContext serverCtx = TlsSupport.serverContext(tls.keystore(), tls.password());
    AtomicInteger authFramesSeen = new AtomicInteger();

    try (SSLServerSocket ss = (SSLServerSocket) serverCtx.getServerSocketFactory()
        .createServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
      Thread t = new Thread(() -> {
        FrameCodec codec = new FrameCodecImpl(MAPPER);
        for (int i = 0; i < 2; i++) {
          try (SSLSocket s = (SSLSocket) ss.accept()) {
            s.setSoTimeout(3000);
            Envelope hello = codec.readFrame(s.getInputStream());
            // Reply with ERROR instead of SERVER_HELLO
            codec.writeFrame(s.getOutputStream(), new Envelope(Protocol.VERSION, "ERROR",
                "srv-" + UUID.randomUUID(), hello.messageId(), Instant.now().toString(),
                MAPPER.createObjectNode().put("code", "BUSY").put("message", "not ready")));
            // If client foolishly proceeds to send AUTH_OPERATOR, count it!
            try {
              Envelope next = codec.readFrame(s.getInputStream());
              if ("AUTH_OPERATOR".equals(next.type())) authFramesSeen.incrementAndGet();
            } catch (Exception ignored) { }
          } catch (Exception ignored) { }
        }
      });
      t.setDaemon(true);
      t.start();

      assertThrows(IOException.class, () -> {
        try (OperatorSession ignored = OperatorSession.connect(
            "127.0.0.1", ss.getLocalPort(), tls.truststore(), tls.password(), "admin", "top-secret")) {
          // must fail before sending AUTH_OPERATOR
        }
      });

      ByteArrayOutputStream cliOut = new ByteArrayOutputStream();
      int exit = OperatorCli.run(new String[]{
          "status", "ALT-1", "--user", "admin",
          "--host", "127.0.0.1", "--port", Integer.toString(ss.getLocalPort()),
          "--truststore", tls.truststore().toString(), "--truststore-password", tls.password()
      }, Map.of("AEGIS_PASSWORD", "top-secret"), new PrintStream(cliOut, true, StandardCharsets.UTF_8));
      assertEquals(1, exit);
      t.join(3000);
      assertEquals(0, authFramesSeen.get(), "must NOT send AUTH_OPERATOR password after non-SERVER_HELLO reply");
    }
  }

  // ---- CLI-10: OperatorSession dead-connection heartbeat watchdog & request timeout teardown ----

  @Test
  void cli10OperatorSessionDetectsSilentDeadLinkViaWatchdogAndRequestTimeout() throws Exception {
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp.resolve("op-watchdog"));
    SSLContext serverCtx = TlsSupport.serverContext(tls.keystore(), tls.password());

    // 1. Silent server advertising 150ms heartbeat -> watchdog fires within ~3 x 150ms
    try (TestServer silent = new TestServer((idx, s) -> {
      Envelope hello = s.read();
      ObjectNode sh = MAPPER.createObjectNode()
          .put("version", Protocol.VERSION).put("serverId", "SILENT-SRV").put("heartbeatIntervalMs", 150);
      sh.putArray("supportedVersions").add(Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);
      Envelope auth = s.read();
      s.write("AUTH_RESULT", auth.messageId(), MAPPER.createObjectNode()
          .put("ok", true).put("userId", "u-1").put("role", "SYSTEM_ADMIN").put("heartbeatIntervalMs", 150));
      // Swallow everything, never send HEARTBEAT_ACK or frames
      while (!s.socket.isClosed()) { s.read(); }
    }, serverCtx)) {
      CountDownLatch disconnected = new CountDownLatch(1);
      AtomicReference<String> reason = new AtomicReference<>();
      try (OperatorSession op = OperatorSession.connect(
          "127.0.0.1", silent.port(), tls.truststore(), tls.password(), "admin", "secret")) {
        op.setDisconnectListener((r, c) -> { reason.set(r); disconnected.countDown(); });
        assertTrue(disconnected.await(5, TimeUnit.SECONDS),
            "OperatorSession watchdog must detect silent half-open link");
        assertFalse(op.isOpen());
        assertNotNull(reason.get());
      }
    }

    // 2. Request timeout tears down unresponsive session and fires disconnect listener
    try (TestServer hungReq = new TestServer((idx, s) -> {
      Envelope hello = s.read();
      ObjectNode sh = MAPPER.createObjectNode()
          .put("version", Protocol.VERSION).put("serverId", "HUNG-SRV").put("heartbeatIntervalMs", 10_000);
      sh.putArray("supportedVersions").add(Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);
      Envelope auth = s.read();
      s.write("AUTH_RESULT", auth.messageId(), MAPPER.createObjectNode()
          .put("ok", true).put("userId", "u-1").put("role", "SYSTEM_ADMIN").put("heartbeatIntervalMs", 10_000));
      while (!s.socket.isClosed()) { s.read(); } // never answer TEMPLATE_LIST
    }, serverCtx)) {
      CountDownLatch disconnected = new CountDownLatch(1);
      try (OperatorSession op = OperatorSession.connect(
          "127.0.0.1", hungReq.port(), tls.truststore(), tls.password(), "admin", "secret")) {
        op.setDisconnectListener((r, c) -> disconnected.countDown());
        assertThrows(IOException.class,
            () -> op.request("TEMPLATE_LIST", MAPPER.createObjectNode(), 1L));
        assertTrue(disconnected.await(3, TimeUnit.SECONDS),
            "request timeout must tear down session and notify DisconnectListener");
        assertFalse(op.isOpen());
      }
    }
  }

  // ---- CLI-07: Env var fallbacks & explicit clientKeystorePassword requirement ----

  @Test
  void cli07ConfigsSupportEnvSecretsAndRequireExplicitClientKeystorePassword() {
    // ClientConfig env vars
    ClientConfig cc = ClientConfig.fromArgs(new String[0], Map.of(
        "AEGIS_DEVICE_SECRET", "env-dev-secret",
        "AEGIS_TRUSTSTORE_PASSWORD", "env-ts-pass",
        "AEGIS_CLIENT_KEYSTORE", "/tmp/c.p12",
        "AEGIS_CLIENT_KEYPASS", "env-c-pass"));
    assertEquals("env-dev-secret", cc.deviceSecret());
    assertEquals("env-ts-pass", cc.truststorePassword());
    assertEquals(Path.of("/tmp/c.p12"), cc.clientKeystore());
    assertEquals("env-c-pass", cc.clientKeystorePassword());

    // ClientConfig rejects clientKeystore without clientKeystorePassword (no silent fallback)
    assertThrows(IllegalArgumentException.class, () -> ClientConfig.fromArgs(
        new String[]{"--client-keystore", "/tmp/c.p12"}, Map.of()));

    // OperatorApp env vars (AEGIS_PASSWORD, AEGIS_TRUSTSTORE_PASSWORD)
    OperatorApp.LaunchArgs opArgs = OperatorApp.parseLaunchArgs(List.of(), Map.of(
        "AEGIS_PASSWORD", "env-op-pw",
        "AEGIS_TRUSTSTORE_PASSWORD", "env-op-ts"));
    assertEquals("env-op-pw", opArgs.password());
    assertEquals("env-op-ts", opArgs.truststorePassword());

    // OperatorSession rejects clientKeystore without clientKeystorePassword
    assertThrows(IOException.class, () -> OperatorSession.connect(
        "127.0.0.1", 9443, tmp.resolve("ts.p12"), "ts-pass",
        tmp.resolve("client.p12"), null, "admin", "pw"));

    // OperatorCli rejects --client-keystore without --client-keypass / AEGIS_CLIENT_KEYPASS (exit 2)
    ByteArrayOutputStream cliOut = new ByteArrayOutputStream();
    int exit = OperatorCli.run(new String[]{
        "status", "ALT-1", "--user", "admin", "--client-keystore", "/tmp/c.p12"
    }, Map.of("AEGIS_PASSWORD", "pw"), new PrintStream(cliOut, true, StandardCharsets.UTF_8));
    assertEquals(2, exit, "missing client-keypass must fail fast with exit 2: " + cliOut);
  }

  // ---- CLI-06: Magic Link defaults to https:// for non-loopback hosts & clipboard auto-clear ----

  @Test
  void cli06MagicLinkDefaultsToHttpsForNonLoopbackAndSupportsExplicitScheme() {
    assertEquals(
        "https://192.168.1.50:9445/client#device=DEV-1&secret=MySec",
        OperatorSession.buildWebClientMagicLink("192.168.1.50", 9445, "DEV-1", "MySec"));
    assertEquals(
        "http://192.168.1.50:9445/client#device=DEV-1&secret=MySec",
        OperatorSession.buildWebClientMagicLink("http", "192.168.1.50", 9445, "DEV-1", "MySec"));
    assertEquals(
        "https://127.0.0.1:9445/client#device=DEV-1",
        OperatorSession.buildWebClientMagicLink("https", "127.0.0.1", 9445, "DEV-1", null));
    assertEquals(
        "http://127.0.0.1:9445/client#device=DEV-1&secret=MySec",
        OperatorSession.buildWebClientMagicLink("127.0.0.1", 9445, "DEV-1", "MySec"));
    assertEquals(
        "http://127.0.1.1:9445/client#device=DEV-1",
        OperatorSession.buildWebClientMagicLink("127.0.1.1", 9445, "DEV-1", null));
    assertEquals(
        "http://localhost:9445/client#device=DEV-1",
        OperatorSession.buildWebClientMagicLink("localhost", 9445, "DEV-1", null));
    assertEquals(
        "http://[::1]:9445/client#device=DEV-1",
        OperatorSession.buildWebClientMagicLink("::1", 9445, "DEV-1", null));
    assertEquals(
        "https://127.evil.com:9445/client#device=DEV-1&secret=MySec",
        OperatorSession.buildWebClientMagicLink("127.evil.com", 9445, "DEV-1", "MySec"));
    assertEquals(
        "https://127.0.0.1.evil.com:9445/client#device=DEV-1",
        OperatorSession.buildWebClientMagicLink("127.0.0.1.evil.com", 9445, "DEV-1", null));
    assertEquals(
        "https://127.0.0.999:9445/client#device=DEV-1",
        OperatorSession.buildWebClientMagicLink("127.0.0.999", 9445, "DEV-1", null));
    assertThrows(IllegalArgumentException.class,
        () -> OperatorSession.buildWebClientMagicLink("javascript", "192.168.1.50", 9445, "DEV-1", null));

    // Clipboard auto-clear helper wipes only if secret is still unchanged in clipboard
    assertEquals(45_000L, OperatorApp.CLIPBOARD_AUTO_CLEAR_MS);
    AtomicReference<String> clip = new AtomicReference<>("one-time-secret-xyz");
    assertTrue(OperatorApp.clearClipboardIfUnchanged("one-time-secret-xyz", clip::get, () -> clip.set("")));
    assertEquals("", clip.get());

    clip.set("user-copied-something-else");
    assertFalse(OperatorApp.clearClipboardIfUnchanged("one-time-secret-xyz", clip::get, () -> clip.set("")));
    assertEquals("user-copied-something-else", clip.get());
  }

  // ---- CLI-01 / CLI-10: Resilient indefinite reconnect survives > retryMaxAttempts transient failures ----

  @Test
  void cli01IndefiniteReconnectSurvivesBeyondFourFailedDiscoveryAttempts() throws Exception {
    try (TestServer srv = new TestServer(TestServer.pushScript(List.of(), List.of(), false))) {
      AtomicInteger calls = new AtomicInteger();
      ClientConfig cfg = new ClientConfig("auto", srv.port(), "DEV-RES-1", "USER-1", "simulation-secret",
          tmp.resolve("unused.p12"), "changeit", tmp.resolve("inbox-res.db"), false, 4, 5, 10_000);
      try (InboxStore inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId())) {
        ClientEngineTest.RecordingListener listener = new ClientEngineTest.RecordingListener();
        try (AlertClientEngine engine = new AlertClientEngine(
            cfg, inbox, Socket::new,
            () -> {
              if (calls.incrementAndGet() <= 6) {
                throw new IOException("spoofed UDP discovery rejected #" + calls.get());
              }
              return new AlertClientEngine.Endpoint("127.0.0.1", srv.port());
            },
            Thread::sleep, Clock.systemUTC(), new Random(1), listener, true)) {
          engine.start();
          await("indefinite reconnect survives 6 discovery failures and comes ONLINE", 10_000, engine::isOnline);
          assertTrue(calls.get() >= 7);
          assertFalse(listener.states.contains(AlertClientEngine.State.FAILED));
        }
      }
    }
  }
}
