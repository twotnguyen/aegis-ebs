package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AlertRevision;
import aegis.persistence.AlertState;
import aegis.persistence.AuditEvent;
import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import aegis.persistence.DeviceRepo;
import aegis.persistence.MigrationRunner;
import aegis.persistence.UserRepo;
import aegis.protocol.Priority;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.AccessException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD security regression tests for Wave B Pass 1:
 * CORE-04 (CapXml XML-DSig), CORE-09 (AuthService constant-time dummy verify),
 * SRV-10 (RMI read-only registry + stub verification + token rate limit),
 * SRV-11 (HaStandbyAgent persisted epoch reload + unknown frame rejection),
 * SRV-15 (CSV minus/whitespace formula injection + /updates/ symlink escape).
 */
class WaveBPass1SecurityTest {

  @TempDir
  Path tmp;

  // ---- CORE-04: CapXml XML-DSig hardening ----------------------------------

  @Test
  void capXmlRejectsCommentInjectionAndStripsIllegalXmlControlChars() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "cap-core04");
    Path ksPath = TestSupport.generateKeystore(dir);
    KeyStore ks = TlsGateway.loadKeyStore(ksPath, "changeit");
    PrivateKey priv = (PrivateKey) ks.getKey("aegis", "changeit".toCharArray());
    X509Certificate cert = (X509Certificate) ks.getCertificate("aegis");

    Instant t0 = Instant.parse("2026-12-01T08:00:00Z");
    Alert a = new Alert("A-1", "BLD", "U-1", "FIRE", Priority.CRITICAL, AlertState.ACTIVE, 1, t0, null);
    // Include illegal XML 1.0 control chars (\u0000, \u0007, \u001B)
    AlertRevision r = new AlertRevision("A-1", 1, "Fire\u0000\u0007 Alert", "Use\u001B stair B", "{}", t0, "U-1");

    String unsigned = CapXml.alert(a, r, List.of(), Json.obj(), "aegis-ebs@BLD");
    assertFalse(unsigned.contains("\u0000") || unsigned.contains("\u0007") || unsigned.contains("\u001B"),
        "illegal XML 1.0 control characters must be stripped");

    String signed = CapXml.signAlert(unsigned, priv, cert);
    assertTrue(CapXml.verifySignature(signed, cert.getPublicKey()), "valid signed CAP must verify");
    assertTrue(signed.contains("2001/10/xml-exc-c14n#WithComments")
            || signed.contains("20010315#WithComments"),
        "signed CAP must use C14N WithComments: " + signed);

    // Injecting an XML comment inside <headline> MUST invalidate signature!
    String commented = signed.replace("Fire Alert", "Fire <!--spoof-->Alert");
    assertFalse(CapXml.verifySignature(commented, cert.getPublicKey()),
        "XML comment injection inside signed CAP must be rejected");

    // Non-CAP root element carrying a valid enveloped signature must be rejected
    String fakeRoot = "<notAlert xmlns=\"urn:evil\"><body>hi</body></notAlert>";
    String signedFake = CapXml.signAlert(fakeRoot, priv, cert);
    assertFalse(CapXml.verifySignature(signedFake, cert.getPublicKey()),
        "verifySignature must assert root is {CAP_NS}alert");
  }

  // ---- CORE-09: AuthService constant-time dummy hash verify ----------------

  @Test
  void authServiceRunsDummyVerifyOnMissingOrDisabledPrincipals() throws Exception {
    Path dbPath = tmp.resolve("auth-timing.db");
    Db db = new Db(dbPath);
    new MigrationRunner(db).migrate();
    UserRepo users = new UserRepo(db, Clock.systemUTC());
    DeviceRepo devices = new DeviceRepo(db, Clock.systemUTC());

    AtomicInteger verifyCalls = new AtomicInteger();
    PasswordHasher countingHasher = new PasswordHasher() {
      @Override public String hash(String raw) { return "$argon2id$v=19$m=4096,t=1,p=1$c2FsdA$aGFzaA"; }
      @Override public boolean verify(String raw, String encodedHash) {
        verifyCalls.incrementAndGet();
        return false;
      }
    };

    AuthService auth = new AuthService(users, devices, countingHasher);
    assertTrue(auth.authenticateOperator("nonexistent-user", "secret").isEmpty());
    assertEquals(1, verifyCalls.get(), "missing operator must still execute dummy verify");

    assertTrue(auth.authenticateDevice("NONEXISTENT-DEV", "secret").isEmpty());
    assertEquals(2, verifyCalls.get(), "missing device must still execute dummy verify");
  }

  // ---- SRV-15: CSV formula injection & /updates/ symlink traversal ---------

  @Test
  void csvCellNeutralizesMinusAndLeadingWhitespaceFormulas() {
    assertEquals("'-1+1", PostIncidentReportBuilder.csvCell("-1+1"));
    assertEquals("\"' =HYPERLINK(\"\"http://evil\"\")\"",
        PostIncidentReportBuilder.csvCell(" =HYPERLINK(\"http://evil\")"));
    assertTrue(PostIncidentReportBuilder.csvCell("  -2+3").startsWith("'"),
        "leading whitespace before minus must be neutralized");
    assertTrue(PostIncidentReportBuilder.csvCell("  +cmd").startsWith("'"),
        "leading whitespace before plus must be neutralized");
    assertTrue(PostIncidentReportBuilder.csvCell("  @SUM(A1)").startsWith("'"),
        "leading whitespace before @ must be neutralized");
  }

  @Test
  void updatesEndpointRejectsSymlinkEscapingUpdatesDirectory() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "http-symlink");
    Path updatesDir = dir.resolve("updates");
    Files.createDirectories(updatesDir);
    Path outsideSecret = dir.resolve("secret.txt");
    Files.writeString(outsideSecret, "TOP-SECRET-OUTSIDE");
    Path link = updatesDir.resolve("escape.txt");
    Files.createSymbolicLink(link, outsideSecret);

    String prevProp = System.getProperty("aegis.updates.dir");
    System.setProperty("aegis.updates.dir", updatesDir.toString());
    try (AegisServer server = new AegisServer(ServerConfig.builder(
            dir.resolve("aegis.db"), TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).http(0)
        .devicesPerZone(1).argon2(1, 4096, 1).build())) {
      server.start();
      HttpClient http = HttpClient.newHttpClient();
      HttpResponse<String> res = http.send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.httpPort() + "/updates/escape.txt"))
              .GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(404, res.statusCode(), "symlink escaping updates dir must be rejected with 404: " + res.body());
      assertFalse(res.body().contains("TOP-SECRET-OUTSIDE"));
    } finally {
      if (prevProp == null) System.clearProperty("aegis.updates.dir");
      else System.setProperty("aegis.updates.dir", prevProp);
    }
  }

  // ---- SRV-11: HaStandbyAgent reloads persisted epoch & rejects unknown ----

  @Test
  void standbyReloadsPersistedEpochFromLocalDbAndRejectsStalePrimaryAfterRestart() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "ha-persisted-epoch");
    Path ks = TestSupport.generateKeystore(dir);
    Path standbyDb = dir.resolve("standby.db");
    String haSecret = "ha-restart-epoch-secret";

    // Seed local standby DB with an HA_PROMOTED event at epoch=3 (as if previously replicated)
    try (Db db = new Db(standbyDb)) {
      new MigrationRunner(db).migrate();
      new AuditRepo(db, Clock.systemUTC()).append(null, "HA_PROMOTED", "AEGIS-BLD-A", "OK", null,
          Json.write(Json.obj().put("epoch", 3L)));
    }
    long originalSize = Files.size(standbyDb);

    ServerConfig tlsCfg = ServerConfig.builder(dir.resolve("unused.db"), ks, "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build();
    SSLContext serverSsl = TlsGateway.sslContext(tlsCfg);
    CountDownLatch staleOffered = new CountDownLatch(1);

    try (SSLServerSocket mockStalePrimary = (SSLServerSocket) serverSsl.getServerSocketFactory()
        .createServerSocket(0, 8, InetAddress.getLoopbackAddress())) {
      int mockPort = mockStalePrimary.getLocalPort();
      Thread t = Thread.ofVirtual().start(() -> {
        while (!mockStalePrimary.isClosed()) {
          try (SSLSocket sock = (SSLSocket) mockStalePrimary.accept()) {
            sock.setUseClientMode(false);
            sock.setSoTimeout(5000);
            sock.startHandshake();
            DataInputStream in = new DataInputStream(new BufferedInputStream(sock.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream()));
            in.readByte();
            int hLen = in.readInt();
            in.readNBytes(hLen);
            in.readLong();
            // Stale returning old Primary sends epoch=1!
            byte[] hdr = Json.write(Json.obj().put("ok", true).put("epoch", 1L)
                .put("buildingId", "AEGIS-BLD-A")).getBytes(StandardCharsets.UTF_8);
            out.writeByte(HaReplicationServer.FRAME_AUTH_OK);
            out.writeInt(hdr.length);
            out.write(hdr);
            out.writeLong(0L);
            out.flush();
            staleOffered.countDown();
            in.read();
          } catch (Exception ignored) { }
        }
      });

      ServerConfig standbyCfg = ServerConfig.builder(standbyDb, ks, "changeit")
          .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
          .devicesPerZone(1).argon2(1, 4096, 1).seedDemo(false)
          .haRole(HaRole.STANDBY).haPrimary("127.0.0.1", mockPort)
          .haSecret(haSecret).haFailoverMs(10_000L).build();
      try (AegisServer standby = new AegisServer(standbyCfg)) {
        standby.start();
        assertTrue(staleOffered.await(5, TimeUnit.SECONDS));
        TestSupport.until("restarted standby must reject stale epoch=1 based on persisted epoch=3",
            () -> standby.haStaleEpochRejections() >= 1 && standby.haHighestSeenEpoch() >= 3L, 5000);
        assertEquals(originalSize, Files.size(standbyDb), "stale primary must never overwrite local DB");
      } finally {
        mockStalePrimary.close();
        t.interrupt();
      }
    }
  }

  @Test
  void standbyRejectsUnknownHaFrameTypeAndClosesConnection() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "ha-unknown-frame");
    Path ks = TestSupport.generateKeystore(dir);
    Path standbyDb = dir.resolve("standby.db");
    String haSecret = "ha-unknown-frame-secret";
    ServerConfig tlsCfg = ServerConfig.builder(dir.resolve("unused.db"), ks, "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build();
    SSLContext serverSsl = TlsGateway.sslContext(tlsCfg);
    AtomicInteger connections = new AtomicInteger();

    try (SSLServerSocket mockPrimary = (SSLServerSocket) serverSsl.getServerSocketFactory()
        .createServerSocket(0, 8, InetAddress.getLoopbackAddress())) {
      int mockPort = mockPrimary.getLocalPort();
      Thread t = Thread.ofVirtual().start(() -> {
        while (!mockPrimary.isClosed()) {
          try (SSLSocket sock = (SSLSocket) mockPrimary.accept()) {
            connections.incrementAndGet();
            sock.setUseClientMode(false);
            sock.setSoTimeout(5000);
            sock.startHandshake();
            DataInputStream in = new DataInputStream(new BufferedInputStream(sock.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream()));
            in.readByte();
            int hLen = in.readInt();
            in.readNBytes(hLen);
            in.readLong();
            byte[] hdr = Json.write(Json.obj().put("ok", true).put("epoch", 1L)
                .put("buildingId", "AEGIS-BLD-A")).getBytes(StandardCharsets.UTF_8);
            out.writeByte(HaReplicationServer.FRAME_AUTH_OK);
            out.writeInt(hdr.length);
            out.write(hdr);
            out.writeLong(0L);
            // Send unknown frame type 99 immediately
            byte[] unkHdr = "{}".getBytes(StandardCharsets.UTF_8);
            out.writeByte((byte) 99);
            out.writeInt(unkHdr.length);
            out.write(unkHdr);
            out.writeLong(0L);
            out.flush();
            // Wait for standby to drop the socket (EOF)
            in.read();
          } catch (Exception ignored) { }
        }
      });

      ServerConfig standbyCfg = ServerConfig.builder(standbyDb, ks, "changeit")
          .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
          .devicesPerZone(1).argon2(1, 4096, 1).seedDemo(false)
          .haRole(HaRole.STANDBY).haPrimary("127.0.0.1", mockPort)
          .haSecret(haSecret).haFailoverMs(10_000L).build();
      try (AegisServer standby = new AegisServer(standbyCfg)) {
        standby.start();
        // If standby rejects unknown frame 99 and closes socket, it will reconnect (>= 2 connections)
        TestSupport.until("standby must drop connection on unknown HA frame type and reconnect",
            () -> connections.get() >= 2, 5000);
      } finally {
        mockPrimary.close();
        t.interrupt();
      }
    }
  }

  // ---- SRV-10: RMI Registry read-only + stub TLS verification + token RL ---

  static final class RogueStats implements EbsStatsService {
    @Override public Overview overview() { return new Overview("EVIL", 0, 0, 0, 0); }
    @Override public List<AlertRow> activeAlerts() { return List.of(); }
    @Override public List<AuditRow> recentAudit(int limit) { return List.of(); }
    @Override public Overview overview(String token) { return overview(); }
    @Override public List<AlertRow> activeAlerts(String token) { return List.of(); }
    @Override public List<AuditRow> recentAudit(int limit, String token) { return List.of(); }
  }

  @Test
  void rmiRegistryRejectsRemoteUnbindAndRebindAndRateLimitsBadTokens() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "rmi-srv10");
    Path ks = TestSupport.generateKeystore(dir);
    String secretToken = "rmi-token-srv10";
    try (AegisServer server = new AegisServer(ServerConfig.builder(dir.resolve("aegis.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .rmi(0).rmiToken(secretToken).build())) {
      server.start();
      SSLContext clientSsl = TlsGateway.clientContext(ks, "changeit", null, null);
      TlsRmiClientSocketFactory.setThreadClientContext(clientSsl);
      RogueStats rogue = new RogueStats();
      EbsStatsService rogueStub = (EbsStatsService) UnicastRemoteObject.exportObject(rogue, 0);
      try {
        Registry reg = LocateRegistry.getRegistry("127.0.0.1", server.rmiPort(),
            new TlsRmiClientSocketFactory());

        // 1. Remote unbind MUST fail (AccessException / RemoteException) and leave binding intact!
        assertThrows(RemoteException.class, () -> reg.unbind(EbsStatsService.NAME),
            "remote unbind on read-only RMI registry must be rejected");
        // 2. Remote rebind MUST fail!
        assertThrows(RemoteException.class, () -> reg.rebind(EbsStatsService.NAME, rogueStub),
            "remote rebind on read-only RMI registry must be rejected");

        // 3. Lookup still returns the legitimate TLS stub (and RmiStatsMain stub verifier accepts it, rejects plain TCP)
        EbsStatsService legit = (EbsStatsService) reg.lookup(EbsStatsService.NAME);
        assertTrue(RmiStatsMain.isVerifiedTlsLoopbackStub(legit),
            "legitimate TLS stub must pass RmiStatsMain verification");
        assertFalse(RmiStatsMain.isVerifiedTlsLoopbackStub(rogueStub),
            "plain-TCP rogue stub must fail RmiStatsMain TLS stub verification");

        // 4. Repeated bad RMI tokens trigger rate limiting
        for (int i = 0; i < 10; i++) {
          final int attempt = i;
          RemoteException ex = assertThrows(RemoteException.class, () -> legit.overview("bad-token-" + attempt));
          assertTrue(ex instanceof AccessException || ex.getCause() instanceof AccessException,
              "bad token must throw AccessException (or ServerException wrapping it): " + ex);
        }
        RemoteException limited = assertThrows(RemoteException.class, () -> legit.overview(secretToken));
        assertTrue(limited instanceof AccessException || limited.getCause() instanceof AccessException,
            "rate-limited call must throw AccessException: " + limited);
        String limitedMsg = (limited.getMessage() + " " + (limited.getCause() == null ? "" : limited.getCause().getMessage()))
            .toLowerCase();
        assertTrue(limitedMsg.contains("rate"),
            "11th attempt after 10 failures must be rate-limited: " + limitedMsg);
      } finally {
        TlsRmiClientSocketFactory.setThreadClientContext(null);
        try { UnicastRemoteObject.unexportObject(rogue, true); } catch (Exception ignored) { }
      }
    }
  }
}
