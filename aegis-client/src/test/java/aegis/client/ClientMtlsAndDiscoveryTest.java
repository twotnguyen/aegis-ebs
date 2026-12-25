package aegis.client;

import aegis.networklab.CertIdentity;
import aegis.networklab.DiscoveryClient;
import aegis.networklab.DiscoveryRejectedException;
import aegis.networklab.DiscoveryServer;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TDD tests for Pillar 1 client security:
 * 1) Optional mTLS (TlsSupport 4-arg clientContext, OperatorSession, OperatorCli);
 * 2) True two-stage discoverTrusted() (CA truststore + HTTPS SAN + CN==serverId + HELLO/SERVER_HELLO nonce echo);
 * 3) Strict trust rejection (wrong CN, wrong nonce, untrusted CA) never silently bypassed.
 */
@Timeout(90)
class ClientMtlsAndDiscoveryTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @TempDir static Path tmp;
  private static TestUtil.CaPki pki;
  private static Path wrongCnServerKs;
  private static Path wrongSanServerKs;
  private static TestUtil.CaPki untrustedPki;

  @BeforeAll
  static void generatePki() throws Exception {
    String san = "dns:AEGIS-BLD-A,dns:localhost,ip:127.0.0.1";
    pki = TestUtil.generateCaPki(tmp.resolve("ca-good"), "AEGIS-BLD-A", san, "dev01");
    wrongCnServerKs = TestUtil.signLeafKeystore(
        tmp.resolve("ca-good"), "wrong-cn-server",
        pki.caKeystore(), pki.caCert(), pki.password(),
        "SPOOFED-BLD-Z", "serverAuth", san);
    wrongSanServerKs = TestUtil.signLeafKeystore(
        tmp.resolve("ca-good"), "wrong-san-server",
        pki.caKeystore(), pki.caCert(), pki.password(),
        "AEGIS-BLD-A", "serverAuth", "dns:other-building.local,ip:192.0.2.99");
    untrustedPki = TestUtil.generateCaPki(tmp.resolve("ca-other"), "AEGIS-BLD-A", san, "rogue01");
  }

  // ---- 1. mTLS Handshake Tests ----------------------------------------------

  @Test
  void mtlsHandshakeSucceedsWithCaSignedClientKeystoreAndFailsWithoutOrWithUntrusted() throws Exception {
    SSLContext serverCtx = TlsSupport.serverContext(
        pki.serverKeystore(), pki.password(), pki.truststore(), pki.password());
    SSLContext mtlsClientCtx = TlsSupport.clientContext(
        pki.truststore(), pki.password(), pki.clientKeystore(), pki.password());
    SSLContext plainClientCtx = TlsSupport.clientContext(pki.truststore(), pki.password());
    SSLContext untrustedClientCtx = TlsSupport.clientContext(
        pki.truststore(), pki.password(), untrustedPki.clientKeystore(), untrustedPki.password());

    ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor();
    try (SSLServerSocket ss = (SSLServerSocket) serverCtx.getServerSocketFactory()
        .createServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
      ss.setNeedClientAuth(true);
      int port = ss.getLocalPort();

      // (a) Client WITH CA-signed client keystore succeeds
      AtomicReference<String> observedClientCn = new AtomicReference<>();
      Future<?> srvGood = exec.submit(() -> {
        try (SSLSocket s = (SSLSocket) ss.accept()) {
          s.setSoTimeout(5000);
          s.startHandshake();
          X509Certificate leaf = (X509Certificate) s.getSession().getPeerCertificates()[0];
          observedClientCn.set(CertIdentity.commonName(leaf));
          int b = s.getInputStream().read();
          s.getOutputStream().write(b);
          s.getOutputStream().flush();
        } catch (IOException ex) {
          throw new RuntimeException(ex);
        }
      });
      try (SSLSocket c = (SSLSocket) mtlsClientCtx.getSocketFactory().createSocket("127.0.0.1", port)) {
        c.setSoTimeout(5000);
        c.startHandshake();
        c.getOutputStream().write(0x5A);
        c.getOutputStream().flush();
        assertEquals(0x5A, c.getInputStream().read());
      }
      srvGood.get(5, TimeUnit.SECONDS);
      assertEquals("dev01", observedClientCn.get(), "server must authenticate CA-signed client CN");

      // (b) Client WITHOUT client keystore MUST fail TLS handshake
      Future<Throwable> srvNoCert = exec.submit(() -> {
        try (SSLSocket s = (SSLSocket) ss.accept()) {
          s.setSoTimeout(5000);
          s.startHandshake();
          s.getInputStream().read();
          return null;
        } catch (Throwable t) {
          return t;
        }
      });
      assertThrows(IOException.class, () -> {
        try (SSLSocket c = (SSLSocket) plainClientCtx.getSocketFactory().createSocket("127.0.0.1", port)) {
          c.setSoTimeout(5000);
          c.startHandshake();
          c.getOutputStream().write(0x42);
          c.getOutputStream().flush();
          // TLS 1.3 delivers certificate_required alert on first read
          int r = c.getInputStream().read();
          if (r == -1) throw new IOException("server closed socket without accepting unauthenticated client");
        }
      }, "client without keystore must fail mTLS handshake");
      assertNotNull(srvNoCert.get(5, TimeUnit.SECONDS),
          "server with needClientAuth=true must reject client without certificate");

      // (c) Client WITH untrusted CA client keystore MUST fail TLS handshake
      Future<Throwable> srvRogue = exec.submit(() -> {
        try (SSLSocket s = (SSLSocket) ss.accept()) {
          s.setSoTimeout(5000);
          s.startHandshake();
          s.getInputStream().read();
          return null;
        } catch (Throwable t) {
          return t;
        }
      });
      assertThrows(IOException.class, () -> {
        try (SSLSocket c = (SSLSocket) untrustedClientCtx.getSocketFactory().createSocket("127.0.0.1", port)) {
          c.setSoTimeout(5000);
          c.startHandshake();
          c.getOutputStream().write(0x43);
          c.getOutputStream().flush();
          int r = c.getInputStream().read();
          if (r == -1) throw new IOException("server rejected untrusted client cert");
        }
      }, "client with cert from foreign CA must fail mTLS handshake");
      assertNotNull(srvRogue.get(5, TimeUnit.SECONDS));
    } finally {
      exec.shutdownNow();
    }
  }

  @Test
  void operatorSessionAndOperatorCliWorkWithMtlsClientKeystoreAndFailWithout() throws Exception {
    SSLContext serverCtx = TlsSupport.serverContext(
        pki.serverKeystore(), pki.password(), pki.truststore(), pki.password());
    try (OperatorMockServer srv = new OperatorMockServer(serverCtx, true, "AEGIS-BLD-A", null)) {
      // OperatorSession WITH mTLS client keystore succeeds
      try (OperatorSession op = OperatorSession.connect(
          "127.0.0.1", srv.port(), pki.truststore(), pki.password(),
          pki.clientKeystore(), pki.password(), "admin", "secret")) {
        assertEquals("SYSTEM_ADMIN", op.role());
        assertTrue(op.isOpen());
      }
      // OperatorSession WITHOUT mTLS client keystore fails
      assertThrows(IOException.class, () -> {
        try (OperatorSession ignored = OperatorSession.connect(
            "127.0.0.1", srv.port(), pki.truststore(), pki.password(),
            null, null, "admin", "secret")) {
          // should not reach here
        }
      });

      // OperatorCli WITH --client-keystore & --client-keypass succeeds
      ByteArrayOutputStream okBytes = new ByteArrayOutputStream();
      int okExit = OperatorCli.run(new String[]{
          "status", "ALT-1", "--user", "admin",
          "--host", "127.0.0.1", "--port", Integer.toString(srv.port()),
          "--truststore", pki.truststore().toString(), "--truststore-password", pki.password(),
          "--client-keystore", pki.clientKeystore().toString(), "--client-keypass", pki.password()
      }, Map.of("AEGIS_PASSWORD", "secret"), new PrintStream(okBytes, true, StandardCharsets.UTF_8));
      assertEquals(0, okExit, okBytes.toString(StandardCharsets.UTF_8));

      // OperatorCli WITH env AEGIS_CLIENT_KEYSTORE & AEGIS_CLIENT_KEYPASS succeeds
      ByteArrayOutputStream envBytes = new ByteArrayOutputStream();
      int envExit = OperatorCli.run(new String[]{
          "status", "ALT-1", "--user", "admin",
          "--host", "127.0.0.1", "--port", Integer.toString(srv.port()),
          "--truststore", pki.truststore().toString(), "--truststore-password", pki.password()
      }, Map.of(
          "AEGIS_PASSWORD", "secret",
          "AEGIS_CLIENT_KEYSTORE", pki.clientKeystore().toString(),
          "AEGIS_CLIENT_KEYPASS", pki.password()
      ), new PrintStream(envBytes, true, StandardCharsets.UTF_8));
      assertEquals(0, envExit, envBytes.toString(StandardCharsets.UTF_8));

      // OperatorCli WITHOUT client keystore fails against mTLS server
      ByteArrayOutputStream failBytes = new ByteArrayOutputStream();
      int failExit = OperatorCli.run(new String[]{
          "status", "ALT-1", "--user", "admin",
          "--host", "127.0.0.1", "--port", Integer.toString(srv.port()),
          "--truststore", pki.truststore().toString(), "--truststore-password", pki.password()
      }, Map.of("AEGIS_PASSWORD", "secret"), new PrintStream(failBytes, true, StandardCharsets.UTF_8));
      assertEquals(1, failExit, failBytes.toString(StandardCharsets.UTF_8));
    }
  }

  // ---- 2. discoverTrusted() Tests -------------------------------------------

  @Test
  void discoverTrustedHappyPathSucceedsForStandardTlsAndMtls() throws Exception {
    SSLContext serverCtx = TlsSupport.serverContext(
        pki.serverKeystore(), pki.password(), pki.truststore(), pki.password());
    SSLContext clientCtx = TlsSupport.clientContext(pki.truststore(), pki.password());
    SSLContext mtlsClientCtx = TlsSupport.clientContext(
        pki.truststore(), pki.password(), pki.clientKeystore(), pki.password());

    // Standard server-auth TLS discovery
    try (OperatorMockServer srv = new OperatorMockServer(serverCtx, false, "AEGIS-BLD-A", null);
         DiscoveryServer disc = new DiscoveryServer(
             new DiscoveryServer.Config(0, "127.0.0.1", srv.port(), "AEGIS-BLD-A"))) {
      disc.start();
      TrustedDiscovery.EndpointResolver resolver =
          TrustedDiscovery.unicastOrBroadcast("127.0.0.1", disc.port(), 2000, null);
      DiscoveryClient.TrustedServer trusted = resolver.resolve(clientCtx);
      assertEquals("127.0.0.1", trusted.serverHost());
      assertEquals(srv.port(), trusted.tlsPort());
      assertEquals("AEGIS-BLD-A", trusted.serverId());
      assertNotNull(trusted.nonce());
      assertFalse(trusted.nonce().isBlank());
    }

    // mTLS discovery against setNeedClientAuth(true) server
    try (OperatorMockServer srv = new OperatorMockServer(serverCtx, true, "AEGIS-BLD-A", null);
         DiscoveryServer disc = new DiscoveryServer(
             new DiscoveryServer.Config(0, "127.0.0.1", srv.port(), "AEGIS-BLD-A"))) {
      disc.start();
      TrustedDiscovery.EndpointResolver resolver =
          TrustedDiscovery.unicastOrBroadcast("127.0.0.1", disc.port(), 2000, null);
      DiscoveryClient.TrustedServer trusted = resolver.resolve(mtlsClientCtx);
      assertEquals("AEGIS-BLD-A", trusted.serverId());
      assertEquals(srv.port(), trusted.tlsPort());
    }
  }

  @Test
  void discoverTrustedRejectsWrongCnCertificateEvenWhenSignedByTrustedCa() throws Exception {
    SSLContext wrongCnCtx = TlsSupport.serverContext(wrongCnServerKs, pki.password());
    SSLContext clientCtx = TlsSupport.clientContext(pki.truststore(), pki.password());

    try (OperatorMockServer srv = new OperatorMockServer(wrongCnCtx, false, "AEGIS-BLD-A", null);
         DiscoveryServer disc = new DiscoveryServer(
             new DiscoveryServer.Config(0, "127.0.0.1", srv.port(), "AEGIS-BLD-A"))) {
      disc.start();
      TrustedDiscovery.EndpointResolver resolver =
          TrustedDiscovery.unicastOrBroadcast("127.0.0.1", disc.port(), 2000, null);
      DiscoveryRejectedException ex = assertThrows(
          DiscoveryRejectedException.class, () -> resolver.resolve(clientCtx));
      assertFalse(TrustedDiscovery.isTimeoutWithoutReply(ex),
          "CN mismatch must never be treated as a timeout: " + ex.getMessage());
      assertTrue(ex.getMessage().contains("CN"), ex.getMessage());
    }
  }

  @Test
  void discoverTrustedRejectsWrongNonceEchoInServerHello() throws Exception {
    SSLContext serverCtx = TlsSupport.serverContext(pki.serverKeystore(), pki.password());
    SSLContext clientCtx = TlsSupport.clientContext(pki.truststore(), pki.password());

    try (OperatorMockServer srv = new OperatorMockServer(
             serverCtx, false, "AEGIS-BLD-A", "00000000deadbeef00000000deadbeef");
         DiscoveryServer disc = new DiscoveryServer(
             new DiscoveryServer.Config(0, "127.0.0.1", srv.port(), "AEGIS-BLD-A"))) {
      disc.start();
      TrustedDiscovery.EndpointResolver resolver =
          TrustedDiscovery.unicastOrBroadcast("127.0.0.1", disc.port(), 2000, null);
      DiscoveryRejectedException ex = assertThrows(
          DiscoveryRejectedException.class, () -> resolver.resolve(clientCtx));
      assertFalse(TrustedDiscovery.isTimeoutWithoutReply(ex),
          "nonce mismatch must never be treated as a timeout: " + ex.getMessage());
      assertTrue(ex.getMessage().toLowerCase().contains("nonce"), ex.getMessage());
    }
  }

  @Test
  void discoverTrustedRejectsUntrustedCertificate() throws Exception {
    SSLContext rogueCtx = TlsSupport.serverContext(untrustedPki.serverKeystore(), untrustedPki.password());
    SSLContext clientCtx = TlsSupport.clientContext(pki.truststore(), pki.password());

    try (OperatorMockServer srv = new OperatorMockServer(rogueCtx, false, "AEGIS-BLD-A", null);
         DiscoveryServer disc = new DiscoveryServer(
             new DiscoveryServer.Config(0, "127.0.0.1", srv.port(), "AEGIS-BLD-A"))) {
      disc.start();
      TrustedDiscovery.EndpointResolver resolver =
          TrustedDiscovery.unicastOrBroadcast("127.0.0.1", disc.port(), 2000, null);
      DiscoveryRejectedException ex = assertThrows(
          DiscoveryRejectedException.class, () -> resolver.resolve(clientCtx));
      assertFalse(TrustedDiscovery.isTimeoutWithoutReply(ex),
          "untrusted cert must never be treated as a timeout: " + ex.getMessage());
    }
  }

  @Test
  void operatorSessionAutoUsesDiscoverTrustedSendsNonceAndNeverBypassesRejection() throws Exception {
    SSLContext goodServerCtx = TlsSupport.serverContext(pki.serverKeystore(), pki.password());
    SSLContext wrongCnCtx = TlsSupport.serverContext(wrongCnServerKs, pki.password());

    // (a) Happy path: auto discovers via discoverTrusted and sends nonce in HELLO on real session
    try (OperatorMockServer srv = new OperatorMockServer(goodServerCtx, false, "AEGIS-BLD-A", null);
         DiscoveryServer disc = new DiscoveryServer(
             new DiscoveryServer.Config(0, "127.0.0.1", srv.port(), "AEGIS-BLD-A"))) {
      disc.start();
      TrustedDiscovery.EndpointResolver resolver =
          TrustedDiscovery.unicastOrBroadcast("127.0.0.1", disc.port(), 2000, null);
      try (OperatorSession op = OperatorSession.connect(
          "auto", 1, pki.truststore(), pki.password(), null, null, "admin", "secret", resolver)) {
        assertEquals("127.0.0.1", op.host());
        assertEquals(srv.port(), op.port());
        assertTrue(op.discoveryNote().contains("AEGIS-BLD-A"), op.discoveryNote());
        assertTrue(srv.hellos.size() >= 2, "expected discovery probe HELLO + session HELLO");
        Envelope sessionHello = srv.hellos.get(srv.hellos.size() - 1);
        assertEquals("OPERATOR", sessionHello.payload().path("clientType").asText());
        assertFalse(sessionHello.payload().path("nonce").asText("").isBlank(),
            "OperatorSession must echo discovery nonce in HELLO");
      }
    }

    // (b) Security rejection (wrong CN): MUST fail and NEVER fall back to 127.0.0.1!
    try (OperatorMockServer goodLocal = new OperatorMockServer(goodServerCtx, false, "AEGIS-BLD-A", null);
         OperatorMockServer badSrv = new OperatorMockServer(wrongCnCtx, false, "AEGIS-BLD-A", null);
         DiscoveryServer disc = new DiscoveryServer(
             new DiscoveryServer.Config(0, "127.0.0.1", badSrv.port(), "AEGIS-BLD-A"))) {
      disc.start();
      TrustedDiscovery.EndpointResolver resolver =
          TrustedDiscovery.unicastOrBroadcast("127.0.0.1", disc.port(), 2000, null);
      IOException ex = assertThrows(IOException.class, () -> {
        try (OperatorSession ignored = OperatorSession.connect(
            "auto", goodLocal.port(), pki.truststore(), pki.password(),
            null, null, "admin", "secret", resolver)) {
          // must not fall back to goodLocal!
        }
      });
      assertInstanceOf(DiscoveryRejectedException.class, ex.getCause(),
          "rejection must preserve DiscoveryRejectedException cause");
      assertEquals(0, goodLocal.hellos.size(),
          "trust rejection must NEVER fall back to 127.0.0.1");
    }

    // (c) Pure UDP timeout (no reply at all): falls back cleanly to 127.0.0.1:port
    try (OperatorMockServer localSrv = new OperatorMockServer(goodServerCtx, false, "AEGIS-BLD-A", null)) {
      TrustedDiscovery.EndpointResolver timeoutResolver = ctx -> {
        throw new DiscoveryRejectedException("no DISCOVER_EBS reply within 2500ms");
      };
      try (OperatorSession op = OperatorSession.connect(
          "auto", localSrv.port(), pki.truststore(), pki.password(),
          null, null, "admin", "secret", timeoutResolver)) {
        assertEquals("127.0.0.1", op.host());
        assertEquals(localSrv.port(), op.port());
        assertTrue(op.discoveryNote().contains("127.0.0.1"), op.discoveryNote());
      }
    }
  }

  @Test
  void clientAppAutoEndpointSupplierEnforcesDiscoverTrustedAndRejectsSpoof() throws Exception {
    SSLContext clientCtx = TlsSupport.clientContext(pki.truststore(), pki.password());
    AtomicReference<String> note = new AtomicReference<>("");

    // Happy path
    AlertClientEngine.EndpointSupplier okSupplier = ClientApp.createAutoEndpointSupplier(
        clientCtx,
        ctx -> new DiscoveryClient.TrustedServer("10.0.0.9", 9443, "AEGIS-BLD-A", "abc123"),
        note::set);
    AlertClientEngine.Endpoint ep = okSupplier.resolve();
    assertEquals("10.0.0.9", ep.host());
    assertEquals(9443, ep.port());
    assertEquals("AEGIS-BLD-A", ep.serverId());
    assertEquals("abc123", ep.nonce());
    assertTrue(note.get().contains("AEGIS-BLD-A"), note.get());

    // Spoof / trust rejection throws IOException wrapping DiscoveryRejectedException
    AlertClientEngine.EndpointSupplier rejectSupplier = ClientApp.createAutoEndpointSupplier(
        clientCtx,
        ctx -> { throw new DiscoveryRejectedException("certificate CN EVIL != expected serverId AEGIS-BLD-A"); },
        note::set);
    IOException ex = assertThrows(IOException.class, rejectSupplier::resolve);
    assertInstanceOf(DiscoveryRejectedException.class, ex.getCause());
    assertTrue(ex.getMessage().contains("EVIL"), ex.getMessage());
  }

  // ---- 3. P2-4 Hardening: Session HTTPS SAN Check & Mandatory Nonce/ServerId ----

  @Test
  void sessionSocketRejectsCertSanMismatchEvenWhenSignedByTrustedCa() throws Exception {
    SSLContext wrongSanCtx = TlsSupport.serverContext(wrongSanServerKs, pki.password());
    SSLContext clientCtx = TlsSupport.clientContext(pki.truststore(), pki.password());

    try (OperatorMockServer srv = new OperatorMockServer(wrongSanCtx, false, "AEGIS-BLD-A", null)) {
      // (a) TlsSupport.createVerifiedSocket rejects 127.0.0.1 when SAN only lists 192.0.2.99
      assertThrows(javax.net.ssl.SSLHandshakeException.class, () -> {
        try (SSLSocket s = TlsSupport.createVerifiedSocket(clientCtx, "127.0.0.1", srv.port(), 5000)) {
          s.setSoTimeout(5000);
          s.startHandshake();
        }
      }, "verified session socket must enforce HTTPS endpoint identification (SAN check)");

      // (b) OperatorSession direct connect rejects SAN mismatch
      IOException opEx = assertThrows(IOException.class, () -> {
        try (OperatorSession ignored = OperatorSession.connect(
            "127.0.0.1", srv.port(), pki.truststore(), pki.password(),
            null, null, "admin", "secret")) {
          // must fail TLS SAN check
        }
      });
      assertInstanceOf(javax.net.ssl.SSLHandshakeException.class, opEx,
          "OperatorSession must fail with SSLHandshakeException on SAN mismatch: " + opEx);

      // (c) OperatorCli direct connect rejects SAN mismatch (exit 1)
      ByteArrayOutputStream cliBytes = new ByteArrayOutputStream();
      int exit = OperatorCli.run(new String[]{
          "status", "ALT-1", "--user", "admin",
          "--host", "127.0.0.1", "--port", Integer.toString(srv.port()),
          "--truststore", pki.truststore().toString(), "--truststore-password", pki.password()
      }, Map.of("AEGIS_PASSWORD", "secret"), new PrintStream(cliBytes, true, StandardCharsets.UTF_8));
      assertEquals(1, exit, "OperatorCli must reject SAN mismatch: " + cliBytes.toString(StandardCharsets.UTF_8));
    }
  }

  @Test
  void discoveredConnectionRejectsServerHelloOmittingNonceOrServerId() throws Exception {
    SSLContext serverCtx = TlsSupport.serverContext(pki.serverKeystore(), pki.password());
    SSLContext clientCtx = TlsSupport.clientContext(pki.truststore(), pki.password());

    // (a) OperatorSession: discovered endpoint rejects SERVER_HELLO omitting nonce
    try (OperatorMockServer omitNonceSrv = new OperatorMockServer(serverCtx, false, "AEGIS-BLD-A", null, true, false)) {
      TrustedDiscovery.EndpointResolver resolver = ctx ->
          new DiscoveryClient.TrustedServer("127.0.0.1", omitNonceSrv.port(), "AEGIS-BLD-A", "nonce-abc");
      IOException ex = assertThrows(IOException.class, () -> {
        try (OperatorSession ignored = OperatorSession.connect(
            "auto", 1, pki.truststore(), pki.password(), null, null, "admin", "secret", resolver)) {
          // must reject omitted nonce
        }
      });
      assertTrue(ex.getMessage().toLowerCase().contains("nonce"), ex.getMessage());
    }

    // (b) OperatorSession: discovered endpoint rejects SERVER_HELLO omitting serverId
    try (OperatorMockServer omitIdSrv = new OperatorMockServer(serverCtx, false, "AEGIS-BLD-A", null, false, true)) {
      TrustedDiscovery.EndpointResolver resolver = ctx ->
          new DiscoveryClient.TrustedServer("127.0.0.1", omitIdSrv.port(), "AEGIS-BLD-A", "nonce-def");
      IOException ex = assertThrows(IOException.class, () -> {
        try (OperatorSession ignored = OperatorSession.connect(
            "auto", 1, pki.truststore(), pki.password(), null, null, "admin", "secret", resolver)) {
          // must reject omitted serverId
        }
      });
      assertTrue(ex.getMessage().contains("serverId"), ex.getMessage());
    }

    // (c) AlertClientEngine: discovered endpoint rejects SERVER_HELLO omitting nonce
    try (TestServer omitNonceDevSrv = new TestServer(TestServer.pushScript(List.of(), List.of(), false), serverCtx)) {
      omitNonceDevSrv.serverId = "AEGIS-BLD-A";
      omitNonceDevSrv.omitNonce = true;
      ClientConfig cfg = new ClientConfig("auto", omitNonceDevSrv.port(), "DEV-OMIT-1", "USER-1",
          "simulation-secret", pki.truststore(), pki.password(), tmp.resolve("inbox-omit-nonce.db"),
          false, 2, 10, 10_000);
      try (InboxStore inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId())) {
        ClientEngineTest.RecordingListener listener = new ClientEngineTest.RecordingListener();
        try (AlertClientEngine engine = new AlertClientEngine(
            cfg, inbox,
            (h, p) -> TlsSupport.createVerifiedSocket(clientCtx, h, p, 5000),
            () -> new AlertClientEngine.Endpoint("127.0.0.1", omitNonceDevSrv.port(), "AEGIS-BLD-A", "nonce-111"),
            Thread::sleep, java.time.Clock.systemUTC(), new java.util.Random(1), listener)) {
          engine.start();
          TestUtil.await("engine fails when SERVER_HELLO omits nonce", 15_000,
              () -> engine.state() == AlertClientEngine.State.FAILED);
          assertFalse(listener.states.contains(AlertClientEngine.State.ONLINE));
          assertTrue(listener.errors.stream().anyMatch(e -> e.toLowerCase().contains("nonce")),
              "expected nonce rejection error: " + listener.errors);
        }
      }
    }

    // (d) AlertClientEngine: discovered endpoint rejects SERVER_HELLO omitting serverId
    try (TestServer omitIdDevSrv = new TestServer(TestServer.pushScript(List.of(), List.of(), false), serverCtx)) {
      omitIdDevSrv.serverId = "AEGIS-BLD-A";
      omitIdDevSrv.omitServerId = true;
      ClientConfig cfg = new ClientConfig("auto", omitIdDevSrv.port(), "DEV-OMIT-2", "USER-1",
          "simulation-secret", pki.truststore(), pki.password(), tmp.resolve("inbox-omit-id.db"),
          false, 2, 10, 10_000);
      try (InboxStore inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId())) {
        ClientEngineTest.RecordingListener listener = new ClientEngineTest.RecordingListener();
        try (AlertClientEngine engine = new AlertClientEngine(
            cfg, inbox,
            (h, p) -> TlsSupport.createVerifiedSocket(clientCtx, h, p, 5000),
            () -> new AlertClientEngine.Endpoint("127.0.0.1", omitIdDevSrv.port(), "AEGIS-BLD-A", "nonce-222"),
            Thread::sleep, java.time.Clock.systemUTC(), new java.util.Random(1), listener)) {
          engine.start();
          TestUtil.await("engine fails when SERVER_HELLO omits serverId", 15_000,
              () -> engine.state() == AlertClientEngine.State.FAILED);
          assertFalse(listener.states.contains(AlertClientEngine.State.ONLINE));
          assertTrue(listener.errors.stream().anyMatch(e -> e.contains("serverId")),
              "expected serverId rejection error: " + listener.errors);
        }
      }
    }
  }

  // ---- Minimal TLS EBSP mock server supporting discoverTrusted + Operator ----

  private static final class OperatorMockServer implements AutoCloseable {
    private final SSLServerSocket serverSocket;
    private final ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor();
    private final FrameCodec codec = new FrameCodecImpl(MAPPER);
    final List<Envelope> hellos = new CopyOnWriteArrayList<>();

    OperatorMockServer(SSLContext sslCtx, boolean needClientAuth,
                       String serverId, String overrideNonce) throws IOException {
      this(sslCtx, needClientAuth, serverId, overrideNonce, false, false);
    }

    OperatorMockServer(SSLContext sslCtx, boolean needClientAuth,
                       String serverId, String overrideNonce,
                       boolean omitNonce, boolean omitServerId) throws IOException {
      this.serverSocket = (SSLServerSocket) sslCtx.getServerSocketFactory()
          .createServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
      this.serverSocket.setNeedClientAuth(needClientAuth);
      exec.submit(() -> {
        while (!serverSocket.isClosed()) {
          try {
            SSLSocket s = (SSLSocket) serverSocket.accept();
            exec.submit(() -> handle(s, serverId, overrideNonce, omitNonce, omitServerId));
          } catch (IOException closed) {
            return;
          }
        }
      });
    }

    int port() { return serverSocket.getLocalPort(); }

    private void handle(SSLSocket s, String serverId, String overrideNonce,
                        boolean omitNonce, boolean omitServerId) {
      try (s) {
        s.setSoTimeout(5000);
        s.startHandshake();
        while (!s.isClosed()) {
          Envelope env = codec.readFrame(s.getInputStream());
          switch (env.type()) {
            case "HELLO" -> {
              hellos.add(env);
              ObjectNode p = MAPPER.createObjectNode();
              p.put("version", Protocol.VERSION);
              if (!omitServerId && serverId != null) p.put("serverId", serverId);
              p.put("heartbeatIntervalMs", 10_000L);
              if (!omitNonce) {
                String n = overrideNonce != null ? overrideNonce : env.payload().path("nonce").asText("");
                if (!n.isBlank()) p.put("nonce", n);
              }
              reply(s, "SERVER_HELLO", env.messageId(), p);
            }
            case "AUTH_OPERATOR" -> {
              ObjectNode p = MAPPER.createObjectNode()
                  .put("ok", true)
                  .put("userId", "u-admin")
                  .put("role", "SYSTEM_ADMIN")
                  .put("heartbeatIntervalMs", 10_000L);
              reply(s, "AUTH_RESULT", env.messageId(), p);
            }
            case "ALERT_STATUS" -> {
              ObjectNode p = MAPPER.createObjectNode()
                  .put("ok", true)
                  .put("alertId", env.payload().path("alertId").asText("ALT-1"))
                  .put("revision", 1)
                  .put("state", "ACTIVE")
                  .put("targeted", 1)
                  .put("received", 1)
                  .put("userAcked", 1)
                  .put("failed", 0);
              p.putArray("unconfirmed");
              reply(s, "COMMAND_RESULT", env.messageId(), p);
            }
            default -> { /* ignore */ }
          }
        }
      } catch (Exception ignored) {
        // client closed or handshake rejected
      }
    }

    private void reply(SSLSocket s, String type, String corrId, ObjectNode payload) throws Exception {
      codec.writeFrame(s.getOutputStream(),
          new Envelope(Protocol.VERSION, type, "srv-" + UUID.randomUUID(), corrId,
              Instant.now().toString(), payload));
    }

    @Override public void close() {
      try { serverSocket.close(); } catch (IOException ignored) { }
      exec.shutdownNow();
    }
  }
}
