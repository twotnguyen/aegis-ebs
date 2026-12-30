package aegis.networklab;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.BufferedOutputStream;
import java.io.InvalidClassException;
import java.io.ObjectOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.security.PublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TDD security regression suite for aegis-network-lab (CLI-01, CLI-03, CLI-04, CLI-05,
 * CLI-08, CLI-09, CORE-11, CLI-12).
 */
class NetworkLabSecurityHardeningTest {

  @TempDir
  Path tmp;

  // ---- CLI-01: DiscoveryClient resilient to spoofed UDP replies ----

  @Test
  void cli01DiscoveryIgnoresWrongNonceAndAcceptsSubsequentLegitReply() throws Exception {
    LabDatagramCodec codec = new LabDatagramCodec();
    String nonce = "11223344556677889900aabbccddeeff";
    try (DatagramSocket responder = new DatagramSocket(new InetSocketAddress("127.0.0.1", 0))) {
      Thread t = new Thread(() -> {
        try {
          DatagramPacket p = new DatagramPacket(new byte[1024], 1024);
          responder.receive(p);
          byte[] bogus = codec.encode(new DiscoverResponse(
              "127.0.0.1", 9443, "ffffffffffffffffffffffffffffffff", "rogue"));
          responder.send(new DatagramPacket(bogus, bogus.length, p.getAddress(), p.getPort()));
          byte[] legit = codec.encode(new DiscoverResponse(
              "127.0.0.1", 9443, nonce, "legit-server"));
          responder.send(new DatagramPacket(legit, legit.length, p.getAddress(), p.getPort()));
        } catch (Exception ignored) { }
      });
      t.setDaemon(true);
      t.start();

      DiscoveryClient client = new DiscoveryClient(new DiscoveryClient.Config(
          "127.0.0.1", responder.getLocalPort(), 2000, null));
      DiscoveryClient.UntrustedEndpoint ep = client.discoverUntrusted(nonce);
      assertEquals("legit-server", ep.serverId());
      assertEquals(nonce, ep.nonce());
    }
  }

  @Test
  void cli01DiscoverTrustedSurvivesRogueEndpointAndConnectsToRealServer() throws Exception {
    LabKeytool.LabKeystores realKs = LabKeytool.generate(tmp.resolve("real"), "real-server");
    LabKeytool.LabKeystores rogueKs = LabKeytool.generate(tmp.resolve("rogue"), "rogue-server");
    SSLContext realServerCtx = LabTlsContexts.server(realKs.serverKeystore(), realKs.password());
    SSLContext clientCtx = LabTlsContexts.client(realKs.trustKeystore(), realKs.password());
    SSLContext rogueServerCtx = LabTlsContexts.server(rogueKs.serverKeystore(), rogueKs.password());
    LabDatagramCodec codec = new LabDatagramCodec();

    try (LabTlsServer realTls = new LabTlsServer(realServerCtx, "real-server", new AlertDirectory());
         LabTlsServer rogueTls = new LabTlsServer(rogueServerCtx, "rogue-server", new AlertDirectory());
         DatagramSocket responder = new DatagramSocket(new InetSocketAddress("127.0.0.1", 0))) {
      int realPort = realTls.start(0);
      int roguePort = rogueTls.start(0);

      Thread t = new Thread(() -> {
        try {
          DatagramPacket p = new DatagramPacket(new byte[1024], 1024);
          responder.receive(p);
          byte[] data = java.util.Arrays.copyOf(p.getData(), p.getLength());
          String nonce = codec.decodeRequest(data).nonce();
          // 1. Rogue advertises unspecified address 0.0.0.0
          byte[] unspec = codec.encode(new DiscoverResponse("0.0.0.0", roguePort, nonce, "rogue-server"));
          responder.send(new DatagramPacket(unspec, unspec.length, p.getAddress(), p.getPort()));
          // 2. Rogue advertises multicast address
          byte[] mcast = codec.encode(new DiscoverResponse("239.10.10.10", roguePort, nonce, "rogue-server"));
          responder.send(new DatagramPacket(mcast, mcast.length, p.getAddress(), p.getPort()));
          // 3. Rogue advertises rogue TLS listener
          byte[] badTls = codec.encode(new DiscoverResponse("127.0.0.1", roguePort, nonce, "rogue-server"));
          responder.send(new DatagramPacket(badTls, badTls.length, p.getAddress(), p.getPort()));
          // 4. Legit server replies right after
          byte[] legit = codec.encode(new DiscoverResponse("127.0.0.1", realPort, nonce, "real-server"));
          responder.send(new DatagramPacket(legit, legit.length, p.getAddress(), p.getPort()));
        } catch (Exception ignored) { }
      });
      t.setDaemon(true);
      t.start();

      DiscoveryClient client = new DiscoveryClient(new DiscoveryClient.Config(
          "127.0.0.1", responder.getLocalPort(), 3000, null));
      DiscoveryClient.TrustedServer trusted = client.discoverTrusted(clientCtx);
      assertEquals("real-server", trusted.serverId());
      assertEquals(realPort, trusted.tlsPort());
    }
  }

  // ---- CLI-04: SAN-only certificate without CN throws DiscoveryRejectedException (not NPE) + CertIdentity ----

  @Test
  void cli04SanOnlyCertWithoutCnThrowsDiscoveryRejectedNotNpe() throws Exception {
    Path dir = tmp.resolve("san-only");
    Files.createDirectories(dir);
    Path ks = dir.resolve("server.p12");
    Path crt = dir.resolve("server.crt");
    Path ts = dir.resolve("trust.p12");
    String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
    runKeytool(List.of(keytool, "-genkeypair",
        "-alias", "san-only", "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA",
        "-dname", "OU=NoCnUnit, O=CMP180",
        "-ext", "SAN=dns:localhost,ip:127.0.0.1",
        "-validity", "365", "-keystore", ks.toString(), "-storetype", "PKCS12",
        "-storepass", LabKeytool.LAB_PASSWORD, "-keypass", LabKeytool.LAB_PASSWORD));
    runKeytool(List.of(keytool, "-exportcert", "-alias", "san-only",
        "-keystore", ks.toString(), "-storepass", LabKeytool.LAB_PASSWORD,
        "-rfc", "-file", crt.toString()));
    runKeytool(List.of(keytool, "-importcert", "-alias", "san-only",
        "-file", crt.toString(), "-keystore", ts.toString(), "-storetype", "PKCS12",
        "-storepass", LabKeytool.LAB_PASSWORD, "-noprompt"));

    SSLContext serverCtx = LabTlsContexts.server(ks, LabKeytool.LAB_PASSWORD);
    SSLContext clientCtx = LabTlsContexts.client(ts, LabKeytool.LAB_PASSWORD);

    try (LabTlsServer tls = new LabTlsServer(serverCtx, "san-only-srv", new AlertDirectory())) {
      int port = tls.start(0);
      DiscoveryRejectedException ex = assertThrows(DiscoveryRejectedException.class,
          () -> LabTlsClient.connectVerified("127.0.0.1", port, clientCtx,
              "san-only-srv", "0123456789abcdef0123456789abcdef"));
      assertTrue(ex.getMessage().toLowerCase().contains("cn"), ex.getMessage());
    }
  }

  @Test
  void cli04CertIdentityRejectsMultiCnAmbiguityAndDecodesHexEscapes() {
    assertEquals("weird,name", CertIdentity.cnFromRfc2253("CN=weird\\2cname,O=X"));
    assertThrows(IllegalArgumentException.class,
        () -> CertIdentity.cnFromRfc2253("CN=first,CN=second,O=X"));
    assertThrows(IllegalArgumentException.class,
        () -> CertIdentity.cnFromRfc2253("CN=first+CN=second,O=X"));
  }

  // ---- CLI-05: VerifiedAlertSubscriber poisoned revision & bounded maps ----

  @Test
  void cli05ForgedFutureRevisionDoesNotPermanentlySuppressGenuineUpdate() throws Exception {
    LabKeytool.LabKeystores ks = LabKeytool.generate(tmp.resolve("vas"), LabDefaults.SERVER_ID);
    SSLContext serverCtx = LabTlsContexts.server(ks.serverKeystore(), ks.password());
    SSLContext clientCtx = LabTlsContexts.client(ks.trustKeystore(), ks.password());
    AlertDirectory directory = new AlertDirectory();
    directory.put(new AlertContent("a1", 1, "Rev 1", "body", "HIGH", Instant.now().toString()));

    try (LabTlsServer tls = new LabTlsServer(serverCtx, LabDefaults.SERVER_ID, directory);
         LabTlsClient client = LabTlsClient.connect("127.0.0.1", tls.start(0), clientCtx)) {
      List<VerifiedAlertSubscriber.VerifiedDelivery> sink = new CopyOnWriteArrayList<>();
      VerifiedAlertSubscriber sub = new VerifiedAlertSubscriber(client, sink::add);

      // Legit rev 1 delivered
      sub.onHint(new AlertHint("a1", 1, LabDefaults.SERVER_ID));
      assertEquals(1, sink.size());

      // Attacker pre-poisons rev 2 while server is still on rev 1
      sub.onHint(new AlertHint("a1", 2, "spoofer"));
      assertEquals(1, sink.size());

      // Server publishes real rev 2; after brief cooldown, genuine hint rev 2 MUST NOT stay suppressed
      directory.put(new AlertContent("a1", 2, "Rev 2", "updated", "CRITICAL", Instant.now().toString()));
      Thread.sleep(300);
      sub.onHint(new AlertHint("a1", 2, LabDefaults.SERVER_ID));
      assertEquals(2, sink.size(), "genuine revision 2 must not be permanently suppressed by earlier spoof");
      assertEquals(2, sink.get(1).alert().revision());
    }
  }

  // ---- CLI-08: DiscoveryServer rate limiting ----

  @Test
  void cli08DiscoveryServerRateLimitsFloodFromSingleIp() throws Exception {
    LabDatagramCodec codec = new LabDatagramCodec();
    try (DiscoveryServer server = new DiscoveryServer(new DiscoveryServer.Config(
        0, "127.0.0.1", 9443, "aegis-lab-server"))) {
      server.start();
      try (DatagramSocket sock = new DatagramSocket()) {
        byte[] req = codec.encode(new DiscoverRequest("0123456789abcdef0123456789abcdef", 2));
        InetAddress lo = InetAddress.getByName("127.0.0.1");
        for (int i = 0; i < 40; i++) {
          sock.send(new DatagramPacket(req, req.length, lo, server.port()));
        }
        Thread.sleep(250);
      }
      assertTrue(server.repliesSent() <= 15,
          "single-IP burst of 40 requests must be rate-limited, repliesSent=" + server.repliesSent());
      assertTrue(server.repliesSent() >= 1, "initial legitimate requests must still succeed");
    }
  }

  // ---- CLI-09: LabTlsServer pre-handshake timeout closes idle slowloris peer ----

  @Test
  void cli09LabTlsServerClosesIdlePreHandshakeConnectionAndCapsConcurrency() throws Exception {
    LabKeytool.LabKeystores ks = LabKeytool.generate(tmp.resolve("tls-srv"), LabDefaults.SERVER_ID);
    SSLContext serverCtx = LabTlsContexts.server(ks.serverKeystore(), ks.password());
    try (LabTlsServer tls = new LabTlsServer(serverCtx, LabDefaults.SERVER_ID, new AlertDirectory(), 2, 1000)) {
      int port = tls.start(0);
      try (Socket slowloris1 = new Socket("127.0.0.1", port);
           Socket slowloris2 = new Socket("127.0.0.1", port)) {
        slowloris1.setSoTimeout(4000);
        slowloris2.setSoTimeout(4000);
        // Wait briefly so permits (2) are acquired, then a 3rd connection must be rejected immediately
        Thread.sleep(100);
        try (Socket third = new Socket("127.0.0.1", port)) {
          third.setSoTimeout(2000);
          third.getInputStream().readAllBytes();
        } catch (java.io.IOException expectedResetOrClose) {
          // reset/EOF on cap overflow is expected
        }
        assertTrue(tls.rejectedConnections() >= 1,
            "connection beyond maxConnections=2 must be rejected, rejected=" + tls.rejectedConnections());
        // Never send TLS ClientHello; server must time out and close slowloris1 within handshakeTimeoutMs
        long t0 = System.nanoTime();
        try {
          slowloris1.getInputStream().readAllBytes(); // consumes any TLS alert + reaches EOF
        } catch (java.io.IOException expectedReset) {
          // reset is also a closed socket
        }
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(elapsedMs < 3500, "should close promptly after 1s handshake timeout, took " + elapsedMs + "ms");
      }
    }
  }

  // ---- CORE-11: HintSigner overflow, issuedAt <= 0, delimiter rejection, LabDatagramCodec ----

  @Test
  void core11HintSignerRejectsOverflowIssuedAtAndNonPositiveAndDelimiter() throws Exception {
    HintSigner signer = new HintSigner();
    PublicKey key = HintSigner.decodePublicKey(signer.publicKeyBase64());
    long now = 1_800_000_000_000L;

    // issuedAt causing now - issuedAt == Long.MIN_VALUE must be rejected
    long overflowIssuedAt = now - Long.MIN_VALUE;
    AlertHint forgedOverflow = new AlertHint("A-1", 1, "S-1", overflowIssuedAt, "AAAAAAAAAAAAAAAAAAAA");
    assertFalse(HintSigner.verify(forgedOverflow, key, now));

    // non-positive issuedAt rejected in both sign and verify and codec
    assertThrows(IllegalArgumentException.class, () -> signer.sign("A-1", 1, "S-1", 0L));
    assertThrows(IllegalArgumentException.class, () -> signer.sign("A-1", 1, "S-1", -100L));
    assertFalse(HintSigner.verify(new AlertHint("A-1", 1, "S-1", 0L, "AAAAAAAAAAAAAAAAAAAA"), key, 100L));

    // delimiter '|' rejected in canonical/sign/verify
    assertThrows(IllegalArgumentException.class, () -> signer.sign("A|1", 1, "S-1", now));
    assertThrows(IllegalArgumentException.class, () -> signer.sign("A-1", 1, "S|1", now));
    assertThrows(IllegalArgumentException.class, () -> signer.sign("A-1", 1, "S-1", now, 5, "F05|A"));
    assertThrows(IllegalArgumentException.class, () -> HintSigner.canonical("A|1", 1, "S-1", now, null, null));

    // canonical aligns blank zoneCode with sign()
    assertArrayEquals(
        HintSigner.canonical("A-1", 1, "S-1", now, null, null),
        HintSigner.canonical("A-1", 1, "S-1", now, 0, "   "));

    // LabDatagramCodec rejects non-positive issuedAt on signed hints
    LabDatagramCodec codec = new LabDatagramCodec();
    byte[] negIssuedAt = ("{\"type\":\"ALERT_HINT\",\"alertId\":\"A\",\"revision\":1,\"serverId\":\"S\","
        + "\"issuedAt\":-5,\"sig\":\"AAAAAAAAAAAAAAAAAAAA\"}").getBytes(StandardCharsets.UTF_8);
    assertThrows(LabCodecException.class, () -> codec.decodeHint(negIssuedAt));
    byte[] zeroIssuedAt = ("{\"type\":\"ALERT_HINT\",\"alertId\":\"A\",\"revision\":1,\"serverId\":\"S\","
        + "\"issuedAt\":0,\"sig\":\"AAAAAAAAAAAAAAAAAAAA\"}").getBytes(StandardCharsets.UTF_8);
    assertThrows(LabCodecException.class, () -> codec.decodeHint(zeroIssuedAt));
  }

  // ---- CLI-12: LabKeytool DN validation, 0600 perms, AlertArchive.FILTER tightened ----

  @Test
  void cli12LabKeytoolRejectsDnInjectionAndSetsOwnerOnlyPerms() throws Exception {
    assertThrows(IllegalArgumentException.class,
        () -> LabKeytool.generate(tmp.resolve("dn-inj"), "evil, O=Fake, CN=trusted"));
    assertThrows(IllegalArgumentException.class,
        () -> LabKeytool.generate(tmp.resolve("dn-space"), "bad server"));

    LabKeytool.LabKeystores ks = LabKeytool.generate(tmp.resolve("perms"), "good-server-1");
    if (Files.getFileAttributeView(ks.serverKeystore(), PosixFileAttributeView.class) != null) {
      Set<PosixFilePermission> perms = Files.getPosixFilePermissions(ks.serverKeystore());
      assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), perms,
          "private server keystore must be 0600");
    }
  }

  @Test
  void cli12AlertArchiveFilterRejectsJavaLangThrowable() throws Exception {
    // Verify FILTER itself rejects java.lang.RuntimeException before instantiation
    assertEquals(java.io.ObjectInputFilter.Status.REJECTED,
        AlertArchive.FILTER.checkInput(new java.io.ObjectInputFilter.FilterInfo() {
          @Override public Class<?> serialClass() { return RuntimeException.class; }
          @Override public long arrayLength() { return -1; }
          @Override public long depth() { return 1; }
          @Override public long references() { return 1; }
          @Override public long streamBytes() { return 64; }
        }));

    LabKeytool.LabKeystores ks = LabKeytool.generate(tmp.resolve("filter"), "filter-server");
    SSLContext serverCtx = LabTlsContexts.server(ks.serverKeystore(), ks.password());
    SSLContext clientCtx = LabTlsContexts.client(ks.trustKeystore(), ks.password());
    try (SSLServerSocket hostile = (SSLServerSocket) serverCtx.getServerSocketFactory().createServerSocket()) {
      hostile.setReuseAddress(true);
      hostile.bind(new InetSocketAddress("127.0.0.1", 0));
      Thread t = new Thread(() -> {
        try (SSLSocket s = (SSLSocket) hostile.accept()) {
          s.startHandshake();
          try (ObjectOutputStream out = new ObjectOutputStream(new BufferedOutputStream(s.getOutputStream()))) {
            ArrayList<Object> evil = new ArrayList<>();
            evil.add(new RuntimeException("java.lang.RuntimeException must not be allowed by filter"));
            out.writeObject(evil);
            out.flush();
          }
        } catch (Exception ignored) { }
      });
      t.start();
      assertThrows(InvalidClassException.class,
          () -> AlertArchive.fetchTls(clientCtx, "127.0.0.1", hostile.getLocalPort(), 3000));
      t.join(3000);
    }
  }

  @Test
  void cli03AlertArchiveServeTlsEnforcesNeedClientAuthBeforeBindAndServeBindsLoopback() throws Exception {
    LabKeytool.LabKeystores serverKs = LabKeytool.generate(tmp.resolve("mtls-srv"), "archive-mtls");
    SSLContext serverCtx = LabTlsContexts.server(serverKs.serverKeystore(), serverKs.password());
    SSLContext clientNoCertCtx = LabTlsContexts.client(serverKs.trustKeystore(), serverKs.password());
    List<AlertContent> data = List.of(
        new AlertContent("M1", 1, "mTLS Archive", "Confidential", "CRITICAL", "2026-12-01T00:00:00Z"));

    try (SSLServerSocket server = AlertArchive.serveTls(serverCtx, 0, true, true, () -> data)) {
      assertTrue(server.getNeedClientAuth(), "needClientAuth must be set BEFORE bind/accept");
      assertTrue(server.getInetAddress().isLoopbackAddress());
      assertThrows(javax.net.ssl.SSLException.class,
          () -> AlertArchive.fetchTls(clientNoCertCtx, "127.0.0.1", server.getLocalPort(), 3000),
          "client without certificate must be rejected when needClientAuth=true");
    }

    try (java.net.ServerSocket plain = AlertArchive.serve(0, () -> data)) {
      assertTrue(plain.getInetAddress().isLoopbackAddress(),
          "plaintext AlertArchive.serve must bind loopback 127.0.0.1");
      assertEquals(data, AlertArchive.fetch("127.0.0.1", plain.getLocalPort(), 3000));
    }
  }

  @Test
  void cli05SignedVerifiedAlertSubscriberRejectsUnsignedAndBoundsMaps() throws Exception {
    LabKeytool.LabKeystores ks = LabKeytool.generate(tmp.resolve("vas-signed"), LabDefaults.SERVER_ID);
    SSLContext serverCtx = LabTlsContexts.server(ks.serverKeystore(), ks.password());
    SSLContext clientCtx = LabTlsContexts.client(ks.trustKeystore(), ks.password());
    AlertDirectory directory = new AlertDirectory();
    directory.put(new AlertContent("a1", 1, "Signed rev 1", "body", "HIGH", Instant.now().toString()));
    HintSigner signer = new HintSigner();
    PublicKey pubKey = HintSigner.decodePublicKey(signer.publicKeyBase64());
    AtomicLong clock = new AtomicLong(1_800_000_000_000L);

    try (LabTlsServer tls = new LabTlsServer(serverCtx, LabDefaults.SERVER_ID, directory);
         LabTlsClient client = LabTlsClient.connect("127.0.0.1", tls.start(0), clientCtx)) {
      List<VerifiedAlertSubscriber.VerifiedDelivery> sink = new CopyOnWriteArrayList<>();
      VerifiedAlertSubscriber sub = new VerifiedAlertSubscriber(
          client, sink::add, null, pubKey, clock::get, 200L, 4);

      // Unsigned & forged hints are rejected before any TLS fetch
      sub.onHint(new AlertHint("a1", 1, LabDefaults.SERVER_ID));
      sub.onHint(new HintSigner().sign("a1", 1, LabDefaults.SERVER_ID, clock.get()));
      assertEquals(0, sub.fetchesIssued());
      assertEquals(2, sub.hintsRejected());
      assertEquals(0, sink.size());

      // Properly signed hint triggers TLS fetch and delivery
      sub.onHint(signer.sign("a1", 1, LabDefaults.SERVER_ID, clock.get()));
      assertEquals(1, sub.fetchesIssued());
      assertEquals(1, sink.size());

      // Bounded LRU cap keeps map size <= maxTrackedAlerts (4)
      for (int i = 0; i < 12; i++) {
        String id = "b-" + i;
        directory.put(new AlertContent(id, 1, "T", "B", "LOW", Instant.now().toString()));
        sub.onHint(signer.sign(id, 1, LabDefaults.SERVER_ID, clock.get()));
      }
      assertTrue(sub.trackedAlertCount() <= 4, "tracked alerts must be capped at 4, was " + sub.trackedAlertCount());
    }
  }

  @Test
  void cli12LabKeytoolRedactsPasswordsInCommandErrorStrings() {
    String redacted = LabKeytool.redactCommand(List.of(
        "keytool", "-genkeypair", "-storepass", "super-secret", "-keypass", "other-secret"));
    assertFalse(redacted.contains("super-secret"));
    assertFalse(redacted.contains("other-secret"));
    assertTrue(redacted.contains("<redacted>"));
  }

  private static void runKeytool(List<String> cmd) throws Exception {
    Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(0, p.waitFor(), "keytool failed: " + out);
  }
}
